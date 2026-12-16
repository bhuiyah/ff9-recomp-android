// The CRT filter on the GPU (GitHub #74, FF7Recomp's #114 styles): a pass over the finished frame,
// just before it is shown. FF9_CRT = "style:curvature:vignette" from the launcher (GameActivity):
// style 0 off, 1 Classic (the old overlay's look), 2 TV, 3 Sharp monitor, 4 Soft TV (after Timothy
// Lottes' public-domain CRT shader, as FF7Recomp's tools/ffnx_edit_android.py has them); curvature
// and vignette 0 or 1. The screen (FB 0) is copied into a texture the size of the screen and drawn
// back through the shader. The 240 lines and the curve follow the game's picture (the main camera's
// drawn rect, Pipeline.RenderFrame), not the black bars beside it, but go on past its edges: a text
// box that reaches into a bar is filtered as one piece (GitHub #95), and the bars stay black.
// Off, nothing of this runs. It runs in Device.Present, after the WaitForEndOfFrame coroutines, so
// the battle swirl's screen capture (SFX_Rush.CreateScreen) gets the frame without the lines.
// FF9_SHARPEN = 0 to 10 (Settings > Display > Sharpen, GitHub #94, as FF7Recomp's #132): contrast-adaptive
// sharpening in the same pass, with the filter off or Classic; the other styles and a preset don't use it.
// FF9_SATURATION = percent (Settings > Display > Colour saturation, GitHub #113): the last step, over every style; after
// a RetroArch preset it is a pass of its own.
// A RetroArch preset (FF9_SLANG, src/host/slang.c through librashader) takes the place of the
// filter over the picture; if it fails, the filter's own style draws instead (when one is on).
using System;
using UnityEngine;

namespace FF9Engine.Gfx;

public static unsafe class Crt {
    [System.Runtime.InteropServices.DllImport("__Internal")] static extern int ff9_slang_init();
    [System.Runtime.InteropServices.DllImport("__Internal")] static extern int ff9_slang_frame(int x, int y, int w, int h);

    static readonly int style, curve, vignette, sharpen;
    static readonly float saturation = 1;
    public static readonly bool On;
    static bool slang;

    static Crt() {
        var p = (Environment.GetEnvironmentVariable("FF9_CRT") ?? "").Split(':');
        style = p.Length > 0 && int.TryParse(p[0], out int s) ? Math.Max(0, Math.Min(4, s)) : 0;
        curve = p.Length > 1 && p[1] == "1" ? 1 : 0;
        vignette = p.Length > 2 && p[2] == "1" ? 1 : 0;
        if (!string.IsNullOrEmpty(Environment.GetEnvironmentVariable("FF9_SLANG")))
            try { slang = ff9_slang_init() != 0; } catch (Exception e) { Log.Warn("RetroArch shader: " + e.Message); }
        sharpen = int.TryParse(Environment.GetEnvironmentVariable("FF9_SHARPEN"), out int sh) ? Math.Max(0, Math.Min(10, sh)) : 0;
        if (int.TryParse(Environment.GetEnvironmentVariable("FF9_SATURATION"), out int sat)) saturation = Math.Max(0, Math.Min(300, sat)) / 100f;
        On = style > 0 || slang || sharpen > 0 || saturation != 1;
        if (saturation != 1) Log.Info($"colour saturation: {saturation * 100:0}%");
        if (sharpen > 0) Log.Info($"sharpen: {sharpen * 10}%");
        if (style > 0) Log.Info($"CRT filter: style {style}, curvature {curve}, vignette {vignette}");
        if (slang) Log.Info("CRT filter: a RetroArch shader preset draws the picture");
    }

    /// The game's picture on the screen this frame (GL pixels, origin at the bottom left), and
    /// whether a frame was drawn since the last pass (no pass over a buffer already shown).
    static Rect picture;
    static bool pending;

    public static void FrameDrawn(Rect pic) { picture = pic; pending = true; }

    static uint prog, tex, fbo, vao;
    static int texW, texH;
    static int locTex, locParams, locRect, locScreen, locColour;
    static bool failed;

