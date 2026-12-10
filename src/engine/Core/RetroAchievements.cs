// RetroAchievements (Casual): fills a virtual PlayStation RAM with the game's state at the PlayStation
// game's addresses, for src/host/ra.c to evaluate RA's set against. RetroAchievementsLink.MIRRORS lists
// what is filled in here: an achievement that reads anything else is not run, so the two go together.
// How each address was identified is in docs/NOTES.md (RetroAchievements).
// FF9_TEST_RA_DIR (tests): the set and unlocks in a folder of their own, never sent; logs the values as they change.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;

namespace FF9Engine.Core;

public static unsafe class RetroAchievements {
    [DllImport("__Internal")] static extern byte* ff9_ra_init();
    [DllImport("__Internal")] static extern void ff9_ra_frame();
    [DllImport("__Internal")] static extern void ff9_ra_reset();

    static readonly bool log = Environment.GetEnvironmentVariable("FF9_TEST_RA_DIR") != null;
    static bool inited, inGame;
    static byte* ram;

    public static void Tick() {
        if (!inited) { inited = true; try { ram = ff9_ra_init(); } catch (Exception e) { Log.Warn("ra: " + e.Message); } }
        if (ram == null) return;
        string scene = Player.LastSceneLoaded;
        if (scene is not ("FieldMap" or "WorldMap" or "BattleMap" or "Ending")) {
            // the title and its menus (a load comes next: nothing may unlock from it). A card game only pauses
            if (scene is "Title" or "MainMenu" or "EndGame") inGame = false;
            return;
        }
        try { if (!Fill(scene)) return; } catch (Exception e) { Log.Once("ra" + e.GetType(), "ra: " + e); return; }
        if (!inGame) { inGame = true; ff9_ra_reset(); }
        ff9_ra_frame();
    }

    const int EVENT = 0x7AEF0, PLAYERS = 0x8B28C, PLAYER_SIZE = 0x90, KEY_ITEMS = 0x8B9C4, BTL = 0x109260, BTL_SIZE = 0xD0;
    const int FIELD = 10273, BATTLE = 4139, WORLD = 7000, ENDING = 551;

    // the PlayStation's number for a place (beside its field number), for the fields the set names
    static readonly Dictionary<int, int> Place = new() {
        { 52, 369 }, { 106, 1395 }, { 64, 553 }, { 164, 1220 }, { 303, 733 }, { 751, 442 }, { 1850, 0 }, { 1858, 356 }, { 1903, 1012 },
        { 1807, 719 }, { 2204, 709 }, { 2513, 693 }, { 1917, 684 }, { 911, 689 }, { 1911, 689 }, { 3100, 476 }, { 2918, 1286 },
        { 2908, 286 }, { 2905, 262 }, { 3053, 797 } };
    // the music's tempo there (beats per minute * 65536 / 300)
    static readonly Dictionary<int, int> Tempo = new() {
        { 52, 17476 }, { 751, 17476 }, { 106, 18569 }, { 3053, 18569 }, { 1917, 21845 }, { 1850, 26214 }, { 64, 29491 }, { 3100, 31676 } };
    // the PlayStation's mark of a battle (0x109B30), by the PC's battle scene
    static readonly Dictionary<int, int> Battle = new() {
        { 303, 62716 }, { 21, 63624 }, { 326, 61116 }, { 4, 61400 }, { 52, 62072 }, { 76, 61872 }, { 300, 61180 }, { 299, 61288 },
        { 74, 62984 }, { 73, 61404 }, { 75, 61268 }, { 107, 62304 }, { 116, 63788 }, { 0, 60464 }, { 525, 62876 }, { 200, 61160 },
        { 871, 62148 }, { 2, 61344 }, { 889, 61496 }, { 890, 60892 }, { 891, 61744 }, { 931, 61856 }, { 932, 61696 }, { 933, 62264 },
        { 934, 63720 }, { 935, 61784 }, { 937, 62512 }, { 936, 61688 }, { 938, 64448 }, { 191, 62144 }, { 211, 63928 }, { 57, 63928 },
        { 339, 61616 },
        // Grand Dragons of the world map
        { 278, 61388 }, { 277, 61388 }, { 280, 61388 }, { 622, 61388 }, { 625, 61388 }, { 624, 61388 }, { 621, 61388 }, { 620, 61388 },
        { 617, 61388 }, { 262, 61388 }, { 763, 61388 } };

