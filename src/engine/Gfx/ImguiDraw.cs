// IMGUI's look: styles, text layout, drawing, the skin OnGUI starts with, and the test page (see Imgui.cs).
using System;
using System.Collections.Generic;
using System.Linq;
using FF9Engine.Core;
using FF9Engine.Icalls;
using FF9Engine.Native;
using FF9Engine.Text;
using UnityEngine;

namespace FF9Engine.Gfx;

public sealed class GuiStateData { public Texture2D? Background; public Color Text = new(0, 0, 0, 1); }

public sealed class GuiStyleData {
    // normal, hover, active, focused, onNormal, onHover, onActive, onFocused; border, margin, padding, overflow
    public readonly GuiStateData[] States = new GuiStateData[8];
    public readonly RectOffsetData[] Offsets = new RectOffsetData[4];
    readonly IntPtr[] statePtr = new IntPtr[8], offsetPtr = new IntPtr[4];
    public string Name = "";
    public ImagePosition Image;
    public TextAnchor Align;
    public bool Wrap, Rich = true, StretchW = true, StretchH;
    public TextClipping Clip;
    public Vector2 Offset, ClipOffset;
    public float FixedW, FixedH;
    public Font? Font;
    public int Size;
    public FontStyle Style;

    public GuiStyleData() {
        for (int i = 0; i < 8; i++) States[i] = new();
        for (int i = 0; i < 4; i++) Offsets[i] = new();
    }
    public IntPtr StatePtr(int i) => statePtr[i] != IntPtr.Zero ? statePtr[i] : statePtr[i] = Handles.New(States[i]);
    public IntPtr OffsetPtr(int i) => offsetPtr[i] != IntPtr.Zero ? offsetPtr[i] : offsetPtr[i] = Handles.New(Offsets[i]);
    public void CopyFrom(GuiStyleData o) {
        for (int i = 0; i < 8; i++) { States[i].Background = o.States[i].Background; States[i].Text = o.States[i].Text; }
        for (int i = 0; i < 4; i++) Set(i, o.Offsets[i]);
        Name = o.Name; Image = o.Image; Align = o.Align; Wrap = o.Wrap; Rich = o.Rich; StretchW = o.StretchW; StretchH = o.StretchH; Clip = o.Clip;
        Offset = o.Offset; ClipOffset = o.ClipOffset; FixedW = o.FixedW; FixedH = o.FixedH; Font = o.Font; Size = o.Size; Style = o.Style;
    }
    public void Set(int i, RectOffsetData o) { var d = Offsets[i]; d.Left = o.Left; d.Right = o.Right; d.Top = o.Top; d.Bottom = o.Bottom; }
    public void Free() {
        foreach (var p in statePtr) if (p != IntPtr.Zero) Handles.Free(p);
        foreach (var p in offsetPtr) if (p != IntPtr.Zero) Handles.Free(p);
    }
}

public static partial class Gui {
    static Material? picture, letters;
    /// GUI.DrawTexture's material, and the styles' backgrounds and images.
    public static Material Picture => picture ??= new Material("Shader \"Hidden/FF9Gui\" { SubShader { Pass { ZTest Always Cull Off ZWrite Off Blend SrcAlpha OneMinusSrcAlpha SetTexture [_MainTex] { combine texture * primary } } } }");
    static Material Letters => letters ??= new Material("Shader \"Hidden/FF9GuiText\" { SubShader { Pass { ZTest Always Cull Off ZWrite Off Blend SrcAlpha OneMinusSrcAlpha SetTexture [_MainTex] { combine primary, texture * primary } } } }");

    static readonly List<Vector3> pos = new();
    static readonly List<Vector2> uvs = new();
    static readonly List<Color32> cols = new();
    static NMesh? mesh;
    static int[] quads = Array.Empty<int>();

    static void Quad(float x0, float y0, float x1, float y1, Vector2 tl, Vector2 tr, Vector2 br, Vector2 bl, Color32 c) {
        pos.Add(new Vector3(x0, y0, 0)); pos.Add(new Vector3(x1, y0, 0)); pos.Add(new Vector3(x1, y1, 0)); pos.Add(new Vector3(x0, y1, 0));
        uvs.Add(tl); uvs.Add(tr); uvs.Add(br); uvs.Add(bl);
        for (int i = 0; i < 4; i++) cols.Add(c);
    }