    /// Copies the screen and draws it back through the CRT shader. Leaves GL as the renderer
    /// expects it after a frame (Pipeline resets its state cache).
    public static void Apply() {
        if (!On || !pending || !Device.Ready) return;
        pending = false;
        int w = Device.Width, h = Device.Height;
        if (w <= 0 || h <= 0) return;
        bool colourOnly = false;        // the preset has drawn the picture: only the colours are left
        if (slang) {
            // the picture's rect, whole pixels on the screen
            int x0 = Math.Max(0, (int)Math.Round(picture.x)), y0 = Math.Max(0, (int)Math.Round(picture.y));
            int x1 = Math.Min(w, (int)Math.Round(picture.x + picture.width)), y1 = Math.Min(h, (int)Math.Round(picture.y + picture.height));
            if (x1 - x0 < 1 || y1 - y0 < 1) { x0 = 0; y0 = 0; x1 = w; y1 = h; }
            // with the bars at its sides, where text boxes reach (GitHub #95); the height, which the
            // presets count their lines from, stays the picture's
            x0 = 0; x1 = w;
            bool drawn = ff9_slang_frame(x0, y0, x1 - x0, y1 - y0) != 0;
            GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
            Pipeline.ResetState();
            if (drawn && saturation == 1) return;
            if (drawn) colourOnly = true;
            else slang = false;      // failed: the reason is in slang/status.txt; the filter's own style from now on
        }
        if ((style == 0 && sharpen == 0 && saturation == 1) || failed) return;
        if (prog == 0 && !Build()) { failed = true; return; }
        if (tex == 0 || texW != w || texH != h) {
            if (tex == 0) tex = GL.GenTexture();
            GL.glBindTexture(GL.TEXTURE_2D, tex);
            GL.glTexImage2D(GL.TEXTURE_2D, 0, (int)GL.RGBA8, w, h, 0, GL.RGBA, GL.UNSIGNED_BYTE, null);
            GL.glTexParameteri(GL.TEXTURE_2D, GL.TEXTURE_MIN_FILTER, (int)GL.LINEAR);
            GL.glTexParameteri(GL.TEXTURE_2D, GL.TEXTURE_MAG_FILTER, (int)GL.LINEAR);
            GL.glTexParameteri(GL.TEXTURE_2D, GL.TEXTURE_WRAP_S, (int)GL.CLAMP_TO_EDGE);
            GL.glTexParameteri(GL.TEXTURE_2D, GL.TEXTURE_WRAP_T, (int)GL.CLAMP_TO_EDGE);
            if (fbo == 0) fbo = GL.GenFramebuffer();
            GL.glBindFramebuffer(GL.FRAMEBUFFER, fbo);
            GL.glFramebufferTexture2D(GL.FRAMEBUFFER, GL.COLOR_ATTACHMENT0, GL.TEXTURE_2D, tex, 0);
            if (GL.glCheckFramebufferStatus(GL.FRAMEBUFFER) != GL.FRAMEBUFFER_COMPLETE) {
                Log.Warn("CRT filter: the copy's framebuffer is incomplete; filter off");
                failed = true;
                GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
                return;
            }
            texW = w; texH = h;
        }
        // the frame into the texture
        GL.glDisable(GL.SCISSOR_TEST);
        GL.glColorMask(1, 1, 1, 1);
        GL.glBindFramebuffer(GL.READ_FRAMEBUFFER, 0);
        GL.glBindFramebuffer(GL.DRAW_FRAMEBUFFER, fbo);
        GL.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL.COLOR_BUFFER_BIT, GL.NEAREST);
        GL.glBindFramebuffer(GL.FRAMEBUFFER, 0);
        Draw(w, h, colourOnly);
        GL.glBindTexture(GL.TEXTURE_2D, 0);
        GL.glBindVertexArray(0);
        GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
        Pipeline.ResetState();
    }

    static void Draw(int w, int h, bool colourOnly) {
        GL.glViewport(0, 0, w, h);
        GL.glDisable(GL.BLEND);
        GL.glDisable(GL.DEPTH_TEST);
        GL.glDisable(GL.STENCIL_TEST);
        GL.glDisable(GL.CULL_FACE);
        GL.glDepthMask(0);
        GL.glUseProgram(prog);
        GL.glActiveTexture(GL.TEXTURE0);
        GL.glBindTexture(GL.TEXTURE_2D, tex);
        GL.glUniform1i(locTex, 0);
        var r = picture.width >= 1 && picture.height >= 1 ? picture : new Rect(0, 0, w, h);
        float* v = stackalloc float[4];
        v[0] = style; v[1] = curve; v[2] = vignette; v[3] = sharpen / 10f;
        if (colourOnly) v[0] = v[1] = v[2] = v[3] = 0;
        GL.glUniform4fv(locParams, 1, v);
        v[0] = saturation; v[1] = v[2] = v[3] = 0;
        GL.glUniform4fv(locColour, 1, v);
        v[0] = r.x; v[1] = r.y; v[2] = r.width; v[3] = r.height;
        GL.glUniform4fv(locRect, 1, v);
        v[0] = w; v[1] = h; v[2] = 1f / w; v[3] = 1f / h;
        GL.glUniform4fv(locScreen, 1, v);
        GL.glBindVertexArray(vao);
        GL.glDrawArrays(GL.TRIANGLES, 0, 3);
    }

    static bool Build() {
        uint vs = GL.CompileShader(GL.VERTEX_SHADER, VS, out var e1);
        uint fs = GL.CompileShader(GL.FRAGMENT_SHADER, FS, out var e2);
        if (vs == 0 || fs == 0) { Log.Warn($"CRT filter: shader failed: {e1}{e2}"); return false; }
        uint p = GL.glCreateProgram();
        GL.glAttachShader(p, vs);
        GL.glAttachShader(p, fs);
        bool ok = GL.LinkProgram(p, out var e3);
        GL.glDeleteShader(vs);
        GL.glDeleteShader(fs);
        if (!ok) { Log.Warn("CRT filter: link failed: " + e3); GL.glDeleteProgram(p); return false; }
        prog = p;
        locTex = GL.UniformLocation(p, "u_tex");
        locParams = GL.UniformLocation(p, "u_params");
        locColour = GL.UniformLocation(p, "u_colour");
        locRect = GL.UniformLocation(p, "u_rect");
        locScreen = GL.UniformLocation(p, "u_screen");
        vao = GL.GenVertexArray();      // no attributes: the triangle comes from gl_VertexID
        return true;
    }

    // one triangle over the whole screen
    const string VS = @"#version 300 es
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
";

    // FF7Recomp's CRT_FUNCS / CRT_BLOCK (tools/ffnx_edit_android.py) in GLSL ES 3.00. The texture is
    // the whole screen; u_rect is the picture's part of it (x, y, w, h in pixels), u_screen
    // (w, h, 1/w, 1/h). u_params: style (0-4), curvature, vignette, sharpen (0-1).
    const string FS = @"#version 300 es