    static void W8(int a, long v) => ram[a] = (byte)v;
    static void W16(int a, long v) => *(ushort*)(ram + a) = (ushort)Math.Clamp(v, 0, 65535);
    static void W32(int a, long v) => *(uint*)(ram + a) = (uint)Math.Clamp(v, 0, uint.MaxValue);

    static object? Get(object? o, string n) => Companion.Get(o, n);
    static long L(object? v) => Companion.L(v);

    static int frame;
    static string last = "";
    static object? playersOf;
    static readonly object?[] players = new object?[8];

    static bool Fill(string scene) {
        var ss = typeof(FF9StateSystem);
        var ff9 = Get(Get(ss, "Common"), "FF9");
        var ev = Get(Get(ss, "EventState"), "gEventGlobal") as byte[];
        var party = Get(ff9, "party");
        if (ff9 == null || ev == null || ev.Length < 0x800 || party == null) return false;
        Poke(ev, (int)L(Get(ff9, "fldMapNo")));
        bool field = scene == "FieldMap", battle = scene == "BattleMap";
        int map = (int)L(Get(ff9, "fldMapNo")), btl = (int)L(Get(ff9, "btlMapNo"));

        W16(0xBD990, scene == "Ending" ? ENDING : battle ? BATTLE : field ? FIELD : WORLD);
        Marshal.Copy(ev, 0, (IntPtr)(ram + EVENT), 0x800);
        // the disc in the drive, as the story changes it: after Burmecia, at Alexandria's ceremony, at Memoria
        int sc = Companion.testSc > 0 ? Companion.testSc : ev[0] | ev[1] << 8;   // FF9_TEST_SC (tests)
        W8(0x8980C, 1 << (sc >= 11100 ? 3 : sc >= 7010 ? 2 : sc >= 3900 ? 1 : 0));
        W16(0x8B25A, scene == "Ending" ? 675 : Place.GetValueOrDefault(map));
        W16(0x8B25C, map);
        W16(0x8B25E, btl);
        W16(0x7F87A, battle ? 29491 : field ? Tempo.GetValueOrDefault(map) : 0);
        // the ending's last part
        W8(0xAE4C0, scene == "Ending" ? 4 : 0);
        W8(0xAE4B8, scene == "Ending" ? 3 : 0);

        W32(0x8B7B0, L(Get(party, "gil")));
        W8(0x8B7B8, Math.Min(255, L(Get(Get(ff9, "Frogs"), "Number"))));
        W8(0x8B7BE, L(Get(ff9, "btl_result")));
        var settings = Get(ss, "Settings");
        double time = Convert.ToDouble(Get(settings, "time")) + (Clock.Now - Convert.ToDouble(Get(settings, "StartGameTime")));
        W32(0x8B02C, (long)(Math.Max(0, time) * 60));
        W32(0x76F74, (long)(Math.Max(0, Convert.ToDouble(Get(typeof(TimerUI), "Time"))) * 60));

        // the key items: two bits each, had and used
        new Span<byte>(ram + KEY_ITEMS, 64).Clear();
        if (Get(ff9, "rare_item_obtained") is IEnumerable had) foreach (int i in had) if (i is >= 0 and < 256) ram[KEY_ITEMS + i / 4] |= (byte)(1 << i % 4 * 2);
        if (Get(ff9, "rare_item_used") is IEnumerable used) foreach (int i in used) if (i is >= 0 and < 256) ram[KEY_ITEMS + i / 4] |= (byte)(2 << i % 4 * 2);

        Party(ff9, party);

        // the minigames' counts are the field script's own variables
        W16(0x7BBB0, 0);
        W8(0x7BBA8, 0);
        W8(0x77E8A, 0);
        if (field && map is 103 or 2456 or 64 && Companion.CallOn(Companion.Singleton("EventEngine"), "GetMapVar") is byte[] mv && mv.Length >= 64) {
            if (map == 64) { W8(0x7BBA8, Math.Clamp((int)BitConverter.ToInt16(mv, 48), 0, 255)); W8(0x77E8A, Math.Clamp((int)BitConverter.ToInt16(mv, 34), 0, 255)); }
            else { int o = map == 103 ? 43 : 59; W16(0x7BBB0, mv[o] | mv[o + 1] << 8 | mv[o + 2] << 16); }
        }

        if (battle) {
            W16(0x109B30, Battle.GetValueOrDefault(btl));
            Battlers();
        }
        if (log) {
            string now = $"{scene} map {map} btl {btl} sc {sc} disc {ram[0x8980C]} result {ram[0x8B7BE]} enemies {*(ushort*)(ram + 0x109264)},{*(ushort*)(ram + 0x109334)} at {*(ushort*)(ram + 0x109268)}"
                + $" party hp {*(ushort*)(ram + 0x108F24)},{*(ushort*)(ram + 0x108FF4)},{*(ushort*)(ram + 0x1090C4)},{*(ushort*)(ram + 0x109194)} timer {*(uint*)(ram + 0x76F74) / 60}";
            if (now != last && frame % 10 == 0) { last = now; Log.Info("ra: " + now); }
        }
        frame++;
        return true;
    }

