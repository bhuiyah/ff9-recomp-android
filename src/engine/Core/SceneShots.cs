// Tests (GitHub #112), from files/env.txt; the pictures go to files/sceneshots:
// FF9_TEST_SCENE_SHOTS=n: the last frame of each scene and the first n of the next one.
// FF9_TEST_MSG_SHOTS=n: the frame a battle number (UIFollowTarget) appears in and the two after it, n times.
// FF9_TEST_FLASHES=1: each frame is read back; one to six lit ones between black ones are a flash, and kept.
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using UnityEngine;

namespace FF9Engine.Core;

public static class SceneShots {
    static int Env(string n) => int.TryParse(Environment.GetEnvironmentVariable(n), out int v) ? v : 0;
    static readonly int first = Env("FF9_TEST_SCENE_SHOTS");
    static int messages = Env("FF9_TEST_MSG_SHOTS");
    static NScene? scene;
    static int since, after;
    static string? tag;
    static readonly HashSet<NMonoBehaviour> shown = new();

    static void Shot(string name) {
        string dir = Path.Combine(Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR") ?? ".", "..", "sceneshots");
        Directory.CreateDirectory(dir);
        Gfx.Device.Screenshot(Path.Combine(dir, $"f{Clock.Frame:D6}_{name}.png"));
    }

    static readonly bool flashes = Env("FF9_TEST_FLASHES") > 0;
    static bool wasBlack;
    static readonly List<(int frame, string scene, byte[] px)> run = new();

    static unsafe void Flashes() {
        int w = Gfx.Device.Width, h = Gfx.Device.Height;
        var px = new byte[w * h * 4];
        Gfx.GL.glBindFramebuffer(Gfx.GL.FRAMEBUFFER, 0);
        Gfx.GL.glPixelStorei(Gfx.GL.PACK_ALIGNMENT, 1);
        fixed (byte* p = px) Gfx.GL.glReadPixels(0, 0, w, h, Gfx.GL.RGBA, Gfx.GL.UNSIGNED_BYTE, p);
        int lit = 0, n = 0;
        for (int i = 0; i < px.Length; i += 4 * 61) { n++; if (px[i] + px[i + 1] + px[i + 2] > 60) lit++; }
        bool black = lit * 500 < n;
        if (!black) {
            if (wasBlack || run.Count > 0) { if (run.Count < 7) run.Add((Clock.Frame, ActiveName, px)); }
        } else {
            if (run.Count is > 0 and < 7)
                foreach (var (f, sc, p) in run) {
                    for (int i = 3; i < p.Length; i += 4) p[i] = 255;
                    string dir = Path.Combine(Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR") ?? ".", "..", "sceneshots");
                    Directory.CreateDirectory(dir);
                    Gfx.Png.Write(Path.Combine(dir, $"flash_f{f:D6}_{sc}.png"), p, w, h, flipY: true);
                    Log.Info($"flash f{f} in {sc}");
                }
            run.Clear();
        }
        wasBlack = black;
    }
    static string ActiveName => Player.ActiveScene?.Name ?? "";

    /// After a frame is drawn, before it is shown.
    public static void Drawn() {
        if (flashes) Flashes();
        if (first > 0) {
            if (Player.ActiveScene != scene) { scene = Player.ActiveScene; since = 0; }
            if (since < first && scene?.Name == "WorldMap") {
                // where the sky is and how the camera sees it, and the blocks that are on
                string at = "";
                var cam = GameObject.Find("WorldCamera")?.GetComponent<Camera>();
                if (cam != null) at += $" camera {cam.worldToCameraMatrix.inverse.GetColumn(3)} towards {-cam.worldToCameraMatrix.inverse.GetColumn(2)} far {cam.farClipPlane}";
                var world = Player.Behaviours.FirstOrDefault(b => b.Managed?.GetType().Name == "WMWorld")?.Managed;
                if (world?.GetType().GetProperty("SkyDome_Sky")?.GetValue(world) is Transform sky && sky != null) {
                    at += $" sky {sky.position} on {sky.gameObject.activeInHierarchy}";
                    if (cam != null && sky.GetComponentInChildren<Renderer>() is { } r && r != null) at += $" bounds {r.bounds.center} {r.bounds.extents} in view {cam.WorldToViewportPoint(r.bounds.center)}";
                }
                Log.Info($"world f{Clock.Frame}:{at}; fade {(Gfx.Globals.Vectors.TryGetValue(Shader.PropertyToID("_FadeColor_ABR2"), out var fade) ? fade : "none")}");
            }
            if (since++ < first) Shot($"{scene?.Name}_{since}");
        }
        if (messages <= 0 && after <= 0) return;
        foreach (var b in Player.Behaviours) {
            if (b.Managed?.GetType().Name != "UIFollowTarget") continue;
            if (!b.GameObject.ActiveInHierarchy) { shown.Remove(b); continue; }
            if (!shown.Add(b) || after > 0 || messages <= 0) continue;
            messages--; after = 3; tag = "message" + messages;
            Log.Info($"message f{Clock.Frame}: at {(b.GameObject.Transform.Managed as Transform)?.localPosition}");
        }
        if (after > 0) Shot($"{tag}_{4 - after--}");
    }
}