    static void Flush(Material material, Texture? tex) {
        if (pos.Count > 0 && drawing && Materials.Of(material) is { } m) {
            int n = pos.Count / 4;
            if (quads.Length != n * 6) {
                quads = new int[n * 6];
                for (int i = 0; i < n; i++) { int q = i * 6, v = i * 4; quads[q] = v; quads[q + 1] = v + 1; quads[q + 2] = v + 2; quads[q + 3] = v; quads[q + 4] = v + 2; quads[q + 5] = v + 3; }
            }
            mesh ??= new NMesh { Dynamic = true };
            mesh.Vertices = pos.ToArray(); mesh.UV = uvs.ToArray(); mesh.Colors = cols.ToArray();
            mesh.SubMeshes = new() { new SubMeshData { Indices = quads } };
            mesh.Dirty = true;
            m.Textures[PropIds.Id("_MainTex")] = tex;
            if (Pipeline.SetPass(m, 0)) Pipeline.DrawMeshNow(mesh, Pipeline.Model, 0);
        }
        pos.Clear(); uvs.Clear(); cols.Clear();
    }

    static Color Mul(Color a, Color b) => new(a.r * b.r, a.g * b.g, a.b * b.b, a.a * b.a);
    static Color Dim(Color c) => Enabled ? c : new Color(c.r, c.g, c.b, c.a * 0.5f);
    static Color32 C32(Color c) { static byte B(float f) => (byte)(Math.Clamp(f, 0, 1) * 255 + 0.5f); return new Color32(B(c.r), B(c.g), B(c.b), B(c.a)); }

    /// A texture with its border kept and the middle stretched.
    static void Nine(Texture2D t, Rect r, RectOffsetData b, Color c) {
        if (Textures.OfOrNull(t) is not { } n || r.width <= 0 || r.height <= 0) return;
        float w = n.Width, h = n.Height, l = b.Left, rt = b.Right, tp = b.Top, bt = b.Bottom;
        float fx = l + rt > r.width && l + rt > 0 ? r.width / (l + rt) : 1, fy = tp + bt > r.height && tp + bt > 0 ? r.height / (tp + bt) : 1;
        var x = new[] { r.x, r.x + l * fx, r.x + r.width - rt * fx, r.x + r.width };
        var y = new[] { r.y, r.y + tp * fy, r.y + r.height - bt * fy, r.y + r.height };
        var u = new[] { 0, l / w, 1 - rt / w, 1 };
        var v = new[] { 1, 1 - tp / h, bt / h, 0 };
        var k = C32(c);
        for (int j = 0; j < 3; j++)
            for (int i = 0; i < 3; i++)
                if (x[i + 1] > x[i] && y[j + 1] > y[j])
                    Quad(x[i], y[j], x[i + 1], y[j + 1], new(u[i], v[j]), new(u[i + 1], v[j]), new(u[i + 1], v[j + 1]), new(u[i], v[j + 1]), k);
        Flush(Picture, t);
    }

    static void Fill(Rect r, Color c) { Quad(r.x, r.y, r.x + r.width, r.y + r.height, default, default, default, default, C32(c)); Flush(Picture, Textures.ManagedWhite); }

    static Rect Inside(Rect r, RectOffsetData o) => new(r.x + o.Left, r.y + o.Top, r.width - o.Left - o.Right, r.height - o.Top - o.Bottom);

    /// The state a style is drawn in: one without a background of its own doesn't count, as in Unity.
    static GuiStateData Look(GuiStyleData s, bool hover, bool active, bool on, bool focus) {
        if (!Enabled) hover = active = focus = false;
        GuiStateData? Has(int i) => s.States[i].Background is { } b && b != null ? s.States[i] : null;
        GuiStateData? Pick(bool yes, int off) => !yes ? null : (on ? Has(off + 4) : null) ?? Has(off);
        return Pick(focus, 3) ?? Pick(active, 2) ?? Pick(hover, 1) ?? (on ? Has(4) : null) ?? s.States[0];
    }

    public static void DrawFor(GuiStyleData s, Rect r, GUIContent c, int id, bool on) {
        bool over = Finger && Over(r);        // a finger that is gone doesn't hover
        Draw(s, r, c, over && (Hot == 0 || Hot == id), Hot == id && over, on, Keyboard == id && id != 0);
    }

