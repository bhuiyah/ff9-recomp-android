/* ra.c - RetroAchievements, Casual mode (RetroAchievementsLink.java has the account and the network).
   RA's Final Fantasy IX set reads PlayStation RAM. The engine (Core/RetroAchievements.cs) writes the
   game's state into a virtual PS1 RAM at the PlayStation game's addresses, and RA's own rcheevos
   runtime (third_party/rcheevos, MIT) evaluates the set against it once a frame. The launcher leaves
   in ra-set.txt only the achievements that read nothing but what the engine fills in.
   Files in FF9_RA_DIR: ra-set.txt (RA's local-achievements format), ra-unlocks.txt ("id TAB unix time
   TAB title", appended here), ra-pending.txt ("id TAB unix time": the app sends these). */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "../../third_party/rcheevos/include/rc_runtime.h"
#include "../../third_party/rcheevos/include/rc_error.h"

#define EXPORT __attribute__((visibility("default")))
#define RAM_SIZE (0x200000 + 0x400)   /* main RAM, then the scratchpad (rcheevos' PS1 map) */

typedef struct { uint32_t id; char *title; int done; } ach_t;
static uint8_t *ram;
static rc_runtime_t rt;
static ach_t *set;
static int set_n;
static char dir[1024];

static char *slurp(const char *name) {
    char path[1100];
    snprintf(path, sizeof path, "%s/%s", dir, name);
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    char *s = n >= 0 ? malloc((size_t)n + 1) : NULL;
    if (s) s[fread(s, 1, (size_t)n, f)] = 0;
    fclose(f);
    return s;
}

/* The next field of a line, unescaped in place; *p goes past its ':' (or stays on the end). */
static char *field(char **p) {
    char *in = *p, *out = in, *start = in;
    int q = 0;
    for (; *in; in++) {
        if (q && *in == '\\' && in[1]) { *out++ = *++in; continue; }
        if (*in == '"') { q = !q; continue; }
        if (*in == ':' && !q) { in++; break; }
        *out++ = *in;
    }
    *p = in;
    if (out < in) *out = 0;
    return start;
}

static ach_t *find(uint32_t id) {
    for (int i = 0; i < set_n; i++) if (set[i].id == id) return &set[i];
    return NULL;
}

static uint32_t RC_CCONV peek(uint32_t a, uint32_t n, void *ud) {
    uint32_t v = 0;
    if (n <= 4 && a < RAM_SIZE && n <= RAM_SIZE - a) memcpy(&v, ram + a, n);
    return v;
}

static void append(const char *name, const char *line) {
    char path[1100];
    snprintf(path, sizeof path, "%s/%s", dir, name);
    FILE *f = fopen(path, "ab");
    if (!f) { printf("[ra] cannot write %s\n", path); return; }
    fputs(line, f);
    fclose(f);
}

static void RC_CCONV on_event(const rc_runtime_event_t *e) {
    if (e->type != RC_RUNTIME_EVENT_ACHIEVEMENT_TRIGGERED) return;
    ach_t *a = find(e->id);
    if (!a || a->done) return;
    a->done = 1;
    char line[400];
    long long now = (long long)time(NULL);
    snprintf(line, sizeof line, "%u\t%lld\n", a->id, now);
    append("ra-pending.txt", line);      /* before the notice: the app sends when it sees one */
    snprintf(line, sizeof line, "%u\t%lld\t%.300s\n", a->id, now, a->title);
    append("ra-unlocks.txt", line);
    printf("[ra] unlocked %u \"%s\"\n", a->id, a->title);
}

/* The virtual PS1 RAM for the engine to fill in, or NULL when there is nothing to run. */
EXPORT uint8_t *ff9_ra_init(void) {
    const char *d = getenv("FF9_TEST_RA_DIR");   /* adb tests: a set of their own, its unlocks never sent */
    if (!d) d = getenv("FF9_RA_DIR");
    if (ram || !d || !*d) return ram;
    snprintf(dir, sizeof dir, "%s", d);
    char *text = slurp("ra-set.txt");
    if (!text) { printf("[ra] no set in %s\n", dir); return NULL; }
    rc_runtime_init(&rt);
    char *got = slurp("ra-unlocks.txt");
    int lines = 0, active = 0, n = 0;
    for (char *c = text; *c; c++) lines += *c == '\n';
    set = calloc((size_t)lines + 1, sizeof *set);
    for (char *l = strtok(text, "\r\n"); l; l = strtok(NULL, "\r\n")) {
        if (n++ < 2) continue;            /* the version and the title */
        char *p = l;
        uint32_t id = (uint32_t)strtoul(field(&p), NULL, 10);
        char *mem = field(&p), *title = field(&p);
        if (!id || !*mem || find(id)) continue;
        ach_t *a = &set[set_n++];
        a->id = id;
        a->title = strdup(title);
        for (char *g = got; g && *g; ) {
            if (strtoul(g, NULL, 10) == id) { a->done = 1; break; }
            g = strchr(g, '\n');
            if (g) g++;
        }
        if (a->done) continue;
        int r = rc_runtime_activate_achievement(&rt, id, mem, NULL, 0);
        if (r == RC_OK) active++;
        else printf("[ra] %u \"%s\": condition not understood (%s)\n", id, a->title, rc_error_str(r));
    }
    free(text);
    free(got);
    printf("[ra] %d in the set here, %d still to earn (Casual)\n", set_n, active);
    if (active) ram = calloc(1, RAM_SIZE);
    return ram;
}

/* After a load the memory jumps: each achievement must be false again for a frame before it may unlock. */
EXPORT void ff9_ra_reset(void) { if (ram) rc_runtime_reset(&rt); }

EXPORT void ff9_ra_frame(void) { if (ram) rc_runtime_do_frame(&rt, on_event, peek, NULL, NULL); }
