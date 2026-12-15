// Drawing: GL programs from shader passes, Unity's built-in uniforms, render state, the per-camera
// forward pass (sorting by queue), GL immediate mode and Graphics.Blit/DrawTexture/DrawMeshNow.
using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.CompilerServices;
using System.Text;
using FF9Engine.Core;
using FF9Engine.Scripting;
using UnityEngine;
using UObject = UnityEngine.Object;

namespace FF9Engine.Gfx;

public sealed class GpuProgram {
    public uint Id;
    public int VcLoc = -1, PcLoc = -1, AlphaRefLoc = -1;
    public int VcCount, PcCount;
    public SubProgram? Vp, Fp;
    public FixedFunction? FF;
    public readonly List<(int loc, int unit, string name, int id)> Samplers = new();
    public bool Failed;
    public float[]? SentV, SentP;       // the constants it holds
    readonly Dictionary<string, int> locs = new();
    /// A uniform's place, asked of GL once.
    public int Loc(string name) { if (!locs.TryGetValue(name, out int l)) locs[name] = l = GL.UniformLocation(Id, name); return l; }
}

public static class Pipeline {
    static readonly Dictionary<(SubProgram?, SubProgram?, FixedFunction?, string?), GpuProgram> programs = new();
    public static int ProgramCount => programs.Count;

    // current matrices (Unity's "GL" state): model, view, projection
    public static Matrix4x4 Model = M.Identity, View = M.Identity, Proj = M.Identity;
    static readonly Stack<(Matrix4x4, Matrix4x4, Matrix4x4)> stack = new();
    public static NCamera? Camera;
    public static Vector3 CameraPos;

    static int AttribFor(string usage, int idx) => usage switch {
        "position" => NMesh.AttrPos, "normal" => NMesh.AttrNormal, "color" => NMesh.AttrColor, "tangent" => NMesh.AttrTangent,
        "texcoord" => idx switch { 0 => NMesh.AttrUV0, 1 => NMesh.AttrUV1, 2 => NMesh.AttrUV2, _ => NMesh.AttrUV3 },
        _ => 15,
    };

    static GpuProgram GetProgram(ShaderPass pass, SubProgram? vp, SubProgram? fp, string? alphaFunc) {
        var key = (vp, fp, vp == null ? pass.FF : null, alphaFunc);
        if (programs.TryGetValue(key, out var gp)) return gp;
        gp = new GpuProgram { Vp = vp, Fp = fp, FF = vp == null ? pass.FF : null };
        programs[key] = gp;
        try {
            string vsSrc, fsSrc;
            var inputs = new List<(int reg, string usage, int idx)>();
            if (vp != null && fp != null) {
                vp.Translated ??= D3D9ToGlsl.Translate(vp.Asm);
                var dims = fp.Textures.ToDictionary(t => t.reg, t => t.dim.ToUpperInvariant() == "CUBE" ? "CUBE" : t.dim.ToUpperInvariant() == "3D" ? "3D" : "2D");
                fp.Translated ??= D3D9ToGlsl.Translate(fp.Asm, dims);
                vsSrc = vp.Translated.Glsl;
                fsSrc = fp.Translated.Glsl;
                inputs.AddRange(vp.Translated.Inputs);
                gp.VcCount = vp.Translated.ConstCount;
                gp.PcCount = fp.Translated.ConstCount;
            } else {
                (vsSrc, fsSrc) = FixedFunctionGlsl.Generate(pass.FF ?? new FixedFunction());
                inputs.Add((0, "position", 0)); inputs.Add((1, "color", 0)); inputs.Add((2, "texcoord", 0));
            }
            if (alphaFunc != null) fsSrc = InjectAlphaTest(fsSrc, alphaFunc);
            vsSrc = MatchVaryings(vsSrc, fsSrc);
            if (DumpGlsl) Log.Info($"--- program {pass.Name} ---\n{vsSrc}\n{fsSrc}");
            if (DumpGlsl && Environment.GetEnvironmentVariable("FF9_DUMP_ASM") != null && vp != null && fp != null) Log.Info("--- asm ---\n" + vp.Asm + "\n--- ps asm ---\n" + fp.Asm);
            uint vs = GL.CompileShader(GL.VERTEX_SHADER, vsSrc, out var ve);
            uint fs = GL.CompileShader(GL.FRAGMENT_SHADER, fsSrc, out var fe);
            if (vs == 0 || fs == 0) {
                gp.Failed = true;
                Log.Warn($"shader compile failed: {ve}{fe}\n--- VS ---\n{vsSrc}\n--- FS ---\n{fsSrc}");
                return gp;
            }
            uint p = GL.glCreateProgram();
            GL.glAttachShader(p, vs);
            GL.glAttachShader(p, fs);
            foreach (var (reg, usage, idx) in inputs) GL.BindAttrib(p, (uint)AttribFor(usage, idx), vp != null ? $"a_v{reg}" : FixedFunctionGlsl.AttrName(usage));
            if (!GL.LinkProgram(p, out var le)) {
                gp.Failed = true;
                Log.Warn($"shader link failed: {le}\n--- VS ---\n{vsSrc}\n--- FS ---\n{fsSrc}");
                return gp;
            }
            GL.glDeleteShader(vs); GL.glDeleteShader(fs);
            gp.Id = p;
            gp.VcLoc = GL.UniformLocation(p, "vc");
            gp.PcLoc = GL.UniformLocation(p, "pc");
            gp.AlphaRefLoc = GL.UniformLocation(p, "uAlphaRef");
            GL.glUseProgram(p);
            if (fp != null) {
                foreach (var (reg, name, dim) in fp.Textures) {
                    int loc = GL.UniformLocation(p, "s" + reg);
                    if (loc >= 0) { GL.glUniform1i(loc, reg); gp.Samplers.Add((loc, reg, name, PropIds.Id(name))); }
                }
            } else if (pass.FF != null) {
                for (int i = 0; i < pass.FF.Stages.Count; i++) {
                    int loc = GL.UniformLocation(p, "s" + i);
                    if (loc >= 0) { GL.glUniform1i(loc, i); gp.Samplers.Add((loc, i, pass.FF.Stages[i].tex, PropIds.Id(pass.FF.Stages[i].tex))); }
                }
            }
        } catch (Exception e) {
            gp.Failed = true;
            Log.Warn($"shader translation failed: {e.Message}");
        }
        return gp;
    }

    static string InjectAlphaTest(string fs, string func) {
        string cmp = func.ToLowerInvariant() switch {
            "greater" => ">", "gequal" => ">=", "less" => "<", "lequal" => "<=", "equal" => "==", "notequal" => "!=", "never" => "<", _ => ">=",
        };
        string test = func.ToLowerInvariant() == "never" ? "  discard;\n" : $"  if (!(oC0.a {cmp} uAlphaRef)) discard;\n";
        int last = fs.LastIndexOf('}');
        fs = fs[..last] + test + fs[last..];
        int main = fs.IndexOf("void main");
        return fs[..main] + "uniform float uAlphaRef;\n" + fs[main..];
    }

    /// GLSL ES requires every fragment input to be written by the vertex shader.
    static string MatchVaryings(string vs, string fs) {
        var outs = new HashSet<string>();
        foreach (var line in vs.Split('\n')) if (line.StartsWith("out vec4 ")) outs.Add(line[9..^1]);
        var add = new StringBuilder(); var init = new StringBuilder();
        foreach (var line in fs.Split('\n'))
            if (line.StartsWith("in vec4 ")) {
                string n = line[8..^1];
                if (!outs.Contains(n)) { add.Append($"out vec4 {n};\n"); init.Append($"  {n} = vec4(0.0);\n"); }
            }
        if (add.Length == 0) return vs;
        int main = vs.IndexOf("void main");
        vs = vs[..main] + add + vs[main..];
        int brace = vs.IndexOf('{', vs.IndexOf("void main")) + 1;
        return vs[..brace] + "\n" + init + vs[brace..];
    }

    // ---- uniforms ----
    static readonly float[] vbuf = new float[256 * 4], pbuf = new float[256 * 4];

    sealed class DrawCtx {
        public NMaterial? Mat;
        public NShader? Sh;         // Mat's
        public NMaterialBlock? Block;
        public Matrix4x4 V, P;
        Matrix4x4 m, mv, mvp;
        bool hasMv, hasMvp;
        public Matrix4x4 M { get => m; set { m = value; hasMv = hasMvp = false; } }
        public Matrix4x4 MV { get { if (!hasMv) { mv = Core.M.Mul(V, m); hasMv = true; } return mv; } }
        public Matrix4x4 MVP { get { if (!hasMvp) { mvp = Core.M.Mul(P, MV); hasMvp = true; } return mvp; } }
    }

    /// A shader constant with its name looked up once: draws went through a dozen string
    /// comparisons and hashes for each (GitHub #91: 780 draws in the first room).
    public sealed class ConstInfo {
        public bool Matrix, MaybeBuiltin;
        public int Reg, Rows, Id, MatrixCode;
        public string Name = "";
        public int StId, TexelId;       // "_MainTex_ST", "_MainTex_TexelSize": the texture's id
        public int Stamp;               // the camera's draw loop Cached is from
        public Vector4 Cached;
    }

    // While a camera's draws run no script does, so a built-in value (the time, the fog...) is
    // worked out once for all of them. 0 outside.
    static int drawStamp, stamps;

    static bool MinigameResultShader(NShader sh) =>
        sh.Name.StartsWith("Custom/QuadMistResult", StringComparison.Ordinal) || sh.Name.StartsWith("Custom/EndGameResult", StringComparison.Ordinal);

    static Vector4 Builtin(string name, DrawCtx c, out bool found) {
        found = true;
        float t = Clock.Now;
        int w = RenderTargets.Width, h = RenderTargets.Height;
        switch (name) {
            case "_Time": return new Vector4(t / 20, t, t * 2, t * 3);
            case "_SinTime": return new Vector4(MathF.Sin(t / 8), MathF.Sin(t / 4), MathF.Sin(t / 2), MathF.Sin(t));
            case "_CosTime": return new Vector4(MathF.Cos(t / 8), MathF.Cos(t / 4), MathF.Cos(t / 2), MathF.Cos(t));
            case "unity_DeltaTime": return new Vector4(Clock.Delta, 1 / Math.Max(Clock.Delta, 1e-5f), Clock.SmoothDelta, 1 / Math.Max(Clock.SmoothDelta, 1e-5f));
            case "_ScreenParams": return new Vector4(w, h, 1 + 1f / w, 1 + 1f / h);
            case "_ProjectionParams": {
                float n = Camera?.Near ?? 0.3f, f = Camera?.Far ?? 1000;
                return new Vector4(1, n, f, 1 / f);
            }
            case "_ZBufferParams": {
                float n = Camera?.Near ?? 0.3f, f = Camera?.Far ?? 1000;
                float x = 1 - f / n, y = f / n;
                return new Vector4(x, y, x / f, y / f);
            }
            case "_WorldSpaceCameraPos": return new Vector4(CameraPos.x, CameraPos.y, CameraPos.z, 1);
            case "glstate_lightmodel_ambient": { var a = Icalls.RenderState.AmbientLight; return new Vector4(a.r * 0.5f, a.g * 0.5f, a.b * 0.5f, a.a * 0.5f); }
            case "unity_AmbientSky": case "unity_AmbientEquator": case "unity_AmbientGround": { var a = Icalls.RenderState.AmbientLight; return new Vector4(a.r, a.g, a.b, a.a); }
            case "unity_FogColor": { var fc = Icalls.RenderState.FogColor; return new Vector4(fc.r, fc.g, fc.b, fc.a); }
            case "unity_FogParams": {
                // fog off (or an empty range): a factor of 1 everywhere, no fog (was: a divide by
                // zero that fogged the whole world map to the sky colour)
                float d = Icalls.RenderState.FogDensity, s = Icalls.RenderState.FogStart, e = Icalls.RenderState.FogEnd;
                if (!Icalls.RenderState.Fog || (Icalls.RenderState.FogMode == FogMode.Linear && e - s <= 1e-4f)) return new Vector4(0, 0, 0, 1);
                return new Vector4(d / 1.2011224f, d / 0.6931472f, Icalls.RenderState.FogMode == FogMode.Linear ? -1 / (e - s) : 0, Icalls.RenderState.FogMode == FogMode.Linear ? e / (e - s) : 0);
            }
            // Unity 5.2's separate fog values (the world map's legacy shaders read these): fog off
            // pushes the range far away so nothing is fogged
            case "unity_FogStart": { float v = Icalls.RenderState.Fog ? Icalls.RenderState.FogStart : 1e8f; return new Vector4(v, v, v, v); }
            case "unity_FogEnd": { float v = Icalls.RenderState.Fog ? Icalls.RenderState.FogEnd : 2e8f; return new Vector4(v, v, v, v); }
            case "unity_FogDensity": { float v = Icalls.RenderState.Fog ? Icalls.RenderState.FogDensity : 0; return new Vector4(v, v, v, v); }
            case "unity_ColorSpaceGrey": return new Vector4(0.5f, 0.5f, 0.5f, 0.5f);
            // Unity's ambient (the L0 term of its spherical harmonics) for the card games' WIN/LOSE/DRAW/
            // PERFECT text (GitHub #98). Those surface shaders draw texture x 8 (blackjack: x 2) x
            // (light + ambient) added onto the screen; their scenes (QuadMist level15, EndGame level10)
            // have no light and a flat ambient of 0.2 at intensity 1. With 0 the text added nothing.
            // Other lit shaders (world map, Memoria's battle lighting) keep their values as before.
            // c.Sh is null when Infos asks whether the name is built in.
            // Memoria's battle Realism/Toon shaders get the battle's ambient (#101, #104): L0, L1 and L2
            // (unity_SHB*/SHC) from the probe (L0 alone from the fallback screen measurement).
            case "unity_SHAr": case "unity_SHAg": case "unity_SHAb":
            case "unity_SHBr": case "unity_SHBg": case "unity_SHBb": case "unity_SHC":
                if (c.Sh != null && EnvAmbientSet && c.Sh.Name.StartsWith("PSX/BattleMap_StatusEffect_", StringComparison.Ordinal))
                    return EnvSH[name switch { "unity_SHAr" => 0, "unity_SHAg" => 1, "unity_SHAb" => 2, "unity_SHBr" => 3, "unity_SHBg" => 4, "unity_SHBb" => 5, _ => 6 }];
                if (name[8] != 'A') { found = c.Sh == null; return default; }
                found = c.Sh == null || MinigameResultShader(c.Sh);
                return new Vector4(0, 0, 0, 0.2f);
            case "_WorldSpaceLightPos0": return new Vector4(0, 1, 0, 0);
            case "unity_Scale": return new Vector4(1, 1, 1, 1);
        }
        found = false;
        return default;
    }