    public static void Draw(GuiStyleData s, Rect r, GUIContent? c, bool hover, bool active, bool on, bool focus, int selFrom = 0, int selTo = 0, Color selColor = default) {
        if (Current.Type != EventType.Repaint) return;
        if (c?.tooltip is { Length: > 0 } tip && Over(r)) Tooltip = tip;
        if (s.FixedW > 0) r.width = s.FixedW;
        if (s.FixedH > 0) r.height = s.FixedH;
        var look = Look(s, hover, active, on, focus);
        if (look.Background is { } bg && bg != null) {
            var o = s.Offsets[3];
            Nine(bg, new Rect(r.x - o.Left, r.y - o.Top, r.width + o.Left + o.Right, r.height + o.Top + o.Bottom), s.Offsets[0], Dim(Mul(Color, Background)));
        }
        if (c == null) return;
        var (inner, image, text, lay) = Arrange(s, r, c);
        bool clip = s.Clip == TextClipping.Clip && drawing;
        if (clip) { var t = Top; Scissor(Cross(t.Area, new Rect(inner.x + t.Offset.x, inner.y + t.Offset.y, inner.width, inner.height))); }
        if (image.width > 0 && c.image != null) {
            Quad(image.x, image.y, image.x + image.width, image.y + image.height, new(0, 1), new(1, 1), new(1, 0), new(0, 0), C32(Dim(Mul(Color, Content))));
            Flush(Picture, c.image);
        }
        if (lay != null) {
            if (selFrom != selTo)
                foreach (var (a, b) in lay.Spans(Math.Min(selFrom, selTo), Math.Max(selFrom, selTo)).ToArray()) Fill(new Rect(text.x + a.x, text.y + a.y, b - a.x, lay.LineHeight), selColor);
            var col = Dim(Mul(look.Text, Mul(Color, Content)));
            // enlarged (Zoom): letters of the size they have on the screen, so that they stay sharp
            int size = (int)MathF.Round(lay.Size * Zoom);
            float k = lay.Size / (float)size;
            if (size != lay.Size) foreach (var g in lay.Glyphs) lay.Font.Add(g.Ch, size, s.Style, out _);
            foreach (var g in lay.Glyphs) {
                if (!lay.Font.Glyphs.TryGetValue((g.Ch, size, s.Style), out var ci)) continue;
                var gc = g.Tint is { } tint ? new Color(tint.r, tint.g, tint.b, tint.a * col.a) : col;
                float gx = MathF.Round((text.x + g.X) * Zoom) / Zoom, gy = MathF.Round((text.y + g.Y + lay.Ascent) * Zoom) / Zoom;
                Quad(gx + ci.minX * k, gy - ci.maxY * k, gx + ci.maxX * k, gy - ci.minY * k, ci.uvTopLeft, ci.uvTopRight, ci.uvBottomRight, ci.uvBottomLeft, C32(gc));
            }
            Flush(Letters, lay.Font.TextureObj);
        }
        if (clip) Place();
    }

    /// Where a style puts its content in a rect: the padded rect, the image, the text.
    static (Rect inner, Rect image, Rect text, TextLayout? lay) Arrange(GuiStyleData s, Rect r, GUIContent c) {
        var inner = Inside(r, s.Offsets[2]);
        string str = s.Image == ImagePosition.ImageOnly ? "" : c.text ?? "";
        var pic = s.Image == ImagePosition.TextOnly || c.image == null ? null : Textures.OfOrNull(c.image);
        var lay = str.Length > 0 || pic == null ? TextLayout.For(s, str, s.Wrap ? inner.width : float.MaxValue) : null;
        float tw = lay?.Width ?? 0, th = lay?.Height ?? 0, iw = 0, ih = 0;
        bool above = s.Image == ImagePosition.ImageAbove, both = pic != null && str.Length > 0;
        if (pic != null) {
            float maxW = Math.Max(0, inner.width - (both && !above ? tw : 0)), maxH = Math.Max(0, inner.height - (both && above ? th : 0));
            float k = Math.Min(1, Math.Min(maxW / Math.Max(1, pic.Width), maxH / Math.Max(1, pic.Height)));
            iw = pic.Width * k; ih = pic.Height * k;
        }
        float w = above ? Math.Max(iw, tw) : iw + tw, h = above ? ih + th : Math.Max(ih, th);
        int a = (int)s.Align;
        float ax = a % 3 / 2f, ay = a / 3 / 2f;
        float x = inner.x + (inner.width - w) * ax + s.Offset.x, y = inner.y + (inner.height - h) * ay + s.Offset.y;
        lay?.Align(ax);
        return above ? (inner, new Rect(x + (w - iw) / 2, y, iw, ih), new Rect(x + (w - tw) / 2, y + ih, tw, th), lay)
                     : (inner, new Rect(x, y + (h - ih) * ay, iw, ih), new Rect(x + iw, y + (h - th) * ay, tw, th), lay);
    }

