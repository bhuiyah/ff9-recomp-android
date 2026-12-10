// Settings > Game > Battle+ revives (FF9_BPLUS_REVIVE=1, GitHub #94): while the Battle Assistance booster is on, a
// member of the party who falls gets up again with full HP and MP. The booster itself only keeps the HP of those
// still standing full (SettingsState.SetHPFull skips the fallen).
// As Auto-Life does it (AutoLifeStatusScript.OnDeath, btl_mot.DieSequence): HP, then the Death status off, then the
// standing pose. They fall first; the last one standing is caught at once, before the game counts the party as lost.
using System;
using System.Reflection;

namespace FF9Engine.Core;

public static class BattlePlus {
    static readonly bool on = Environment.GetEnvironmentVariable("FF9_BPLUS_REVIVE") == "1";
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    const ulong Death = 256;
    static bool failed;

    // by its simple name: Memoria has moved some of these between namespaces
    static Type T(string n) => Array.Find(typeof(FF9StateSystem).Assembly.GetTypes(), t => t.Name == n) ?? throw new MissingMemberException(n);
    static object? G(object? o, string n) => o?.GetType().GetField(n, F)?.GetValue(o) ?? o?.GetType().GetProperty(n, F)?.GetValue(o);
    static int I(object? o) => o == null ? 0 : Convert.ToInt32(o);

    public static void Tick() {
        if (!on || failed || Player.LastSceneLoaded != "BattleMap") return;
        try {
            var settings = typeof(FF9StateSystem).GetProperty("Settings", F)!.GetValue(null);
            if (G(settings, "IsBoosterButtonActive") is not bool[] active || !active[0]) return;
            var battle = G(typeof(FF9StateSystem).GetProperty("Battle", F)!.GetValue(null), "FF9Battle");
            if (battle == null || I(G(battle, "btl_phase")) != 4) return;      // PHASE_NORMAL: not the start, a win or a loss
            int standing = 0;
            for (var u = G(G(battle, "btl_list"), "next"); u != null; u = G(u, "next"))
                if (IsPlayer(u) && !IsDead(u)) standing++;
            for (var u = G(G(battle, "btl_list"), "next"); u != null; u = G(u, "next")) {
                if (!IsPlayer(u) || !IsDead(u)) continue;
                int seq = I(G(u, "die_seq"));
                if (seq >= 4 || standing == 0) { Revive(u); standing++; }
            }
        } catch (Exception e) { failed = true; Log.Warn("Battle+ revive: " + (e.InnerException ?? e)); }
    }

    static bool IsPlayer(object u) => I(G(G(u, "bi"), "player")) != 0;
    static bool IsDead(object u) => (Convert.ToUInt64(G(G(u, "stat"), "cur")) & Death) != 0;

    static void Revive(object u) {
        object cur = G(u, "cur")!, max = G(u, "max")!;
        Set(cur, "hp", G(max, "hp")!);
        Set(cur, "mp", G(max, "mp")!);
        var unit = Activator.CreateInstance(T("BattleUnit"), F, null, new[] { u }, null)!;
        var remove = Array.Find(T("btl_stat").GetMethods(F), m => m.Name == "RemoveStatus" && m.GetParameters().Length == 2)!;
        remove.Invoke(null, new[] { unit, Enum.ToObject(remove.GetParameters()[1].ParameterType, 8) });    // BattleStatusId.Death
        Array.Find(T("btl_mot").GetMethods(F), m => m.Name == "SetDefaultIdle")!.Invoke(null, Args("SetDefaultIdle", u));
        Log.Info($"Battle+: {G(unit, "Name")} is up again");
    }

    static object?[] Args(string name, object first) {
        var ps = Array.Find(T("btl_mot").GetMethods(F), m => m.Name == name)!.GetParameters();
        var a = new object?[ps.Length];
        a[0] = first;
        for (int i = 1; i < a.Length; i++) a[i] = ps[i].HasDefaultValue ? ps[i].DefaultValue : null;
        return a;
    }

    static void Set(object on, string field, object v) {
        var f = on.GetType().GetField(field, F);
        if (f != null) f.SetValue(on, v); else on.GetType().GetProperty(field, F)!.SetValue(on, v);
    }
}
