// The picture changes shape while the game runs: the device turned between portrait and landscape,
// Side by side's panels hidden or shown, a foldable opened (GitHub issue 87). Screen.width and
// height stayed what they were when the game started, so the game went on placing things for the
// old shape: a field's characters were drawn about the old width's middle and slid off the
// background and its effects (the candle's flame beside Zidane's hand).
// Now Screen follows the window, and what Memoria works out once from it is worked out again:
//   FieldMap.OnWidescreenSupportChanged     field width, the characters' shader scale
//   UIManager.OnWidescreenSupportChanged    the menus' width
//   Dialog / HelpDialog static limits       (static readonly: see Unlock)
//   the field that is loaded                its background, walkmesh and scroll are laid out from
//                                           HalfFieldWidth as it was at loading: moved by the change
using System;
using System.Collections;
using System.Reflection;
using UnityEngine;
using Display = FF9Engine.Icalls.Display;

namespace FF9Engine.Core;

public static unsafe class ScreenShape {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static readonly (string type, string name)[] widthLimits = { ("Dialog", "DialogLimitRight"), ("Dialog", "kCenterX"), ("NarrowMapList", "MapWidthList") };
    static Assembly Game => typeof(FF9StateSystem).Assembly;

    /// Dialog's limits are static readonly, and Mono compiles the values of such fields into the
    /// methods that use them. Before any of them is compiled, the ones that hang on the screen's
    /// width are made ordinary static fields (MonoClassField.type->attrs, checked against what
    /// reflection says before it is touched).
    public static void Unlock() {
        try {
            foreach (var (type0, name) in widthLimits) {
                var f = Game.GetType(type0)?.GetField(name, F);
                if (f == null || !f.IsInitOnly || f.FieldType == null) continue;   // FieldType: Mono fills MonoClassField.type in when asked
                byte* type = *(byte**)f.FieldHandle.Value;
                if (type == null) { Log.Warn($"screen: {name} stays fixed"); continue; }
                ushort* attrs = (ushort*)(type + IntPtr.Size);
                if (*attrs != (ushort)f.Attributes) { Log.Warn($"screen: {name} stays fixed ({*attrs:x} / {(int)f.Attributes:x})"); continue; }
                *attrs = (ushort)(*attrs & ~(ushort)FieldAttributes.InitOnly);
            }
        } catch (Exception e) { Log.Warn("screen: " + e.Message); }
    }

    public static void Tick() {
        if (!played && Player.LastSceneLoaded is "FieldMap" or "BattleMap" or "WorldMap") played = true;
        int w = Gfx.Device.Width, h = Gfx.Device.Height;
        if (w >= 2 && h >= 2 && (w != widthsW || h != widthsH)) {
            widthsW = w; widthsH = h;
            try { MapWidths(w, h); }
            catch (Exception e) { Log.Warn("screen: field widths: " + (e.InnerException ?? e)); }
        }
        if (w == Display.Width && h == Display.Height || w < 2 || h < 2 || !Gfx.Device.Ready || !UiUp()) return;
        int ow = Display.Width, oh = Display.Height;
        Display.Width = w; Display.Height = h;
        try { Changed(ow, oh); }
        catch (Exception e) { Log.Warn("screen: " + (e.InnerException ?? e)); }
    }

    /// The game's UIManager comes with the Bundle scene. Asking for its Instance before that makes an
    /// empty one in its place; the real one then removes itself, and the game stays at the logo with
    /// an exception a frame (GitHub #93: the device turned in the first seconds). Until it is there
    /// the game keeps the shape it started with.
    static bool UiUp() => uiUp || (uiUp = UnityEngine.Object.FindObjectOfType(Game.GetType("UIManager")!) != null);
    static bool uiUp;

    static int widthsW, widthsH;
    static int[][]? ownWidths;      // Memoria's list as it is, [field, width]