    // FF9_TEST_RA_POKE=field:address:bit,... (tests, with FF9_TEST_FIELDS): sets that event flag once the field has been
    // up for 200 frames, as its script does when the chest is opened or the talk is had (address: the PlayStation's, hex).
    static readonly string? poke = Environment.GetEnvironmentVariable("FF9_TEST_RA_POKE");
    static int pokeField, pokeFrames;
    static void Poke(byte[] ev, int map) {
        if (poke == null) return;
        if (map != pokeField) { pokeField = map; pokeFrames = 0; }
        if (++pokeFrames != 200) return;
        foreach (var q in poke.Split(',')) {
            var f = q.Split(':');
            if (int.Parse(f[0]) != map) continue;
            ev[Convert.ToInt32(f[1], 16) - EVENT] |= (byte)(1 << int.Parse(f[2]));
            Log.Info("ra: test flag " + q);
        }
    }

    static void Party(object ff9, object party) {
        var dict = Get(ff9, "player") as IDictionary;
        if (dict == null) return;
        if (!ReferenceEquals(playersOf, dict) || frame % 60 == 0) {   // a load makes new ones
            playersOf = dict;
            Array.Clear(players);
            foreach (DictionaryEntry e in dict) { int id = Convert.ToInt32(e.Key); if (id is >= 0 and < 8) players[id] = e.Value; }
        }
        for (int i = 0; i < 8; i++) {
            var p = players[i];
            if (p == null) continue;
            int a = PLAYERS + i * PLAYER_SIZE;
            W8(a + 0x17, Math.Min(255, L(Get(Get(p, "cur"), "capa"))));   // magic stones left, and all of them
            W8(a + 0x1F, Math.Min(255, L(Get(Get(p, "max"), "capa"))));
            var eq = Get(p, "equip");
            W8(a + 0x39, L(Get(eq, "Weapon")));
            W8(a + 0x3A, L(Get(eq, "Head")));
            W8(a + 0x3B, L(Get(eq, "Wrist")));
            W8(a + 0x3C, L(Get(eq, "Armor")));
            W8(a + 0x3D, L(Get(eq, "Accessory")));
            if (Get(p, "pa") is int[] pa) for (int k = 0; k < 48; k++) ram[a + 0x58 + k] = (byte)(k < pa.Length ? Math.Clamp(pa[k], 0, 255) : 0);   // AP
        }
        // who is in the party: the PlayStation keeps pointers to their records
        if (Get(party, "member") is Array mem) for (int i = 0; i < 4; i++) {
            var m = i < mem.Length ? mem.GetValue(i) : null;
            int id = m == null ? -1 : (int)L(Get(Get(m, "info"), "slot_no"));
            if (id is >= 8 and <= 10) id -= 3;   // Cinna, Marcus and Blank are kept where Quina, Eiko and Amarant come later
            else if (id == 11) id = 8;
            W32(0x8B79C + i * 4, id < 0 ? 0 : 0x80000000L + PLAYERS + id * PLAYER_SIZE);
        }
    }

    const int MAX_HP = 0x1E0000;   // a spare place, for what the first enemy's record points at: its full HP

    static void Battlers() {
        if (Get(Get(Get(typeof(FF9StateSystem), "Battle"), "FF9Battle"), "btl_data") is not Array data) return;
        for (int i = 0; i < 7 && i < data.Length; i++) {   // four of the party, then the enemies
            var b = data.GetValue(i);
            var max = Get(b, "max");
            long full = L(Get(max, "hp"));
            if (b == null || Get(b, "bi") == null || full == 0) continue;
            var cur = Get(b, "cur");
            long hp = L(Get(cur, "hp"));
            int a = BTL + (i - 4) * BTL_SIZE;
            if (i == 4) { W32(BTL, 0x80000000L + MAX_HP); W16(MAX_HP, full); }
            W16(a + 4, hp);
            W16(a + 6, L(Get(cur, "mp")));
            W16(a + 8, L(Get(cur, "at")));
        }
    }
}
