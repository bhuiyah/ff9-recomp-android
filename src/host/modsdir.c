/*
 * Settings > Storage > Mods folder (FF7Recomp's GitHub #120): the mods in a folder of their own,
 * e.g. on the SD card while the game stays in internal storage.
 *
 * Memoria finds a mod by its folder name relative to the game folder (Memoria.ini's FolderNames:
 * "MoguriMain" + "/" + the asset's path, read from the current directory). The launcher keeps
 * those names as they are and passes FF9_MODS_DIR, the folder the mods are in; here a path whose
 * first part (after the game folder) is one of the folders there is answered from there.
 *
 * The game's file access goes through .NET's System.Native (open, stat, opendir, ...): Mono's
 * PINVOKE_OVERRIDE hands those calls to the wrappers below. Mono's own loads (Assembly.LoadFile of
 * a mod's scripts) and the host's own opens (movies, sound banks) map the path with ff9_mods_path.
 * Android's shared storage has no symbolic links, so the folders can't simply be linked in.
 */
#include <ctype.h>
#include <dirent.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>

#define MAX_MODS 256

static char mods_dir[1024], game_root[1024], native_lib[1024];
static size_t game_len;
static char *names[MAX_MODS];
static int name_count, active;

/* Where libSystem.Native.so is; before the runtime starts. */
void ff9_mods_setup(const char *native_dirs) {
    snprintf(native_lib, sizeof native_lib, "%s/libSystem.Native.so", native_dirs);
}

/* The mod folders in FF9_MODS_DIR; call after the host has gone into the game folder. */
void ff9_mods_init(void) {
    const char *m = getenv("FF9_MODS_DIR");
    if (!m || !*m) return;
    snprintf(mods_dir, sizeof mods_dir, "%s", m);
    size_t l = strlen(mods_dir);
    while (l > 1 && mods_dir[l - 1] == '/') mods_dir[--l] = 0;
    if (!getcwd(game_root, sizeof game_root)) return;
    game_len = strlen(game_root);
    DIR *d = opendir(mods_dir);
    if (!d) { printf("mods folder: cannot open %s; the mods there are missing\n", mods_dir); return; }
    for (struct dirent *e; (e = readdir(d)) && name_count < MAX_MODS; ) {
        if (e->d_name[0] == '.') continue;
        char p[2048];
        snprintf(p, sizeof p, "%s/%s", mods_dir, e->d_name);
        DIR *sub = opendir(p);
        if (!sub) continue;
        closedir(sub);
        names[name_count++] = strdup(e->d_name);
    }
    closedir(d);
    active = name_count > 0;
    printf("mods folder: %s, %d mod folder(s)\n", mods_dir, name_count);
}

/* `p` as the path to open: in the mods folder when its first part (relative to the game folder)
   is a mod folder there, else `p` itself. */
const char *ff9_mods_path(const char *p, char *buf, size_t n) {
    if (!active || !p) return p;
    const char *rest;
    if (p[0] == '/') {
        if (strncmp(p, game_root, game_len) || p[game_len] != '/') return p;
        rest = p + game_len + 1;
    } else rest = p;
    while (rest[0] == '.' && rest[1] == '/') rest += 2;
    while (*rest == '/') rest++;
    size_t first = strcspn(rest, "/");
    if (!first) return p;
    for (int i = 0; i < name_count; i++)
        if (strlen(names[i]) == first && !strncasecmp(names[i], rest, first)) {
            snprintf(buf, n, "%s/%s%s", mods_dir, names[i], rest + first);
            return buf;
        }
    return p;
}

/* For managed code (Assembly.LoadFile): the mapped path into buf, its length; 0 when unchanged. */
int ff9_mods_map(const char *p, char *buf, int n) {
    const char *r = ff9_mods_path(p, buf, (size_t)n);
    return r == buf ? (int)strlen(buf) : 0;
}

/* ---- System.Native's path calls, each with its path(s) mapped -------------------------------- */

typedef intptr_t (*fn3)(intptr_t, intptr_t, intptr_t);
static void *native;

static fn3 real(const char *name) {
    if (!native && native_lib[0]) native = dlopen(native_lib, RTLD_NOW);
    if (!native) native = dlopen("libSystem.Native.so", RTLD_NOW);
    fn3 f = native ? (fn3)dlsym(native, name) : NULL;
    if (!f) { fprintf(stderr, "mods folder: no %s in System.Native (%s)\n", name, dlerror()); abort(); }
    return f;
}

/* Arguments after the path are passed on as they came (on arm64 an int32 argument is the low half
   of its register, so passing three pointer-sized ones on is the same call). */
#define WRAP1(NAME)                                                                       \
    static fn3 r_##NAME;                                                                  \
    static intptr_t w_##NAME(const char *path, intptr_t a, intptr_t b) {                 \
        char buf[2048];                                                                   \
        if (!r_##NAME) r_##NAME = real("SystemNative_" #NAME);                            \
        return r_##NAME((intptr_t)ff9_mods_path(path, buf, sizeof buf), a, b);            \
    }

WRAP1(Open)
WRAP1(Stat)
WRAP1(LStat)
WRAP1(Access)
WRAP1(OpenDir)
WRAP1(MkDir)
WRAP1(Unlink)
WRAP1(RmDir)
WRAP1(UTimensat)
WRAP1(ChMod)
WRAP1(ReadLink)
WRAP1(RealPath)
WRAP1(LChflags)

static fn3 r_Rename;
static intptr_t w_Rename(const char *from, const char *to, intptr_t b) {
    char b1[2048], b2[2048];
    if (!r_Rename) r_Rename = real("SystemNative_Rename");
    return r_Rename((intptr_t)ff9_mods_path(from, b1, sizeof b1), (intptr_t)ff9_mods_path(to, b2, sizeof b2), b);
}

static const struct { const char *name; void *fn; } wrapped[] = {
    {"SystemNative_Open", (void *)w_Open},         {"SystemNative_Stat", (void *)w_Stat},
    {"SystemNative_LStat", (void *)w_LStat},       {"SystemNative_Access", (void *)w_Access},
    {"SystemNative_OpenDir", (void *)w_OpenDir},   {"SystemNative_MkDir", (void *)w_MkDir},
    {"SystemNative_Unlink", (void *)w_Unlink},     {"SystemNative_RmDir", (void *)w_RmDir},
    {"SystemNative_UTimensat", (void *)w_UTimensat}, {"SystemNative_ChMod", (void *)w_ChMod},
    {"SystemNative_ReadLink", (void *)w_ReadLink}, {"SystemNative_RealPath", (void *)w_RealPath},
    {"SystemNative_LChflags", (void *)w_LChflags}, {"SystemNative_Rename", (void *)w_Rename},
};

/* Mono's PINVOKE_OVERRIDE: asked first for each P/Invoke; NULL lets Mono look it up as usual.
   Asked once per method, before any game code (mods_init comes later), so the wrappers are always
   handed out when a mods folder may be set and do nothing until it is. */
const void *ff9_pinvoke_override(const char *library, const char *entry) {
    if (!library || !entry || !getenv("FF9_MODS_DIR") || !strstr(library, "System.Native")) return NULL;
    for (size_t i = 0; i < sizeof wrapped / sizeof *wrapped; i++)
        if (!strcmp(entry, wrapped[i].name)) return wrapped[i].fn;
    return NULL;
}