precision highp float;
precision highp int;
uniform sampler2D u_tex;
uniform vec4 u_params;
uniform vec4 u_rect;
uniform vec4 u_screen;
uniform vec4 u_colour;      // x: saturation, 1 as it is
out vec4 o_color;

// a point of the picture (0-1 over u_rect) in the screen's texture
vec2 picTex(vec2 pos) { return (u_rect.xy + pos * u_rect.zw) * u_screen.zw; }

bool offScreen(vec2 pos) {
    vec2 t = picTex(pos);
    return t.x < 0.0 || t.x > 1.0 || t.y < 0.0 || t.y > 1.0;
}

vec3 crtFetch(vec2 cell, vec2 res) {
    // one cell of the 240-line grid (a bilinear tap of the frame at its centre), in linear light
    vec3 c = texture(u_tex, picTex((cell + vec2(0.5)) / res)).rgb;
    return c * c;
}

vec3 crtLine(vec2 cell, vec2 res, vec3 w) {
    // one scanline: its three nearest cells, weighted by the beam's Gaussian across x
    return (crtFetch(cell + vec2(-1.0, 0.0), res) * w.x + crtFetch(cell, res) * w.y + crtFetch(cell + vec2(1.0, 0.0), res) * w.z) / (w.x + w.y + w.z);
}

vec3 crtMask(vec2 frag, float shadow, float dark, float light) {
    // aperture grille: RGB stripes one pixel wide; shadow mask: two pixels wide, shifted per row
    float x = shadow > 0.5 ? fract((floor(frag.x) + floor(frag.y) * 3.0) / 6.0) : fract(floor(frag.x) / 3.0);
    vec3 m = vec3(dark);
    if (x < 0.333) m.r = light;
    else if (x < 0.666) m.g = light;
    else m.b = light;
    return m;
}

vec2 crtWarp(vec2 uv, vec2 warp) {
    // the tube's curvature: the picture bulges out towards its corners (beside it, no more than there)
    vec2 pos = uv * 2.0 - vec2(1.0);
    vec2 q = min(pos * pos, vec2(1.0));
    pos *= vec2(1.0 + q.y * warp.x, 1.0 + q.x * warp.y);
    return pos * 0.5 + vec2(0.5);
}

float crtVignette(vec2 pos) {
    // a tube's darker edges and corners: the screen's, as the picture's would cut a text box in two
    pos = clamp(picTex(pos), 0.0, 1.0);
    return pow(clamp(16.0 * pos.x * pos.y * (1.0 - pos.x) * (1.0 - pos.y), 0.0, 1.0), 0.18);
}