    public static Vector2 Size(GuiStyleData s, GUIContent c, float wrap = float.MaxValue) {
        var p = s.Offsets[2];
        string str = s.Image == ImagePosition.ImageOnly ? "" : c?.text ?? "";
        var pic = s.Image == ImagePosition.TextOnly || c?.image == null ? null : Textures.OfOrNull(c.image);
        float tw = 0, th = 0, iw = pic?.Width ?? 0, ih = pic?.Height ?? 0;
        if (str.Length > 0 || pic == null) { var l = TextLayout.For(s, str, wrap == float.MaxValue ? wrap : wrap - p.Left - p.Right); tw = l.Width; th = l.Height; }
        bool above = s.Image == ImagePosition.ImageAbove;
        float w = above ? Math.Max(iw, tw) : iw + tw, h = above ? ih + th : Math.Max(ih, th);
        return new Vector2(s.FixedW > 0 ? s.FixedW : MathF.Ceiling(w) + p.Left + p.Right, s.FixedH > 0 ? s.FixedH : MathF.Ceiling(h) + p.Top + p.Bottom);
    }

    public static float LongestWord(GuiStyleData s, GUIContent c) {
        float w = 0;
        foreach (var word in (c?.text ?? "").Split(' ', '\n')) w = Math.Max(w, TextLayout.For(s, word, float.MaxValue).Width);
        return MathF.Ceiling(w) + s.Offsets[2].Left + s.Offsets[2].Right;
    }
    public static int Fit(GuiStyleData s, string t, float w) => TextLayout.For(s, t ?? "", float.MaxValue).Fit(w);
    public static float LineHeight(GuiStyleData s) => TextLayout.For(s, "", float.MaxValue).LineHeight;

    public static Vector2 CursorAt(GuiStyleData s, Rect r, GUIContent c, int i) {
        var (_, _, t, lay) = Arrange(s, r, c);
        if (lay == null) return new Vector2(t.x, t.y);
        var p = lay.At(i);
        return new Vector2(t.x + p.x, t.y + p.y);
    }
    public static int CursorFrom(GuiStyleData s, Rect r, GUIContent c, Vector2 p) {
        var (_, _, t, lay) = Arrange(s, r, c);
        return lay?.Index(p.x - t.x, p.y - t.y) ?? 0;
    }
    public static void Cursor(GuiStyleData s, Rect r, GUIContent c, int i, Color col) {
        var p = CursorAt(s, r, c, i);
        float h = LineHeight(s);
        Fill(new Rect(MathF.Round(p.x), p.y, Math.Max(1, MathF.Round(h / 16)), h), Dim(col));
    }

    // ---- the skin OnGUI starts with ----
    static GUISkin? skin;
    static Font? font;
    public static Font DefaultFont {
        get {
            if (font != null) return font;
            var names = Fonts.OSFontFiles().Keys;
            return font = Font.CreateDynamicFontFromOSFont(names.FirstOrDefault(k => k == "Roboto-Regular") ?? names.FirstOrDefault(k => k.EndsWith("Sans-Regular", StringComparison.Ordinal)) ?? "Arial", 13);
        }
    }
    public static Font? SkinFont;

    static Texture2D Make(int n, Func<int, int, Color32> at) {
        var t = new Texture2D(n, n, TextureFormat.ARGB32, false) { hideFlags = HideFlags.HideAndDontSave, wrapMode = TextureWrapMode.Clamp };
        var px = new Color32[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) px[y * n + x] = at(x, y);
        t.SetPixels32(px);
        t.Apply();
        return t;
    }

