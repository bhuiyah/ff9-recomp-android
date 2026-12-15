// Settings > Game > Battle camera (FF9_BATTLE_CAMERA=1, GitHub #109): in battle the right stick turns the camera
// around the middle of the picture, up and down with L2 held zooms, and R3 goes back to the game's own view.
// The game's camera (SFX.UpdateCamera sets worldToCameraMatrix every frame, from the effect plugin) is left as it
// is: this is a turn and a zoom on top of it. Battle effects are drawn in the screen places the plugin worked out
// for its own camera, so while a spell's plays the turn eases away, and comes back when it is over. It also eases
// away outside the battle proper (its opening, a win or a loss), and each battle starts with the game's view.
// Regular attacks (Memoria's "short" effects, which never move the camera, and actions with no effect) leave the
// player's view alone: the game's camera under the turn is held where it was, and the attack's flashes, recorded on
// the screen before it plays, are moved to where the target is seen now (Flash).
using System;
using System.Collections;
using System.Collections.Generic;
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

    static MethodInfo? isShort;
    static bool acting;                             // an action is under way
    static Matrix4x4? idle;                         // the game's matrix when none was
    static Matrix4x4 held; static float hold, holdFor;      // the game's matrix kept under the turn during plain actions

    /// A regular attack's effect: its frames' vertices, in screen places as the game's camera saw it when it was loaded.
    sealed class Shot { public Matrix4x4 View; public float Depth; public bool Known, Failed; }
    static readonly System.Runtime.CompilerServices.ConditionalWeakTable<object, Shot> shots = new();
    static readonly Dictionary<Vector3[], Shot> flashes = new(ReferenceEqualityComparer.Instance);

    /// An action with a battle effect other than a regular attack's is under way, from before the effect's first
    /// frame (time to ease away).
    static bool EffectPlays() {
        acting = false;
        actions ??= Type.GetType("UnifiedBattleSequencer, Assembly-CSharp")?.GetField("runningActions", F) ?? throw new MissingMemberException("runningActions");
        if (actions.GetValue(null) is not IList l) return false;
        acting = l.Count > 0;
        if (!acting && flashes.Count > 0) flashes.Clear();
        bool plays = false;
        for (int i = 0; i < l.Count; i++) {
            sfxList ??= l[i]!.GetType().GetField("sfxList", F) ?? throw new MissingMemberException("sfxList");
            if (sfxList.GetValue(l[i]) is not IList { Count: > 0 } fx) continue;
            foreach (var sfx in fx) if (sfx != null && !Plain(sfx)) plays = true;
        }
        return plays;
    }

    /// A regular attack's effect whose flashes can follow the turn.
    static bool Plain(object sfx) {
        isShort ??= sfx.GetType().GetMethod("IsShortSpecialEffect", F) ?? throw new MissingMemberException("IsShortSpecialEffect");
        if (!(bool)isShort.Invoke(null, new[] { G(sfx, "id") })!) return false;
        var shot = shots.GetOrCreateValue(sfx);
        if (shot.Known) return !shot.Failed;
        if (Battle() is { CustomView: { } v }) shot.View = v;       // the plugin's camera as it is being recorded
        if (G(sfx, "loadHasEnded") is not true) return true;
        shot.Known = true;
        // one kept as a model is placed with WorldToScreenPoint, which has the turn already
        if (G(G(sfx, "mesh"), "data") is not IDictionary data) return true;
        if (G(G(sfx, "sfxRequest"), "trg") is not Array { Length: > 0 } trg || G(trg.GetValue(0), "gameObject") is not GameObject go || go == null) { shot.Failed = true; return false; }
        var at = go.transform.position;
        shot.Depth = -(shot.View.m20 * at.x + shot.View.m21 * at.y + shot.View.m22 * at.z + shot.View.m23);
        if (!(shot.Depth > 1)) { shot.Failed = true; return false; }
        int n = 0;
        foreach (var mesh in data.Values)
            if (G(mesh, "raw") is IDictionary frames)
                foreach (var f in frames.Values) if (G(f, "vertex") is Vector3[] { Length: > 0 } vs) { flashes[vs] = shot; n++; }
        if (trace) Log.Info($"battle camera: attack effect {G(sfx, "id")}, {n} meshes, target {shot.Depth:0} away");
        return true;
    }

    static Gfx.NCamera? Battle() {
        foreach (var c in Gfx.Cameras.Live) if (c.GameObject.Name == "Battle Camera") return c;
        return null;
    }

    /// A regular attack's flash about to be drawn (Pipeline.DrawMeshNow), in the 320-wide picture's places with its
    /// depth as z: moved and sized to where the turned camera sees that point. False: behind the camera, not drawn.
    public static bool Flash(Gfx.NMesh mesh, in Matrix4x4 screen) {
        if (cam == null || flashes.Count == 0 || !flashes.TryGetValue(mesh.Vertices, out var shot) || cam.CustomView is not { } now) return true;
        var vs = mesh.Vertices;
        float x0 = float.MaxValue, x1 = float.MinValue, y0 = x0, y1 = x1, z = 0;
        foreach (var v in vs) { x0 = Math.Min(x0, v.x); x1 = Math.Max(x1, v.x); y0 = Math.Min(y0, v.y); y1 = Math.Max(y1, v.y); z -= v.z; }
        z /= vs.Length;
        // one over the whole picture (a flash of light) stays over it
        if ((x1 - x0) * Math.Abs(screen.m00) > 1.9f && (y1 - y0) * Math.Abs(screen.m11) > 1.9f) return true;
        // the game draws a flash some 200 to 550 nearer than the target, to be in front of it: turned from there it
        // would land beside the target, so it is turned at the target's depth and brought nearer again
        float d = z > shot.Depth * 0.2f && z < shot.Depth * 3 ? z + Math.Clamp(shot.Depth - z, -700, 700) : shot.Depth;
        var p = cam.Projection;
        float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2;
        // its middle, from the picture into the recording camera's space, the world, and the camera drawn with
        var at = new Vector3((screen.m00 * cx + screen.m03 + p.m02) * d / p.m00, (screen.m11 * cy + screen.m13 + p.m12) * d / p.m11, -d);
        var go = Mul(View(cam, now), Core.M.Inverse(shot.View));
        float x = go.m00 * at.x + go.m01 * at.y + go.m02 * at.z + go.m03, y = go.m10 * at.x + go.m11 * at.y + go.m12 * at.z + go.m13;
        float nd = -(go.m20 * at.x + go.m21 * at.y + go.m22 * at.z + go.m23);
        if (nd < 50) return false;
        float k = d / nd;
        float nx = ((p.m00 * x / nd - p.m02) - screen.m03) / screen.m00, ny = ((p.m11 * y / nd - p.m12) - screen.m13) / screen.m11;
        // the vertices and not the matrix: SFX_*.txt multiply x and y by the vertex's own z
        var to = new Vector3[vs.Length];
        for (int i = 0; i < vs.Length; i++) to[i] = new Vector3(nx + (vs[i].x - cx) * k, ny + (vs[i].y - cy) * k, Math.Min(vs[i].z + d - nd, -1));
        mesh.Vertices = to; mesh.Dirty = true;      // shared by all of them: the next one sets its own
        if (trace && Clock.Frame % 5 == 0) Log.Info($"battle camera: flash at {cx:0},{cy:0} z {z:0} (target {shot.Depth:0}) -> {nx:0},{ny:0} x{k:0.00}");
        return true;
    }

    static void Reset() { yaw = tilt = amount = 0; zoom = 1; cam = null; have = false; hold = holdFor = 0; idle = null; flashes.Clear(); }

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
            bool show = moved && proper;
            if (EffectPlays()) show = false;
            // a plain action: the game's own camera moves (an enemy's attack often has one) wait under the turn
            bool keep = show && acting && idle != null;
            if (keep && hold == 0) { held = amount > 0 ? idle!.Value : Battle()?.CustomView ?? idle!.Value; hold = 1; }
            holdFor = keep ? 0.5f : Math.Max(0, holdFor - dt);     // attacks follow one another with a few frames between
            if (keep) hold = Math.Min(1, hold + dt / 0.2f); else if (!show || holdFor == 0) hold = Math.Max(0, hold - dt / (show ? 0.4f : 0.2f));
            amount = Math.Clamp(amount + (show ? dt / 0.4f : -dt / 0.2f), 0, 1);
            if (!moved) amount = 0;
            cam = null; have = false;
            var bc = moved ? Battle() : null;
            if (!acting || idle == null) idle = bc?.CustomView;
            if (amount > 0) cam = bc; else hold = 0;
            if (trace && Clock.Frame % 30 == 0) Log.Info($"battle camera: yaw {yaw:0.0} tilt {tilt:0.0} zoom {zoom:0.00} amount {amount:0.00} hold {hold:0.00} acting {acting} proper {proper} camera {cam != null}{Raw()}");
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
        from = v; to = Turned(hold > 0 ? Between(v, held, hold * hold * (3 - 2 * hold)) : v); have = true;
        return to;
    }

    /// From one camera matrix to another (both turns and places): k 0 the first, 1 the second.
    static Matrix4x4 Between(Matrix4x4 a, Matrix4x4 b, float k) {
        if (k >= 1) return b;
        // the turn from a to b, as an axis and an angle, and where each camera stands
        var r = Mul(Place(b, default), Core.M.Inverse(Place(a, default)));
        float angle = MathF.Acos(Math.Clamp((r.m00 + r.m11 + r.m22 - 1) / 2, -1, 1));
        var axis = new Vector3(r.m21 - r.m12, r.m02 - r.m20, r.m10 - r.m01);
        float len = MathF.Sqrt(axis.x * axis.x + axis.y * axis.y + axis.z * axis.z);
        var turn = len < 1e-4f ? (angle < 1 ? Core.M.Identity : r)
            : Rotation(new Vector3(axis.x / len, axis.y / len, axis.z / len), k * angle * 180 / MathF.PI);
        var ia = Core.M.Inverse(a); var ib = Core.M.Inverse(b);
        return Place(Mul(turn, Place(a, default)), new Vector3(ia.m03 + (ib.m03 - ia.m03) * k, ia.m13 + (ib.m13 - ia.m13) * k, ia.m23 + (ib.m23 - ia.m23) * k));
    }

    /// A camera matrix's turn, standing at p.
    static Matrix4x4 Place(Matrix4x4 m, Vector3 p) {
        m.m03 = -(m.m00 * p.x + m.m01 * p.y + m.m02 * p.z);
        m.m13 = -(m.m10 * p.x + m.m11 * p.y + m.m12 * p.z);
        m.m23 = -(m.m20 * p.x + m.m21 * p.y + m.m22 * p.z);
        return m;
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
