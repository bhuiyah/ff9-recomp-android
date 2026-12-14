/* FF9 Mono test host (headless, run over adb shell).
 *
 *   ff9host <dir> jit            load every game assembly and JIT-compile all its methods
 *   ff9host <dir> run <Type> <Method>  call a static method / MonoBehaviour entry
 *
 * <dir>: bcl/ (.NET 8 Mono BCL + native libs), managed/ (the game's DLLs),
 *        tokens/<asm>.txt (from gen_host_tables.py).
 * Every UnityEngine internal call is a named stub: the first one reached prints its name and
 * the managed stack, then exits 93 (the deliberate STOP, as in FF7Recomp's bring-up).
 */
#include <dirent.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <inttypes.h>

void ff9_mods_setup(const char *native_dirs);
void ff9_mods_init(void);
const void *ff9_pinvoke_override(const char *library, const char *entry);

#include <mono/jit/jit.h>
#include <mono/jit/mono-private-unstable.h>
#include <mono/metadata/appdomain.h>
#include <mono/metadata/assembly.h>
#include <mono/metadata/reflection.h>
#include <mono/utils/mono-publib.h>
#include <mono/metadata/class.h>
#include <mono/metadata/debug-helpers.h>
#include <mono/metadata/exception.h>
#include <mono/metadata/image.h>
#include <mono/metadata/loader.h>
#include <mono/metadata/object.h>

/* exported by libmonosgen, not in the public headers: the host thread must be in a GC-unsafe
   (managed-running) region to call the object APIs that allocate */
void *mono_threads_enter_gc_unsafe_region(void **stackdata);
void mono_threads_exit_gc_unsafe_region(void *cookie, void **stackdata);
/* cooperative = 1: Mono calls the function without a GC-safe transition (our engine functions
   never block and may allocate managed objects) */
void mono_add_internal_call_with_flags(const char *name, const void *method, int cooperative);
#define ICALL(name, fn) mono_add_internal_call_with_flags(name, (const void *)(fn), 1)

/* UnityEngine's internal calls, found at run time in the game's UnityEngine.dll (the APK carries
   no game-derived tables): each gets a numbered thunk (out/host/ue_thunks.S, tools/gen_thunks.py)
   that jumps through ue_icall_table[i]; the table starts with "missing" stubs, FF9Engine fills it. */
extern const int ue_thunk_count;
extern __attribute__((visibility("hidden"))) const void *ue_icall_table[];
extern const void *const ue_thunks[];
static char **ue_icall_names;
static int ue_icall_count;
static int *ue_sorted;

static MonoDomain *g_domain;

