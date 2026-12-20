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
        if (scene == "QuadMist") { RaTest.Tick(); CardGame(); return; }       // a card game only pauses the rest
        if (scene == "EndGame" && ending) {                    // the blackjack game hidden after the ending
            if (!blackjack) { blackjack = true; Blackjack(); }
            scene = "Ending";
        } else { blackjack = false; ending = scene == "Ending"; }
        if (scene is not ("FieldMap" or "WorldMap" or "BattleMap" or "Ending")) {
            // the title and its menus (a load comes next: nothing may unlock from it)
            if (scene is "Title" or "MainMenu" or "EndGame") { inGame = false; steps.Clear(); tableMap = -1; }
            return;
        }
        RaTest.Tick();
        try { if (!Fill(scene)) return; } catch (Exception e) { Log.Once("ra" + e.GetType(), "ra: " + e); return; }
        if (!inGame) { inGame = true; ff9_ra_reset(); }
        if (steps.Count > 0) steps.Dequeue()();
        ff9_ra_frame();
    }

    // What the PlayStation showed over several frames and the PC does at once, one step a frame.
    static readonly Queue<Action> steps = new();
    static bool ending, blackjack;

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
        W16(0x7F87A, battle ? 29491 : !field ? 0 : map == 3053 ? VillageTempo() : Tempo.GetValueOrDefault(map));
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

        if (field) Fields(map, ev, ff9, sc); else { W8(0x7BBA8, 0); W16(0x7BBB0, 0); W8(0x77E8A, 0); lastMap = -1; }
        if (!blackjack) { W8(0xAE3EC, 0); W8(0x73930, 0); }
        W32(0xCE270, 0x80000000L + MOGUO);
        if (scene == "WorldMap") Moguo(); else W8(MOGUO + 0xC4, 0);
        Cards(field);

        if (battle) {
            W16(0x109B30, Battle.GetValueOrDefault(btl));
            Battlers(btl);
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

    // ---- the fields' minigames and secrets: the field script's own variables, where the PlayStation kept its own
    static int lastMap = -1, refusals, statueWait;
    static bool statueWas, counted, wasReady;

    // The field's own script variables exist once EventEngine.StartEvents has run for this field: until then (the scene
    // already says FieldMap) its context is null on the first field after a start, else the last field's or battle's,
    // the variables not yet cleared. Each field and battle loads its event data into a new EntryTable, which
    // StartEvents takes as sObjTable; a table is this field's when it came while fldMapNo already named it.
    static object? seenTable;
    static int tableMap = -1;
    internal static bool EventsStarted(int map) {
        var table = Get(Companion.T("EventEngineUtils"), "EntryTable");
        if (!ReferenceEquals(table, seenTable)) { seenTable = table; tableMap = map; }
        var ee = Companion.Singleton("EventEngine");
        return table != null && tableMap == map && L(Get(ee, "gMode")) == 1 && Get(ee, "_context") != null
            && ReferenceEquals(Get(ee, "sObjTable"), table);
    }
    internal static byte[]? MapVar() => Get(Get(Companion.Singleton("EventEngine"), "_context"), "mapvar") is byte[] { Length: >= 64 } mv ? mv : null;

    static void Fields(int map, byte[] ev, object ff9, int sc) {
        bool entered = map != lastMap;
        lastMap = map;
        bool ready = EventsStarted(map);
        if (log && (entered || ready != wasReady)) Log.Info($"ra: field {map} events {(ready ? "up" : "not yet up")}");
        wasReady = ready;
        var mv = map is 52 or 64 or 103 or 1858 or 2456 && ready ? MapVar() : null;
        int V16(int o) => mv == null ? 0 : Math.Clamp((int)BitConverter.ToInt16(mv, o), 0, 65535);

        // the sword fight with Blank: nobles impressed, and the queen
        W8(0x7BBA8, map == 64 ? Math.Min(255, V16(48)) : 0);
        W8(0x77E8A, map == 64 ? Math.Min(255, V16(34)) : 0);
        // jumping rope: the count
        int o = map == 103 ? 43 : map == 2456 ? 59 : -1;
        W16(0x7BBB0, mv == null || o < 0 ? 0 : mv[o] | mv[o + 1] << 8 | mv[o + 2] << 16);
        // the Nero brothers' game: wins in a row
        W8(0x77E8F, map == 1858 ? Math.Min(255, V16(47)) : 0);

        // Baku's question: how often it was refused (the script's own count, up to 255)
        W8(0x77E78, map == 52 ? 9 : 0);
        // counted from the script's own count once the field's events are up, again after a battle there
        if (mv == null) counted = false;
        if (map != 52) { refusals = 0; W8(0x77E79, 0); }
        else if (mv != null) {
            if (!counted) { counted = true; refusals = mv[25]; }
            for (; refusals < mv[25]; refusals++) { steps.Enqueue(() => W8(0x77E79, 1)); steps.Enqueue(() => W8(0x77E79, 0)); }
        }

        // the Fish Man caught looking (talked to while he stands there)
        bool caught = map == 107 && ready && Buffer(1) is byte[] b && b[0] == 1 && Shown(297);
        W8(0x77E73, caught ? 128 : 0);
        W16(0x7714C, caught ? 14548 : 0);
        W32(0x77F18, caught ? 2048 : 0);

        W8(0x77E96, 0);

        // Cid and the hedgehog pie: the same flag ends a won and a lost try. A lost one says so (text 272), so
        // the flag waits a few frames to see which it is; after a lost try the achievement is gone until a load
        const int flag = 0x7B0B1;
        bool done = map == 2204 && (ev[flag - EVENT] & 0x80) != 0;
        if (entered) statueWait = 0; else if (done && !statueWas) statueWait = 10;
        statueWas = done;
        W8(0x78008, 0);
        W8(0x7804C, 0);
        if (statueWait > 0) {
            if (log) Log.Info($"ra: the pie's try is over, lost {Shown(272)}");
            if (Shown(272)) { W8(0x7804C, 132); statueWait = 0; }
            else if (--statueWait == 0) W8(0x78008, 31);
            else ram[flag] &= 0x7F;
        }

        // Quale's Gastro Fork
        W8(0x7BB14, map is >= 656 and <= 659 && L(Companion.Call(Companion.T("ff9item"), "FF9Item_GetAnyCount", Enum.ToObject(Companion.T("Memoria.Data.RegularItem")!, 84))) > 0 ? 2 : 0);
    }

    static byte[]? Buffer(int uid) {
        var ob = Companion.CallOn(Companion.Singleton("EventEngine"), "FindObjByUID", uid);
        if (Get(ob, "buffer") is not byte[] all) return null;
        int at = (int)L(Get(ob, "vofs")) * 4;
        return at < all.Length ? all[at..] : null;
    }

    static object? dialogs;
    internal static bool Shown(int text) {
        if (dialogs is not UnityEngine.Object u || u == null) dialogs = Get(typeof(Singleton<>).MakeGenericType(Companion.T("DialogManager")!), "Instance");
        if (Get(dialogs, "ActiveDialogList") is IEnumerable list) foreach (var d in list) if (L(Get(d, "TextId")) == text) return true;
        return false;
    }

    // the Black Mage Village's inn: its music (song 82), and the tune (148) that takes its place
    static int villageSong;
    static int VillageTempo() {
        int song = (int)L(Companion.Call(Companion.T("FF9Snd"), "GetCurrentMusicId"));
        int was = villageSong;
        if (song is 82 or 148) villageSong = song;
        return villageSong == 148 ? was == 82 ? 65535 : 28399 : 18569;
    }

    // ---- Moguo on the world map: the script of the object that says texts 49-52 counts its talks (its variable 24)
    const int MOGUO = 0x1E0100;
    internal static object? moguo;
    static readonly byte[] moguoCode = { 0xD6, 24, 0x7D, 16, 0, 0x1B, 0x7F };   // "variable 24 >= 16"
    static readonly Dictionary<byte[], bool> isMoguo = new();

    static void Moguo() {
        if (frame % 30 == 0) {
            moguo = null;
            for (var l = Get(Get(Companion.Singleton("EventEngine"), "_context"), "activeObj"); l != null; l = Get(l, "next")) {
                var ob = Get(l, "obj");
                if (Get(ob, "ebData") is not byte[] code) continue;
                if (!isMoguo.TryGetValue(code, out bool yes)) {      // each object has its own piece of the script
                    if (isMoguo.Count > 500) isMoguo.Clear();
                    isMoguo[code] = yes = code.AsSpan().IndexOf(moguoCode) >= 0;
                }
                if (yes) { moguo = ob; break; }
            }
        }
        int at = (int)L(Get(moguo, "vofs")) * 4 + 24;
        if (Get(moguo, "buffer") is byte[] b && at < b.Length) W8(MOGUO + 0xC4, b[at]);
    }

    // ---- Tetra Master: wins, losses and draws; a perfect game; all 100 cards looked at in the menu
    static int tableWins = -1, shownWins;
    internal static bool perfect;

    internal static object? CardData => Get(Get(typeof(FF9StateSystem), "MiniGame"), "SavedData");

    // at the table: the game keeps its own copy of the record, and writes it back later
    static void CardGame() {
        if (Get(Get(Companion.T("QuadMistDatabase"), "instance"), "data") is not object live) return;
        int n = (int)L(Get(live, "sWin"));
        if (tableWins >= 0 && n > tableWins) {
            var m = Get(Get(Companion.T("QuadMistGame"), "main"), "matchResult");
            bool all = Get(m, "perfect") is true && Get(m, "type")?.ToString() == "WIN";
            perfect |= all;
            if (log) Log.Info($"ra: a card game won, perfect {all}");
        }
        tableWins = n;
    }

    static void Cards(bool field) {
        var d = CardData;
        int n = (int)L(Get(d, "sWin"));
        tableWins = -1;
        if (!inGame) { perfect = false; shownWins = n; }
        if (perfect && field) {
            // whose the ten cards are (0 the player): the other hand's five at the start, none at the end
            perfect = false;
            for (int i = 0; i < 3; i++) { int other = i == 1 ? 1 : 0; steps.Enqueue(() => { for (int k = 0; k < 5; k++) { ram[0x1FFA04 + k * 0x3C] = 0; ram[0x1FFB30 + k * 0x3C] = (byte)other; } }); }
            steps.Enqueue(() => { shownWins = n; W8(0x83248, n); });
        } else if (steps.Count == 0) shownWins = n;
        W8(0x83248, shownWins);
        W16(0x8324A, L(Get(d, "sLose")));
        W16(0x8324C, L(Get(d, "sDraw")));
        // the card menu: the PlayStation's figure reaches 1000 with all 100 kinds
        int kinds = 0;
        if (Get(Companion.Singleton("UIManager"), "State")?.ToString() == "Card" && Get(d, "MiniGameCard") is IEnumerable cards) {
            Span<bool> seen = stackalloc bool[256];
            foreach (var c in cards) { int id = (int)L(Get(c, "id")); if (id is >= 0 and < 100 && !seen[id]) { seen[id] = true; kinds++; } }
        }
        W16(0x1F4D6C, kinds * 10);
    }

    // the sixteen buttons pressed after the ending, then the game
    static void Blackjack() {
        for (int i = 1; i <= 16; i++) { int k = i; steps.Enqueue(() => W8(0xAE3EC, k)); }
        steps.Enqueue(() => W8(0x73930, 8));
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

    static readonly long[] hpWas = new long[8];

    static void Battlers(int btl) {
        var ff9Battle = Get(Get(typeof(FF9StateSystem), "Battle"), "FF9Battle");
        if (Get(ff9Battle, "btl_data") is not Array data) return;

        // who acts, and on whom: the PlayStation keeps pointers to their records
        var cmd = Get(ff9Battle, "cur_cmd");
        int from = -1, to = -1;
        if (cmd != null) {
            var by = Get(cmd, "regist");
            int targets = (int)L(Get(cmd, "tar_id"));
            for (int i = 0; i < 8 && i < data.Length; i++) {
                var b = data.GetValue(i);
                if (b == null) continue;
                if (ReferenceEquals(b, by)) from = i;
                if (to < 0 && (targets & (int)L(Get(b, "btl_id"))) != 0) to = i;
            }
            if (from >= 0 && to >= 0) {
                W32(0x10996C, UNIT + from * BTL_SIZE);
                W32(0x109970, UNIT + to * BTL_SIZE);
                W8(0x109888, from == 4 && to == 4 ? 112 : 0);      // the Black Waltz hitting itself
            }
        }

        W16(0x1FFDCE, 0);
        for (int i = 0; i < 7 && i < data.Length; i++) {   // four of the party, then the enemies
            var b = data.GetValue(i);
            var max = Get(b, "max");
            long full = L(Get(max, "hp"));
            if (b == null || Get(b, "bi") == null || full == 0) continue;
            var cur = Get(b, "cur");
            long hp = L(Get(cur, "hp"));
            int a = BTL + (i - 4) * BTL_SIZE;
            if (i == 4) {
                W32(BTL, 0x80000000L + MAX_HP);
                W16(MAX_HP, full);
                W8(a + 0x19, (long)(Convert.ToUInt64(Get(Get(b, "stat"), "cur")) >> 8 & 0xFF));   // KO is its first bit
            }
            // 9999 damage by one of the party, shown on an enemy (not with the 9999 damage booster)
            if (hp < hpWas[i] && from is >= 0 and < 4) hitAt[i] = frame;
            if (i >= 4 && hitAt[i] > 0 && frame - hitAt[i] < 90 && (!Booster9999() || RaTest.On) && Shown9999(ff9Battle, b)) {
                hitAt[i] = 0;
                W32(0x10996C, UNIT);
                W32(0x109970, UNIT + 4 * BTL_SIZE);
                W16(0x1FFDCE, 9999);
            }
            if (log && hp != hpWas[i]) Log.Info($"ra: unit {i} hp {hpWas[i]} -> {hp} of {full}, {from} on {to}, shown {Get(Get(b, "fig"), "hp")}, status {Get(Get(b, "stat"), "cur")}, result {ram[0x8B7BE]}");
            hpWas[i] = hp;
            W16(a + 4, hp);
            W16(a + 6, L(Get(cur, "mp")));
            W16(a + 8, L(Get(cur, "at")));
        }

        // Ragtime Mouse's last visit, all sixteen questions answered before it: the three's own HP, and he acts on
        // himself. His scenes: the True and False panels either side of him
        if (btl != lastBtl || frame - lastBattle > 1) battleSince = frame;
        if (battleSince == frame) ragtimeLast = btl is (627 or 634 or 753 or 755 or >= 941 and <= 944) && ram[EVENT + 195] == 0xFF && ram[EVENT + 196] == 0xFF;
        lastBtl = btl;
        lastBattle = frame;
        if (ragtimeLast && frame - battleSince > 60) {
            W16(0x109264, 589);
            W16(0x109334, 3584);
            W16(0x109404, 594);
            W32(0x109970, UNIT + 5 * BTL_SIZE);
        }
    }

    static int lastBtl = -1, lastBattle = -10, battleSince;
    static bool ragtimeLast;
    static readonly int[] hitAt = new int[8];

    static bool Shown9999(object? ff9Battle, object unit) {
        if (Get(Get(ff9Battle, "btl2d_work_set"), "Entry") is not IEnumerable shown) return false;
        foreach (var e in shown) if (ReferenceEquals(Get(e, "BtlPtr"), unit) && L(Get(e, "NumValue")) == 9999) return true;
        return false;
    }

    const long UNIT = 0x80108EFC;   // the first of the party's record

    static bool Booster9999() => Get(Get(typeof(FF9StateSystem), "Settings"), "IsBoosterButtonActive") is bool[] b && b.Length > 3 && b[3];
}