    /// Memoria holds a field's width against 220 lines of the screen to lay the field out
    /// (OnWidescreenSupportChanged) and against 224 to decide whether it is narrow (IsNarrowMap: the
    /// scroll's limits, the camera). Between the two a field was laid out for the whole screen with
    /// the limits of a narrow one: the first room (480 wide) on a 19.5:9 phone, where the light went
    /// 82 to the left of Zidane and left them in the dark; every field without a width of its own (500)
    /// at 20.1:9. Such a field counts as wide here for both; it is short of the screen by 8 at most.
    static void MapWidths(int w, int h) {
        var f = Game.GetType("NarrowMapList")!.GetField("MapWidthList", F)!;
        ownWidths ??= (int[][])f.GetValue(null)!;
        int screen = 220 * w / h, field = 224 * w / h, n = 0;
        if (w <= 2 * h) { f.SetValue(null, ownWidths); return; }     // Memoria's list is tuned for 16:9 and 16:10
        var list = new System.Collections.Generic.List<int[]>();
        foreach (var e in ownWidths) {
            bool between = e[1] > screen && e[1] <= field;
            if (between) n++;
            list.Add(between ? new[] { e[0], field + 1 } : e);
        }
        if (500 > screen && 500 <= field) {     // MapWidth's answer for a field that is not listed
            var listed = new System.Collections.Generic.HashSet<int>();
            foreach (var e in ownWidths) listed.Add(e[0]);
            for (int id = 1; id < 3100; id++) if (listed.Add(id)) { list.Add(new[] { id, field + 1 }); n++; }
        }
        f.SetValue(null, n == 0 ? ownWidths : list.ToArray());
        if (n > 0) Log.Info($"screen: {w}x{h}, {n} fields of {screen + 1} to {field} count as wide");
    }

    static void Changed(int ow, int oh) {
        var map = Game.GetType("FieldMap")!;
        var ui = Game.GetType("UIManager")!;
        int half = Half(map);
        float content = ((Vector2)ui.GetField("UIContentSize", F)!.GetValue(null)!).x;

        map.GetMethod("OnWidescreenSupportChanged", F)!.Invoke(null, null);
        Set(map, "ActualPsxScreenWidth", map.GetMethod("CalcActualPsxScreenWidth", F)?.Invoke(null, null));
        map.GetMethod("OnWidescreenSupportChanged", F)!.Invoke(null, null);      // NarrowMapList goes by ActualPsxScreenWidth

        // the menus: 1080 high, as wide as the picture; the scale from the PlayStation's pixels keeps
        // its value because OriginScreenSize grows with it
        var origin = ui.GetField("OriginScreenSize", F)!;
        var o = (Vector2)origin.GetValue(null)!;
        if (map.GetMethod("CalcPsxFieldWidth", F)?.Invoke(null, null) is short fw) { o.x = fw; origin.SetValue(null, o); }
        var um = typeof(PersistenSingleton<>).MakeGenericType(ui).GetProperty("Instance")!.GetValue(null);
        ui.GetMethod("OnWidescreenSupportChanged", F)!.Invoke(um, null);
        float dc = ((Vector2)ui.GetField("UIContentSize", F)!.GetValue(null)!).x - content;
        if (dc != 0) {
            var dialog = Game.GetType("Dialog")!;
            AddStatic(dialog, "DialogLimitRight", dc);
            AddStatic(dialog, "kCenterX", dc / 2);
            var help = Game.GetType("HelpDialog")!;
            foreach (var n in new[] { "FF9HELP_MAXX", "FF9HELP_MAXW", "FF9HELP_DEFMAXX", "FF9HELP_DEFMAXW" }) AddStatic(help, n, dc);
            if (help.GetField("DefaultClipRect", F) is { } clip && clip.GetValue(null) is Vector4 r) { r.z += dc; clip.SetValue(null, r); }
        }
        Game.GetType("SFX")?.GetMethod("UpdateScreenSize", F)?.Invoke(null, null);
        if (!played) ScreenWide(map);

        int d = Half(map) - half;
        if (d != 0) MoveField(map, d);
        Log.Info($"screen: {ow}x{oh} -> {Display.Width}x{Display.Height}, half field {half} -> {half + d}, menus {content:0} -> {content + dc:0}");
    }

