/* slang.c - RetroArch shader presets (.slangp) over the game's picture, through librashader's
 * OpenGL runtime (GitHub #74, as FF7Recomp's #114 has them on Vulkan: src/ffnx_port/slang.cpp).
 *
 * The launcher (Settings > Display > RetroArch shaders, SlangShaders.java) writes
 * $FF9_SLANG/settings.txt:
 *   preset=<absolute path of a .slangp>
 *   param <name>=<value>          (any number: the preset's parameters the player changed)
 * librashader.so (tools/build_librashader.sh, runtime-opengl) ships in the APK and is opened here
 * with dlopen from $FF9_NATIVE.
 *
 * The engine's CRT pass (src/engine/Gfx/Crt.cs) calls ff9_slang_frame once a frame, just before
 * the frame is shown, with the game's picture (its rect on the screen, GL pixels): the picture is
 * copied out of the screen (FB 0) into a texture of its size, the preset's passes draw it into a
 * second texture, and that goes back over the picture's rect. The bars beside it stay as they are.
 * If anything fails the reason goes to the log and to $FF9_SLANG/status.txt (the launcher shows
 * it), the preset is dropped for the rest of the run, and the engine draws its own CRT filter
 * (when that is on) instead. */
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define LIBRA_RUNTIME_OPENGL
#include "../../third_party/librashader/librashader.h"

static struct {
    PFN_libra_preset_create preset_create;
    PFN_libra_preset_free preset_free;
    PFN_libra_preset_set_param preset_set_param;
    PFN_libra_gl_filter_chain_create create;
    PFN_libra_gl_filter_chain_frame frame;
    PFN_libra_gl_filter_chain_free chain_free;
    PFN_libra_error_write error_write;
    PFN_libra_error_free_string error_free_string;
    PFN_libra_error_free error_free;
} api;

static char g_dir[1024], g_preset[1024];
static libra_shader_preset_t g_loaded;
static libra_gl_filter_chain_t g_chain;
static size_t g_frame;
static int g_state;            /* 0 not asked yet, 1 a preset is ready, -1 off */
static GLuint g_in, g_out, g_fbo_in, g_fbo_out;
static int g_w, g_h;
static void *g_gles;
/* FF9_TEST_SLANG=1 (tests): GL debug messages, and the input and output pixels of the first frames */
static int g_test = -1;
static void GL_APIENTRY debug_cb(GLenum src, GLenum type, GLuint id, GLenum sev, GLsizei len, const GLchar *msg, const void *user) {
    (void)src; (void)id; (void)len; (void)user;
    static int n;
    if (n++ < 200) fprintf(stderr, "[slang] gl debug type=0x%x sev=0x%x: %s\n", type, sev, msg);
}
static void probe(const char *what, GLuint fbo, int w, int h) {
    unsigned char px[3][4];
    glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
    int pts[3][2] = { { w / 2, h / 2 }, { w / 4, h / 4 }, { 3 * w / 4, 3 * h / 4 } };
    for (int i = 0; i < 3; i++) glReadPixels(pts[i][0], pts[i][1], 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px[i]);
    fprintf(stderr, "[slang] %s fbo %u: %u,%u,%u,%u  %u,%u,%u,%u  %u,%u,%u,%u (glerr 0x%x)\n", what, fbo,
            px[0][0], px[0][1], px[0][2], px[0][3], px[1][0], px[1][1], px[1][2], px[1][3], px[2][0], px[2][1], px[2][2], px[2][3], glGetError());
}

static void status(const char *what, const char *detail) {
    fprintf(stderr, "[slang] %s%s%s\n", what, detail && *detail ? ": " : "", detail ? detail : "");
    if (!*g_dir) return;
    char path[1100];
    snprintf(path, sizeof path, "%s/status.txt", g_dir);
    FILE *f = fopen(path, "wb");
    if (f) {
        fprintf(f, "%s\n%s\n%s\n", what, g_preset, detail ? detail : "");
        fclose(f);
    }
}

static void fail(const char *what, libra_error_t err) {
    char *text = NULL;
    char detail[1024] = "unknown error";
    if (err && api.error_write && api.error_write(err, &text) == 0 && text) {
        snprintf(detail, sizeof detail, "%s", text);
        api.error_free_string(&text);
    }
    if (err && api.error_free) api.error_free(&err);
    status(what, detail);
    g_state = -1;
}

static void *sym(void *lib, const char *name, int *ok) {
    void *p = dlsym(lib, name);
    if (!p) { fprintf(stderr, "[slang] librashader.so has no %s\n", name); *ok = 0; }
    return p;
}

