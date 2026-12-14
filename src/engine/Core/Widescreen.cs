// Battles and the world map in 16:9 after a field with a narrow camera (GitHub issue 5).
// Memoria's PSXCameraAspect narrows the camera to 4:3 for the field cameras in
// NarrowMapList.RestrictedCams, keyed by FF9.fldMapNo and EventEngine.fieldmap.camIdx. In a battle
// both still name the field it began in, so the first battle (begun in the Prima Vista's cargo
// room, map 50 camera 1) was drawn 4:3. That FieldMap is left over from the field scene (the next
// field makes a new one: HonoluluFieldMain), so its camera number is cleared once a battle or the
// world map is up, and no field camera matches.
//
// Memoria narrows those cameras only while the screen is under 401 of the PlayStation's pixels wide
// (16:9 is 391), and forces the whole of fields 50, 70, 501 and 507 narrow only above 478 (ultrawide).
// A 19.5:9 phone (2340x1080: 476) fell between the two: Baku's entrance in the Prima Vista (map 50
// camera 1, a background 320 wide) was drawn across the whole screen, the background sliding about
// with black on either side (GitHub issue 103). NarrowCams narrows such a camera on a wider screen,
// after PSXCameraAspect's LateUpdate, the way PSXCameraAspect does it under 401. The background
// slid because FieldMap.CenterCameraOnPlayer lets a camera whose background is narrower than the
// field follow the characters over [background - field, 0] (-165 to 0 at 476): Baku walking down
// the stairs took the background from one side of the screen to the other. Narrowed, the camera is
// held in the middle of that range, the background filling the narrowed picture as it filled the
// PlayStation's screen.
//
// The characters' shaders (PSX/FieldMapActor and the others) add the field's offset in clip space as
// _OffsetX * _MulX, _MulX being 1 / HalfFieldWidth: right while the camera shows the whole field
// width. Narrowed to 320 of 485, the camera's projection spreads 320 pixels over the picture, so the
// offset came out 320/485 of what it should be: Baku drawn about 28 pixels left of the stairs he walks
// down (#103, after 1.0.38). While a camera is narrowed _MulX is 1 / half the narrowed width.
// FieldMap.OnWidescreenSupportChanged puts its own back at every field tick, before this runs.
using System;
using System.Reflection;
using UnityEngine;

namespace FF9Engine.Core;

public static class Widescreen {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static PropertyInfo? instance;
    static FieldInfo? fieldmap, camIdx;
    static bool failed;

    public static void Tick() {
        if (failed || Player.LastSceneLoaded is not ("BattleMap" or "WorldMap")) return;
        try {
            if (instance == null) {
                var ee = typeof(FF9StateSystem).Assembly.GetType("EventEngine")!;
                instance = typeof(PersistenSingleton<>).MakeGenericType(ee).GetProperty("Instance")!;
                fieldmap = ee.GetField("fieldmap", F)!;
                camIdx = typeof(FF9StateSystem).Assembly.GetType("FieldMap")!.GetField("camIdx", F)!;
            }
            object? map = fieldmap!.GetValue(instance.GetValue(null));
            if (map == null) return;
            int cam = Convert.ToInt32(camIdx!.GetValue(map));
            if (cam == -1) return;
            camIdx.SetValue(map, Convert.ChangeType(-1, camIdx.FieldType));
            Log.Info($"widescreen: {Player.LastSceneLoaded} after field camera {cam}");
        } catch (Exception e) {
            failed = true;
            Log.Warn("widescreen: " + e);
        }
    }

    static readonly bool noMulX = Environment.GetEnvironmentVariable("FF9_TEST_NO_NARROW_MULX") != null;
    static Type? aspectType, mapType;
    static FieldInfo? restricted, actualWidth, fieldWidth, fieldHeight, fldMapNo, ratioF, borderF, sizeF;
    static UnityEngine.Object? aspect;
    static bool narrowFailed;
    static int lastNarrowed = -1;

    static MethodInfo? mainCamera;
    static FieldInfo? sceneF, bgW;

