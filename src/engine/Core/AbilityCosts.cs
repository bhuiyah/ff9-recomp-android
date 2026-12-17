// The support abilities of a save made with other magic stone costs (GitHub #114).
// Loading a save, the game adds up the stones of each character's abilities (PLAYER.ValidateSupportAbility). When the
// sum isn't what the save says is in use, it takes all of them off, whatever the reason. Mods such as Alternate Fantasy
// have costs of their own, so turning one on (or off) emptied every character who had a single ability on that costs
// something else now. Here the stones are counted again with the costs there are, and the abilities stay; when they no
// longer fit, the last ones put on come off until the rest does.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using FF9Engine.Native;

namespace FF9Engine.Core;

public static class AbilityCosts {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static readonly bool off = Environment.GetEnvironmentVariable("FF9_TEST_NO_ABILITY_COSTS") != null;
    static FieldInfo? cur, max, capa, equipped;
    static MethodInfo? update, points, enable;
    static PropertyInfo? name;

    public static void Install() {
        if (off) return;
        var game = typeof(FF9StateSystem).Assembly;
        var player = game.GetType("PLAYER");
        var validate = player?.GetMethod("ValidateSupportAbility", F, null, Type.EmptyTypes, null);
        points = player?.GetMethod("GetActiveSupportAbilityPoint", F, null, Type.EmptyTypes, null);
        cur = player?.GetField("cur", F);
        max = player?.GetField("max", F);
        equipped = player?.GetField("saExtended", F);
        name = player?.GetProperty("Name", F);
        capa = cur?.FieldType.GetField("capa", F);
        update = game.GetType("ff9play")?.GetMethod("FF9Play_SAFeature_Update", F);
        enable = game.GetType("FF9.ff9abil")?.GetMethods(F).FirstOrDefault(m => m.Name == "FF9Abil_SetEnableSA"
            && m.GetParameters() is { Length: 3 or 4 } p && p[0].ParameterType == player && p[1].ParameterType.IsEnum
            && p[2].ParameterType == typeof(bool) && (p.Length == 3 || p[3].ParameterType == typeof(bool)));
        if (validate == null || validate.ReturnType != typeof(void) || points == null || points.ReturnType != typeof(int) || max == null
            || equipped == null || capa == null || capa.FieldType != typeof(uint) || cur!.FieldType.IsValueType || update == null
            || update.GetParameters() is not { Length: 1 or 2 } u || u[0].ParameterType != player || enable == null) {
            Log.Info("ability costs: this Memoria checks a save's abilities its own way");
            return;
        }
        Compat.Detour(validate, typeof(AbilityCosts).GetMethod(nameof(Validate), F)!);
    }

    static int Points(object player) => (int)points!.Invoke(player, null)!;

    static void Enable(object player, object ability, bool on) =>
        enable!.Invoke(null, enable.GetParameters().Length == 3 ? new[] { player, ability, on } : new[] { player, ability, on, false });

    static void Validate(object self) {
        try {
            update!.Invoke(null, update.GetParameters().Length == 1 ? new[] { self } : new[] { self, false });
            object now = cur!.GetValue(self)!;
            long most = (uint)capa!.GetValue(max!.GetValue(self))!, free = (uint)capa.GetValue(now)!;
            int used = Points(self);
            if (free == most - used) return;
            var on = new List<object>();
            foreach (object a in (IEnumerable)equipped!.GetValue(self)!) on.Add(a);
            var gone = new List<object>();
            for (int i = on.Count - 1; i >= 0 && used > most; i--) {
                Enable(self, on[i], false);
                int left = Points(self);
                if (left < used) gone.Add(on[i]);
                else Enable(self, on[i], true);         // one that a mod forces: it costs nothing
                used = left;
            }
            capa.SetValue(now, (uint)Math.Max(0, most - used));
            Log.Info($"ability costs: {name?.GetValue(self)}: the save has {most - free} of {most} stones in use, now {used}; {on.Count - gone.Count} of {on.Count} abilities kept"
                + (gone.Count > 0 ? ", off: " + string.Join(", ", gone) : ""));
        } catch (Exception e) { Log.Once("abilitycosts", "ability costs: " + (e.InnerException ?? e)); }
    }
}
