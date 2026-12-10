// Cinna, Marcus and Blank in the battle scripts (GitHub #29).
// A battle's script has an object for each member of the party; Memoria makes them by the script's entry that is linked
// to the character (EventEngine.StartEvents, EventEngineUtils.GetEventCharacterSId). The game's own scripts have nine:
// Zidane to Amarant and Beatrix. The other three share the last of those, Quina's, Eiko's and Amarant's, as
// ff9play.CharacterIDToEventId still says, but this Memoria finds no entry for them and makes no object. What a
// script then asks about them is answered with another member's values, and those after them in the party move up
// one. Below the stage on the Prima Vista, Steiner's script looks for the one in the Pluto armour (Blank, model 17),
// found nobody and broke the armour of whoever was picked at random: a second Blank on the field.
// Here every member gets an entry: their own, else the one they share, else any that nobody in the party has (the
// characters that mods add). Battles only; fields ask Memoria's way.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using FF9Engine.Native;

namespace FF9Engine.Core;

public static class BattleActors {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance;
    static FieldInfo? link, mode;
    static MethodInfo? partyMember;
    static readonly bool off = Environment.GetEnvironmentVariable("FF9_TEST_NO_BATTLE_ACTORS") != null;

    static Type? T(string n) => typeof(FF9StateSystem).Assembly.GetType(n);

    public static void Install() {
        if (off) return;
        var table = T("ObjTable");
        link = table?.GetField("player_link", F);
        mode = typeof(FF9StateSystem).GetField("mode", F);
        partyMember = T("ETb")?.GetMethod("GetPartyMember", F, null, new[] { typeof(int) }, null);
        MethodInfo? find = null;
        foreach (var t in typeof(FF9StateSystem).Assembly.GetTypes())
            if (t.Name == "EventEngineUtils") find = t.GetMethod("GetEventCharacterSId", F);
        var ps = find?.GetParameters();
        // older Memorias look the entries up another way, without this mistake
        if (link == null || mode == null || partyMember == null || ps == null || ps.Length != 2 || ps[1].ParameterType != link.FieldType
            || Enum.GetUnderlyingType(link.FieldType) != typeof(int) || find!.ReturnType != typeof(int)) {
            Log.Info("battle actors: this Memoria finds them its own way");
            return;
        }
        Compat.Detour(find, typeof(BattleActors).GetMethod(nameof(Find), F)!);
    }

    const int None = -1, Quina = 5, Eiko = 6, Amarant = 7, Cinna = 8, Marcus = 9, Blank = 10;

    static int Link(object entry) => Convert.ToInt32(link!.GetValue(entry));

    static int Linked(IList table, int who) {
        for (int i = 0; i < table.Count; i++) if (Link(table[i]!) == who) return i;
        return -1;
    }

    static int Find(object objTable, int who) {
        var table = (IList)objTable;
        // CharacterId.NONE, whatever its number: it has no entry, but entries of no character are linked to it
        if (Enum.GetName(link!.FieldType, Enum.ToObject(link.FieldType, who)) == "NONE") return -1;
        int own = Linked(table, who);
        if (own >= 0) return own;
        try {
            var sys = typeof(PersistenSingleton<FF9StateSystem>).GetProperty("Instance", F)!.GetValue(null);
            if (Convert.ToInt32(mode!.GetValue(sys)) != 2) return -1;
            var party = new List<int>();
            for (int i = 0; i < 4; i++) party.Add(Convert.ToInt32(partyMember!.Invoke(null, new object[] { i })));
            var taken = new HashSet<int>();
            foreach (int m in party) { int e = Linked(table, m); if (e >= 0 && Name(m) != "NONE") taken.Add(e); }
            foreach (int m in party) {
                if (Name(m) == "NONE" || Linked(table, m) >= 0) continue;
                int shared = m == Cinna ? Quina : m == Marcus ? Eiko : m == Blank ? Amarant : None;
                int e = shared == None ? -1 : Linked(table, shared);
                for (int i = table.Count - 1; (e < 0 || taken.Contains(e)) && i >= 0; i--)
                    e = Name(Link(table[i]!)) != "NONE" ? i : -1;
                if (e < 0 || !taken.Add(e)) continue;
                if (m == who) return e;
            }
        } catch (Exception e) { Log.Once("battleactors", "battle actors: " + (e.InnerException ?? e)); }
        return -1;
    }

    static string? Name(int who) => Enum.GetName(link!.FieldType, Enum.ToObject(link.FieldType, who));
}