static double now(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

static void print_managed_stack(void) {
    MonoImage *corlib = mono_get_corlib();
    MonoClass *env = mono_class_from_name(corlib, "System", "Environment");
    MonoMethod *get = mono_class_get_method_from_name(env, "get_StackTrace", 0);
    MonoObject *exc = NULL;
    MonoObject *s = mono_runtime_invoke(get, NULL, NULL, &exc);
    if (s && !exc) {
        char *u = mono_string_to_utf8((MonoString *)s);
        printf("%s\n", u);
        mono_free(u);
    }
}

static int g_stop_on_icall = 1;      /* jit mode: log each engine call once, return 0, carry on */
static unsigned char g_icall_seen[8192];

void ue_icall_hit(int index) {
    if (!g_stop_on_icall) {
        if (!g_icall_seen[index]++) printf("  engine call (stubbed): %s\n", ue_icall_names[index]);
        return;
    }
    printf("STOP: UnityEngine internal call %s\n", ue_icall_names[index]);
    print_managed_stack();
    fflush(stdout);
    exit(93);
}

static char *join_dir(const char *dir, const char *ext, const char *const *skip, char *acc) {
    DIR *d = opendir(dir);
    struct dirent *e;
    if (!d) return acc;
    while ((e = readdir(d))) {
        size_t n = strlen(e->d_name);
        if (n < 5 || strcmp(e->d_name + n - 4, ext)) continue;
        int skipped = 0;
        for (const char *const *s = skip; s && *s; s++)
            if (!strcmp(e->d_name, *s)) skipped = 1;
        if (skipped) continue;
        size_t l = acc ? strlen(acc) : 0;
        acc = realloc(acc, l + strlen(dir) + n + 3);
        sprintf(acc + l, "%s%s/%s", l ? ":" : "", dir, e->d_name);
    }
    closedir(d);
    return acc;
}

/* FF9_TRACE_CRASH=1 (debugging): on SIGSEGV/SIGBUS, the fault address, pc and a frame-pointer walk
   with the library and symbol of each frame, written to stdout (ff9.log), then Mono's handler
   (which turns faults in managed code into NullReferenceException) */
#include <dlfcn.h>
#include <signal.h>
#include <ucontext.h>
static struct sigaction old_segv, old_bus;
/* Mono's own SIGSEGV/SIGBUS handlers turn a null dereference in managed code into a
   NullReferenceException. Something a mod loads (The Lost Chapters, with its Harmony) sets them
   back to SIG_DFL, and the game's next null reference (FieldMapActorController.MovePC on the first
   field) killed the process (GitHub issue 14). They are kept here and put back when they go. */
static struct sigaction mono_segv, mono_bus;
static int mono_saved;
static void save_fault_handlers(void) {
    sigaction(SIGSEGV, NULL, &mono_segv);
    sigaction(SIGBUS, NULL, &mono_bus);
    mono_saved = 1;
}
static int same_handler(const struct sigaction *a, const struct sigaction *b) {
    return (a->sa_flags & SA_SIGINFO) == (b->sa_flags & SA_SIGINFO) &&
           ((a->sa_flags & SA_SIGINFO) ? a->sa_sigaction == b->sa_sigaction : a->sa_handler == b->sa_handler);
}
static void crash_trace(int sig, siginfo_t *si, void *ucv);
__attribute__((visibility("default"))) int ff9_keep_fault_handlers(void) {
    if (!mono_saved) return 0;
    int fixed = 0;
    struct sigaction cur;
    int sigs[2] = {SIGSEGV, SIGBUS};
    struct sigaction *saved[2] = {&mono_segv, &mono_bus};
    for (int i = 0; i < 2; i++) {
        sigaction(sigs[i], NULL, &cur);
        if (same_handler(&cur, saved[i]) || ((cur.sa_flags & SA_SIGINFO) && cur.sa_sigaction == crash_trace)) continue;
        sigaction(sigs[i], saved[i], NULL);
        fixed |= 1 << i;
    }
    return fixed;
}
static void trace_frame(const char *what, uintptr_t a) {
    Dl_info d; char line[256]; int n;
    if (a && dladdr((void *)a, &d) && d.dli_fname)
        n = snprintf(line, sizeof line, "  %s %p %s+%#lx (%s)\n", what, (void *)a, strrchr(d.dli_fname, '/') ? strrchr(d.dli_fname, '/') + 1 : d.dli_fname,
                     (unsigned long)(a - (uintptr_t)d.dli_fbase), d.dli_sname ? d.dli_sname : "?");
    else {
        MonoJitInfo *ji = a ? mono_jit_info_table_find(mono_get_root_domain(), (void *)a) : NULL;
        MonoMethod *m = ji ? mono_jit_info_get_method(ji) : NULL;
        char *name = m ? mono_method_full_name(m, 1) : NULL;
        n = snprintf(line, sizeof line, "  %s %p %s+%#lx\n", what, (void *)a, name ? name : "(not a known method)",
                     ji ? (unsigned long)(a - (uintptr_t)mono_jit_info_get_code_start(ji)) : 0ul);
    }
    write(1, line, n);
}
static void crash_trace(int sig, siginfo_t *si, void *ucv) {
    ucontext_t *uc = ucv;
    char line[128];
    int n = snprintf(line, sizeof line, "fault: signal %d at %p\n", sig, si->si_addr);
    write(1, line, n);
    trace_frame("pc", uc->uc_mcontext.pc);
    trace_frame("lr", uc->uc_mcontext.regs[30]);
    uintptr_t *fp = (uintptr_t *)uc->uc_mcontext.regs[29];
    for (int i = 0; i < 24 && fp && ((uintptr_t)fp & 7) == 0; i++) {
        trace_frame("fp", fp[1]);
        uintptr_t *next = (uintptr_t *)fp[0];
        if (next <= fp) break;
        fp = next;
    }
    struct sigaction *old = sig == SIGBUS ? (mono_saved ? &mono_bus : &old_bus) : (mono_saved ? &mono_segv : &old_segv);
    if (old->sa_flags & SA_SIGINFO) old->sa_sigaction(sig, si, ucv);
    else if (old->sa_handler != SIG_DFL && old->sa_handler != SIG_IGN) old->sa_handler(sig);
    else { signal(sig, SIG_DFL); raise(sig); }
}
__attribute__((visibility("default"))) void ff9_crash_trace(void);
static void install_crash_trace(void) { ff9_crash_trace(); }
__attribute__((visibility("default"))) void ff9_crash_trace(void) {
    if (!getenv("FF9_TRACE_CRASH")) return;
    struct sigaction sa;
    memset(&sa, 0, sizeof sa);
    sa.sa_sigaction = crash_trace;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    struct sigaction prev_segv, prev_bus;
    sigaction(SIGSEGV, &sa, &prev_segv);
    sigaction(SIGBUS, &sa, &prev_bus);
    if (prev_segv.sa_sigaction != crash_trace) old_segv = prev_segv;
    if (prev_bus.sa_sigaction != crash_trace) old_bus = prev_bus;
    Dl_info d;
    void *h = (prev_segv.sa_flags & SA_SIGINFO) ? (void *)prev_segv.sa_sigaction : (void *)prev_segv.sa_handler;
    printf("crash trace on; SIGSEGV was %s\n", h == (void *)SIG_DFL ? "SIG_DFL" : h == (void *)crash_trace ? "this trace"
           : dladdr(h, &d) && d.dli_sname ? d.dli_sname : dladdr(h, &d) && d.dli_fname ? d.dli_fname : "unknown");
}

static void unhandled(MonoObject *exc, void *ud) {
    MonoString *s = mono_object_to_string(exc, NULL);
    char *u = s ? mono_string_to_utf8(s) : NULL;
    printf("UNHANDLED: %s\n", u ? u : "?");
    fflush(stdout);
    exit(2);
}

static const char *exc_text(MonoObject *exc) {
    MonoObject *e2 = NULL;
    MonoString *s = mono_object_to_string(exc, &e2);
    return s && !e2 ? mono_string_to_utf8(s) : "(exception without text)";
}

/* Try the JIT; on failure ask RuntimeHelpers.PrepareMethod for the reason. */
static const char *prepare(MonoMethod *m) {
    if (mono_compile_method(m)) return NULL;
    if (!getenv("FF9_WHY")) return "mono_compile_method returned NULL";
    static MonoMethod *prep, *handle_get;
    if (!prep) {
        MonoImage *corlib = mono_get_corlib();
        MonoClass *rh = mono_class_from_name(corlib, "System.Runtime.CompilerServices", "RuntimeHelpers");
        MonoClass *mb = mono_class_from_name(corlib, "System.Reflection", "MethodBase");
        MonoMethodDesc *d = mono_method_desc_new(":PrepareMethod(System.RuntimeMethodHandle)", 0);
        prep = mono_method_desc_search_in_class(d, rh);
        handle_get = mono_class_get_method_from_name(mb, "get_MethodHandle", 0);
    }
    MonoReflectionMethod *rm = mono_method_get_object(g_domain, m, NULL);
    MonoObject *exc = NULL;
    MonoObject *h = mono_runtime_invoke(handle_get, rm, NULL, &exc);
    if (exc) return exc_text(exc);
    void *args[1] = {mono_object_unbox(h)};
    mono_runtime_invoke(prep, NULL, args, &exc);
    return exc ? exc_text(exc) : "compile failed, PrepareMethod succeeded";
}

static const char *ASMS[] = {"Mono.Security", "UnityEngine", "UnityEngine.UI", "UnityEngine.Networking",
                             "Assembly-CSharp-firstpass", "XInputDotNetPure", "ICSharpCode.SharpZipLib",
                             "Newtonsoft.Json", "Memoria.Prime", "Assembly-CSharp", NULL};

static int cmd_jit(const char *dir) {
    int total = 0, fails = 0;
    double t0 = now();
    for (const char *const *an = ASMS; *an; an++) {
        MonoAssemblyName *aname = mono_assembly_name_new(*an);
        MonoImageOpenStatus st;
        MonoAssembly *a = mono_assembly_load(aname, NULL, &st);
        if (!a) { printf("[%s] load FAILED (status %d)\n", *an, st); fails++; continue; }
        MonoImage *img = mono_assembly_get_image(a);
        char path[1024];
        snprintf(path, sizeof path, "%s/tokens/%s.txt", dir, *an);
        FILE *f = fopen(path, "r");
        if (!f) { printf("[%s] no token list\n", *an); continue; }
        unsigned tok;
        int n = 0, bad = 0;
        double t = now();
        const char *only = getenv("FF9_ONLY");        /* FF9_ONLY=<asm>[:<token>] */
        if (only && strncmp(only, *an, strlen(*an))) { fclose(f); continue; }
        unsigned only_tok = only && strchr(only, ':') ? strtoul(strchr(only, ':') + 1, NULL, 16) : 0;
        while (fscanf(f, "%x", &tok) == 1) {
            if (only_tok && tok != only_tok) continue;
            n++;
            if (getenv("FF9_TRACE")) { printf("  > %08x\n", tok); fflush(stdout); }
            MonoMethod *m = mono_get_method(img, tok, NULL);
            const char *why = m ? prepare(m) : "mono_get_method failed";
            if (why) {
                bad++;
                if (bad <= 25 || getenv("FF9_ALLFAILS")) {
                    char *nm = m ? mono_method_full_name(m, 1) : NULL;
                    printf("  FAIL %08x %s: %.300s\n", tok, nm ? nm : "?", why);
                }
            }
        }
        fclose(f);
        printf("[%s] %d methods, %d failed, %.1f s\n", *an, n, bad, now() - t);
        fflush(stdout);
        total += n;
        fails += bad;
    }
    printf("JIT total: %d methods, %d failed, %.1f s\n", total, fails, now() - t0);
    return fails ? 1 : 0;
}

static int cmd_run(const char *type, const char *method) {
    MonoAssemblyName *aname = mono_assembly_name_new("Assembly-CSharp");
    MonoImageOpenStatus st;
    MonoAssembly *a = mono_assembly_load(aname, NULL, &st);
    MonoImage *img = mono_assembly_get_image(a);
    const char *dot = strrchr(type, '.');
    char ns[256] = "";
    if (dot) { memcpy(ns, type, dot - type); ns[dot - type] = 0; }
    MonoClass *c = mono_class_from_name(img, ns, dot ? dot + 1 : type);
    if (!c) { printf("no type %s\n", type); return 1; }
    MonoMethod *m = mono_class_get_method_from_name(c, method, -1);
    if (!m) { printf("no method %s\n", method); return 1; }
    MonoObject *obj = NULL;
    if (!(mono_method_get_flags(m, NULL) & 0x10 /* static */)) {
        obj = mono_object_new(g_domain, c);      /* a MonoBehaviour as Unity makes it: no ctor run yet */
        mono_runtime_object_init(obj);
    }
    MonoObject *exc = NULL;
    printf("calling %s::%s\n", type, method);
    fflush(stdout);
    mono_runtime_invoke(m, obj, NULL, &exc);
    if (exc) { printf("EXCEPTION: %s\n", exc_text(exc)); return 1; }
    printf("returned\n");
    return 0;
}

/* ---- FF9Engine.dll: the engine's internal calls are managed methods ---- */
/* UnityEngine internal calls: thunks jump through ue_icall_table; the engine fills the slot.
   Anything else (e.g. System.* overrides) goes to Mono directly. */
static int cmp_name(const void *a, const void *b) { return strcmp(ue_icall_names[*(const int *)a], ue_icall_names[*(const int *)b]); }

static void register_unity_icalls(void) {
    MonoAssemblyName *an = mono_assembly_name_new("UnityEngine");
    MonoImageOpenStatus st;
    MonoAssembly *a = mono_assembly_load(an, NULL, &st);
    if (!a) { printf("UnityEngine.dll: load failed (%d)\n", st); return; }
    MonoImage *img = mono_assembly_get_image(a);
    int rows = mono_image_get_table_rows(img, MONO_TABLE_METHOD);
    ue_icall_names = calloc(ue_thunk_count, sizeof(char *));
    for (int i = 1; i <= rows; i++) {
        MonoMethod *m = mono_get_method(img, 0x06000000 | i, NULL);
        if (!m) continue;
        uint32_t iflags = 0;
        mono_method_get_flags(m, &iflags);
        if (!(iflags & 0x1000)) continue;                     /* METHOD_IMPL_ATTRIBUTE_INTERNAL_CALL */
        char *cls = mono_type_get_name_full(mono_class_get_type(mono_method_get_class(m)), MONO_TYPE_NAME_FORMAT_IL);
        char name[512];
        snprintf(name, sizeof name, "%s::%s", cls, mono_method_get_name(m));
        mono_free(cls);
        int dup = 0;
        for (int k = 0; k < ue_icall_count; k++) if (!strcmp(ue_icall_names[k], name)) { dup = 1; break; }
        if (dup) continue;
        if (ue_icall_count >= ue_thunk_count) { printf("too many internal calls (raise tools/gen_thunks.py N)\n"); break; }
        ue_icall_names[ue_icall_count] = strdup(name);
        ICALL(name, ue_thunks[ue_icall_count]);
        ue_icall_count++;
    }
    ue_sorted = malloc(sizeof(int) * ue_icall_count);
    for (int i = 0; i < ue_icall_count; i++) ue_sorted[i] = i;
    qsort(ue_sorted, ue_icall_count, sizeof(int), cmp_name);
}

static void add_icall(const char *name, const void *fn) {
    int lo = 0, hi = ue_icall_count - 1;
    while (lo <= hi) {
        int mid = (lo + hi) / 2, c = strcmp(name, ue_icall_names[ue_sorted[mid]]);
        if (!c) { ue_icall_table[ue_sorted[mid]] = fn; return; }
        if (c < 0) hi = mid - 1; else lo = mid + 1;
    }
    ICALL(name, fn);
}

static int load_engine(void) {
    MonoAssemblyName *an = mono_assembly_name_new("FF9Engine");
    MonoImageOpenStatus st;
    MonoAssembly *a = mono_assembly_load(an, NULL, &st);
    if (!a) { printf("FF9Engine.dll: load failed (%d)\n", st); return -1; }
    MonoClass *boot = mono_class_from_name(mono_assembly_get_image(a), "FF9Engine", "Boot");
    MonoMethod *init = boot ? mono_class_get_method_from_name(boot, "Init", 1) : NULL;
    if (!init) { printf("FF9Engine.Boot.Init missing\n"); return -1; }
    void *fn = (void *)add_icall;
    void *args[1] = {&fn};
    MonoObject *exc = NULL;
    MonoObject *r = mono_runtime_invoke(init, NULL, args, &exc);
    if (exc) { printf("FF9Engine.Boot.Init: %s\n", exc_text(exc)); return -1; }
    return *(int *)mono_object_unbox(r);
}

/* the game itself: FF9Engine.Entry.Play() runs scene 0 and the player loop */
int mono_runtime_set_main_args(int argc, char *argv[]);

static int cmd_play(void) {
    /* the PC launcher starts the game with these (AppArgumentsCheck quits without them) */
    static char *args[] = {"FF9.exe", "-runbylauncher", NULL};
    mono_runtime_set_main_args(2, args);
    MonoAssemblyName *an = mono_assembly_name_new("FF9Engine");
    MonoImageOpenStatus st;
    MonoAssembly *a = mono_assembly_load(an, NULL, &st);
    MonoClass *c = mono_class_from_name(mono_assembly_get_image(a), "FF9Engine", "Entry");
    MonoMethod *m = mono_class_get_method_from_name(c, "Play", 0);
    MonoObject *exc = NULL;
    MonoObject *r = mono_runtime_invoke(m, NULL, NULL, &exc);
    if (exc) { printf("Play: unhandled %s\n", exc_text(exc)); return 1; }
    return *(int *)mono_object_unbox(r);
}

/* the APK's GameActivity sets this from its Surface (src/host/android_jni.c); FF9Engine's Device
   creates the EGL window surface on it. NULL in the headless host: off-screen pbuffer. */
__attribute__((visibility("default"))) void *ff9_native_window;
__attribute__((visibility("default"))) void *ff9_get_native_window(void) { return ff9_native_window; }
/* the second-screen panels' state (FF9Engine Core/Companion.cs), read by the APK's Java side */
static pthread_mutex_t companion_lock = PTHREAD_MUTEX_INITIALIZER;
static char *companion_json;
__attribute__((visibility("default"))) void ff9_companion_set(const char *json) {
    char *c = strdup(json ? json : "");
    pthread_mutex_lock(&companion_lock);
    char *old = companion_json;
    companion_json = c;
    pthread_mutex_unlock(&companion_lock);
    free(old);
    if (getenv("FF9_COMPANION_PRINT")) { static int n; if (n++ % 10 == 0) printf("companion %s\n", json); }
}
/* commands from the panels' buttons (CompanionView: boosters, load), run by the engine on the
   game thread (Core/Companion.cs ff9_companion_take); a small ring, oldest first */
static volatile int companion_cmds[16];
static volatile unsigned companion_head, companion_tail;
__attribute__((visibility("default"))) void ff9_companion_command(int cmd) {
    pthread_mutex_lock(&companion_lock);
    if (companion_head - companion_tail < 16) companion_cmds[companion_head++ % 16] = cmd;
    pthread_mutex_unlock(&companion_lock);
}
/* the panels draw the touch battle menu (CompanionView, Battle menu: second screen only): when,
   so the engine hides the game's own battle windows only while they do (Core/Companion.cs) */
static volatile long long companion_bm_ms = -1000000;
static long long companion_now_ms(void) {
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t);
    return (long long)t.tv_sec * 1000 + t.tv_nsec / 1000000;
}
__attribute__((visibility("default"))) void ff9_companion_bm_shown(void) { companion_bm_ms = companion_now_ms(); }
__attribute__((visibility("default"))) int ff9_companion_bm_age(void) {
    long long a = companion_now_ms() - companion_bm_ms;
    return a > 1000000 ? 1000000 : (int)a;
}
__attribute__((visibility("default"))) int ff9_companion_take(void) {
    int c = 0;
    pthread_mutex_lock(&companion_lock);
    if (companion_tail != companion_head) c = companion_cmds[companion_tail++ % 16];
    pthread_mutex_unlock(&companion_lock);
    return c;
}