    /// A 12-pixel plate with an edge and cut corners; size 14: the plate at the top left of an empty
    /// picture (a toggle's box, beside its text).
    static Texture2D Plate(Color fill, Color edge, int cut, int size = 12) => Make(size, (x, y) => {
        y -= size - 12;
        if (x >= 12 || y < 0) return new Color32(0, 0, 0, 0);
        int ex = Math.Min(x, 11 - x), ey = Math.Min(y, 11 - y);
        return ex + ey < cut ? new Color32(0, 0, 0, 0) : C32(ex == 0 || ey == 0 || ex + ey == cut ? edge : fill);
    });

    static Color Grey(float v, float a) => new(v, v, v, a);

    public static GUISkin DefaultSkin() {
        if (skin != null) return skin;
        var sk = skin = ScriptableObject.CreateInstance<GUISkin>();
        sk.hideFlags = HideFlags.HideAndDontSave;
        sk.font = DefaultFont;
        Color white = Grey(0.95f, 1), edge = Grey(0, 0.85f);
        Texture2D box = Plate(Grey(0.1f, 0.6f), Grey(0, 0.7f), 2), normal = Plate(Grey(0.22f, 0.85f), edge, 2), hover = Plate(Grey(0.32f, 0.9f), edge, 2),
            active = Plate(Grey(0.42f, 0.95f), edge, 2), field = Plate(Grey(0.08f, 0.8f), Grey(0.35f, 0.9f), 1), focus = Plate(Grey(0.08f, 0.9f), Grey(0.75f, 1), 1),
            window = Plate(Grey(0.12f, 0.92f), edge, 3), off = Plate(Grey(0.08f, 0.8f), Grey(0.7f, 1), 1, 14), tick = Plate(Grey(0.85f, 1), Grey(0.7f, 1), 1, 14), thumb = Plate(Grey(0.6f, 0.95f), edge, 2);
        static RectOffset R(int l, int r, int t, int b) => RectOffsets.Create(l, r, t, b);
        void S(GUIStyle s, string name, Texture2D? n, Texture2D? h, Texture2D? a, RectOffset margin, RectOffset padding, TextAnchor align = TextAnchor.UpperLeft) {
            s.name = name; s.border = R(4, 4, 4, 4); s.margin = margin; s.padding = padding; s.alignment = align;
            foreach (var st in new[] { s.normal, s.hover, s.active, s.focused, s.onNormal, s.onHover, s.onActive, s.onFocused }) st.textColor = white;
            s.normal.background = n; s.hover.background = h; s.active.background = a;
        }
        S(sk.box, "box", box, null, null, R(4, 4, 4, 4), R(4, 4, 4, 4), TextAnchor.UpperCenter);
        S(sk.label, "label", null, null, null, R(4, 4, 4, 4), R(0, 0, 3, 3));
        sk.label.wordWrap = true;
        S(sk.button, "button", normal, hover, active, R(4, 4, 4, 4), R(6, 6, 3, 3), TextAnchor.MiddleCenter);
        sk.button.onNormal.background = sk.button.onHover.background = sk.button.onActive.background = active;
        S(sk.textField, "textfield", field, null, null, R(4, 4, 4, 4), R(3, 3, 3, 3));
        sk.textField.focused.background = focus; sk.textField.clipping = TextClipping.Clip;
        S(sk.textArea, "textarea", field, null, null, R(4, 4, 4, 4), R(3, 3, 3, 3));
        sk.textArea.focused.background = focus; sk.textArea.wordWrap = true;
        S(sk.toggle, "toggle", off, null, null, R(4, 4, 4, 4), R(18, 0, 0, 0));
        sk.toggle.border = R(12, 1, 12, 1); sk.toggle.onNormal.background = tick;
        S(sk.window, "window", window, null, null, R(0, 0, 0, 0), R(10, 10, 20, 10), TextAnchor.UpperCenter);
        sk.window.contentOffset = new Vector2(0, -18);
        void Bar(GUIStyle s, string name, bool horiz, bool slider) {
            S(s, name, field, null, null, slider ? R(4, 4, 4, 4) : R(1, 1, 1, 1), R(0, 0, 0, 0));
            if (horiz) s.fixedHeight = slider ? 12 : 15; else { s.fixedWidth = slider ? 12 : 15; s.stretchHeight = true; s.stretchWidth = false; }
        }
        void Thumb(GUIStyle s, string name, bool horiz, bool slider) {
            S(s, name, thumb, null, null, R(0, 0, 0, 0), slider ? R(6, 6, 6, 6) : horiz ? R(8, 8, 0, 0) : R(0, 0, 8, 8));
            if (horiz) s.fixedHeight = slider ? 12 : 15; else s.fixedWidth = slider ? 12 : 15;
        }
        Bar(sk.horizontalSlider, "horizontalslider", true, true); Thumb(sk.horizontalSliderThumb, "horizontalsliderthumb", true, true);
        Bar(sk.verticalSlider, "verticalslider", false, true); Thumb(sk.verticalSliderThumb, "verticalsliderthumb", false, true);
        Bar(sk.horizontalScrollbar, "horizontalscrollbar", true, false); Thumb(sk.horizontalScrollbarThumb, "horizontalscrollbarthumb", true, false);
        Bar(sk.verticalScrollbar, "verticalscrollbar", false, false); Thumb(sk.verticalScrollbarThumb, "verticalscrollbarthumb", false, false);
        sk.horizontalScrollbarLeftButton.name = "horizontalscrollbarleftbutton"; sk.horizontalScrollbarRightButton.name = "horizontalscrollbarrightbutton";
        sk.verticalScrollbarUpButton.name = "verticalscrollbarupbutton"; sk.verticalScrollbarDownButton.name = "verticalscrollbardownbutton";
        sk.scrollView.name = "scrollview";
        sk.settings.cursorColor = white;
        sk.settings.selectionColor = new Color(0.25f, 0.45f, 0.8f, 0.7f);
        return sk;
    }
}

