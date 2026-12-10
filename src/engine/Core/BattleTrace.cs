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

    public static void Tick() {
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