/* the area map's geometry (Core/AreaMap.cs), set when the party enters a field; the panels fetch
   it only when the live state's map revision changes */
static char *companion_map;
__attribute__((visibility("default"))) void ff9_companion_map_set(const char *json) {
    char *c = strdup(json ? json : "");
    pthread_mutex_lock(&companion_lock);
    char *old = companion_map;
    companion_map = c;
    pthread_mutex_unlock(&companion_lock);
    free(old);
}
char *ff9_companion_map_get(void) {
    pthread_mutex_lock(&companion_lock);
    char *c = companion_map ? strdup(companion_map) : NULL;
    pthread_mutex_unlock(&companion_lock);
    return c;
}

/* a copy for the caller to free, or NULL */
char *ff9_companion_get(void) {
    pthread_mutex_lock(&companion_lock);
    char *c = companion_json ? strdup(companion_json) : NULL;
    pthread_mutex_unlock(&companion_lock);
    return c;
}

/* the game's text fields (FF9Engine Core/TextInput.cs, issue 6): while a field such as a character's
   name is selected, the engine posts its text (ff9_text_open); the APK shows Android's keyboard in a
   dialog (GameActivity) and hands the typed text back (ff9_text_reply), which the engine takes */
static pthread_mutex_t text_lock = PTHREAD_MUTEX_INITIALIZER;
static char *text_request, *text_reply;
static int text_open;
__attribute__((visibility("default"))) void ff9_text_open(const char *current) {
    char *c = strdup(current ? current : "");
    pthread_mutex_lock(&text_lock);
    free(text_request);
    text_request = c;
    text_open = 1;
    pthread_mutex_unlock(&text_lock);
}
__attribute__((visibility("default"))) void ff9_text_close(void) {
    pthread_mutex_lock(&text_lock);
    free(text_request);
    text_request = NULL;
    text_open = 0;
    pthread_mutex_unlock(&text_lock);
}
/* the engine: the typed text (UTF-8, not terminated) and its length, or -1 when none came */
__attribute__((visibility("default"))) int ff9_text_take(char *buf, int size) {
    int n = -1;
    pthread_mutex_lock(&text_lock);
    if (text_reply) {
        n = (int)strlen(text_reply);
        if (n > size) n = size;
        memcpy(buf, text_reply, (size_t)n);
        free(text_reply);
        text_reply = NULL;
    }
    pthread_mutex_unlock(&text_lock);
    return n;
}
/* the APK: a new request's text (the caller frees it), or NULL */
char *ff9_text_poll(void) {
    pthread_mutex_lock(&text_lock);
    char *r = text_request;
    text_request = NULL;
    pthread_mutex_unlock(&text_lock);
    return r;
}
int ff9_text_is_open(void) { return text_open; }
void ff9_text_reply(const char *s) {
    char *c = strdup(s ? s : "");
    pthread_mutex_lock(&text_lock);
    free(text_reply);
    text_reply = c;
    pthread_mutex_unlock(&text_lock);
}