    /// FieldMap.OnWidescreenSupportChanged narrows the field to the width of the field that is loaded
    /// (fldMapNo). Before the first field there is none: a change at the logo or the title (the window
    /// getting its real size while the game starts) narrowed it for field 0 to 320, and the first room
    /// was then laid out from that, half of it off to the side, in the dark (GitHub #103). Until a field
    /// has been played the widths are the screen's, as FieldMap's static constructor makes them.
    static void ScreenWide(Type map) {
        short Calc(string name) => (short)map.GetMethod(name, F)!.Invoke(null, null)!;
        short fw = Calc("CalcPsxFieldWidth"), sw = Calc("CalcPsxScreenWidth");
        Set(map, "PsxFieldWidth", fw);
        Set(map, "PsxScreenWidth", sw);
        Set(map, "HalfFieldWidth", (short)(fw / 2));
        Set(map, "HalfScreenWidth", (short)(sw / 2));
        foreach (var axis in new[] { "X", "Y" })
            if (map.GetMethod("CalcShaderMul" + axis, F)?.Invoke(null, null) is float mul) {
                Set(map, "ShaderMul" + axis, mul);
                Shader.SetGlobalFloat("_Mul" + axis, mul);
            }
    }
    static bool played;     // a field, battle or the world map has been loaded

    static int Half(Type map) => Convert.ToInt32(map.GetField("HalfFieldWidth", F)!.GetValue(null));
    static void Set(Type t, string name, object? v) { if (v != null) t.GetField(name, F)?.SetValue(null, v); }
    static void AddStatic(Type t, string name, float d) {
        var f = t.GetField(name, F);
        if (f == null) return;
        if (f.FieldType == typeof(int)) f.SetValue(null, (int)f.GetValue(null)! + (int)MathF.Round(d));
        else if (f.FieldType == typeof(float)) f.SetValue(null, (float)f.GetValue(null)! + d);
    }

    /// The loaded field's own places, all counted from minus HalfFieldWidth, after it grew by d.
    static void MoveField(Type map, int d) {
        if (Player.LastSceneLoaded != "FieldMap") return;
        var ee = Game.GetType("EventEngine")!;
        object? field = ee.GetField("fieldmap", F)!.GetValue(typeof(PersistenSingleton<>).MakeGenericType(ee).GetProperty("Instance")!.GetValue(null));
        if (field is not UnityEngine.Object uo || uo == null) return;
        object? Get(object? on, string name) => on?.GetType().GetField(name, F)?.GetValue(on);
        void Shift(string name) {
            var f = map.GetField(name, F);
            if (f?.GetValue(field) is Vector2 v) { v.x -= d; f.SetValue(field, v); }
            else if (f?.GetValue(field) is float x) f.SetValue(field, x - d);
        }
        // where the characters, the effects and the camera are measured from, the scroll, a scroll under way
        foreach (var n in new[] { "offset", "curVRP", "orgVRP", "parallaxOrg", "charOffset", "startPoint", "prevScr", "Prev_CamPositionX" }) Shift(n);
        var offset = (Vector2)map.GetField("offset", F)!.GetValue(field)!;
        Shader.SetGlobalFloat("_OffsetX", offset.x);
        object ff9 = FF9StateSystem.Common.FF9;
        ff9.GetType().GetField("projectionOffset", F)?.SetValue(ff9, offset);

        if (Get(Get(field, "scene"), "cameraList") is IList cams) {
            bool background = false;
            foreach (var cam in cams) {
                if (!background && Get(cam, "transform") is Transform ct && ct != null && ct.parent != null) { Move(ct.parent, d); background = true; }
                if (Get(cam, "projectedWalkMesh") is GameObject pw && pw != null) Move(pw.transform, d);
            }
        }
        // the walkmesh's triangles as the screen sees them are made per camera from the offset
        object? mesh = Get(field, "walkMesh");
        if (Get(mesh, "trisPerCamera") is Array tris) {
            Array.Clear(tris, 0, tris.Length);
            mesh!.GetType().GetMethod("ProcessBGI", F, null, Type.EmptyTypes, null)?.Invoke(mesh, null);
        }
        MoveRain(d);
        // the frames Memoria fills in must not start from the old places
        Game.GetType("Memoria.SmoothFrameUpdater_Field")?.GetProperty("Skip", F)?.SetValue(null, 1);
    }

    static void MoveRain(int d) {
        var f = typeof(FieldRainRenderer).GetField("offset", F);
        if (f == null) return;
        foreach (var rain in UnityEngine.Object.FindObjectsOfType<FieldRainRenderer>())
            if (f.GetValue(rain) is Vector2 v) { v.x -= d; f.SetValue(rain, v); }
    }

    static void Move(Transform t, int d) { var p = t.localPosition; p.x -= d; t.localPosition = p; }
}