/* librashader's GL loader: the core GLES 3 functions from libGLESv3, extensions from EGL */
static const void *gl_proc(const char *name) {
    void *p = g_gles ? dlsym(g_gles, name) : NULL;
    if (!p) p = (void *)eglGetProcAddress(name);
    return p;
}

static int load_api(void) {
    char path[1100];
    const char *nat = getenv("FF9_NATIVE");
    snprintf(path, sizeof path, "%s%slibrashader.so", nat ? nat : "", nat && *nat ? "/" : "");
    void *lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!lib) lib = dlopen("librashader.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        char d[600];
        snprintf(d, sizeof d, "librashader.so did not load: %s", dlerror());
        status("off", d);
        return 0;
    }
    g_gles = dlopen("libGLESv3.so", RTLD_NOW | RTLD_NOLOAD);
    if (!g_gles) g_gles = dlopen("libGLESv3.so", RTLD_NOW);
    int ok = 1;
    api.preset_create = (PFN_libra_preset_create)sym(lib, "libra_preset_create", &ok);
    api.preset_free = (PFN_libra_preset_free)sym(lib, "libra_preset_free", &ok);
    api.preset_set_param = (PFN_libra_preset_set_param)sym(lib, "libra_preset_set_param", &ok);
    api.create = (PFN_libra_gl_filter_chain_create)sym(lib, "libra_gl_filter_chain_create", &ok);
    api.frame = (PFN_libra_gl_filter_chain_frame)sym(lib, "libra_gl_filter_chain_frame", &ok);
    api.chain_free = (PFN_libra_gl_filter_chain_free)sym(lib, "libra_gl_filter_chain_free", &ok);
    api.error_write = (PFN_libra_error_write)sym(lib, "libra_error_write", &ok);
    api.error_free_string = (PFN_libra_error_free_string)sym(lib, "libra_error_free_string", &ok);
    api.error_free = (PFN_libra_error_free)sym(lib, "libra_error_free", &ok);
    if (!ok) status("off", "librashader.so is missing functions");
    return ok;
}

/* Reads the settings and loads the preset (no GL yet). 1: a preset will draw the picture. */
int ff9_slang_init(void) {
    if (g_state) return g_state > 0;
    g_state = -1;
    const char *dir = getenv("FF9_SLANG");
    if (!dir || !*dir) return 0;
    snprintf(g_dir, sizeof g_dir, "%s", dir);
    char path[1100];
    snprintf(path, sizeof path, "%s/settings.txt", g_dir);
    FILE *f = fopen(path, "rb");
    if (!f) return 0;
    struct { char name[128]; float v; } params[256];
    int np = 0;
    char line[2048];
    while (fgets(line, sizeof line, f)) {
        line[strcspn(line, "\r\n")] = 0;
        if (!strncmp(line, "preset=", 7)) snprintf(g_preset, sizeof g_preset, "%s", line + 7);
        else if (!strncmp(line, "param ", 6) && np < 256) {
            char *eq = strchr(line + 6, '=');
            if (!eq) continue;
            *eq = 0;
            snprintf(params[np].name, sizeof params[np].name, "%s", line + 6);
            params[np].v = (float)atof(eq + 1);
            np++;
        }
    }
    fclose(f);
    if (!*g_preset || !load_api()) return 0;
    libra_error_t e = api.preset_create(g_preset, &g_loaded);
    if (e) { g_loaded = NULL; fail("the preset did not load", e); return 0; }
    for (int i = 0; i < np; i++) {
        libra_error_t pe = api.preset_set_param(&g_loaded, params[i].name, params[i].v);
        if (pe) { fprintf(stderr, "[slang] parameter %s not set\n", params[i].name); api.error_free(&pe); }
    }
    fprintf(stderr, "[slang] preset %s, %d parameters changed\n", g_preset, np);
    g_state = 1;
    return 1;
}

