// FF9_TRACE_BATTLE=1 (tests, GitHub #29): the battle's units (id, slot, model number, HP, whether the script sees them)
// and the enemy scripts' own variables, as they change.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using System.Text;

namespace FF9Engine.Core;

public static class BattleTrace {
    static readonly bool on = Environment.GetEnvironmentVariable("FF9_TRACE_BATTLE") != null;
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static string last = "";
    static Type? T(string n) => typeof(FF9StateSystem).Assembly.GetType(n);
    static object? G(object? o, string n) => o?.GetType().GetField(n, F)?.GetValue(o) ?? o?.GetType().GetProperty(n, F)?.GetValue(o);

    // GitHub #121 (battles at half speed on one device): each battle's 4th to 14th second in the log, so that a report
    // shows it: the frames and the game's battle ticks per real second (15 at BattleTPS 15) and how fast the engine's
    // clock ran. FF9_TRACE_BATTLE_SPEED=1 (tests): every 2 s of a battle, with how much the ATB gauges filled
    static readonly bool speed = Environment.GetEnvironmentVariable("FF9_TRACE_BATTLE_SPEED") != null;
    static readonly System.Diagnostics.Stopwatch real = new();
    static int frames, ticks; static double atb; static readonly Dictionary<object, int> gauge = new();
    static int counter = -1;
    static bool told; static float clock0, started;
    static void Speed() {
        if (Player.LastSceneLoaded != "BattleMap") { real.Reset(); counter = -1; told = false; return; }
        if (told) return;
        if (!real.IsRunning) { real.Restart(); frames = ticks = 0; atb = 0; started = Clock.Unscaled; clock0 = Clock.Now; }
        if (!speed && Clock.Unscaled - started < 4) { real.Restart(); clock0 = Clock.Now; return; }
        frames++;
        var battle = G(typeof(FF9StateSystem).GetProperty("Battle", F)?.GetValue(null), "FF9Battle");
        int c = Convert.ToInt32(G(battle, "btl_cnt") ?? 0);
        if (counter >= 0 && c != counter) ticks += (c - counter) & 0xff;
        counter = c;
        if (speed) for (var u = G(G(battle, "btl_list"), "next"); u != null; u = G(u, "next")) {
            int at = Convert.ToInt32(G(G(u, "cur"), "at") ?? 0);
            if (gauge.TryGetValue(u, out int was) && at > was) atb += at - was;
            gauge[u] = at;
        }
        if (real.ElapsedMilliseconds < (speed ? 2000 : 10000)) return;
        double s = real.Elapsed.TotalSeconds;
        Log.Info($"battle speed: {frames / s:F1} frames, {ticks / s:F1} ticks per second{(speed ? $", ATB {atb / s:F0}" : "")}; clock {(Clock.Now - clock0) / s:F2}x, time scale {UnityEngine.Time.timeScale}");
        told = !speed; clock0 = Clock.Now;
        frames = ticks = 0; atb = 0; real.Restart();
    }

    public static void Tick() {
        try { Speed(); } catch (Exception e) { Log.Once("battlespeed", "battle speed: " + e.Message); }
        if (!on || Player.LastSceneLoaded != "BattleMap") return;
        try {
            var b = new StringBuilder();
            var state = typeof(FF9StateSystem).GetProperty("Battle", F)?.GetValue(null);
            var battle = G(state, "FF9Battle");
            var scrp = T("btl_scrp")!;
            b.Append("map ").Append(G(state, "battleMapIndex")).Append(" list ").Append(scrp.GetMethod("GetBattleID", F)!.Invoke(null, new object[] { 0u }));
            for (var u = G(G(battle, "btl_list"), "next"); u != null; u = G(u, "next")) {
                var bi = G(u, "bi");
                b.Append($" | id {G(u, "btl_id")} slot {G(bi, "slot_no")} line {G(bi, "line_no")} player {G(bi, "player")} gone {G(bi, "disappear")} hp {G(G(u, "cur"), "hp")}");
                if (Convert.ToInt32(G(bi, "player")) != 0) b.Append(" model ").Append(scrp.GetMethod("GetHackedSerialNumber", F)?.Invoke(null, new[] { u }) ?? "?");
            }
            var ee = typeof(PersistenSingleton<>).MakeGenericType(T("EventEngine")!).GetProperty("Instance")!.GetValue(null);
            for (var l = G(G(ee, "_context"), "activeObj"); l != null; l = G(l, "next")) {
                var o = G(l, "obj");
                if (o == null) continue;
                int vofs = Convert.ToInt32(G(o, "vofs")) << 2;
                b.Append($" / sid {G(o, "sid")} uid {G(o, "uid")} ip {G(o, "ip")} vars");
                if (G(o, "buffer") is byte[] buf) for (int i = 0; i < 6 && vofs + i < buf.Length; i++) b.Append(' ').Append(buf[vofs + i]);
            }
            string s = b.ToString();
            if (s == last) return;
            last = s;
            Log.Info($"battle f{Clock.Frame}: {s}");
        } catch (Exception e) { Log.Once("battletrace", "battle trace: " + e); }
    }
}
