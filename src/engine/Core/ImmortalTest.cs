// FF9_TEST_IMMORTAL=1 (tests): in battle, the party's maximum and current HP are held at 9999 every
// frame, so a low-level test party survives late-game formations (-memoria-battle N).
// FF9_TEST_IMMORTAL=2 also holds the enemies at 1 HP, so one hit ends the battle. Battle+
// (the Battle Assistance booster) is not enough for that: it ignores only hits that wouldn't kill.
using System;
using System.Collections;
using System.Reflection;

namespace FF9Engine.Core;

public static class ImmortalTest {
    static readonly bool on = Environment.GetEnvironmentVariable("FF9_TEST_IMMORTAL") != null;
    static readonly bool weak = Environment.GetEnvironmentVariable("FF9_TEST_IMMORTAL") == "2";
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;

    // FF9_TEST_EFFECT=n (tests): every enemy attack plays battle effect n (Memoria's SpecialEffect; 154 = LV5 Death)
    static readonly string? effect = Environment.GetEnvironmentVariable("FF9_TEST_EFFECT");
    static object? effectScene;

    static void Effect() {
        try {
            var battleState = Type.GetType("FF9StateSystem, Assembly-CSharp")?.GetProperty("Battle", F)?.GetValue(null);
            var battle = battleState?.GetType().GetField("FF9Battle", F)?.GetValue(battleState);
            var scene = battle?.GetType().GetField("btl_scene", F)?.GetValue(battle);
            if (scene == null || scene == effectScene || scene.GetType().GetField("atk", F)?.GetValue(scene) is not Array { Length: > 0 } atk || atk.GetValue(0) == null) return;
            effectScene = scene;
            foreach (var a in atk) {
                var info = a!.GetType().GetField("Info", F)!.GetValue(a)!;
                info.GetType().GetField("VfxIndex", F)!.SetValue(info, short.Parse(effect!));
                a.GetType().GetField("Vfx2", F)!.SetValue(a, ushort.Parse(effect!));
            }
            Log.Info($"test effect: {atk.Length} enemy attacks play effect {effect}");
        } catch (Exception e) { Log.Once("testeffect", "test effect: " + e); }
    }

    public static void Tick() {
        if (effect != null && Player.LastSceneLoaded == "BattleMap") Effect();
        if (!on || Player.LastSceneLoaded != "BattleMap") return;
        try {
            var ss = Type.GetType("FF9StateSystem, Assembly-CSharp");
            var battleState = ss?.GetProperty("Battle", F)?.GetValue(null);
            var battle = battleState?.GetType().GetField("FF9Battle", F)?.GetValue(battleState);
            if (battle?.GetType().GetMethod("EnumerateBattleUnits", F, null, Type.EmptyTypes, null)?.Invoke(battle, null) is not IEnumerable units) return;
            foreach (var u in units) {
                var t = u.GetType();
                if (t.GetProperty("IsPlayer", F)?.GetValue(u) is not true) {
                    var hp = t.GetProperty("CurrentHp", F);
                    if (weak && Convert.ToUInt32(hp!.GetValue(u)) > 1u) hp.SetValue(u, 1u);
                    continue;
                }
                var max = t.GetProperty("MaximumHp", F);
                var cur = t.GetProperty("CurrentHp", F);
                if (Convert.ToUInt32(max!.GetValue(u)) != 9999u) max.SetValue(u, 9999u);
                if (Convert.ToUInt32(cur!.GetValue(u)) != 9999u) cur.SetValue(u, 9999u);
            }
        } catch (Exception e) { Log.Once("immortal", "immortal test: " + e.Message); }
    }
}