#ifndef FF9_LIBRARY
/* headless host: the window never changes (src/host/android_jni.c has the APK's versions) */
__attribute__((visibility("default"))) int ff9_window_gen(void) { return 0; }
__attribute__((visibility("default"))) void ff9_window_ack(int gen) { (void)gen; }
#endif

__attribute__((visibility("default"))) int ff9_main(int argc, char **argv) {
    if (argc < 3) { fprintf(stderr, "usage: ff9host <dir> jit | run <Type> <Method>\n"); return 64; }
    setvbuf(stdout, NULL, _IOLBF, 0);
    const char *dir = argv[1];
    /* layout: <dir>/{bcl,managed,engine,game} (headless host); the APK points each at its own
       place with FF9_BCL, FF9_NATIVE, FF9_MANAGED, FF9_ENGINE and FF9_GAME */
    char bcl[1024], managed[1024], native_dirs[1024];
    snprintf(bcl, sizeof bcl, "%s/bcl", dir);
    char engine_dir[1024];
    snprintf(managed, sizeof managed, "%s/managed", dir);
    snprintf(engine_dir, sizeof engine_dir, "%s/engine", dir);
    if (getenv("FF9_BCL")) snprintf(bcl, sizeof bcl, "%s", getenv("FF9_BCL"));
    if (getenv("FF9_MANAGED")) snprintf(managed, sizeof managed, "%s", getenv("FF9_MANAGED"));
    if (getenv("FF9_ENGINE")) snprintf(engine_dir, sizeof engine_dir, "%s", getenv("FF9_ENGINE"));
    snprintf(native_dirs, sizeof native_dirs, "%s", getenv("FF9_NATIVE") ? getenv("FF9_NATIVE") : bcl);
    /* the game's own mscorlib/System/System.Core are Unity's .NET 3.5 profile: .NET 8's facades replace them */
    static const char *const skip_game[] = {"mscorlib.dll", "System.dll", "System.Core.dll",
                                            "System.Runtime.Serialization.dll", NULL};
    char *tpa = join_dir(bcl, ".dll", NULL, NULL);
    tpa = join_dir(managed, ".dll", skip_game, tpa);
    tpa = join_dir(engine_dir, ".dll", NULL, tpa);
    /* PINVOKE_OVERRIDE: System.Native's path calls go through modsdir.c (Settings > Storage > Mods folder) */
    char override[32];
    snprintf(override, sizeof override, "0x%" PRIxPTR, (uintptr_t)ff9_pinvoke_override);
    ff9_mods_setup(native_dirs);
    const char *keys[] = {"TRUSTED_PLATFORM_ASSEMBLIES", "NATIVE_DLL_SEARCH_DIRECTORIES",
                          "System.Globalization.Invariant", "APP_CONTEXT_BASE_DIRECTORY",
                          "System.Resources.UseSystemResourceKeys", "PINVOKE_OVERRIDE"};
    const char *vals[] = {tpa, native_dirs, "true", managed, "true", override};
    double t0 = now();
    /* FF9_MONO_OPTS="--optimize=-inline ...": Mono JIT options (debugging) */
    if (getenv("FF9_MONO_OPTS")) {
        static char buf[512]; char *opts[16]; int n = 0;
        snprintf(buf, sizeof buf, "%s", getenv("FF9_MONO_OPTS"));
        for (char *s = strtok(buf, " "); s && n < 16; s = strtok(NULL, " ")) opts[n++] = s;
        mono_jit_parse_options(n, opts);
    }
    int r = monovm_initialize(6, keys, vals);
    if (r) { printf("monovm_initialize failed %d\n", r); return 1; }
    g_domain = mono_jit_init_version("ff9", "v4.0.30319");
    if (!g_domain) { printf("mono_jit_init failed\n"); return 1; }
    mono_install_unhandled_exception_hook(unhandled, NULL);
    save_fault_handlers();
    install_crash_trace();
    register_unity_icalls();
    printf("mono up in %.2f s, %d UnityEngine internal calls registered as stubs\n", now() - t0, ue_icall_count);

    /* the game runs from its root folder (Memoria reads Memoria.ini, StreamingAssets/... relative) */
    char root[1024];
    snprintf(root, sizeof root, "%s/game", dir);
    if (getenv("FF9_GAME")) snprintf(root, sizeof root, "%s", getenv("FF9_GAME"));
    if (chdir(root)) { printf("no game folder %s\n", root); return 1; }
    ff9_mods_init();
    void *stackdata[4];
    mono_threads_enter_gc_unsafe_region(stackdata);
    int engine = load_engine();
    if (engine < 0) return 1;
    printf("FF9Engine: %d internal calls implemented\n", engine);

    if (!strcmp(argv[2], "play")) return cmd_play();
    if (!strcmp(argv[2], "jit")) { g_stop_on_icall = 0; return cmd_jit(dir); }
    if (!strcmp(argv[2], "run") && argc >= 5) return cmd_run(argv[3], argv[4]);
    fprintf(stderr, "unknown command\n");
    return 64;
}

#ifndef FF9_LIBRARY
/* _exit: the runtime's and the audio threads are still running, and static destructors
   racing them abort the process ("pthread_mutex_lock called on a destroyed mutex") */
int main(int argc, char **argv) { int r = ff9_main(argc, argv); fflush(stdout); fflush(stderr); _exit(r); }
#endif