/// Text laid out for a style: lines, glyphs and the place of each character, y down.
sealed class TextLayout {
    public struct Glyph { public char Ch; public float X, Y; public Color? Tint; public int Line; }
    public NFont Font = null!;
    public int Size, Ascent;
    public float Width, Height, LineHeight;
    public readonly List<Glyph> Glyphs = new();
    readonly List<(float x, int line)> at = new();      // per character of the string, and its end
    readonly List<float> widths = new();
    float align;

    static NFont FontOf(Font? f) => f != null && Fonts.Of(f) is { File: not null } n ? n : Fonts.Of(Gui.DefaultFont)!;

    public static TextLayout For(GuiStyleData s, string text, float wrap) {
        var f = FontOf(s.Font != null ? s.Font : Gui.SkinFont);
        int size = s.Size > 0 ? s.Size : f.FontSize > 0 ? f.FontSize : 13;
        var ff = f.File!;
        var l = new TextLayout {
            Font = f, Size = size, Ascent = (int)MathF.Round(ff.Ascender * size / (float)ff.UnitsPerEm),
            LineHeight = MathF.Round((ff.Ascender - ff.Descender + ff.LineGap) * size / (float)ff.UnitsPerEm),
        };
        // a full atlas is made again with the glyphs it had: ask for all of them first
        foreach (char c in text) if (c >= ' ') f.Add(c, size, s.Style, out _);
        float Adv(char c) { f.Add(c, size, s.Style, out _); return f.Glyphs.TryGetValue((c, size, s.Style), out var ci) ? ci.width : 0; }
        float x = 0;
        int line = 0, word = -1, wordGlyph = 0;
        var tints = new Stack<Color>();
        for (int i = 0; i < text.Length; i++) {
            char c = text[i];
            if (c == '<' && s.Rich && Tag(text, i, tints, out int len)) { for (int k = 0; k < len; k++) l.at.Add((x, line)); i += len - 1; continue; }
            if (c == '\r') { l.at.Add((x, line)); continue; }
            if (c == '\n') { l.at.Add((x, line)); l.widths.Add(x); x = 0; line++; word = -1; continue; }
            float a = c == '\t' ? Adv(' ') * 4 : Adv(c);
            bool space = c is ' ' or '\t';
            if (!space && x + a > wrap + 0.5f && x > 0) {
                if (word >= 0 && l.at[word].x > 0) {        // the word goes to the next line whole
                    float back = l.at[word].x;
                    l.widths.Add(back);
                    line++;
                    for (int k = word; k < l.at.Count; k++) l.at[k] = (l.at[k].x - back, line);
                    for (int k = wordGlyph; k < l.Glyphs.Count; k++) { var g = l.Glyphs[k]; g.X -= back; g.Line = line; l.Glyphs[k] = g; }
                    x -= back;
                } else { l.widths.Add(x); x = 0; line++; word = -1; }
            }
            if (space) word = -1;
            else if (word < 0) { word = i; wordGlyph = l.Glyphs.Count; }
            l.at.Add((x, line));
            if (!space) l.Glyphs.Add(new Glyph { Ch = c, X = x, Line = line, Tint = tints.Count > 0 ? tints.Peek() : null });
            x += a;
        }
        l.at.Add((x, line));
        l.widths.Add(x);
        for (int k = 0; k < l.Glyphs.Count; k++) { var g = l.Glyphs[k]; g.Y = g.Line * l.LineHeight; l.Glyphs[k] = g; }
        l.Width = l.widths.Max();
        l.Height = l.widths.Count * l.LineHeight;
        return l;
    }

