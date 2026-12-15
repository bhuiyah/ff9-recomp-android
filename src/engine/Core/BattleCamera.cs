// Settings > Game > Battle camera (FF9_BATTLE_CAMERA=1, GitHub #109): in battle the right stick turns the camera
// around the middle of the picture, up and down with L2 held zooms, and R3 goes back to the game's own view.
// The game's camera (SFX.UpdateCamera sets worldToCameraMatrix every frame, from the effect plugin) is left as it
// is: this is a turn and a zoom on top of it. Battle effects are drawn in the screen places the plugin worked out
// for its own camera, so while one plays the turn eases away, and comes back when it is over. It also eases away
// outside the battle proper (its opening, a win or a loss), and each battle starts with the game's view.
using System;
using System.Collections;
using System.Reflection;
using UnityEngine;

namespace FF9Engine.Core;

public static class BattleCamera {
    static readonly bool on = Environment.GetEnvironmentVariable("FF9_BATTLE_CAMERA") == "1";
    static readonly bool trace = Environment.GetEnvironmentVariable("FF9_TRACE_BATTLECAM") != null;
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    const float TurnSpeed = 110, TiltSpeed = 60, ZoomSpeed = 0.9f;      // degrees, degrees, e-folds a second
    const float MinZoom = 0.45f, MaxZoom = 1.8f;                        // times the game's distance
    const float MinTilt = 3, MaxTilt = 75;                              // degrees above the ground

    static float yaw, tilt, zoom = 1, amount;       // amount: 0 the game's view, 1 the player's
    static bool failed;
    static Gfx.NCamera? cam;                        // the battle camera, while the turn applies
    static Matrix4x4 from, to;                      // the game's matrix, and it turned (one frame's answer)
    static bool have;

    static object? G(object? o, string n) => o?.GetType().GetField(n, F)?.GetValue(o) ?? o?.GetType().GetProperty(n, F)?.GetValue(o);
    static FieldInfo? actions, sfxList;

    /// An action with a battle effect is under way, from before the effect's first frame (time to ease away).
    static bool EffectPlays() {
        actions ??= Type.GetType("UnifiedBattleSequencer, Assembly-CSharp")?.GetField("runningActions", F) ?? throw new MissingMemberException("runningActions");
        if (actions.GetValue(null) is not IList l) return false;
        for (int i = 0; i < l.Count; i++) {
            sfxList ??= l[i]!.GetType().GetField("sfxList", F) ?? throw new MissingMemberException("sfxList");
            if (sfxList.GetValue(l[i]) is ICollection { Count: > 0 }) return true;
        }
        return false;
    }

    static void Reset() { yaw = tilt = amount = 0; zoom = 1; cam = null; have = false; }

    public static void Tick() {
        if (!on || failed) return;
        if (Player.LastSceneLoaded != "BattleMap") { if (cam != null || yaw != 0 || tilt != 0 || zoom != 1) Reset(); return; }
        try {
            float dt = Math.Min(UnityEngine.Time.unscaledDeltaTime, 0.1f);
            var ss = typeof(FF9StateSystem);
            var battle = G(ss.GetProperty("Battle", F)!.GetValue(null), "FF9Battle");
            bool proper = battle != null && Convert.ToInt32(G(battle, "btl_phase") ?? 0) == 4;     // PHASE_NORMAL
            bool paused = PersistenSingleton<UIManager>.Instance is { } ui && ui.IsPause;
            if (proper && !paused) {
                float x = Icalls.Pad.Axis(Icalls.Pad.Now.RX), y = Icalls.Pad.Axis(Icalls.Pad.Now.RY);
                if (Icalls.Pad.Now.LT > 100) {
                    zoom = Math.Clamp(zoom * MathF.Exp(y * ZoomSpeed * dt), MinZoom, MaxZoom);       // up: farther, as asked
                } else {
                    yaw = (yaw + x * TurnSpeed * dt) % 360;
                    tilt = Math.Clamp(tilt + y * TiltSpeed * dt, -MaxTilt, MaxTilt);
                }
                if (Icalls.Pad.Pressed(Icalls.Pad.RThumb)) reset = true;
            }
            if (reset) {       // back the short way round, then forget
                float k = MathF.Exp(-9 * dt);
                if (yaw > 180) yaw -= 360; else if (yaw < -180) yaw += 360;
                yaw *= k; tilt *= k; zoom = MathF.Pow(zoom, k);
                if (Math.Abs(yaw) < 0.2f && Math.Abs(tilt) < 0.2f && Math.Abs(zoom - 1) < 0.003f) { yaw = tilt = 0; zoom = 1; reset = false; }
            }
            bool moved = yaw != 0 || tilt != 0 || zoom != 1;
            bool show = moved && proper && !EffectPlays();
            amount = Math.Clamp(amount + (show ? dt / 0.4f : -dt / 0.2f), 0, 1);
            if (!moved) amount = 0;
            cam = null; have = false;
            if (amount > 0)
                foreach (var c in Gfx.Cameras.Live) if (c.GameObject.Name == "Battle Camera") { cam = c; break; }
            if (trace && Clock.Frame % 30 == 0) Log.Info($"battle camera: yaw {yaw:0.0} tilt {tilt:0.0} zoom {zoom:0.00} amount {amount:0.00} proper {proper} camera {cam != null}{Raw()}");
        } catch (Exception e) { failed = true; Reset(); Log.Warn("battle camera: " + (e.InnerException ?? e)); }
    }
    static bool reset;