    static readonly string[] matrixNames = {
        "", "glstate_matrix_mvp", "glstate_matrix_modelview0", "glstate_matrix_projection", "glstate_matrix_invtrans_modelview0",
        "glstate_matrix_transpose_modelview0", "_Object2World", "_World2Object", "unity_MatrixV", "unity_MatrixVP",
        "glstate_matrix_texture0", "glstate_matrix_texture1", "glstate_matrix_texture2", "glstate_matrix_texture3" };

    static void MatrixFor(ConstInfo k, DrawCtx c, out Matrix4x4 m) {
        switch (k.MatrixCode) {
            case 1: m = c.MVP; return;
            case 2: m = c.MV; return;
            case 3: m = c.P; return;
            case 4: m = Transpose(M.Inverse(c.MV)); return;
            case 5: m = Transpose(c.MV); return;
            case 6: m = c.M; return;
            case 7: m = M.Inverse(c.M); return;
            case 8: m = c.V; return;
            case 9: m = M.Mul(c.P, c.V); return;
            case >= 10: m = M.Identity; return;
        }
        if (c.Block != null && c.Block.Matrices.TryGetValue(k.Id, out m)) return;
        if (c.Sh != null && !c.Sh.HasProperty(k.Id) && Globals.Matrices.TryGetValue(k.Id, out m)) return;
        if (c.Mat != null && c.Mat.Matrices.TryGetValue(k.Id, out m)) return;
        if (Globals.Matrices.TryGetValue(k.Id, out m)) return;
        m = M.Identity;
    }

