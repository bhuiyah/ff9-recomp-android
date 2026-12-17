// Abilities that are in a character's list but that no active mod defines (GitHub #115).
// A mod's options can be made for another mod ("Compatibility for Alternate Fantasy" in the Kupo Heroes Pack): the
// character's list then names abilities that only exist with that mod. With it off, the Ability menu looked them up,
// threw, and stayed empty: no skills, nothing to equip. Here those entries become the empty entry the game's own lists
// have (ID 0, which every reader skips), so the rest of the list works. The entries keep their places: a character's AP
// goes by them. The commands' lists in battle are treated the same.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;

namespace FF9Engine.Core;

public static class AbilityLists {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static readonly bool off = Environment.GetEnvironmentVariable("FF9_TEST_NO_ABILITY_LISTS") != null;

    /** Before a scene with menus starts; a save's AP is in the characters by then. */
    public static void SceneLoaded(string scene) {
        if (off || scene is not ("FieldMap" or "WorldMap" or "BattleMap")) return;
        try { Clean(); }
        catch (Exception e) { Log.Once("abilitylists", "ability lists: left as they are: " + (e.InnerException ?? e)); }
    }

    static void Clean() {
        var game = typeof(FF9StateSystem).Assembly;
        var abil = game.GetType("FF9.ff9abil");
        var lists = abil?.GetField("_FF9Abil_PaData", F)?.GetValue(null) as IDictionary;
        var support = abil?.GetField("_FF9Abil_SaData", F)?.GetValue(null) as IDictionary;
        var actions = game.GetType("FF9BattleDB")?.GetField("CharacterActions", F)?.GetValue(null) as IDictionary;
        var entry = game.GetType("Memoria.Data.CharacterAbility");
        FieldInfo? id = entry?.GetField("Id", F), ap = entry?.GetField("Ap", F);
        PropertyInfo? passive = entry?.GetProperty("IsPassive", F), sa = entry?.GetProperty("PassiveId", F), aa = entry?.GetProperty("ActiveId", F);
        if (lists == null || support == null || actions == null || id == null || ap == null || passive == null || sa == null || aa == null) {
            Log.Once("abilitylists", "ability lists: this Memoria keeps them its own way");
            return;
        }
        foreach (DictionaryEntry kv in lists) {
            if (kv.Value is not Array list) continue;
            List<string>? gone = null;
            foreach (object a in list) {
                if ((int)id.GetValue(a)! == 0) continue;
                bool p = (bool)passive.GetValue(a)!;
                object which = (p ? sa : aa).GetValue(a)!;
                if ((p ? support : actions).Contains(which)) continue;
                (gone ??= new()).Add((p ? "SA " : "AA ") + Convert.ToInt32(which));
                id.SetValue(a, 0);
                ap.SetValue(a, 0);
            }
            if (gone != null) Log.Info($"ability lists: {kv.Key} has abilities that no active mod defines, left out: {string.Join(", ", gone)}");
        }
        var command = game.GetType("Memoria.Data.CharacterCommand");
        FieldInfo? type = command?.GetField("Type", F), entries = command?.GetField("ListEntry", F);
        if (type == null || entries == null || game.GetType("Memoria.Database.CharacterCommands")?.GetField("Commands", F)?.GetValue(null) is not IDictionary commands) return;
        foreach (DictionaryEntry kv in commands) {
            if (type.GetValue(kv.Value)!.ToString() != "Ability" || entries.GetValue(kv.Value) is not int[] list) continue;
            for (int i = 0; i < list.Length; i++) {
                if (list[i] <= 0 || actions.Contains(Enum.ToObject(aa.PropertyType, list[i]))) continue;
                Log.Info($"ability lists: command {Convert.ToInt32(kv.Key)} has ability {list[i]}, which no active mod defines: left out");
                list[i] = 0;
            }
        }
    }
}
