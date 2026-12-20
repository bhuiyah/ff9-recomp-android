// Abilities that are in a character's list but that no active mod defines (GitHub #115).
// A mod's options can be made for another mod ("Compatibility for Alternate Fantasy" in the Kupo Heroes Pack): the
// character's list then names abilities that only exist with that mod. With it off, the Ability menu looked them up,
// threw, and stayed empty: no skills, nothing to equip. Here those entries become the empty entry the game's own lists
// have (ID 0, which every reader skips), so the rest of the list works. The entries keep their places: a character's AP
// A save has each ability's AP under its ID, though, and loading looks the IDs up in the lists. So the IDs are back in
// their places while the game writes or reads a save: what was learned with the other mod is there again when it is on.
using System;
using System.Collections;
using System;
using System.Collections;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using FF9Engine.Native;

namespace FF9Engine.Core;

public static class AbilityLists {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static readonly bool off = Environment.GetEnvironmentVariable("FF9_TEST_NO_ABILITY_LISTS") != null;

    static readonly List<(object entry, object id, object ap)> left = new();
    static FieldInfo? id, ap;
    static MethodInfo? write, store, read;

    /** The game's two ways in to a save (JsonParser, called through its base class): the same calls, with the lists whole. */
    public static void Install() {
        if (off) return;
        var parser = typeof(FF9StateSystem).Assembly.GetType("JsonParser");
        MethodInfo? Own(string name, params string[] args) => parser?.GetMethods(F | BindingFlags.DeclaredOnly).FirstOrDefault(m => m.Name == name
            && m.ReturnType == typeof(void) && m.GetParameters().Select(p => p.ParameterType.Name).SequenceEqual(args));
        var save = Own("ParseFromFF9StateSystem");
        var load = Own("ParseToFF9StateSystem", "JSONClass");
        write = Own("ParseFromFF9StateSystem", "JSONClass", "JSONClass");
        store = Own("StoreData", "JSONClass");
        read = Own("ParseToFF9StateSystem", "JSONNode");
        if (save == null || load == null || write == null || store == null || read == null) {
            Log.Info("ability lists: this Memoria saves its own way");
            return;
        }
        Compat.Detour(save, typeof(AbilityLists).GetMethod(nameof(Save), F)!);
        Compat.Detour(load, typeof(AbilityLists).GetMethod(nameof(Load), F)!);
    }

    static void Save(object self) => Whole(() => {
        var node = write!.GetParameters()[0].ParameterType;
        object root = Activator.CreateInstance(node)!;
        Call(write, self, root, Activator.CreateInstance(node)!);
        Call(store!, self, root);
    });

    static void Load(object self, object root) => Whole(() => Call(read!, self, root));

    // what the game throws reaches its own handlers as it is
    static void Call(MethodInfo m, object self, params object[] args) => m.Invoke(self, BindingFlags.DoNotWrapExceptions, null, args, null);

    static void Whole(Action a) {
        foreach (var (entry, i, p) in left) { id!.SetValue(entry, i); ap!.SetValue(entry, p); }
        try { a(); }
        finally { foreach (var (entry, _, _) in left) Blank(entry); }
    }

    static void Blank(object entry) { id!.SetValue(entry, 0); ap!.SetValue(entry, 0); }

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
        id = entry?.GetField("Id", F);
        ap = entry?.GetField("Ap", F);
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
                left.Add((a, id.GetValue(a)!, ap.GetValue(a)!));
                Blank(a);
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