    /// Rich text: colours; bold, italic and size tags are read but change nothing.
    static bool Tag(string t, int i, Stack<Color> tints, out int len) {
        len = 0;
        int e = t.IndexOf('>', i);
        if (e < 0 || e - i > 40) return false;
        string tag = t[(i + 1)..e].Trim().ToLowerInvariant();
        len = e - i + 1;
        if (tag is "b" or "/b" or "i" or "/i" or "/size" or "/material" || tag.StartsWith("size=", StringComparison.Ordinal) || tag.StartsWith("material=", StringComparison.Ordinal)) return true;
        if (tag == "/color") { if (tints.Count > 0) tints.Pop(); return true; }
        if (!tag.StartsWith("color=", StringComparison.Ordinal)) return false;
        tints.Push(Colour(tag[6..].Trim('"', '\'')));
        return true;
    }

    static Color Colour(string n) {
        if (n.StartsWith('#') && n.Length is 4 or 5) n = "#" + string.Concat(n.Skip(1).Select(c => new string(c, 2)));
        if (n.StartsWith('#') && n.Length is 7 or 9 && uint.TryParse(n[1..], System.Globalization.NumberStyles.HexNumber, System.Globalization.CultureInfo.InvariantCulture, out uint v)) {
            if (n.Length == 7) v = v << 8 | 255;
            return new Color((v >> 24) / 255f, (v >> 16 & 255) / 255f, (v >> 8 & 255) / 255f, (v & 255) / 255f);
        }
        return n switch {
            "red" => new(1, 0, 0, 1), "green" => new(0, 0.5f, 0, 1), "lime" => new(0, 1, 0, 1), "blue" => new(0, 0, 1, 1), "yellow" => new(1, 1, 0, 1), "orange" => new(1, 0.65f, 0, 1),
            "cyan" or "aqua" => new(0, 1, 1, 1), "magenta" or "fuchsia" => new(1, 0, 1, 1), "black" => new(0, 0, 0, 1), "grey" or "gray" => new(0.5f, 0.5f, 0.5f, 1), "silver" => new(0.75f, 0.75f, 0.75f, 1),
            "maroon" => new(0.5f, 0, 0, 1), "navy" => new(0, 0, 0.5f, 1), "olive" => new(0.5f, 0.5f, 0, 1), "purple" => new(0.5f, 0, 0.5f, 1), "teal" => new(0, 0.5f, 0.5f, 1),
            "brown" => new(0.65f, 0.16f, 0.16f, 1), "darkblue" => new(0, 0, 0.63f, 1), "lightblue" => new(0.68f, 0.85f, 0.9f, 1), _ => new(1, 1, 1, 1) };
    }

    float Shift(int line) => (Width - widths[line]) * align;
    public void Align(float a) {
        align = a;
        if (a == 0) return;
        for (int k = 0; k < Glyphs.Count; k++) { var g = Glyphs[k]; g.X += Shift(g.Line); Glyphs[k] = g; }
    }
    public Vector2 At(int i) { var (x, line) = at[Math.Clamp(i, 0, at.Count - 1)]; return new Vector2(x + Shift(line), line * LineHeight); }
    public int Index(float x, float y) {
        int line = Math.Clamp((int)(y / LineHeight), 0, widths.Count - 1), best = 0;
        float d = float.MaxValue;
        for (int i = 0; i < at.Count; i++)
            if (at[i].line == line && Math.Abs(at[i].x + Shift(line) - x) is var k && k < d) { d = k; best = i; }
        return best;
    }
    /// Characters a to b, line by line: the left top corner, and the right end.
    public IEnumerable<(Vector2 from, float to)> Spans(int a, int b) {
        for (int line = 0; line < widths.Count; line++) {
            float x0 = float.MaxValue, x1 = float.MinValue;
            for (int i = Math.Max(0, a); i <= b && i < at.Count; i++) {
                if (at[i].line != line) continue;
                x0 = Math.Min(x0, at[i].x);
                x1 = Math.Max(x1, i < b && i + 1 < at.Count && at[i + 1].line != line ? widths[line] : at[i].x);
            }
            if (x1 > x0) yield return (new Vector2(x0 + Shift(line), line * LineHeight), x1 + Shift(line));
        }
    }
    public int Fit(float w) { int n = 0; while (n + 1 < at.Count && at[n + 1].x <= w) n++; return n; }
}