    static string Raw() {
        foreach (var c in Gfx.Cameras.Live)
            if (c.GameObject.Name == "Battle Camera" && c.CustomView is { } v) return $" | game's: up {v.m01:0.00} {v.m11:0.00} {v.m21:0.00} at {v.m03:0} {v.m13:0} {v.m23:0}";
        return "";
    }

    /// The battle camera's matrix with the player's turn on it, for drawing and the places on screen (WorldToScreenPoint).
    /// Scripts that ask for the matrix get the game's own: SmoothFrameUpdater_Battle and SFXDataMesh.Render put back
    /// what they read, and the turn would be added to itself.
    public static Matrix4x4 View(Gfx.NCamera c, Matrix4x4 v) {
        if (c != cam || v == Core.M.Identity) return v;        // SFXRender.Render draws its flat effects with none
        if (have && v == from) return to;
        from = v; to = Turned(v); have = true;
        return to;
    }

    static Matrix4x4 Turned(Matrix4x4 v) {
        float a = amount * amount * (3 - 2 * amount);
        // the world's up, in camera space, whichever way the game's matrix has it
        var up = new Vector3(v.m01, v.m11, v.m21);
        if (up.y < 0) up = new Vector3(-up.x, -up.y, -up.z);
        float len = MathF.Sqrt(up.x * up.x + up.y * up.y + up.z * up.z);
        if (len < 1e-4f) return v;
        up = new Vector3(up.x / len, up.y / len, up.z / len);
        // the point looked at: on the camera's axis, as far as the middle of the battlefield
        float d = Math.Max(1500, -v.m23);
        // the tilt stays above the ground and short of straight down
        float high = MathF.Asin(Math.Clamp(up.z, -1, 1)) * 180 / MathF.PI;
        float t = Math.Clamp(high + tilt, Math.Min(MinTilt, high), Math.Max(MaxTilt, high)) - high;
        var m = Mul(Rotation(new Vector3(1, 0, 0), t * a), Rotation(up, yaw * a));
        // about the point (0, 0, -d), then out to the new distance
        float nd = d * MathF.Pow(zoom, a);
        var r = Mul(m, v);
        r.m03 += m.m02 * d; r.m13 += m.m12 * d; r.m23 += m.m22 * d - nd;
        return r;
    }

    static Matrix4x4 Mul(Matrix4x4 a, Matrix4x4 b) => Core.M.Mul(a, b);

    static Matrix4x4 Rotation(Vector3 n, float degrees) {
        float s = MathF.Sin(degrees * MathF.PI / 180), c = MathF.Cos(degrees * MathF.PI / 180), k = 1 - c;
        var m = Core.M.Identity;
        m.m00 = c + n.x * n.x * k; m.m01 = n.x * n.y * k - n.z * s; m.m02 = n.x * n.z * k + n.y * s;
        m.m10 = n.y * n.x * k + n.z * s; m.m11 = c + n.y * n.y * k; m.m12 = n.y * n.z * k - n.x * s;
        m.m20 = n.z * n.x * k - n.y * s; m.m21 = n.z * n.y * k + n.x * s; m.m22 = c + n.z * n.z * k;
        return m;
    }
}