    static void HoldCamera(object map, int cam, float fw) {
        mainCamera ??= mapType!.GetMethod("GetMainCamera", F)!;
        sceneF ??= mapType!.GetField("scene", F)!;
        if (mainCamera.Invoke(map, null) is not Camera main || main == null) return;
        object? scene = sceneF.GetValue(map);
        if (scene?.GetType().GetField("cameraList", F)?.GetValue(scene) is not System.Collections.IList list || cam < 0 || cam >= list.Count) return;
        object? bg = list[cam];
        bgW ??= bg?.GetType().GetField("w", F);
        if (bg == null || bgW == null) return;
        float w = Convert.ToSingle(bgW.GetValue(bg));
        if (w >= fw) return;
        var p = main.transform.localPosition;
        p.x = Mathf.Round((w - fw) / 2f);
        main.transform.localPosition = p;
    }

    public static void NarrowCams() {
        if (narrowFailed || Player.LastSceneLoaded != "FieldMap") return;
        try {
            if (aspectType == null) {
                var game = typeof(FF9StateSystem).Assembly;
                aspectType = game.GetType("PSXCameraAspect")!;
                mapType = game.GetType("FieldMap")!;
                restricted = game.GetType("NarrowMapList")!.GetField("RestrictedCams", F)!;
                actualWidth = mapType.GetField("ActualPsxScreenWidth", F)!;
                fieldWidth = mapType.GetField("PsxFieldWidth", F)!;
                fieldHeight = mapType.GetField("PsxFieldHeightNative", F)!;
                ratioF = aspectType.GetField("Ratio", F); borderF = aspectType.GetField("Border", F); sizeF = aspectType.GetField("Size", F);
                var ee = game.GetType("EventEngine")!;
                instance ??= typeof(PersistenSingleton<>).MakeGenericType(ee).GetProperty("Instance")!;
                fieldmap ??= ee.GetField("fieldmap", F)!;
                camIdx ??= mapType.GetField("camIdx", F)!;
            }
            if (Convert.ToInt32(actualWidth!.GetValue(null)) < 401) return;     // without widescreen the field is 320 wide: nothing to cut
            object? map = fieldmap!.GetValue(instance!.GetValue(null));
            if (map == null) return;
            int no = FF9StateSystem.Common.FF9.fldMapNo, cam = Convert.ToInt32(camIdx!.GetValue(map));
            int width = 0;
            foreach (int[] e in (int[][])restricted!.GetValue(null)!)
                if (e[0] == no && e[1] == cam) width = e[2];
            if (width == 0) { lastNarrowed = -1; return; }
            float fw = Convert.ToSingle(fieldWidth!.GetValue(null)), fh = Convert.ToSingle(fieldHeight!.GetValue(null));
            float cut = Mathf.Min(width / fw, 1f);
            if (cut >= 1f) return;
            if (aspect == null) aspect = UnityEngine.Object.FindObjectOfType(aspectType!);
            if (aspect is not Component c || c == null) return;
            var camera = c.GetComponent<Camera>();
            if (camera == null) return;
            float sw = Screen.width, sh = Screen.height;
            float ratio = Mathf.Min(sw / fw, sh / fh);
            var size = new Vector2(fw * ratio * cut, fh * ratio);
            var rect = new Rect((sw - size.x) / sw / 2f, (sh - size.y) / sh / 2f, size.x / sw, size.y / sh);
            camera.rect = rect;
            HoldCamera(map, cam, fw);
            if (!noMulX) Shader.SetGlobalFloat("_MulX", 2f / (fw * cut));
            ratioF?.SetValue(aspect, ratio);
            sizeF?.SetValue(aspect, size);
            borderF?.SetValue(aspect, new Vector2(rect.x * sw, rect.y * sh));
            if (lastNarrowed != no * 100 + cam) {
                lastNarrowed = no * 100 + cam;
                Log.Info($"widescreen: field {no} camera {cam} narrowed to {width} of {fw}");
            }
        } catch (Exception e) {
            narrowFailed = true;
            Log.Warn("widescreen: narrow cams: " + e);
        }
    }
}