static int target(GLuint *tex, GLuint *fbo, int w, int h) {
    if (!*tex) glGenTextures(1, tex);
    glBindTexture(GL_TEXTURE_2D, *tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    /* one level only. librashader samples the input through its own sampler objects, with a
       mipmap filter; on OpenGL ES a texture without its mipmap levels is then incomplete and reads
       as (0,0,0,1), so every preset drew a black picture (GitHub #74). With MAX_LEVEL 0 the base
       level alone is complete under any filter. */
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
    if (!*fbo) glGenFramebuffers(1, fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, *fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, *tex, 0);
    return glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
}

/* The GL state librashader may leave behind, back to what the engine's renderer starts from
 * (it binds its own textures, buffers and programs per draw and resets its state cache after). */
static void restore(void) {
    for (GLuint u = 0; u < 16; u++) glBindSampler(u, 0);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glUseProgram(0);
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_UNIFORM_BUFFER, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
}

/* Draws the picture (x, y, w, h: GL pixels of FB 0) through the preset. 1 done, 0 not (off or failed). */
int ff9_slang_frame(int x, int y, int w, int h) {
    if (g_state <= 0 || w <= 0 || h <= 0) return 0;
    if (g_test < 0) {
        const char *t = getenv("FF9_TEST_SLANG");
        g_test = t && *t == '1';
        if (g_test) {
            fprintf(stderr, "[slang] GL_VERSION %s, GLSL %s, renderer %s\n", glGetString(GL_VERSION), glGetString(GL_SHADING_LANGUAGE_VERSION), glGetString(GL_RENDERER));
            typedef void (GL_APIENTRY *dbgfn)(void (GL_APIENTRY *)(GLenum, GLenum, GLuint, GLenum, GLsizei, const GLchar *, const void *), const void *);
            dbgfn f = (dbgfn)gl_proc("glDebugMessageCallback");
            if (!f) f = (dbgfn)gl_proc("glDebugMessageCallbackKHR");
            if (f) { glEnable(0x92E0 /* GL_DEBUG_OUTPUT */); glEnable(0x8242 /* GL_DEBUG_OUTPUT_SYNCHRONOUS */); f(debug_cb, NULL); fprintf(stderr, "[slang] debug callback on\n"); }
        }
    }
    if (!g_chain) {
        filter_chain_gl_opt_t opt;
        memset(&opt, 0, sizeof opt);
        opt.version = LIBRASHADER_CURRENT_VERSION;
        opt.glsl_version = 0;          /* from the context: GLSL 300/310/320 es */
        opt.use_dsa = false;
        opt.force_no_mipmaps = false;
        opt.disable_cache = true;      /* no writable cache folder of librashader's own here */
        libra_error_t e = api.create(&g_loaded, gl_proc, &opt, &g_chain);
        g_loaded = NULL;               /* the chain owns (or dropped) the preset now */
        if (e) { g_chain = NULL; fail("the preset's shaders did not build", e); restore(); return 0; }
        g_frame = 0;
        status("on", "");
    }
    if (w != g_w || h != g_h) {
        if (!target(&g_in, &g_fbo_in, w, h) || !target(&g_out, &g_fbo_out, w, h)) {
            status("off", "the picture's framebuffers are incomplete");
            g_state = -1;
            restore();
            return 0;
        }
        g_w = w; g_h = h;
    }
    glDisable(GL_SCISSOR_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, g_fbo_in);
    glBlitFramebuffer(x, y, x + w, y + h, 0, 0, w, h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);

    libra_image_gl_t in = { g_in, GL_RGBA8, (uint32_t)w, (uint32_t)h };
    libra_image_gl_t out = { g_out, GL_RGBA8, (uint32_t)w, (uint32_t)h };
    libra_viewport_t vp = { 0.0f, 0.0f, (uint32_t)w, (uint32_t)h };
    frame_gl_opt_t fo;
    memset(&fo, 0, sizeof fo);
    fo.version = LIBRASHADER_CURRENT_VERSION;
    fo.frame_direction = 1;
    fo.total_subframes = 1;
    fo.current_subframe = 1;
    fo.frames_per_second = 60.0f;
    int show = g_test && g_frame < 3;
    if (show) { probe("input", g_fbo_in, w, h); probe("output before", g_fbo_out, w, h); }
    libra_error_t e = api.frame(&g_chain, g_frame++, in, out, &vp, NULL, &fo);
    if (e) { fail("a frame failed", e); restore(); return 0; }
    if (show) {
        GLint fb = 0, prog = 0, vp4[4];
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &fb); glGetIntegerv(GL_CURRENT_PROGRAM, &prog); glGetIntegerv(GL_VIEWPORT, vp4);
        fprintf(stderr, "[slang] after frame: draw fbo %d, program %d, viewport %d,%d %dx%d, glerr 0x%x\n", fb, prog, vp4[0], vp4[1], vp4[2], vp4[3], glGetError());
        probe("output after", g_fbo_out, w, h);
    }

    glDisable(GL_SCISSOR_TEST);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, g_fbo_out);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glBlitFramebuffer(0, 0, w, h, x, y, x + w, y + h, GL_COLOR_BUFFER_BIT, GL_NEAREST);
    restore();
    return 1;
}