vec3 crtStyled(vec2 uv, vec2 frag, float style, float curve, float vignette) {
    // 2: TV (shadow mask), 3: flat sharp monitor (aperture grille), 4: soft TV
    vec2 res = vec2(floor(240.0 * u_rect.z / u_rect.w + 0.5), 240.0);
    vec2 warp = vec2(1.0 / 32.0, 1.0 / 24.0);
    float hardScan = -8.0;
    float hardPix = -3.0;
    vec3 mask = crtMask(frag, 1.0, 0.5, 1.5);
    float boost = 1.5;
    if (style > 2.5 && style < 3.5) {
        warp = vec2(1.0 / 48.0, 1.0 / 36.0); hardScan = -12.0; hardPix = -4.0;
        mask = crtMask(frag, 0.0, 0.6, 1.4); boost = 1.6;
    } else if (style > 3.5) {
        warp = vec2(1.0 / 48.0, 1.0 / 36.0); hardScan = -5.0; hardPix = -1.5;
        mask = crtMask(frag, 1.0, 0.75, 1.25); boost = 1.15;
    }
    vec2 pos = curve > 0.5 ? crtWarp(uv, warp) : uv;
    if (offScreen(pos)) return vec3(0.0);
    vec2 cell = floor(pos * res);
    vec2 d = pos * res - cell - vec2(0.5);   // from the cell's centre, -0.5 to 0.5
    vec3 w = vec3(exp2(hardPix * (d.x + 1.0) * (d.x + 1.0)), exp2(hardPix * d.x * d.x), exp2(hardPix * (d.x - 1.0) * (d.x - 1.0)));
    // this line and the nearer neighbour (the farther one is at least a line away: under 4%)
    float side = d.y < 0.0 ? -1.0 : 1.0;
    vec3 col = crtLine(cell, res, w) * exp2(hardScan * d.y * d.y)
             + crtLine(cell + vec2(0.0, side), res, w) * exp2(hardScan * (1.0 - abs(d.y)) * (1.0 - abs(d.y)));
    col = sqrt(clamp(col * mask * boost, 0.0, 1.0));
    return vignette > 0.5 ? col * crtVignette(pos) : col;
}

// contrast-adaptive: more where there is room, none at edges that are already hard
vec3 sharpened(vec2 uv, vec3 c, float amount) {
    vec2 px = u_screen.zw;
    vec3 n = texture(u_tex, uv - vec2(0.0, px.y)).rgb;
    vec3 s = texture(u_tex, uv + vec2(0.0, px.y)).rgb;
    vec3 w = texture(u_tex, uv - vec2(px.x, 0.0)).rgb;
    vec3 e = texture(u_tex, uv + vec2(px.x, 0.0)).rgb;
    vec3 lo = min(c, min(min(n, s), min(w, e)));
    vec3 hi = max(c, max(max(n, s), max(w, e)));
    vec3 room = sqrt(clamp(min(lo, vec3(1.0) - hi) / max(hi, vec3(0.001)), 0.0, 1.0));
    vec3 k = room * (-amount / mix(8.0, 5.0, amount));
    return clamp((c + (n + s + w + e) * k) / (vec3(1.0) + 4.0 * k), 0.0, 1.0);
}

// away from (or towards) its own grey; a colour goes no further than the screen can show it, so
// bright ones keep their hue and their shading instead of running into each other
vec3 coloured(vec3 c) {
    float s = u_colour.x;
    if (s == 1.0) return c;
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    vec3 d = c - vec3(l);
    if (s > 1.0) {
        float up = max(d.r, max(d.g, d.b)), down = -min(d.r, min(d.g, d.b));
        float most = min((1.0 - l) / max(up, 0.0001), l / max(down, 0.0001));
        s = min(s, max(most, 1.0));
    }
    return clamp(vec3(l) + d * s, 0.0, 1.0);
}

void main() {
    vec2 frag = gl_FragCoord.xy;
    vec4 color = texture(u_tex, frag * u_screen.zw);
    vec2 uv = (frag - u_rect.xy) / u_rect.zw;    // below 0 and above 1 in the bars
    float style = u_params.x, curve = u_params.y, vig = u_params.z;
    if (style > 1.5) {
        color.rgb = crtStyled(uv, frag, style, curve, vig);
    } else {
        // Classic: the look of the old overlay (CrtOverlay.java), which could only darken: 240
        // scanlines over the picture, one column in three a little brighter, a soft vignette
        vec2 cpos = uv;
        if (curve > 0.5) {
            cpos = crtWarp(cpos, vec2(1.0 / 48.0, 1.0 / 36.0));
            color = offScreen(cpos) ? vec4(0.0, 0.0, 0.0, 1.0) : texture(u_tex, picTex(cpos));
        }
        if (u_params.w > 0.0 && !offScreen(cpos)) color.rgb = sharpened(picTex(cpos), color.rgb, u_params.w);
        if (style < 0.5) { o_color = vec4(coloured(color.rgb), 1.0); return; }
        float scan = 0.5 + 0.5 * cos(6.2831853 * cpos.y * 240.0);
        float grille = mod(floor(frag.x), 3.0) < 0.5 ? 1.0 : 0.92;
        vec2 d = cpos - vec2(0.5);
        float keep = (0.76 + 0.24 * scan) * grille * (vig > 0.5 ? 1.0 - 0.3 * min(dot(d, d), 0.5) : 1.0);
        color.rgb *= clamp(keep, 0.0, 1.0);
    }
    o_color = vec4(coloured(color.rgb), 1.0);
}
";
}