/// FF9_TEST_IMGUI=1: one of each control, made of the calls a mod's overlay makes.
public sealed class GuiTest : MonoBehaviour {
    int count;
    string text = "Tap here to type", sent = "nothing yet";
    bool on = true, inWindow;
    float slide = 0.4f;
    Vector2 scroll;
    Rect window = new(900, 120, 300, 180);
    GUIStyle? own;

    void OnGUI() {
        if (own == null) { own = new GUIStyle(GUI.skin.label) { fontSize = 28, alignment = TextAnchor.MiddleCenter }; own.normal.textColor = new Color(1, 0.8f, 0.3f, 1); }
        GUI.Box(new Rect(40, 40, 420, 420), "GUI");
        GUI.Label(new Rect(60, 70, 380, 40), "A label long enough that it has to be wrapped to a second line in this rectangle, as mods do");
        if (GUI.Button(new Rect(60, 130, 180, 50), "Pressed " + count)) { count++; FF9Engine.Log.Info("gui test: pressed " + count); }
        GUI.enabled = false;
        GUI.Button(new Rect(260, 130, 180, 50), "Disabled");
        GUI.enabled = true;
        var e = Event.current;
        if (e.type == EventType.KeyDown && e.keyCode == KeyCode.Return) { sent = text; FF9Engine.Log.Info("gui test: entered " + text); }
        GUI.SetNextControlName("name");
        text = GUI.TextField(new Rect(60, 200, 380, 40), text, 40);
        on = GUI.Toggle(new Rect(60, 260, 180, 30), on, "A toggle");
        slide = GUI.HorizontalSlider(new Rect(260, 265, 180, 20), slide, 0, 1);
        GUI.color = new Color(0, 1, 1, 1);
        GUI.Label(new Rect(60, 300, 380, 30), $"slider {slide:0.00}, entered: {sent}");
        GUI.color = new Color(1, 1, 1, 1);
        scroll = GUI.BeginScrollView(new Rect(60, 340, 380, 100), scroll, new Rect(0, 0, 350, 300));
        for (int i = 0; i < 10; i++) GUI.Label(new Rect(5, i * 30, 340, 28), "Row " + i);
        GUI.EndScrollView();
        GUILayout.BeginArea(new Rect(500, 40, 340, 300), GUI.skin.box);
        GUILayout.Label("GUILayout");
        GUILayout.BeginHorizontal(); GUILayout.Button("One"); GUILayout.Button("Two"); GUILayout.EndHorizontal();
        GUILayout.TextField("a field");
        GUILayout.FlexibleSpace();
        GUILayout.Label("at the bottom");
        GUILayout.EndArea();
        if (e.type == EventType.Repaint) own.Draw(new Rect(500, 360, 340, 60), new GUIContent("Own <color=#ff5050>style</color>"), false, false, false, false);
        GUI.DrawTexture(new Rect(500, 430, 60, 60), Gfx.Textures.ManagedWhite);
        var was = GUI.matrix;
        GUI.matrix = Matrix4x4.TRS(new Vector3(600, 430, 0), new Quaternion(0, 0, 0, 1), new Vector3(2, 2, 1));
        GUI.Label(new Rect(0, 0, 200, 30), "Twice the size");
        GUI.matrix = was;
        window = GUI.Window(7, window, InWindow, "A window");
    }

    void InWindow(int id) {
        if (GUI.Button(new Rect(20, 40, 260, 50), inWindow ? "Window button: on" : "Window button: off")) { inWindow = !inWindow; FF9Engine.Log.Info("gui test: window button " + inWindow); }
        GUI.Label(new Rect(20, 110, 260, 30), "Drag the title");
        GUI.DragWindow(new Rect(0, 0, 300, 25));
    }
}