    static Matrix4x4 Transpose(Matrix4x4 a) {
        var r = new Matrix4x4();
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) r[i, j] = a[j, i];
        return r;
    }

    static Vector4 VectorFor(ConstInfo k, DrawCtx c) {
        if (k.MaybeBuiltin) {
            if (drawStamp != 0 && k.Stamp == drawStamp) return k.Cached;
            var b = Builtin(k.Name, c, out bool found);
            if (found) { k.Cached = b; k.Stamp = drawStamp; return b; }
        }
        int id = k.Id;
        // materials read before their shader was parsed get the Properties defaults on first use
        if (c.Mat != null && !c.Mat.DefaultsApplied) c.Mat.ApplyShaderDefaults();
        if (c.Block != null && c.Block.Vectors.TryGetValue(id, out var bv)) return bv;
        // a value the shader doesn't declare in Properties comes from the globals (Shader.SetGlobal*)
        // when one is set: a material's saved copy is stale (the field fades read their colours so)
        if (c.Sh != null && !c.Sh.HasProperty(id) && Globals.Vectors.TryGetValue(id, out var gv0)) return gv0;
        if (c.Mat != null) {
            if (c.Mat.Vectors.TryGetValue(id, out var mv)) return mv;
            if (c.Mat.Floats.TryGetValue(id, out var mf)) return new Vector4(mf, mf, mf, mf);
        }
        if (k.StId != 0) {
            if (c.Mat != null && c.Mat.TexST.TryGetValue(k.StId, out var st)) return st;
            return new Vector4(1, 1, 0, 0);
        }
        if (k.TexelId != 0) {
            var tex = TextureFor(k.TexelId, c);
            if (tex != null) return new Vector4(1f / tex.Width, 1f / tex.Height, tex.Width, tex.Height);
            return new Vector4(1, 1, 1, 1);
        }
        if (Globals.Vectors.TryGetValue(id, out var gv)) return gv;
        return default;
    }

    static NTexture? TextureFor(int id, DrawCtx c) {
        Texture? t = null;
        if (c.Block != null && c.Block.Textures.TryGetValue(id, out var bt)) t = bt;
        else if (c.Mat != null && c.Mat.Textures.TryGetValue(id, out var mt)) t = mt;
        else if (Globals.Textures.TryGetValue(id, out var gt)) t = gt;
        return Textures.OfOrNull(t);
    }

    static ConstInfo[] Infos(SubProgram sp) {
        var l = new ConstInfo[sp.Consts.Count];
        for (int i = 0; i < l.Length; i++) {
            var (kind, reg, n, rows) = sp.Consts[i];
            var k = l[i] = new ConstInfo { Matrix = kind == "Matrix", Reg = reg, Rows = rows, Name = n, Id = PropIds.Id(n) };
            k.MatrixCode = Math.Max(0, Array.IndexOf(matrixNames, n));
            try { Builtin(n, new DrawCtx(), out k.MaybeBuiltin); } catch { k.MaybeBuiltin = true; }    // a name the built-in table knows
            if (n.EndsWith("_ST", StringComparison.Ordinal)) k.StId = PropIds.Id(n[..^3]);
            else if (n.EndsWith("_TexelSize", StringComparison.Ordinal)) k.TexelId = PropIds.Id(n[..^10]);
        }
        return l;
    }

    [ThreadStatic] public static bool LogConsts;
    static unsafe void FillConsts(SubProgram sp, float[] buf, int count, DrawCtx c) {
        Array.Clear(buf, 0, count * 4);
        foreach (var k in sp.Infos ??= Infos(sp)) {
            if (k.Matrix) {
                MatrixFor(k, c, out var mm);
                float* m = (float*)&mm;     // column by column
                for (int r = 0; r < k.Rows && k.Reg + r < count; r++) {
                    int o = (k.Reg + r) * 4;
                    buf[o] = m[r]; buf[o + 1] = m[r + 4]; buf[o + 2] = m[r + 8]; buf[o + 3] = m[r + 12];
                }
            } else if (k.Reg < count) {
                var v = VectorFor(k, c);
                if (LogConsts) Log.Info($"    const c{k.Reg} {k.Name} = {v}");
                int o = k.Reg * 4;
                buf[o] = v.x; buf[o + 1] = v.y; buf[o + 2] = v.z; buf[o + 3] = v.w;
            }
        }
    }

    // ---- state ----
    static uint BlendFactor(string s) => (s.Length <= 2 ? s : s.ToLowerInvariant()) switch {
        "zero" or "0" => GL.ZERO, "one" or "1" => GL.ONE, "srccolor" or "3" => GL.SRC_COLOR, "oneminussrccolor" or "6" => GL.ONE_MINUS_SRC_COLOR,
        "srcalpha" or "5" => GL.SRC_ALPHA, "oneminussrcalpha" or "10" => GL.ONE_MINUS_SRC_ALPHA, "dstcolor" or "2" => GL.DST_COLOR,
        "oneminusdstcolor" or "4" => GL.ONE_MINUS_DST_COLOR, "dstalpha" or "7" => GL.DST_ALPHA, "oneminusdstalpha" or "8" => GL.ONE_MINUS_DST_ALPHA,
        "srcalphasaturate" or "9" => GL.SRC_ALPHA_SATURATE, _ => GL.ONE,
    };

    static uint CompareFunc(string s) => (s.Length <= 2 ? s : s.ToLowerInvariant()) switch {
        "never" or "1" => GL.NEVER, "less" or "2" => GL.LESS, "equal" or "3" => GL.EQUAL, "lequal" or "4" => GL.LEQUAL, "greater" or "5" => GL.GREATER,
        "notequal" or "6" => GL.NOTEQUAL, "gequal" or "7" => GL.GEQUAL, "always" or "8" or "0" or "disabled" => GL.ALWAYS, _ => GL.LEQUAL,
    };

    static uint StencilOp(string s) => s.ToLowerInvariant() switch {
        "zero" or "1" => GL.ZERO, "replace" or "2" => GL.REPLACE, "incrsat" or "3" => GL.INCR, "decrsat" or "4" => GL.DECR, "invert" or "5" => GL.INVERT,
        _ => GL.KEEP,
    };

    static bool Is(string a, string b) => string.Equals(a, b, StringComparison.OrdinalIgnoreCase);

    // the GL state last set by ApplyState, so unchanged state is not sent again; Reset() whenever
    // other code may have touched GL (each camera's draw loop starts with it)
    static class Shadow {
        public static int Cull, DepthMask, DepthFunc, Blend, Sc, Dc, Sa, Da, Op, Mask, Offset, Stencil, Program, Unit;
        public static readonly uint[] Tex = new uint[16];       // per unit, uint.MaxValue: not known
        public static float OffF, OffU;
        public static void Reset() { Cull = DepthMask = DepthFunc = Blend = Sc = Dc = Sa = Da = Op = Mask = Offset = Stencil = Program = Unit = -1; Array.Fill(Tex, uint.MaxValue); }
    }

    static GlState ResolveState(PassState s, NMaterial? m) {
        var g = new GlState();
        string cull = s.Cull.Resolve(m);
        g.Cull = Is(cull, "off") || cull == "0" ? 0 : Is(cull, "front") || cull == "1" ? 1 : 2;
        string zw = s.ZWrite.Resolve(m);
        g.DepthMask = Is(zw, "off") || zw == "0" ? 0 : 1;
        g.DepthFunc = (int)CompareFunc(s.ZTest.Resolve(m));
        if (s.Blend != null) {
            g.Sc = (int)BlendFactor(s.Blend[0].Resolve(m)); g.Dc = (int)BlendFactor(s.Blend[1].Resolve(m));
            g.Sa = s.Blend.Length > 2 ? (int)BlendFactor(s.Blend[2].Resolve(m)) : g.Sc; g.Da = s.Blend.Length > 2 ? (int)BlendFactor(s.Blend[3].Resolve(m)) : g.Dc;
            g.Blend = g.Sc == GL.ONE && g.Dc == GL.ZERO && g.Sa == GL.ONE && g.Da == GL.ZERO ? 0 : 1;
            string bo = s.BlendOp.Resolve(m);
            g.Op = (int)(Is(bo, "sub") || bo == "1" ? GL.FUNC_SUBTRACT : Is(bo, "revsub") || bo == "2" ? GL.FUNC_REVERSE_SUBTRACT : Is(bo, "min") || bo == "3" ? GL.MIN : Is(bo, "max") || bo == "4" ? GL.MAX : GL.FUNC_ADD);
        }
        string cm = s.ColorMask;
        g.Mask = cm == "0" ? 0 : (cm.Contains('R') || cm.Contains('r') ? 1 : 0) | (cm.Contains('G') || cm.Contains('g') ? 2 : 0) | (cm.Contains('B') || cm.Contains('b') ? 4 : 0) | (cm.Contains('A') || cm.Contains('a') ? 8 : 0);
        g.Offset = s.HasOffset ? 1 : 0; g.OffF = s.OffsetFactor; g.OffU = s.OffsetUnits;
        g.Stencil = s.StencilEnabled;
        if (g.Stencil) {
            g.StRef = (int)float.Parse(s.StencilRef.Resolve(m), System.Globalization.CultureInfo.InvariantCulture);
            g.StRead = (uint)float.Parse(s.StencilReadMask.Resolve(m), System.Globalization.CultureInfo.InvariantCulture);
            g.StWrite = (uint)float.Parse(s.StencilWriteMask.Resolve(m), System.Globalization.CultureInfo.InvariantCulture);
            g.StFunc = CompareFunc(s.StencilComp.Resolve(m));
            g.StFail = StencilOp(s.StencilFail.Resolve(m)); g.StZFail = StencilOp(s.StencilZFail.Resolve(m)); g.StPass = StencilOp(s.StencilPass.Resolve(m));
        }
        return g;
    }

    static float PropValue(NMaterial? m, int id) => m?.GetFloat(id) ?? Globals.Float(id);

    /// A pass's state for a material: worked out again only when a property it hangs on has changed.
    static GlState StateFor(PassState s, NMaterial? m, Variant v) {
        if (s.UsedProps == null) {
            var l = new List<int>();
            foreach (var sv in new[] { s.Cull, s.ZWrite, s.ZTest, s.BlendOp, s.StencilRef, s.StencilComp, s.StencilPass, s.StencilFail, s.StencilZFail, s.StencilReadMask, s.StencilWriteMask }.Concat(s.Blend ?? Array.Empty<StateValue>()))
                if (sv.Prop != null) l.Add(PropIds.Id(sv.Prop));
            s.UsedProps = l.Distinct().ToArray();
        }
        var used = s.UsedProps;
        if (used.Length == 0) return s.Fixed ??= ResolveState(s, null);
        bool same = v.State != null;
        v.PropVals ??= new float[used.Length];
        for (int i = 0; i < used.Length; i++) {
            float f = PropValue(m, used[i]);
            if (f != v.PropVals[i]) { v.PropVals[i] = f; same = false; }
        }
        if (!same) v.State = ResolveState(s, m);
        return v.State!;
    }

    static void ApplyState(GlState s) {
        if (s.Cull != Shadow.Cull) {
            if (s.Cull == 0) GL.glDisable(GL.CULL_FACE);
            else { GL.glEnable(GL.CULL_FACE); GL.glCullFace(s.Cull == 1 ? GL.FRONT : GL.BACK); }
            if (Shadow.Cull == -1) GL.glFrontFace(GL.CW);
            Shadow.Cull = s.Cull;
        }
        if (s.DepthMask != Shadow.DepthMask) { GL.glDepthMask((byte)s.DepthMask); Shadow.DepthMask = s.DepthMask; }
        if (s.DepthFunc != Shadow.DepthFunc) {
            if (Shadow.DepthFunc == -1) GL.glEnable(GL.DEPTH_TEST);
            GL.glDepthFunc((uint)s.DepthFunc);
            Shadow.DepthFunc = s.DepthFunc;
        }
        if (s.Blend != Shadow.Blend) { if (s.Blend == 0) GL.glDisable(GL.BLEND); else GL.glEnable(GL.BLEND); Shadow.Blend = s.Blend; }
        if (s.Blend == 1 && (s.Sc != Shadow.Sc || s.Dc != Shadow.Dc || s.Sa != Shadow.Sa || s.Da != Shadow.Da)) {
            GL.glBlendFuncSeparate((uint)s.Sc, (uint)s.Dc, (uint)s.Sa, (uint)s.Da);
            Shadow.Sc = s.Sc; Shadow.Dc = s.Dc; Shadow.Sa = s.Sa; Shadow.Da = s.Da;
        }
        if (s.Blend == 1 && s.Op != Shadow.Op) { GL.glBlendEquationSeparate((uint)s.Op, (uint)s.Op); Shadow.Op = s.Op; }
        int mask = s.Mask;
        if (mask != Shadow.Mask) { GL.glColorMask((byte)(mask & 1), (byte)(mask >> 1 & 1), (byte)(mask >> 2 & 1), (byte)(mask >> 3 & 1)); Shadow.Mask = mask; }
        if (s.Offset != Shadow.Offset || (s.Offset == 1 && (s.OffF != Shadow.OffF || s.OffU != Shadow.OffU))) {
            if (s.Offset == 1) { GL.glEnable(GL.POLYGON_OFFSET_FILL); GL.glPolygonOffset(s.OffF, s.OffU); }
            else GL.glDisable(GL.POLYGON_OFFSET_FILL);
            Shadow.Offset = s.Offset; Shadow.OffF = s.OffF; Shadow.OffU = s.OffU;
        }
        if (s.Stencil) {
            GL.glEnable(GL.STENCIL_TEST);
            GL.glStencilFunc(s.StFunc, s.StRef, s.StRead);
            GL.glStencilOp(s.StFail, s.StZFail, s.StPass);
            GL.glStencilMask(s.StWrite);
            Shadow.Stencil = 1;
        } else if (Shadow.Stencil != 0) { GL.glDisable(GL.STENCIL_TEST); Shadow.Stencil = 0; }
    }

    static HashSet<string> ActiveKeywords(NMaterial? m) {
        var k = new HashSet<string>(Globals.Keywords);
        if (m != null) k.UnionWith(m.Keywords);
        return k;
    }

    static bool PassRuns(ShaderPass p) {
        if (p.Runs < 0) p.Runs = Runs(p) ? 1 : 0;
        return p.Runs == 1;
    }

    static bool Runs(ShaderPass p) {
        if (p.IsGrabPass) return false;
        if (!p.Tags.TryGetValue("LightMode", out var lm)) return true;
        return lm.ToLowerInvariant() switch {
            "always" or "forwardbase" or "vertex" or "vertexlmrgbm" or "vertexlm" => true,
            _ => false,
        };
    }

    /// Binds a pass's program, state, textures and constants. Returns false when it can't draw.
    // the variant chosen for a pass and material, kept while their keywords stay the same (in the
    // material, so it goes with it), with its program and render state
    public sealed class Variant {
        public SubProgram? Vp, Fp;
        public int Sig = int.MinValue;
        public GpuProgram Program = null!;
        public GlState? State;
        public float[]? PropVals;
    }
    static readonly Dictionary<ShaderPass, Variant> noMaterial = new(ReferenceEqualityComparer.Instance);

    /// The pass set last (Material.SetPass) lets go of a material that is gone.
    public static void ForgetDeadMaterials() { if (passMat is { Gone: true }) passMat = null; }

    static unsafe bool BindPass(NMaterial? mat, NShader sh, ShaderPass pass, DrawCtx ctx) {
        int sig = Globals.Keywords.Sig * 31 + (mat?.Keywords.Sig ?? 0);
        var kept = mat?.Variants ?? noMaterial;
        if (!kept.TryGetValue(pass, out var vr)) kept[pass] = vr = new Variant();
        var state = pass.State;
        if (vr.Sig != sig || vr.Program == null) {
            var kw = ActiveKeywords(mat);
            vr.Vp = pass.Vp.Count > 0 ? Shaders.Choose(pass.Vp, kw) : null;
            vr.Fp = pass.Fp.Count > 0 ? Shaders.Choose(pass.Fp, kw) : null;
            string? alpha = state.AlphaTestFunc;
            if (alpha != null && alpha.ToLowerInvariant() == "always") alpha = null;
            vr.Program = GetProgram(pass, vr.Vp, vr.Fp, alpha);
            vr.Sig = sig;
        }
        var vp = vr.Vp;
        var fp = vr.Fp;
        var gp = vr.Program;
        if (gp.Failed || gp.Id == 0) return false;
        ctx.Sh = mat?.Shader;
        if (Shadow.Program != (int)gp.Id) { GL.glUseProgram(gp.Id); Shadow.Program = (int)gp.Id; }
        ApplyState(StateFor(state, mat, vr));
        if (gp.AlphaRefLoc >= 0) {
            float aref = state.AlphaTestRef.Prop is { } ap ? PropValue(mat, PropIds.Id(ap))
                : state.AlphaRefConst ??= float.TryParse(state.AlphaTestRef.Const, System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var ar) ? ar : 0;
            Uniform1f(gp.AlphaRefLoc, aref);
        }
        if (vp != null && gp.VcLoc >= 0) { FillConsts(vp, vbuf, gp.VcCount, ctx); Send(gp.VcLoc, vbuf, gp.VcCount, ref gp.SentV); }
        if (fp != null && gp.PcLoc >= 0) { FillConsts(fp, pbuf, gp.PcCount, ctx); Send(gp.PcLoc, pbuf, gp.PcCount, ref gp.SentP); }
        if (gp.FF != null) FixedFunctionGlsl.SetUniforms(gp, ctx.Mat, ctx.MVP);
        foreach (var (loc, unit, name, id) in gp.Samplers) {
            var tex = TextureFor(id, ctx) ?? (name == "_MainTex" || name.Length == 0 ? Textures.White : DefaultTexture(sh, name));
            if (Shadow.Unit != unit) { GL.glActiveTexture(GL.TEXTURE0 + (uint)unit); Shadow.Unit = unit; }
            uint gl = tex.Bind(out bool touched);
            if (touched || unit >= 16 || Shadow.Tex[unit] != gl) { GL.glBindTexture(GL.TEXTURE_2D, gl); if (unit < 16) Shadow.Tex[unit] = gl; }
        }
        if (Shadow.Unit != 0) { GL.glActiveTexture(GL.TEXTURE0); Shadow.Unit = 0; }
        return true;
    }

    /// The program in use keeps its constants: sent only when they differ from what it has.
    static unsafe void Send(int loc, float[] buf, int count, ref float[]? sent) {
        var now = buf.AsSpan(0, count * 4);
        if (sent != null && System.Runtime.InteropServices.MemoryMarshal.AsBytes(now).SequenceEqual(System.Runtime.InteropServices.MemoryMarshal.AsBytes(sent.AsSpan()))) return;
        sent ??= new float[count * 4];
        now.CopyTo(sent);
        fixed (float* p = buf) GL.glUniform4fv(loc, count, p);
    }

    static NTexture DefaultTexture(NShader sh, string name) {
        if (sh.Properties.TryGetValue(name, out var p)) {
            string d = p.def.Trim('"', ' ').Split('"')[0];
            if (p.def.Contains("\"black\"")) return Textures.Black;
            if (p.def.Contains("\"bump\"")) return Textures.Bump;
            if (p.def.Contains("\"gray\"") || p.def.Contains("\"grey\"")) return Textures.Grey;
        }
        return Textures.White;
    }

    [System.Runtime.InteropServices.DllImport("libGLESv3.so")] static extern void glUniform1f(int loc, float v);
    static void Uniform1f(int loc, float v) => glUniform1f(loc, v);

    // ---- camera rendering ----
    static readonly List<DrawItem> itemPool = new(), items = new();     // kept from frame to frame
    static int visibleLast;

    sealed class DrawItem { public NRenderer R = null!; public NMesh Mesh = null!; public int Sub; public NMaterial Mat = null!; public int Queue; public float Dist; public int Order; public int Seq; public Matrix4x4 Model; }

    // Field background layers at the same depth: the later one is drawn first, so the earlier one is
    // on top, as on the PSX (Cleyra's trunk drew its sky over the tree, GitHub #63).
    // FF9_TEST_LAYERTIES=1: in creation order, as before.
    static readonly bool OldLayerTies = Environment.GetEnvironmentVariable("FF9_TEST_LAYERTIES") == "1";
    static bool FieldLayer(NMaterial m) => !OldLayerTies && m.Shader is { IsFieldLayer: true };

    static readonly int SkipQueue = int.TryParse(Environment.GetEnvironmentVariable("FF9_SKIP_Q"), out var sq) ? sq : -1;
    static readonly int OnlyQueue = int.TryParse(Environment.GetEnvironmentVariable("FF9_ONLY_Q"), out var oq) ? oq : -1;
    static readonly string? SkipShader = Environment.GetEnvironmentVariable("FF9_SKIP_SHADER");
    static readonly string? SkipCamera = Environment.GetEnvironmentVariable("FF9_SKIP_CAMERA");   // "Name@depth" substring
    public static readonly bool DumpGlsl = Environment.GetEnvironmentVariable("FF9_DUMP_GLSL") != null;
    public static readonly int DrawLogFrame = int.TryParse(Environment.GetEnvironmentVariable("FF9_DRAWLOG") ?? Environment.GetEnvironmentVariable("FF9_TRACE_DRAWLOG"), out var f) ? f : -1;

    static readonly bool NoCull = Environment.GetEnvironmentVariable("FF9_NO_CULL") != null;
    static int culled;
    public static int LastCulled;

    /// All of the mesh's bounds outside one clip plane (in clip space: x < -w, x > w, y < -w, y > w,
    /// z < -w (GL near), z > w (far)): the corner furthest inside decides, the centre's distance plus
    /// the extents' shares of it.
    static bool Outside(NMesh mesh, Matrix4x4 model, Matrix4x4 viewProj) {
        var b = mesh.Bounds;
        Vector3 c = b.center, e = b.extents;
        if (e.x == 0 && e.y == 0 && e.z == 0) return false;
        var m = M.Mul(viewProj, model);
        float wx = m.m30, wy = m.m31, wz = m.m32, w = wx * c.x + wy * c.y + wz * c.z + m.m33;
        static float Reach(float x, float y, float z, Vector3 e) => Math.Abs(x) * e.x + Math.Abs(y) * e.y + Math.Abs(z) * e.z;
        float d = m.m00 * c.x + m.m01 * c.y + m.m02 * c.z + m.m03;
        if (w + d + Reach(wx + m.m00, wy + m.m01, wz + m.m02, e) < 0 || w - d + Reach(wx - m.m00, wy - m.m01, wz - m.m02, e) < 0) return true;
        d = m.m10 * c.x + m.m11 * c.y + m.m12 * c.z + m.m13;
        if (w + d + Reach(wx + m.m10, wy + m.m11, wz + m.m12, e) < 0 || w - d + Reach(wx - m.m10, wy - m.m11, wz - m.m12, e) < 0) return true;
        d = m.m20 * c.x + m.m21 * c.y + m.m22 * c.z + m.m23;
        return w + d + Reach(wx + m.m20, wy + m.m21, wz + m.m22, e) < 0 || w - d + Reach(wx - m.m20, wy - m.m21, wz - m.m22, e) < 0;
    }

    public static long ProfBind, ProfDraw, ProfGather, ProfMesh;
    // DrawMeshNow (Material.SetPass + Graphics.DrawMeshNow, GL immediate mode): bind, mesh upload, draw, calls
    public static long ProfNowBind, ProfNowUpload, ProfNowDraw, ProfNowCalls, ProfNowVerts;
    static int epoch;
    static int drawCount;
    public static int LastDrawCount;

    static readonly bool clearFrame = Environment.GetEnvironmentVariable("FF9_TEST_NO_FRAME_CLEAR") == null;

    public static void RenderFrame() {
        if (!Device.Ready) return;
        LastDrawCount = drawCount; drawCount = 0;
        LastCulled = culled; culled = 0;
        var cams = Cameras.Live.Where(c => c.Enabled && c.GameObject.ActiveInHierarchy).OrderBy(c => c.Target != null ? 0 : 1).ThenBy(c => c.Depth).ToList();
        RenderTargets.Set(null);
        // The whole screen starts black (GitHub #23). Cameras clear only their own rect, and on a
        // screen squarer than the picture (a Galaxy Fold's inner one) the field and battle cameras
        // leave bars above and below that only the UI Camera (clear Depth) covers. The battle
        // swirl's Blit fills the whole screen, and what it left in the bars stayed there through
        // the battle's loading: an Android back buffer keeps whatever it last held. A full clear
        // first also spares a tiled GPU loading the old frame.
        if (cams.Count == 0 || clearFrame) {
            GL.glDisable(GL.SCISSOR_TEST);
            GL.glColorMask(1, 1, 1, 1); GL.glDepthMask(1); GL.glStencilMask(0xFF);
            GL.glClearColor(0, 0, 0, 1);
            GL.glClear(GL.COLOR_BUFFER_BIT | GL.DEPTH_BUFFER_BIT | GL.STENCIL_BUFFER_BIT);
        }
        if (probePending) { RenderProbe(); RenderTargets.Set(null); }
        foreach (var c in cams) {
            if (SkipCamera != null && $"{c.GameObject.Name}@{c.Depth}" .Contains(SkipCamera)) continue;
            RenderCamera(c, null, null);
            if (envPending && c.Target == null && c.GameObject.Name == "Battle Camera") CaptureEnvironment(DrawnRect(c, null));
        }
        if (traceFx && fxThisFrame && !fxShots) {
            Log.Info("fx: cameras " + string.Join(", ", cams.Select(c => $"'{c.GameObject.Name}' depth {c.Depth} clear {c.ClearFlags} target {(c.Target != null ? "rt" : "screen")} rect {c.PixelRect}")));
            TraceScreen("after cameras");
        }
        Canvases.RenderOverlay();
        if (traceFx && fxThisFrame && !fxShots) TraceScreen("after overlay");
        Gui.OnGUI();
        if (traceFx && fxThisFrame) { if (fxShots) Device.Screenshot(System.IO.Path.Combine(Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR") ?? ".", "..", $"fx_{Core.Clock.Frame}.png")); else TraceScreen("after OnGUI"); }
        fxThisFrame = false;
        RenderTargets.Set(null);
        if (Crt.On) Crt.FrameDrawn(PictureRect(cams));
    }

    /// The game's picture on the screen (GitHub #74, for the CRT filter's lines and curve): the
    /// smallest drawn rect, of the cameras drawing to the screen (or to a texture the size of the
    /// screen, as the world map's), that covers at least half its width and height. The UI
    /// camera's whole screen when there is none.
    static Rect PictureRect(List<NCamera> cams) {
        int w = Device.Width, h = Device.Height;
        var best = new Rect(0, 0, w, h);
        foreach (var c in cams) {
            var target = c.Target != null ? Textures.Of(c.Target) as NRenderTexture : null;
            if (c.Target != null && (target == null || target.Width != w || target.Height != h)) continue;
            var r = DrawnRect(c, target);
            if (r.width < w * 0.5f || r.height < h * 0.5f) continue;
            if (r.width * r.height < best.width * best.height) best = r;
        }
        return best;
    }

    /// For passes outside the camera loop (the CRT filter): GL state changed behind the state cache.
    public static void ResetState() => Shadow.Reset();

    // Memoria's battle Realism and Toon shaders (PSX/BattleMap_StatusEffect_RealLighting/_Toon, GitHub
    // #101) take all their ambient from Unity's spherical harmonics (unity_SHA*, Realism also SHB*/SHC).
    // On the PC, HonoluluBattleMain.UpdateAmbientLight renders a reflection probe of the battle scene from
    // a fixed point (632, 500, -1560; 128 pixels a face, all layers, cleared to black, near 0.3, far 1000),
    // makes it the skybox (PSX/Skybox_Cubemap: cubemap x _Tint 0.5 x 4.5947938 x _Exposure), sets
    // ambientMode Skybox with intensity 1.5 (Toon 0.8) and calls DynamicGI.UpdateEnvironment, so Unity's
    // ambient becomes that cube's spherical harmonics (L0 to L2) scaled so. The probe is rendered here the
    // same way (RenderProbe, GitHub #104): the same light whatever the battle camera looks at, brighter
    // from where the scene is bright (the sky above), darker from below. Until then, and outside a
    // battle, these shaders kept 0: only their fixed direct light, so the characters went dark.
    // Without a probe (or FF9_TEST_ENV_SCREEN=1) the average colour of the battle camera's own picture,
    // once faded in, stands in for L0 as in 1.0.37 to 1.0.43.
    public static bool EnvAmbientSet;
    /// unity_SHAr, SHAg, SHAb, SHBr, SHBg, SHBb, SHC for the battle shaders.
    public static readonly Vector4[] EnvSH = new Vector4[7];
    static bool envPending;
    static float envScale, envPrev;
    static int envFrames;
    static readonly bool traceEnv = Environment.GetEnvironmentVariable("FF9_TRACE_ENV") != null;
    static readonly bool envScreen = Environment.GetEnvironmentVariable("FF9_TEST_ENV_SCREEN") == "1";

    public static void RequestEnvironment(float scale) {
        envPending = true; envScale = scale; envPrev = -1; envFrames = 0; envSteady = 0;
        if (traceEnv) Log.Info($"env: requested, scale {scale:F3}");
    }

    public static void ClearEnvironment() { envPending = false; EnvAmbientSet = false; probePending = false; probeAt = null; ProbeSH = null; }

    static void SetFlatAmbient(float r, float g, float b) {
        Array.Clear(EnvSH);
        EnvSH[0] = new Vector4(0, 0, 0, r); EnvSH[1] = new Vector4(0, 0, 0, g); EnvSH[2] = new Vector4(0, 0, 0, b);
        EnvSH[6] = new Vector4(0, 0, 0, 1);
        EnvAmbientSet = true;
    }

    // ---- the reflection probe (ReflectionProbe.RenderProbe) ----
    static NGameObject? probeAt;
    static bool probePending;
    /// The last probe's spherical harmonics as Unity's shader constants (EnvSH's order), before the
    /// skybox's scale; null until it is rendered.
    public static Vector4[]? ProbeSH;
    /// The probe asked for and not drawn yet: its texture is "Black" until then, which
    /// UpdateAmbientLight waits out a frame at a time, as on the PC.
    public static bool ProbeWaiting => probePending;

    public static void RequestProbe(NGameObject at) {
        if (envScreen) return;
        probeAt = at; probePending = true; ProbeSH = null;
    }

    /// DynamicGI.UpdateEnvironment with the probe's cube as the skybox: Unity's ambient is the cube's
    /// L2 spherical harmonics times the skybox's scale. False without a probe.
    public static bool SetProbeEnvironment(float scale) {
        if (ProbeSH is not { } sh) return false;
        for (int i = 0; i < 6; i++) EnvSH[i] = sh[i] * scale;
        EnvSH[6] = new Vector4(sh[6].x * scale, sh[6].y * scale, sh[6].z * scale, 1);
        EnvAmbientSet = true; envPending = false;
        Log.Info($"env: battle ambient (probe) L0 {EnvSH[0].w:F3} {EnvSH[1].w:F3} {EnvSH[2].w:F3}, up {EnvSH[0].y:F3} {EnvSH[1].y:F3} {EnvSH[2].y:F3}");
        return true;
    }

    // The six faces, each looking along F with U up (right = U x F, as a Unity camera's axes).
    static readonly (Vector3 F, Vector3 U)[] probeFaces = {
        (new(1, 0, 0), new(0, 1, 0)), (new(-1, 0, 0), new(0, 1, 0)), (new(0, 1, 0), new(0, 0, -1)),
        (new(0, -1, 0), new(0, 0, 1)), (new(0, 0, 1), new(0, 1, 0)), (new(0, 0, -1), new(0, 1, 0)) };

    static unsafe void RenderProbe() {
        probePending = false;
        var go = probeAt; probeAt = null;
        if (go == null || go.Managed == null) return;
        const int res = 128;
        var rt = TextureIcalls.Temporary(res, res, 24);
        try {
            var nrt = (NRenderTexture)Textures.Of(rt);
            var cam = new NCamera {
                GameObject = go, Name = go.Name, ClearFlags = CameraClearFlags.SolidColor, Background = new Color(0, 0, 0, 1),
                CullingMask = -1, Target = rt, Near = 0.3f, Far = 1000, Fov = 90,
            };
            cam.CustomProj = Icalls.MathIcallsPublic.Perspective(90, 1, cam.Near, cam.Far);
            var pos = go.Transform.Position;
            var px = new byte[res * res * 4];
            var L = new double[3, 9];
            var Y = new double[9];
            double wsum = 0;
            for (int f = 0; f < 6; f++) {
                var (F, U) = probeFaces[f];
                var R = new Vector3(U.y * F.z - U.z * F.y, U.z * F.x - U.x * F.z, U.x * F.y - U.y * F.x);
                var v = M.Identity;
                v.m00 = R.x; v.m01 = R.y; v.m02 = R.z; v.m03 = -(R.x * pos.x + R.y * pos.y + R.z * pos.z);
                v.m10 = U.x; v.m11 = U.y; v.m12 = U.z; v.m13 = -(U.x * pos.x + U.y * pos.y + U.z * pos.z);
                v.m20 = -F.x; v.m21 = -F.y; v.m22 = -F.z; v.m23 = F.x * pos.x + F.y * pos.y + F.z * pos.z;
                cam.CustomView = v;
                RenderCameraOnce(cam, null, null);
                GL.glBindFramebuffer(GL.FRAMEBUFFER, nrt.Fbo);
                GL.glPixelStorei(GL.PACK_ALIGNMENT, 1);
                fixed (byte* p = px) GL.glReadPixels(0, 0, res, res, GL.RGBA, GL.UNSIGNED_BYTE, p);
                if (traceEnv) Png.Write(System.IO.Path.Combine(Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR") ?? ".", "..", $"probe_{f}.png"), px, res, res, flipY: true);
                // each texel's direction and solid angle (row 0 is the bottom: no flip into a texture)
                for (int y = 0; y < res; y++) {
                    double b = 2 * (y + 0.5) / res - 1;
                    for (int x = 0; x < res; x++) {
                        double a = 2 * (x + 0.5) / res - 1;
                        double dx = F.x + a * R.x + b * U.x, dy = F.y + a * R.y + b * U.y, dz = F.z + a * R.z + b * U.z;
                        double len = Math.Sqrt(1 + a * a + b * b);
                        double w = 4.0 / (res * res) / (len * len * len);
                        dx /= len; dy /= len; dz /= len;
                        Y[0] = 0.282095; Y[1] = 0.488603 * dy; Y[2] = 0.488603 * dz; Y[3] = 0.488603 * dx;
                        Y[4] = 1.092548 * dx * dy; Y[5] = 1.092548 * dy * dz; Y[6] = 0.315392 * (3 * dz * dz - 1);
                        Y[7] = 1.092548 * dx * dz; Y[8] = 0.546274 * (dx * dx - dy * dy);
                        int o = (y * res + x) * 4;
                        for (int c = 0; c < 3; c++) {
                            double col = px[o + c] / 255.0 * w;
                            if (col == 0) continue;
                            for (int i = 0; i < 9; i++) L[c, i] += col * Y[i];
                        }
                        wsum += w;
                    }
                }
            }
            // irradiance / pi, as Unity's ambient: the cosine lobe's 1, 2/3, 1/4 per band, times each basis
            // function's constant, packed as unity_SHA* (L1 and L0 - the L2 z^2 part), SHB* and SHC
            double norm = 4 * Math.PI / wsum;
            var sh = new Vector4[7];
            var c8 = new double[3];
            for (int c = 0; c < 3; c++) {
                double a0 = 0.282095 * L[c, 0] * norm;
                double a1 = 2.0 / 3 * 0.488603 * L[c, 1] * norm, a2 = 2.0 / 3 * 0.488603 * L[c, 2] * norm, a3 = 2.0 / 3 * 0.488603 * L[c, 3] * norm;
                double a4 = 0.25 * 1.092548 * L[c, 4] * norm, a5 = 0.25 * 1.092548 * L[c, 5] * norm, a6 = 0.25 * 0.315392 * L[c, 6] * norm;
                double a7 = 0.25 * 1.092548 * L[c, 7] * norm;
                c8[c] = 0.25 * 0.546274 * L[c, 8] * norm;
                sh[c] = new Vector4((float)a3, (float)a1, (float)a2, (float)(a0 - a6));
                sh[3 + c] = new Vector4((float)a4, (float)a5, (float)(3 * a6), (float)a7);
            }
            sh[6] = new Vector4((float)c8[0], (float)c8[1], (float)c8[2], 1);
            ProbeSH = sh;
            Log.Info($"env: probe at {pos.x:F0} {pos.y:F0} {pos.z:F0}: L0 {sh[0].w:F3} {sh[1].w:F3} {sh[2].w:F3}, up {sh[0].y:F3} {sh[1].y:F3} {sh[2].y:F3}");
        } catch (Exception e) {
            Log.Exception(e, "reflection probe");
            ProbeSH = null;
        } finally {
            TextureIcalls.ReleaseTemp(rt);
        }
    }


    static unsafe void CaptureEnvironment(Rect at) {
        if (++envFrames % 6 != 0) return;
        int x0 = Math.Max(0, (int)at.x), y0 = Math.Max(0, (int)at.y);
        int w = Math.Min(Device.Width - x0, (int)at.width), h = Math.Min(Device.Height - y0, (int)at.height);
        if (w < 8 || h < 8) return;
        var px = new byte[w * h * 4];
        GL.glBindFramebuffer(GL.FRAMEBUFFER, 0);
        GL.glPixelStorei(GL.PACK_ALIGNMENT, 1);
        fixed (byte* p = px) GL.glReadPixels(x0, y0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, p);
        GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
        long r = 0, g = 0, b = 0, n = 0;
        for (int i = 0; i < px.Length; i += 4 * 3) { r += px[i]; g += px[i + 1]; b += px[i + 2]; n++; }
        if (n == 0) return;
        float mr = r / (255f * n), mg = g / (255f * n), mb = b / (255f * n), lum = 0.2126f * mr + 0.7152f * mg + 0.0722f * mb;
        // The battle fades in from black: wait for a lit picture that has stopped brightening, three samples
        // (12 frames) within 3% of each other (at most ~6 s). The old test (lit above 0.03, within 0.01 of the
        // last) took the first dim frames of a slow fade: an ambient of 0.09 and dark characters (#104).
        bool steady = envPrev >= 0 && MathF.Abs(lum - envPrev) <= Math.Max(0.003f, 0.03f * lum);
        envSteady = steady ? envSteady + 1 : 0;
        bool settled = lum > 0.03f && envSteady >= 2;
        if (traceEnv) Log.Info($"env: frame {envFrames} rect {x0},{y0} {w}x{h} mean {mr:F3} {mg:F3} {mb:F3} lum {lum:F3}{(settled ? " (taken)" : "")}");
        envPrev = lum;
        if (!settled && envFrames < 360) return;
        if (lum <= 0.03f) { envPending = false; return; }
        SetFlatAmbient(mr * envScale, mg * envScale, mb * envScale);
        envPending = false;
        Log.Info($"env: battle ambient (screen) {mr * envScale:F3} {mg * envScale:F3} {mb * envScale:F3}");
    }
    static int envSteady;

    static bool fxThisFrame;
    static unsafe void TraceScreen(string when) {
        int w = Device.Width, h = Device.Height;
        var px = new byte[w * h * 4];
        GL.glBindFramebuffer(GL.FRAMEBUFFER, 0);
        GL.glPixelStorei(GL.PACK_ALIGNMENT, 1);
        fixed (byte* p = px) GL.glReadPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, p);
        long sum = 0; for (int i = 0; i < px.Length; i += 4) sum += px[i] + px[i + 1] + px[i + 2];
        GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
        Log.Info($"fx: screen {when}={sum / Math.Max(1, px.Length / 4 * 3)}");
    }

    static void SendToCamera(NCamera c, string message) {
        foreach (var comp in c.GameObject.Components.ToArray())
            if (comp is NMonoBehaviour mb && mb.Enabled && mb.Managed != null && mb.Methods is { } ms) {
                var mi = message switch { "OnPreCull" => ms.OnPreCull, "OnPreRender" => ms.OnPreRender, "OnPostRender" => ms.OnPostRender, _ => ScriptMethods.Find(mb.Managed.GetType(), message) };
                if (mi != null) ScriptMethods.Call(mb, mi);
            }
    }

    static readonly bool traceFx = Environment.GetEnvironmentVariable("FF9_TRACE_FX") != null, fxShots = Environment.GetEnvironmentVariable("FF9_TRACE_FX") == "shots";

    /// FF9_TRACE_FX: average brightness of the swirl's textures (the screen it captured, its own
    /// render textures) and of the camera's picture, to see where black comes from.
    static unsafe void TraceFx(RenderTexture src) {
        static string Mean(NRenderTexture rt) {
            if (!rt.Created) return "not created";
            var px = new byte[rt.Width * rt.Height * 4];
            GL.glBindFramebuffer(GL.FRAMEBUFFER, rt.Fbo);
            GL.glPixelStorei(GL.PACK_ALIGNMENT, 1);
            fixed (byte* p = px) GL.glReadPixels(0, 0, rt.Width, rt.Height, GL.RGBA, GL.UNSIGNED_BYTE, p);
            long sum = 0; for (int i = 0; i < px.Length; i += 4) sum += px[i] + px[i + 1] + px[i + 2];
            return $"{sum / Math.Max(1, px.Length / 4 * 3)}";
        }
        var sb = new StringBuilder($"fx: dt {Core.Clock.Delta:F3}");
        var bs = Core.Player.Behaviours.FirstOrDefault(b => b.Managed?.GetType().Name == "BattleSwirl")?.Managed;
        var rush = bs?.GetType().GetField("_rush", System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic)?.GetValue(bs);
        if (rush != null) sb.Append($" seq {rush.GetType().GetField("_rushSeq", System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic)?.GetValue(rush)}");
        foreach (var b in Core.Player.Behaviours.ToList())
            if (b.Managed is { } w && b.GameObject.ActiveInHierarchy && w.GetType().GetProperty("color") is { } cp && w.GetType().Name is "UISprite" or "UITexture") {
                for (var pt = b.GameObject.Transform; pt != null; pt = pt.Parent)
                    if (pt.GameObject.Name == "Event Fader Panel") { sb.Append($" fader '{b.GameObject.Name}' color {cp.GetValue(w)} enabled {b.Enabled}"); break; }
            }
        var sdT = typeof(FF9StateSystem).Assembly.GetType("Assets.Scripts.Common.SceneDirector");
        const System.Reflection.BindingFlags SF = System.Reflection.BindingFlags.Static | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.Public;
        if (sdT != null) sb.Append($" fadeMode {sdT.GetField("fadeMode", SF)?.GetValue(null)} target {sdT.GetField("_targetColor", SF)?.GetValue(null)} prev {sdT.GetField("_prevColor", SF)?.GetValue(null)} cur {sdT.GetField("_curFrame", SF)?.GetValue(null)}/{sdT.GetField("_targetFrame", SF)?.GetValue(null)} abr [{string.Join(";", (sdT.GetField("abrColor", SF)?.GetValue(null) as UnityEngine.Color32[] ?? Array.Empty<UnityEngine.Color32>()).Select(c => c.ToString()))}]");
        if (Textures.OfOrNull(src) is NRenderTexture s0) sb.Append($" camera {s0.Width}x{s0.Height}={Mean(s0)}");
        foreach (var o in Registry.All.ToList())
            if (o is NRenderTexture rt && rt.Name.StartsWith("Rush_RT_")) sb.Append($" {rt.Name}={Mean(rt)}");
        var res = typeof(FF9StateSystem).Assembly.GetType("SFX_Rush")?.GetField("_result", System.Reflection.BindingFlags.Static | System.Reflection.BindingFlags.NonPublic)?.GetValue(null) as Texture;
        if (Textures.OfOrNull(res) is { Pixels: { } rp } r) {
            long sum = 0; for (int i = 0; i < rp.Length; i += 4) sum += rp[i] + rp[i + 1] + rp[i + 2];
            sb.Append($" captured {r.Width}x{r.Height}={sum / Math.Max(1, rp.Length / 4 * 3)}");
        }
        {
            int w = Device.Width, h = Device.Height;
            var px = new byte[w * h * 4];
            GL.glBindFramebuffer(GL.FRAMEBUFFER, 0);
            GL.glPixelStorei(GL.PACK_ALIGNMENT, 1);
            fixed (byte* p = px) GL.glReadPixels(0, 0, w, h, GL.RGBA, GL.UNSIGNED_BYTE, p);
            long sum = 0; for (int i = 0; i < px.Length; i += 4) sum += px[i] + px[i + 1] + px[i + 2];
            sb.Append($" screen={sum / Math.Max(1, px.Length / 4 * 3)}");
        }
        GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
        Log.Info(sb.ToString());
    }

    /// A camera's image effects: its scripts' OnRenderImage(source, destination), in their order.
    static List<(Core.NMonoBehaviour mb, System.Reflection.MethodInfo mi)> ImageEffects(NCamera c) {
        var l = new List<(Core.NMonoBehaviour, System.Reflection.MethodInfo)>();
        foreach (var comp in c.GameObject.Components)
            if (comp is Core.NMonoBehaviour mb && mb.Enabled && mb.Managed != null && OnRenderImageOf(mb.Managed.GetType()) is { } mi) l.Add((mb, mi));
        return l;
    }

    static readonly Dictionary<Type, System.Reflection.MethodInfo?> onRenderImage = new();
    static System.Reflection.MethodInfo? OnRenderImageOf(Type type) {
        if (onRenderImage.TryGetValue(type, out var found)) return found;
        System.Reflection.MethodInfo? r = null;
        for (var t = type; t != null && t != typeof(UnityEngine.MonoBehaviour) && r == null; t = t.BaseType) {
            var mi = t.GetMethod("OnRenderImage", System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.NonPublic | System.Reflection.BindingFlags.DeclaredOnly);
            if (mi != null && mi.GetParameters().Length == 2) r = mi;
        }
        return onRenderImage[type] = r;
    }

    public static void RenderCamera(NCamera cam, UnityEngine.Shader? replacement, string? replacementTag) {
        // OnRenderImage, as Unity: the camera draws into a temporary texture, which its image
        // effects pass on, the last into the camera's own target (the screen when it has none).
        // The battle swirl (BattleSwirl on SwirlScene's camera) is drawn this way: without it the
        // screen stayed black (GitHub issue 24).
        var fx = replacement == null ? ImageEffects(cam) : null;
        if (fx is { Count: > 0 }) {
            Log.Once("fx" + cam.GameObject.Name, $"camera '{cam.GameObject.Name}': image effects {string.Join(", ", fx.Select(f => f.mi.DeclaringType?.Name))}");
            var camTarget = cam.Target;
            int w = camTarget != null ? Textures.Of(camTarget).Width : Device.Width, h = camTarget != null ? Textures.Of(camTarget).Height : Device.Height;
            // A camera drawing to a part of the screen (the 16:9 picture on a squarer screen, a
            // Galaxy Fold's inner one): as in Unity its effects get a picture the size of that part,
            // and the last one draws into it, not over the whole screen. Without this the battle
            // swirl spread its picture over the black bars above and below, where the fade to black
            // doesn't reach (GitHub #23). Not for effects into a texture or a camera stretched to the full screen.
            var part = camTarget == null && replacement == null ? DrawnRect(cam, null) : (Rect?)null;
            var viewport = cam.ViewportRect;
            if (part is { } pr0 && (pr0.width < w - 0.5f || pr0.height < h - 0.5f) && !shareFullScreen) { w = Math.Max(1, (int)pr0.width); h = Math.Max(1, (int)pr0.height); }
            else part = null;
            var src = TextureIcalls.Temporary(w, h, 24);
            // A camera that doesn't clear the colour draws over what the cameras before it drew,
            // and Unity gives its image effects that picture: the target's contents are copied
            // into the temporary texture first. Without the copy the battle camera (clear Depth,
            // PostBlur) drew over the pooled texture's last frame wherever the battle scene draws
            // nothing (a doorway, above the walls), and moving things left trails there that
            // stayed: the smeared doors and spell effects of GitHub issues 33 and 38.
            if (cam.ClearFlags != CameraClearFlags.Skybox && cam.ClearFlags != CameraClearFlags.SolidColor)
                CopyColour(camTarget != null ? Textures.Of(camTarget) as NRenderTexture : null, (NRenderTexture)Textures.Of(src), w, h,
                           part is { } pc ? (int)pc.x : 0, part is { } pc2 ? (int)pc2.y : 0);
            if (part is { } pp) { cam.ScriptRect = Cameras.OnScreen(cam); RenderTargets.PartOrigin = new Vector2(pp.x, pp.y); }
            cam.Target = src;
            if (part != null) cam.ViewportRect = new Rect(0, 0, 1, 1);   // the whole texture is its part
            RenderTargets.CameraTarget = Textures.Of(src) as NRenderTexture;
            try { RenderCameraOnce(cam, replacement, replacementTag); }
            finally { cam.Target = camTarget; cam.ViewportRect = viewport; cam.ScriptRect = null; RenderTargets.CameraTarget = null; RenderTargets.PartOrigin = null; }
            var temps = new List<RenderTexture> { src };
            for (int i = 0; i < fx.Count; i++) {
                RenderTexture? dest = i == fx.Count - 1 ? camTarget : TextureIcalls.Temporary(w, h, 0);
                if (dest != null && i < fx.Count - 1) temps.Add(dest);
                if (dest == null) RenderTargets.ScreenRect = part;
                try { fx[i].mi.Invoke(fx[i].mb.Managed, new object?[] { src, dest }); }
                catch (System.Reflection.TargetInvocationException e) { Log.Exception(e.InnerException ?? e, $"{fx[i].mi.DeclaringType?.Name}.OnRenderImage"); }
                finally { RenderTargets.ScreenRect = null; }
                if (dest != null) src = dest;
            }
            if (traceFx) { if (!fxShots) TraceFx(temps[0]); fxThisFrame = true; }
            foreach (var t in temps) TextureIcalls.ReleaseTemp(t);
            RenderTargets.Set(camTarget != null ? Textures.Of(camTarget) as NRenderTexture : null);
            return;
        }
        RenderCameraOnce(cam, replacement, replacementTag);
    }

    /// FF9_TEST_FX_FULLSCREEN=1: image effects over the whole screen as before 0.1.60 (A/B for GitHub #23).
    static readonly bool shareFullScreen = Environment.GetEnvironmentVariable("FF9_TEST_FX_FULLSCREEN") == "1";

    /// Copies a target's colour (null: the screen) from (x, y) into a render texture of w x h.
    static void CopyColour(NRenderTexture? from, NRenderTexture to, int w, int h, int x = 0, int y = 0) {
        if (!Device.Ready) return;
        from?.Create();
        to.Create();
        GL.glDisable(GL.SCISSOR_TEST);
        GL.glColorMask(1, 1, 1, 1);
        GL.glBindFramebuffer(GL.READ_FRAMEBUFFER, from?.Fbo ?? 0);
        GL.glBindFramebuffer(GL.DRAW_FRAMEBUFFER, to.Fbo);
        GL.glBlitFramebuffer(x, y, x + w, y + h, 0, 0, w, h, GL.COLOR_BUFFER_BIT, GL.NEAREST);
        GL.glBindFramebuffer(GL.FRAMEBUFFER, RenderTargets.CurrentFbo);
    }

    // Settings > Picture > Stretch (FF9_STRETCH 1 or 2; GitHub issues 4 and 32). Memoria draws the
    // fields in NarrowMapList (backgrounds 320 pixels wide) and, without widescreen, everything 4:3,
    // by narrowing the camera's viewport (PSXCameraAspect sets Camera.rect), with black at the sides.
    // Stretched, such a camera draws across the whole width: its projection stays the narrow one
    // (Aspect comes from its rect), so the picture is widened, not shown further to the sides. Only
    // a full-height camera at least half the width: a small inset view (a mini map) keeps its rect.
    static readonly bool stretchNarrow = Environment.GetEnvironmentVariable("FF9_STRETCH") is "1" or "2";
    static bool StretchNarrow(NCamera cam) {
        if (!stretchNarrow) return false;
        var r = cam.ViewportRect;
        return r.x > 0.001f && r.width < 0.999f && r.width >= 0.5f && r.y <= 0.01f && r.height >= 0.99f;
    }
    // Stretch everything (FF9_STRETCH 2) on a screen taller than 4:3 (GitHub issue 50: the Retroid
    // Pocket Classic's 1240x1080): the 4:3 picture is then a full-width camera with black above and
    // below, so it is stretched up and down to the screen's height the same way (also when the camera
    // draws into a texture the size of the screen, as the world map's does).
    static readonly bool stretchShort = Environment.GetEnvironmentVariable("FF9_STRETCH") is "2";
    static bool StretchShort(NCamera cam) {
        if (!stretchShort) return false;
        var r = cam.ViewportRect;
        return r.y > 0.001f && r.height < 0.999f && r.height >= 0.5f && r.x <= 0.01f && r.width >= 0.99f;
    }
    // The UI (menus, dialogs, the pause dim, fades) has its own canvas, 1600x1100, which the game
    // fits to the screen's width on screens squarer than that, centred, while its camera covers the
    // whole screen: so with the picture stretched the menus kept bars above and below (GitHub issue
    // 50, 0.1.41; measured 852 of 1080 pixels at 1240x1080). That band is stretched to the full height.
    static Matrix4x4 StretchUi(Matrix4x4 p, int w, int h) {
        float band = w * 1100f / 1600f / h;                 // the canvas's share of the height
        if (band >= 0.999f || band < 0.5f) return p;
        var s = M.Identity;
        s.m11 = 1 / band;                                   // centred: only a scale in clip space
        return M.Mul(s, p);
    }
    static readonly bool traceRects = Environment.GetEnvironmentVariable("FF9_TRACE_CAMRECT") == "1";
    static readonly HashSet<string> tracedRects = new();

    /// Where a camera draws in its target: its pixel rect, widened or heightened by the Stretch settings.
    static Rect DrawnRect(NCamera cam, NRenderTexture? target) {
        var pr = cam.PixelRect;
        if (target == null && StretchNarrow(cam)) pr = new Rect(0, pr.y, cam.TargetW, pr.height);
        else if ((target == null || target.Width == Device.Width && target.Height == Device.Height) && StretchShort(cam))
            pr = new Rect(pr.x, 0, pr.width, cam.TargetH);   // the world map draws into a screen-sized texture first
        return pr;
    }

    static void RenderCameraOnce(NCamera cam, UnityEngine.Shader? replacement, string? replacementTag) {
        Camera = cam;
        Cameras.Current = cam;
        SendToCamera(cam, "OnPreCull");
        var target = cam.Target != null ? Textures.Of(cam.Target) as NRenderTexture : null;
        RenderTargets.Set(target);
        var pr = DrawnRect(cam, target);
        if (traceRects && tracedRects.Add($"{cam.GameObject.Name} {cam.ViewportRect} {target?.Width}"))
            Log.Info($"camrect: {cam.GameObject.Name} rect {cam.ViewportRect} drawn {pr} of {cam.TargetW}x{cam.TargetH}{(target != null ? " (texture)" : "")}{(cam.Orthographic ? $" ortho {cam.OrthoSize}" : "")} depth {cam.Depth}");
        GL.glViewport((int)pr.x, (int)pr.y, (int)pr.width, (int)pr.height);
        GL.glEnable(GL.SCISSOR_TEST);
        GL.glScissor((int)pr.x, (int)pr.y, (int)pr.width, (int)pr.height);
        GL.glDepthMask(1);
        GL.glColorMask(1, 1, 1, 1);
        GL.glStencilMask(0xFF);
        switch (cam.ClearFlags) {
            case CameraClearFlags.Skybox:
            case CameraClearFlags.SolidColor:
                GL.glClearColor(cam.Background.r, cam.Background.g, cam.Background.b, cam.Background.a);
                GL.glClear(GL.COLOR_BUFFER_BIT | GL.DEPTH_BUFFER_BIT | GL.STENCIL_BUFFER_BIT);
                break;
            case CameraClearFlags.Depth:
                GL.glClear(GL.DEPTH_BUFFER_BIT | GL.STENCIL_BUFFER_BIT);
                break;
        }
        GL.glDisable(GL.SCISSOR_TEST);
        View = cam.View;
        Proj = cam.Projection;
        if (stretchShort && target == null && cam.GameObject.Name == "UI Camera") Proj = StretchUi(Proj, cam.TargetW, cam.TargetH);
        Model = M.Identity;
        CameraPos = cam.GameObject.Transform.Position;
        SendToCamera(cam, "OnPreRender");

        long g0 = System.Diagnostics.Stopwatch.GetTimestamp();
        var viewProj = M.Mul(Proj, View);
        if (epoch % 64 == 0) RendererComponents.All.RemoveAll(r => r.Managed == null || Registry.Get(r.Managed) != r);
        // the renderers this camera sees, then their scripts' OnWillRenderObject, as Unity calls it
        // before drawing them: NGUI's UIDrawCall sets a clipped panel's clip range and softness
        // there (without it the clip shaders got zeros and drew nothing)
        var visible = new List<(NRenderer r, NMesh mesh, Matrix4x4 model)>(visibleLast);
        NTransform.CacheEpoch = ++epoch == 0 ? ++epoch : epoch;
        foreach (var r in RendererComponents.All) {
            r.IsVisible = false;
            if (!r.Enabled || r.IsAsset || (cam.CullingMask & (1 << r.GameObject.Layer)) == 0) continue;
            if (!r.GameObject.ActiveInHierarchy || r.Managed == null || Registry.Get(r.Managed) != r) continue;
            var mesh = r.DrawMesh;
            if (mesh == null || mesh.Vertices.Length == 0) continue;
            // off the camera's view: skipped, as Unity culls by bounds (the world map's blocks
            // behind the camera were more than half its draws). Mesh renderers only; skinned and
            // particle renderers move their vertices and are drawn as before.
            var model = r.DrawMatrix;
            if (r is NMeshRenderer && !NoCull && Outside(mesh, model, viewProj)) { culled++; continue; }
            r.IsVisible = true;
            visible.Add((r, mesh, model));
        }
        NTransform.CacheEpoch = 0;
        foreach (var (r, _, _) in visible)
            foreach (var comp in r.GameObject.Components)
                if (comp is NMonoBehaviour mb && mb.Enabled && mb.Managed != null && mb.Methods?.OnWillRenderObject is { } will)
                    ScriptMethods.Call(mb, will);
        NTransform.CacheEpoch = ++epoch == 0 ? ++epoch : epoch;   // no script runs until the sort is done
        visibleLast = visible.Count;
        items.Clear();
        int seq = 0;
        foreach (var (r, mesh, model) in visible) {
            var pos = r.GameObject.Transform.Position;
            var vpos = M.MulPoint(View, pos);
            for (int i = 0; i < Math.Max(r.Materials.Length, 1); i++) {
                var mat = i < r.Materials.Length ? Materials.Of(r.Materials[i]) : null;
                if (mat == null) continue;
                int sub = Math.Min(i, mesh.SubMeshes.Count - 1);
                if (items.Count == itemPool.Count) itemPool.Add(new DrawItem());
                var d = itemPool[items.Count];
                d.R = r; d.Mesh = mesh; d.Sub = sub; d.Mat = mat; d.Queue = mat.RenderQueue; d.Dist = -vpos.z; d.Order = r.SortingOrder; d.Seq = FieldLayer(mat) ? -seq++ : seq++; d.Model = model;
                items.Add(d);
            }
        }
        items.Sort((a, b) => {
            int c = a.Queue.CompareTo(b.Queue);
            if (c != 0) return c;
            if (a.Queue <= 2500) { c = a.Dist.CompareTo(b.Dist); return c != 0 ? c : a.Seq.CompareTo(b.Seq); }
            c = a.Order.CompareTo(b.Order);
            if (c != 0) return c;
            c = b.Dist.CompareTo(a.Dist);
            return c != 0 ? c : a.Seq.CompareTo(b.Seq);
        });
        ProfGather += System.Diagnostics.Stopwatch.GetTimestamp() - g0;
        Shadow.Reset();
        var ctx = new DrawCtx { V = View, P = Proj };
        if (++stamps == 0) ++stamps;
        drawStamp = stamps;
        try { DrawItems(cam, items, ctx); }
        finally { drawStamp = 0; NTransform.CacheEpoch = 0; }
        SendToCamera(cam, "OnPostRender");
        Cameras.Current = null;
        Camera = null;
    }

    // Without Moguri a field's background is hundreds of 16-pixel tiles, each a renderer of its own:
    // 760 of the first room's 780 draws (GitHub #91). Tiles that follow each other with one material
    // go as one draw, placed in the world here; their shaders take the position, colour and UV only.
    // FF9_TEST_NOBATCH=1: each by itself, as before.
    static readonly bool noBatch = Environment.GetEnvironmentVariable("FF9_TEST_NOBATCH") == "1";
    static readonly List<NMesh> joinedMeshes = new();
    static int meshesUsed;

    static bool Tile(DrawItem it) => !noBatch && it.R is NMeshRenderer && it.R.Block == null && it.Mesh.Vertices.Length <= 16
        && it.Mesh.SubMeshes.Count == 1 && it.Mesh.SubMeshes[0].Topology == MeshTopology.Triangles
        && it.Mat.Shader is { IsFieldLayer: true, Supported: true } && SkipShader == null && OnlyQueue < 0 && it.Queue != SkipQueue;

    static void DrawTiles(List<DrawItem> items, int from, int to, DrawCtx ctx) {
        long m0 = System.Diagnostics.Stopwatch.GetTimestamp();
        NMesh.JoinStart();
        for (int i = from; i < to; i++) NMesh.Join(items[i].Mesh, items[i].Model);
        if (meshesUsed == joinedMeshes.Count) joinedMeshes.Add(new NMesh());
        var mesh = joinedMeshes[meshesUsed++];
        int count = mesh.JoinEnd();
        long b0 = System.Diagnostics.Stopwatch.GetTimestamp();
        ProfMesh += b0 - m0;
        ctx.Mat = items[from].Mat; ctx.Block = null; ctx.M = M.Identity;
        var sh = ctx.Mat.Shader!;
        foreach (var pass in sh.Passes) {
            if (!PassRuns(pass) || !BindPass(ctx.Mat, sh, pass, ctx)) continue;
            mesh.DrawJoined(count);
            drawCount++;
        }
        ProfBind += System.Diagnostics.Stopwatch.GetTimestamp() - b0;
    }

    /// Draws a camera's sorted renderers; no script runs meanwhile.
    static void DrawItems(NCamera cam, List<DrawItem> items, DrawCtx ctx) {
        bool log = DrawLogFrame == Clock.Frame;
        if (log && cam.Depth >= 2) foreach (var kv in Globals.Vectors) Log.Info($"  global {PropIds.Name(kv.Key)} = {kv.Value}");
        if (log && cam.Depth >= 2) foreach (var kv in Globals.Matrices) Log.Info($"  global matrix {PropIds.Name(kv.Key)} = {kv.Value.ToString().Replace("\n", " | ")}");
        if (log) Log.Info($"camera '{cam.GameObject.Name}' tag={cam.GameObject.Tag} enabled={cam.Enabled} depth={cam.Depth} mask={cam.CullingMask:x} ortho={cam.Orthographic} size={cam.OrthoSize} clear={cam.ClearFlags} bg={cam.Background} rect={cam.PixelRect} items={items.Count} near={cam.Near} far={cam.Far} fov={cam.Fov} customProj={cam.CustomProj != null} customView={cam.CustomView != null} pos={cam.GameObject.Transform.Position}");
        meshesUsed = 0;
        for (int at = 0; at < items.Count; at++) {
            var it = items[at];
            if (!log && Tile(it)) {
                int end = at + 1;
                while (end < items.Count && ReferenceEquals(items[end].Mat, it.Mat) && Tile(items[end])) end++;
                if (end - at > 1) { DrawTiles(items, at, end, ctx); at = end - 1; continue; }
            }
            if (log) {
                var mvp = M.Mul(Proj, M.Mul(View, it.R.DrawMatrix));
                var v0 = it.Mesh.Vertices[0];
                float cx = mvp.m00 * v0.x + mvp.m01 * v0.y + mvp.m02 * v0.z + mvp.m03, cy = mvp.m10 * v0.x + mvp.m11 * v0.y + mvp.m12 * v0.z + mvp.m13, cw = mvp.m30 * v0.x + mvp.m31 * v0.y + mvp.m32 * v0.z + mvp.m33;
                var tex = it.Mat.Textures.Values.FirstOrDefault();
                string path = it.R.GameObject.Name;
                for (var pt = it.R.GameObject.Transform.Parent; pt != null; pt = pt.Parent) path = pt.GameObject.Name + "/" + path;
                var c0 = it.Mesh.Colors != null && it.Mesh.Colors.Length > 0 ? it.Mesh.Colors[0] : new Color32(255, 255, 255, 255);
                Log.Info($"  draw '{path}' mesh#{it.Mesh.Id} col={c0} q={it.Queue} verts={it.Mesh.Vertices.Length} sub={it.Sub} idx={it.Mesh.SubMeshes[it.Sub].Indices.Length} shader='{it.Mat.Shader?.Name}' tex='{Registry.Get(tex)?.Name}' uv={(it.Mesh.UV != null && it.Mesh.UV.Length > 2 ? it.Mesh.UV[0] + "/" + it.Mesh.UV[2] : "none")} v0={v0} ndc=({cx / cw:F2},{cy / cw:F2}) w={cw:F2}");
            }
            var sh = it.Mat.Shader;
            if (sh == null || !sh.Supported) continue;
            if (SkipShader != null && sh.Name.Contains(SkipShader)) continue;
            if (OnlyQueue >= 0 && it.Queue != OnlyQueue) continue;
            if (it.Queue == SkipQueue) continue;
            long m0 = System.Diagnostics.Stopwatch.GetTimestamp();
            if (it.R is NSkinnedMeshRenderer sk) sk.Skin(); else it.Mesh.Upload();
            ProfMesh += System.Diagnostics.Stopwatch.GetTimestamp() - m0;
            ctx.Mat = it.Mat;
            ctx.Block = it.R.Block;
            ctx.M = it.R is NSkinnedMeshRenderer ? it.R.DrawMatrix : it.Model;   // skinning may change it
            if (it.R is NSpriteRenderer sr && Sprites.Of(sr.Sprite)?.Texture is { } stex) {
                ctx.Block ??= new NMaterialBlock();
                ctx.Block.Textures[PropIds.Id("_MainTex")] = stex;
            }
            foreach (var pass in sh.Passes) {
                if (!PassRuns(pass)) { if (log) Log.Info($"    pass '{pass.Name}' skipped (LightMode {pass.Tags.GetValueOrDefault("LightMode")})"); continue; }
                LogConsts = log;
                long b0 = System.Diagnostics.Stopwatch.GetTimestamp();
                bool bound = BindPass(it.Mat, sh, pass, ctx);
                long b1 = System.Diagnostics.Stopwatch.GetTimestamp();
                ProfBind += b1 - b0;
                LogConsts = false;
                if (!bound) { if (log) Log.Info("    pass bind failed"); continue; }
                it.Mesh.Draw(it.Sub);
                ProfDraw += System.Diagnostics.Stopwatch.GetTimestamp() - b1;
                drawCount++;
                if (log && it.R is NSkinnedMeshRenderer skr)
                    Log.Info($"    skinned v0={it.Mesh.SkinnedPosition(0)} v1={it.Mesh.SkinnedPosition(100)} bones={skr.Bones.Length} go={skr.GameObject.Transform.Position} scale={skr.GameObject.Transform.LossyScale}");
                if (log) {
                    var tx = Textures.OfOrNull(it.Mat.Textures.GetValueOrDefault(PropIds.Id("_MainTex")));
                    Log.Info($"    drawn: glerr={GL.glGetError():x} tex gl={tx?.GlTex} {tx?.Width}x{tx?.Height} fmt={tx?.Format} mips={tx?.MipCount} px={(tx?.Pixels != null)} blend={(pass.State.Blend == null ? "off" : string.Join("/", pass.State.Blend.Select(b => b.Resolve(it.Mat))))} cmask={pass.State.ColorMask} zt={pass.State.ZTest.Const} alpha={pass.State.AlphaTestFunc}");
                    if (it.Mat.Vectors.Count > 0 || it.Mat.Textures.Count > 0)
                        Log.Info("    mat#" + it.Mat.Id + " " + string.Join(" ", it.Mat.Vectors.Select(kv => $"{PropIds.Name(kv.Key)}={kv.Value}"))
                            + " tex:" + string.Join(",", it.Mat.Textures.Select(kv => $"{PropIds.Name(kv.Key)}={(kv.Value == null ? "null" : Textures.OfOrNull(kv.Value)?.Name)}"))
                            + " props:" + string.Join(",", sh.Properties.Select(kv => $"{kv.Key}[{kv.Value.type}]={kv.Value.def}")) + $" dflt={it.Mat.DefaultsApplied}" + (Globals.Vectors.TryGetValue(PropIds.Id("_Color"), out var gc) ? $" global_Color={gc}" : ""));
                }
            }
        }
    }

    // ---- Material.SetPass + GL immediate mode / DrawMeshNow ----
    static NMaterial? passMat;
    static NShader? passShader;
    static ShaderPass? passPass;

    public static bool SetPass(NMaterial m, int pass) {
        var sh = m.Shader;
        if (sh == null || pass < 0 || pass >= sh.Passes.Count) return false;
        passMat = m; passShader = sh; passPass = sh.Passes[pass];
        return true;
    }

    static bool BindCurrentPass(Matrix4x4 model) {
        if (passMat == null || passShader == null || passPass == null || !Device.Ready) return false;
        Shadow.Reset();
        return BindPass(passMat, passShader, passPass, new DrawCtx { Mat = passMat, M = model, V = View, P = Proj });
    }

    public static void DrawMeshNow(NMesh mesh, Matrix4x4 m, int sub) {
        long t0 = Core.Prof.On ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
        if (!Core.BattleCamera.Flash(mesh, Proj)) return;
        if (!BindCurrentPass(m)) return;
        long t1 = t0 != 0 ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
        mesh.Upload();
        long t2 = t0 != 0 ? System.Diagnostics.Stopwatch.GetTimestamp() : 0;
        if (sub < 0) for (int i = 0; i < mesh.SubMeshes.Count; i++) mesh.Draw(i);
        else mesh.Draw(sub);
        if (t0 != 0) {
            ProfNowBind += t1 - t0; ProfNowUpload += t2 - t1; ProfNowDraw += System.Diagnostics.Stopwatch.GetTimestamp() - t2;
            ProfNowCalls++; ProfNowVerts += mesh.Vertices?.Length ?? 0;
        }
    }

    // immediate mode
    static int immMode = -1;
    static readonly List<Vector3> immPos = new();
    static readonly List<Color32> immCol = new();
    static readonly List<Vector2> immUv = new();
    static Color32 curColor = new(255, 255, 255, 255);
    static Vector2 curUv;
    static NMesh? immMesh;

    static class GLImm {
        [Icall("UnityEngine.GL::Begin")] static void Begin(int mode) { immMode = mode; immPos.Clear(); immCol.Clear(); immUv.Clear(); }
        [Icall("UnityEngine.GL::Vertex3")] static void Vertex3(float x, float y, float z) => Vtx(new Vector3(x, y, z));
        [Icall("UnityEngine.GL::INTERNAL_CALL_Vertex")] static void Vertex(ref Vector3 v) => Vtx(v);
        static void Vtx(Vector3 v) { immPos.Add(v); immCol.Add(curColor); immUv.Add(curUv); }
        [Icall("UnityEngine.GL::INTERNAL_CALL_Color")]
        static void Color(ref Color c) => curColor = new Color32((byte)Math.Clamp(c.r * 255, 0, 255), (byte)Math.Clamp(c.g * 255, 0, 255), (byte)Math.Clamp(c.b * 255, 0, 255), (byte)Math.Clamp(c.a * 255, 0, 255));
        [Icall("UnityEngine.GL::INTERNAL_CALL_TexCoord")] static void TexCoord(ref Vector3 v) => curUv = new Vector2(v.x, v.y);
        [Icall("UnityEngine.GL::TexCoord2")] static void TexCoord2(float x, float y) => curUv = new Vector2(x, y);
        [Icall("UnityEngine.GL::TexCoord3")] static void TexCoord3(float x, float y, float z) => curUv = new Vector2(x, y);
        [Icall("UnityEngine.GL::MultiTexCoord2")] static void Multi2(int unit, float x, float y) { if (unit == 0) curUv = new Vector2(x, y); }
        [Icall("UnityEngine.GL::INTERNAL_CALL_MultiTexCoord")] static void Multi(int unit, ref Vector3 v) { if (unit == 0) curUv = new Vector2(v.x, v.y); }

        [Icall("UnityEngine.GL::End")]
        static void End() {
            if (immMode < 0 || immPos.Count == 0) { immMode = -1; return; }
            immMesh ??= new NMesh { Dynamic = true };
            var idx = new List<int>();
            int n = immPos.Count;
            MeshTopology topo = MeshTopology.Triangles;
            switch (immMode) {
                case 4: for (int i = 0; i + 2 < n; i += 3) { idx.Add(i); idx.Add(i + 1); idx.Add(i + 2); } break;          // TRIANGLES
                case 5: for (int i = 0; i + 2 < n; i++) { if (i % 2 == 0) { idx.Add(i); idx.Add(i + 1); idx.Add(i + 2); } else { idx.Add(i + 1); idx.Add(i); idx.Add(i + 2); } } break;
                case 7: for (int i = 0; i + 3 < n; i += 4) { idx.Add(i); idx.Add(i + 1); idx.Add(i + 2); idx.Add(i); idx.Add(i + 2); idx.Add(i + 3); } break;   // QUADS
                case 1: topo = MeshTopology.Lines; for (int i = 0; i + 1 < n; i += 2) { idx.Add(i); idx.Add(i + 1); } break;
                case 2: topo = MeshTopology.LineStrip; for (int i = 0; i < n; i++) idx.Add(i); break;
            }
            immMesh.Vertices = immPos.ToArray(); immMesh.Colors = immCol.ToArray(); immMesh.UV = immUv.ToArray();
            immMesh.SubMeshes = new() { new SubMeshData { Indices = idx.ToArray(), Topology = topo } };
            immMesh.Dirty = true;
            DrawMeshNow(immMesh, Model, 0);
            immMode = -1;
        }

        [Icall("UnityEngine.GL::LoadOrtho")] static void LoadOrtho() { Proj = MathIcallsOrtho(0, 1, 0, 1, -1, 100); View = M.Identity; Model = M.Identity; }
        [Icall("UnityEngine.GL::LoadPixelMatrixArgs")] static void LoadPixel(float l, float r, float b, float t) { Proj = MathIcallsOrtho(l, r, b, t, -1, 100); View = M.Identity; Model = M.Identity; }
        [Icall("UnityEngine.GL::LoadPixelMatrix")] static void LoadPixel0() => LoadPixel(0, RenderTargets.Width, 0, RenderTargets.Height);
        [Icall("UnityEngine.GL::INTERNAL_CALL_Viewport")]
        static void Viewport(ref Rect r) {
            if (!Device.Ready) return;
            // in screen pixels: drawing into a camera's part-of-the-screen texture, moved to it (SFX.ResetViewPort, #106)
            float x = r.x, y = r.y;
            if (RenderTargets.PartOrigin is { } o && RenderTargets.Active != null && RenderTargets.Active == RenderTargets.CameraTarget) { x -= o.x; y -= o.y; }
            GL.glViewport((int)x, (int)y, (int)r.width, (int)r.height);
        }
        [Icall("UnityEngine.GL::INTERNAL_CALL_LoadProjectionMatrix")] static void LoadProj(ref Matrix4x4 m) => Proj = m;
        [Icall("UnityEngine.GL::LoadIdentity")] static void LoadIdentity() { View = M.Identity; Model = M.Identity; }
        [Icall("UnityEngine.GL::INTERNAL_CALL_MultMatrix")] static void MultMatrix(ref Matrix4x4 m) => Model = M.Mul(Model, m);
        [Icall("UnityEngine.GL::INTERNAL_get_modelview")] static void GetMV(ref Matrix4x4 m) => m = M.Mul(View, Model);
        [Icall("UnityEngine.GL::INTERNAL_set_modelview")] static void SetMV(ref Matrix4x4 m) { View = M.Identity; Model = m; }
        [Icall("UnityEngine.GL::PushMatrix")] static void Push() => stack.Push((Model, View, Proj));
        [Icall("UnityEngine.GL::PopMatrix")] static void Pop() { if (stack.Count > 0) (Model, View, Proj) = stack.Pop(); }
        [Icall("UnityEngine.GL::INTERNAL_CALL_GetGPUProjectionMatrix")] static Matrix4x4 GpuProj(ref Matrix4x4 p, bool rt) => p;
        [Icall("UnityEngine.GL::set_sRGBWrite")] static void SRGB(bool v) { }
        [Icall("UnityEngine.GL::get_invertCulling")] static bool GetInvert() => false;
        [Icall("UnityEngine.GL::set_invertCulling")] static void SetInvert(bool v) { }
        [Icall("UnityEngine.GL::Flush")] static void Flush() { if (Device.Ready) GL.glFlush(); }
        [Icall("UnityEngine.GL::IssuePluginEvent")] static void PluginEvent(int id) { }
        [Icall("UnityEngine.GL::IssuePluginEventInternal")] static void PluginEventI(IntPtr cb, int id) { }

        [Icall("UnityEngine.GL::INTERNAL_CALL_Internal_Clear")]
        static void Clear(bool depth, bool color, ref Color bg, float d) {
            if (!Device.Ready) return;
            uint mask = 0;
            if (color) { GL.glColorMask(1, 1, 1, 1); GL.glClearColor(bg.r, bg.g, bg.b, bg.a); mask |= GL.COLOR_BUFFER_BIT; }
            if (depth) { GL.glDepthMask(1); GL.glClearDepthf(d); mask |= GL.DEPTH_BUFFER_BIT | GL.STENCIL_BUFFER_BIT; }
            GL.glClear(mask);
        }

        [Icall("UnityEngine.GL::ClearWithSkybox")]
        static void ClearWithSkybox(bool depth, Camera cam) {
            var c = Registry.Of<NCamera>(cam);
            var bg = c.Background;
            Clear(depth, true, ref bg, 1);
        }

        static Matrix4x4 MathIcallsOrtho(float l, float r, float b, float t, float n, float f) => Icalls.MathIcallsPublic.Ortho(l, r, b, t, n, f);
    }

    /// Mirror of UnityEngine's internal InternalDrawTextureArguments (same field order).
    public struct DrawTexArgs {
        public Rect screenRect; public Texture texture; public Rect sourceRect;
        public int leftBorder, rightBorder, topBorder, bottomBorder;
        public Color32 color; public Material mat;
    }

    // ---- Graphics ----
    static class GraphicsIcalls {
        [Icall("UnityEngine.Graphics::INTERNAL_CALL_Internal_DrawMeshNow2")]
        static void DrawMeshNow2(Mesh mesh, ref Matrix4x4 m, int sub) { var nm = Meshes.Of(mesh); if (nm != null) DrawMeshNow(nm, m, sub); }

        [Icall("UnityEngine.Graphics::INTERNAL_CALL_Internal_DrawMeshNow1")]
        static void DrawMeshNow1(Mesh mesh, ref Vector3 pos, ref Quaternion rot, int sub) { var nm = Meshes.Of(mesh); if (nm != null) DrawMeshNow(nm, M.TRS(pos, rot, new Vector3(1, 1, 1)), sub); }

        [Icall("UnityEngine.Graphics::DrawProceduralIndirect")] static void DrawProcIndirect(MeshTopology t, ComputeBuffer b, int o) => Log.Once("DrawProceduralIndirect");

        static NMaterial? blitMat;

        static void BlitQuad(Texture? src, NMaterial mat, int pass) {
            var saved = (Model, View, Proj);
            Proj = Icalls.MathIcallsPublic.Ortho(0, 1, 0, 1, -1, 100); View = M.Identity; Model = M.Identity;
            if (src != null) { mat.Textures[PropIds.Id("_MainTex")] = src; mat.TexST[PropIds.Id("_MainTex")] = new Vector4(1, 1, 0, 0); }
            var q = Quad();
            var sh = mat.Shader;
            if (sh != null) {
                for (int i = 0; i < sh.Passes.Count; i++) {
                    if (pass >= 0 && i != pass) continue;
                    SetPass(mat, i);
                    DrawMeshNow(q, M.Identity, 0);
                }
            }
            (Model, View, Proj) = saved;
        }

        static NMesh? quad;
        static NMesh Quad() {
            if (quad != null) return quad;
            quad = new NMesh {
                Vertices = new[] { new Vector3(0, 0, 0.1f), new Vector3(1, 0, 0.1f), new Vector3(1, 1, 0.1f), new Vector3(0, 1, 0.1f) },
                UV = new[] { new Vector2(0, 0), new Vector2(1, 0), new Vector2(1, 1), new Vector2(0, 1) },
            };
            quad.SubMeshes = new() { new SubMeshData { Indices = new[] { 0, 2, 1, 0, 3, 2 } } };
            return quad;
        }

        static NMaterial BlitMaterial() {
            if (blitMat != null) return blitMat;
            var sh = new NShader { Source = "Shader \"Hidden/FF9Blit\" { SubShader { Pass { ZTest Always Cull Off ZWrite Off SetTexture [_MainTex] { combine texture } } } }" };
            Shaders.Parse(sh);
            var sm = (UnityEngine.Shader)RuntimeHelpers.GetUninitializedObject(typeof(UnityEngine.Shader));
            Registry.Add(new Assets.NAsset { Data = sh, IsAsset = true }, sm);
            blitMat = new NMaterial { ShaderObj = sm };
            return blitMat;
        }

        [Icall("UnityEngine.Graphics::Blit")]
        static void Blit(Texture src, RenderTexture? dest) {
            if (!Device.Ready) return;
            RenderTargets.Set(dest == null ? null : (NRenderTexture)Textures.Of(dest));
            BlitQuad(src, BlitMaterial(), 0);
        }

        [Icall("UnityEngine.Graphics::Internal_BlitMaterial")]
        static void BlitMaterial(Texture src, RenderTexture? dest, Material mat, int pass, bool setRT) {
            if (!Device.Ready) return;
            if (setRT) RenderTargets.Set(dest == null ? null : (NRenderTexture)Textures.Of(dest));
            var m = Materials.Of(mat);
            if (m != null) BlitQuad(src, m, pass);
        }

        [Icall("UnityEngine.Graphics::Internal_BlitMultiTap")]
        static void BlitMultiTap(Texture src, RenderTexture dest, Material mat, Vector2[] offsets) => BlitMaterial(src, dest, mat, -1, true);

        [Icall("UnityEngine.Graphics::Internal_SetNullRT")] static void SetNullRT() => RenderTargets.Set(null);

        [Icall("UnityEngine.Graphics::Internal_SetRTSimple")]
        static unsafe void SetRT(ref RenderBuffer color, ref RenderBuffer depth, int mip, int face) {
            int id;
            fixed (RenderBuffer* p = &color) id = *(int*)p;
            RenderTargets.Set(Registry.ById(id) as NRenderTexture);
        }

        [Icall("UnityEngine.Graphics::ClearRandomWriteTargets")] static void ClearRW() { }
        [Icall("UnityEngine.Graphics::Internal_SetRandomWriteTargetRT")] static void SetRW(int i, RenderTexture rt) { }

        static NMesh? drawTexQuad;
        static readonly bool traceDrawTex = Environment.GetEnvironmentVariable("FF9_TRACE_DRAWTEX") != null;

        [Icall("UnityEngine.Graphics::DrawTexture")]
        static unsafe void DrawTexture(ref DrawTexArgs a) {
            if (!Device.Ready) return;
            var tex = Textures.OfOrNull(a.texture);
            var mat = Materials.Of(a.mat) ?? BlitMaterial();
            // PSX/BattleMap_TexAnim (the models' texture animation, e.g. blinking) only copies the
            // texture; its vertex program pushes z=0 geometry past the far plane here
            if (mat.Shader?.Name == "PSX/BattleMap_TexAnim") mat = BlitMaterial();
            if (traceDrawTex) Log.Once("drawtex" + a.screenRect + (tex?.Id ?? 0), $"DrawTexture tex=#{tex?.Id} '{tex?.Name}' {tex?.Width}x{tex?.Height} px={tex?.Pixels != null} gl={tex?.GlTex} screen={a.screenRect} src={a.sourceRect} color={a.color} target={RenderTargets.Active?.Name} fbo={RenderTargets.CurrentFbo} shader={mat.Shader?.Name} proj={Proj.ToString().Replace("\n", " | ")}");
            var saved = (Model, View, Proj);
            // screen rect in GUI pixel coordinates (top-left origin) -> current projection is set by the caller (GL.LoadPixelMatrix)
            var r = a.screenRect; var s = a.sourceRect;
            // one dynamic quad, rewritten per call (a new mesh per call leaked its GL buffers)
            var q = drawTexQuad ??= new NMesh { Dynamic = true, SubMeshes = new() { new SubMeshData { Indices = new[] { 0, 1, 2, 0, 2, 3 } } } };
            q.Vertices = new[] { new Vector3(r.x, r.y, 0), new Vector3(r.x + r.width, r.y, 0), new Vector3(r.x + r.width, r.y + r.height, 0), new Vector3(r.x, r.y + r.height, 0) };
            q.UV = new[] { new Vector2(s.x, s.y + s.height), new Vector2(s.x + s.width, s.y + s.height), new Vector2(s.x + s.width, s.y), new Vector2(s.x, s.y) };
            var c32 = a.color;
            q.Colors = new[] { c32, c32, c32, c32 };
            q.Dirty = true;
            if (tex != null) mat.Textures[PropIds.Id("_MainTex")] = a.texture;
            var sh = mat.Shader;
            if (sh != null) for (int i = 0; i < sh.Passes.Count; i++) { SetPass(mat, i); DrawMeshNow(q, Model, 0); }
            (Model, View, Proj) = saved;
        }
    }
}
