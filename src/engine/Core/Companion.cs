// State for the app's second-screen panels (AYN Thor's bottom screen, CompanionView.java): a small
// JSON snapshot, ten times a second, handed to the host (ff9_companion_set) for Java to poll.
// Read through reflection so the engine does not bind to Memoria's types at compile time; the
// members are looked up once and cached.
//
// Besides the header, party and boosters: what Scan would tell about each enemy (elements, what is
// left to steal, drops), the abilities the party's gear still teaches, the inventory, and the
// counters the game keeps but never shows. Portraits and item icons are cut from the player's own
// game at runtime (the UI atlases) into FF9_WORLDMAP_DIR, like the world map.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.Linq.Expressions;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;

namespace FF9Engine.Core;

public static class Companion {
    [DllImport("__Internal")] static extern void ff9_companion_set([MarshalAs(UnmanagedType.LPUTF8Str)] string json);
    [DllImport("__Internal")] static extern int ff9_companion_take();

    // the panels' buttons (CompanionView): boosters as the game's own booster menu sets them
    const int CMD_SPEED = 1, CMD_LOAD = 3, CMD_BATTLES = 4, CMD_BPLUS = 5, CMD_DMG = 6, CMD_SAVE_NOW = 7, CMD_TITLE = 8;
    // command -> BoosterType (BattleAssistance 0, HighSpeedMode 1, Attack9999 3, NoRandomEncounter 4)
    static readonly int[] BoosterOf = { -1, 1, -1, -1, 4, 0, 3 };

    static void RunCommands() {
        BattlePending();
        BattleRetry();
        for (int cmd; (cmd = ff9_companion_take()) != 0; ) {
            try {
                if (cmd >= NAV_SELECT) { BattleSelect((cmd - NAV_SELECT) / 10000, cmd % 10000); continue; }
                if (cmd >= 10000) { BattleTap(cmd / 10000, cmd % 10000); continue; }
                if (cmd == CMD_LOAD) { TestLoad.LoadFromPanel(); continue; }
                if (cmd == CMD_SAVE_NOW) { SaveNow(); continue; }
                if (cmd == CMD_TITLE) { TestLoad.TitleFromApp(); continue; }
                if (cmd == CMD_SPEED && speedSteps != 0) { StepSpeed(); continue; }
                if (cmd < 0 || cmd >= BoosterOf.Length || BoosterOf[cmd] < 0) continue;
                int type = BoosterOf[cmd];
                var settings = Get(typeof(FF9StateSystem), "Settings")!;
                var active = (bool[])Get(settings, "IsBoosterButtonActive")!;
                bool on = !active[type];
                var bt = T("BoosterType")!;
                object boosterValue = Enum.ToObject(bt, type);
                settings.GetType().GetMethod("CallBoosterButtonFuntion", F)!.Invoke(settings, new object[] { boosterValue, on });
                active[type] = on;
                var ui = typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")!).GetProperty("Instance")!.GetValue(null)!;
                var booster = Get(ui, "Booster");
                booster?.GetType().GetMethod("SetBoosterHudIcon", F)?.Invoke(booster, new object[] { boosterValue, on });
                Log.Info($"panel: booster {boosterValue} {(on ? "on" : "off")}");
            } catch (Exception e) { Log.Warn("panel command " + cmd + ": " + e.Message); }
        }
    }

    // ---- Save at this moment (GitHub #84). A save state copies Memoria's autosave, which Memoria
    // writes only when the party enters a field or the world map (EventEngine), so a slot went back to
    // that entry and lost what was done there since (battles on the world map, a dungeon room). The
    // panels' Save (and the Save hotkey) first asks for an autosave now, the same call EventEngine
    // makes (Settings.UpdateTickTime, then Serializer.Autosave), but only while the player walks
    // freely: a field or the world map, its HUD up (no menu), player control on and no event holding
    // it, and not at one of the moments where EventEngine itself never autosaves. Otherwise the slot
    // keeps the last autosave, as before. "asv" (a counter) and "asvr" (1 saved, 2 failed, 3 not now)
    // tell the app when it is done.
    static int saveSeq, saveResult;
    static float saveSince = -1;

    static string? SaveNowBlocked() {
        if (Player.LastSceneLoaded is not ("FieldMap" or "WorldMap")) return "not in a field or on the world map";
        var inst = typeof(PersistenSingleton<>).MakeGenericType(typeof(FF9StateSystem)).GetProperty("Instance")?.GetValue(null);
        int mode = (int)L(Get(inst, "mode"));
        if (mode != 1 && mode != 3 && mode != 5) return "mode " + mode;
        var ui = Get(typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")!), "Instance");
        string? st = Get(ui, "State")?.ToString();
        if (st is not ("FieldHUD" or "WorldHUD")) return "UI " + st;
        if (Get(ui, "IsPlayerControlEnable") is not true) return "no player control";
        var ee = Get(typeof(PersistenSingleton<>).MakeGenericType(T("EventEngine")!), "Instance");
        if (CallOn(ee, "GetUserControl") is not true) return "an event holds the control";
        try {
            var mbg = Get(typeof(MBG), "Instance") ?? Get(typeof(MBG), "instance");
            if (mbg != null && Get(mbg, "played") is true) return "a movie";
        } catch { }
        if (mode != 3) {
            object? ff9 = Get(Get(typeof(FF9StateSystem), "Common"), "FF9");
            long map = L(Get(ff9, "fldMapNo"));
            var es = Get(typeof(FF9StateSystem), "EventState");
            long sc = L(Get(es, "ScenarioCounter")), at = L(Get(es, "FieldEntrance"));
            // EventEngine's own list of fields and moments it never autosaves at
            if (map == 70 || map == 2200 && sc == 9450 && at == 9999 || map == 150 && sc == 1155 && at == 325
                || map == 1251 && sc == 5400 || map == 1602 && sc == 6645 && at == 16 || map == 1757 && sc == 6740
                || map == 2752 && sc == 11100 && at == 9999 || map == 3001 && sc == 12000 && at == 0
                || map == 2161 && sc == 10000 && at == 32)
                return $"field {map} at {sc}";
        }
        return null;
    }

    static void SaveNow() {
        string? why;
        try { why = SaveNowBlocked(); } catch (Exception e) { why = e.Message; }
        if (why != null) { Log.Info("panel: save now: not now (" + why + ")"); saveResult = 3; saveSeq++; return; }
        try {
            var settings = Get(typeof(FF9StateSystem), "Settings");
            CallOn(settings, "UpdateTickTime");
            object ser = Get(typeof(FF9StateSystem), "Serializer")!;
            var save = Array.Find(ser.GetType().GetMethods(F), m => m.Name == "Autosave" && m.GetParameters().Length == 2)!;
            var finishType = save.GetParameters()[1].ParameterType;
            var ps = Array.ConvertAll(finishType.GetMethod("Invoke")!.GetParameters(), q => Expression.Parameter(q.ParameterType, q.Name));
            var call = Expression.Call(typeof(Companion).GetMethod(nameof(SavedNow), F)!, Expression.Convert(ps[0], typeof(object)), ps[1]);
            saveSince = Clock.Unscaled;
            save.Invoke(ser, new object?[] { null, Expression.Lambda(finishType, call, ps).Compile() });
            Log.Info("panel: save now");
        } catch (Exception e) {
            Log.Warn("panel: save now failed: " + (e.InnerException ?? e).Message);
            saveSince = -1; saveResult = 2; saveSeq++;
        }
    }

    static void SavedNow(object err, bool ok) {
        if (saveSince < 0) return;
        saveSince = -1;
        saveResult = ok && err.ToString() == "Success" ? 1 : 2;
        saveSeq++;
        Log.Info($"panel: save now finished: {err} ok={ok}");
    }

    static void SaveNowTimeout() {   // Memoria's DisableAutoSave returns without calling back
        if (saveSince < 0 || Clock.Unscaled - saveSince < 3) return;
        saveSince = -1; saveResult = 2; saveSeq++;
        Log.Info("panel: save now: no answer (autosave off in Memoria.ini?)");
    }

    // ---- the touch battle menu (as FF7Recomp): the panels mirror the game's own battle menu (its
    // command buttons, ability and item lists and targets, read from Memoria's BattleHUD) and a tap
    // works it as the buttons do: the game's cursor moves to what was tapped and OK is pressed
    // (BattleHUD.OnKeyConfirm with that button). One cursor, the game's: the panels show where it is.
    // Commands: 10000 * group + index (BM_*).
    const int BM_CMD = 1, BM_ABIL = 2, BM_ITEM = 3, BM_ENEMY = 4, BM_PLAYER = 5, BM_BACK = 6, BM_ALL = 7;
    static int bmGroup, bmIndex, bmFrames;     // an ability or item row being scrolled into view
    static bool bmSelectOnly;                  // ...for the D-pad: the cursor goes there, no OK
    // The D-pad on the touch menu (as FF7Recomp 2.0.22): 100000 + 10000 * group + index puts the
    // game's cursor on that entry (ButtonGroupState.ActiveButton: its sound, the hand, the target
    // highlight) without pressing it. The panels work out which entry, by their own layout.
    const int NAV_SELECT = 100000;
    // a tap's OK the game may have ignored (an attack playing, the battle paused): pressed again
    // until the menu moves on, for up to 4 s, never into another member's turn (as FF7Recomp 2.0.7)
    static int rtGrp, rtIdx, rtWho, rtFrames;
    static string rtGroup = "";
    static UnityEngine.GameObject? rtButton;
    static float rtUntil;
    static bool retrying, bmRetry;
    // each member's command per menu slot outside Trance: the slots Trance changes flash
    static readonly Dictionary<(int, int), string> baseCommand = new();

    /// Does this member's command set have another command in this place while in Trance?
    static bool TranceOnly(int who, int menu) {
        try {
            var unit = CallOn(Get(Get(typeof(FF9StateSystem), "Battle"), "FF9Battle"), "GetUnit", who);
            if (Get(Get(unit, "Player"), "PresetId") is not object preset || Get(T("Memoria.Database.CharacterCommands"), "CommandSets") is not IDictionary sets || !sets.Contains(preset)) return false;
            var m = Enum.ToObject(T("Memoria.Data.BattleCommandMenu")!, menu);
            return CallOn(sets[preset], "Get", false, m)?.ToString() != CallOn(sets[preset], "Get", true, m)?.ToString();
        } catch (Exception e) { Log.Once("tranceonly", "companion trance commands: " + e.Message); return false; }
    }

    // Settings > Screens > Battle menu, second screen only: while the panels draw the touch menu
    // (CompanionView pings the host every frame it does) the game's own battle windows (the menu,
    // the party's HP window, the hand pointer) are made transparent: NGUI's panel alpha, so they
    // stay where they are and the buttons, the cursor and the game's rules keep working. Half a
    // second without a ping (the panels hidden, another app on that screen) and they come back.
    [DllImport("__Internal")] static extern int ff9_companion_bm_age();
    static readonly Dictionary<object, float> hiddenAlpha = new(ReferenceEqualityComparer.Instance);
    static bool bmAgeMissing;

    static void BattleWindows() {
        bool want = false;
        if (!bmAgeMissing && Player.LastSceneLoaded == "BattleMap")
            try { want = ff9_companion_bm_age() < 500; } catch (EntryPointNotFoundException) { bmAgeMissing = true; }
        try {
            if (want && Hud() is object hud) {
                // each window on its own: a panel's alpha doesn't reach the panels under it here
                foreach (var name in new[] { "AllMenuPanel", "CommandPanel", "AbilityPanel", "ItemPanel", "TargetPanel", "PartyDetailPanel" })
                    HideRect(Get(hud, name) as UnityEngine.GameObject);
                // the hand pointer: its own panel, found from a pointer in use
                var pm = Get(typeof(Singleton<>).MakeGenericType(T("PointerManager")!), "Instance");
                if (Get(pm, "activePointerList") is IList ptrs)
                    foreach (var ptr in ptrs)
                        if (ptr is UnityEngine.Component pc)
                            for (var t = pc.transform; t != null; t = t.parent)
                                if (t.gameObject.GetComponent(T("UIPanel")!) is object panel) { HideComponent(panel); break; }
            } else if (hiddenAlpha.Count > 0) {
                foreach (var kv in hiddenAlpha) try { SetAlpha(kv.Key, kv.Value); } catch { }
                hiddenAlpha.Clear();
                Log.Info("battle windows: shown");
            }
        } catch (Exception e) { Log.Once("bmhide", "battle windows: " + e.Message); }
    }

    static void HideRect(UnityEngine.GameObject? go) {
        if (go == null) return;
        object? r = go.GetComponent(T("UIPanel")!);
        if (r == null || (r is UnityEngine.Object o && o == null)) r = go.GetComponent(T("UIWidget")!);
        if (r != null && !(r is UnityEngine.Object o2 && o2 == null)) HideComponent(r);
    }

    static void HideComponent(object r) {
        if (!hiddenAlpha.ContainsKey(r)) {
            hiddenAlpha[r] = Convert.ToSingle(r.GetType().GetProperty("alpha")!.GetValue(r));
            if (hiddenAlpha.Count == 1) Log.Info("battle windows: hidden (the touch menu shows them)");
        }
        SetAlpha(r, 0f);
    }

    static void SetAlpha(object r, float a) => r.GetType().GetProperty("alpha")!.SetValue(r, a);

    static Type? BGS => T("ButtonGroupState");
    static object? Hud() => Get(T("UIManager"), "Battle");

    static void Confirm(object hud, UnityEngine.GameObject go, int grp, int idx) {
        BGS!.GetProperty("ActiveButton")!.SetValue(null, go);
        if (!retrying) {
            rtGrp = grp; rtIdx = idx; rtFrames = 0; rtUntil = Clock.Unscaled + 4f;
            rtWho = (int)L(Get(hud, "CurrentPlayerIndex"));
            rtGroup = S(Get(BGS, "ActiveGroup"));
            rtButton = go;
        }
        CallOn(hud, "OnKeyConfirm", go);
    }

    /// 20 frames after a tap's OK: if the menu is still where it was (same member, window and
    /// button), the game ignored the press, so it is pressed again.
    static void BattleRetry() {
        if (rtGrp == 0 || ++rtFrames < 20) return;
        rtFrames = 0;
        try {
            var hud = Hud();
            bool same = hud != null && Clock.Unscaled < rtUntil
                && (int)L(Get(hud, "CurrentPlayerIndex")) == rtWho
                && S(Get(BGS, "ActiveGroup")) == rtGroup
                && Get(BGS, "ActiveButton") as UnityEngine.GameObject == rtButton;
            if (!same) { rtGrp = 0; return; }
            Log.Info($"panel: battle tap {rtGrp}:{rtIdx} not taken, pressing again");
            retrying = true;
            BattleTap(rtGrp, rtIdx);
        } catch (Exception e) { rtGrp = 0; Log.Warn("panel battle retry: " + e.Message); }
        finally { retrying = false; }
    }

    static bool Usable(UnityEngine.GameObject? go) {
        if (go == null || !go.activeInHierarchy) return false;
        var bg = go.GetComponent(BGS!) as UnityEngine.Behaviour;
        return bg == null || bg.enabled;
    }

    static UnityEngine.GameObject? GoOf(object? goBase) => Get(goBase, "GameObject") as UnityEngine.GameObject;

    static void BattleTap(int grp, int idx) {
        var hud = Hud();
        if (hud == null || L(Get(Get(typeof(PersistenSingleton<>).MakeGenericType(typeof(FF9StateSystem)), "Instance"), "mode")) != 2) return;
        string g = S(Get(BGS, "ActiveGroup"));
        Log.Info($"panel: battle tap {grp}:{idx} in {g}");
        if (!retrying) rtGrp = 0;   // a new tap replaces one waiting to be pressed again
        if (grp == BM_BACK) {
            if (g.StartsWith("Battle.")) CallOn(hud, "OnKeyCancel", Get(BGS, "ActiveButton"));
            return;
        }
        if (grp == BM_CMD && g == "Battle.Command") {
            if (CallOn(Get(hud, "_commandPanel"), "EnumerateButtons", true) is IEnumerable buttons)
                foreach (var b in buttons) {
                    var go = GoOf(b);
                    if (go != null && go.transform.GetSiblingIndex() == idx) { if (Usable(go)) Confirm(hud, go, grp, idx); return; }
                }
        } else if ((grp == BM_ABIL && g == "Battle.Ability") || (grp == BM_ITEM && g == "Battle.Item")) {
            bmGroup = grp; bmIndex = idx; bmFrames = 0; bmSelectOnly = false;
            bmRetry = retrying;
            BattlePending();
        } else if (grp == BM_ALL && g == "Battle.Target") {
            // "All enemies" / "All allies": a spell that can switch to everyone (the game's L1 / R1,
            // BattleHUD.OnKeyRightBumper) is switched over, then confirmed. A retry finds it switched
            // already and only confirms.
            if (!Many(hud)) return;
            var go = Get(BGS, "ActiveButton") as UnityEngine.GameObject;
            if (go == null) return;
            if (CursorKind(hud) == 0) CallOn(hud, "OnKeyRightBumper", go);
            if (CursorKind(hud) == 0) { Log.Warn("panel: all targets not switched on"); return; }
            Confirm(hud, go, grp, idx);
        } else if ((grp == BM_ENEMY || grp == BM_PLAYER) && g == "Battle.Target") {
            var table = Get(Get(hud, "_targetPanel"), grp == BM_ENEMY ? "Enemies" : "Players");
            if (Get(table, "Entries") is Array a && idx < a.Length) {
                var go = GoOf(a.GetValue(idx));
                if (Usable(go)) Confirm(hud, go!, grp, idx);
            }
        }
    }

    static void BattleSelect(int grp, int idx) {
        var hud = Hud();
        if (hud == null || L(Get(Get(typeof(PersistenSingleton<>).MakeGenericType(typeof(FF9StateSystem)), "Instance"), "mode")) != 2) return;
        string g = S(Get(BGS, "ActiveGroup"));
        UnityEngine.GameObject? go = null;
        if (grp == BM_CMD && g == "Battle.Command") {
            if (CallOn(Get(hud, "_commandPanel"), "EnumerateButtons", true) is IEnumerable buttons)
                foreach (var b in buttons) { var x = GoOf(b); if (x != null && x.transform.GetSiblingIndex() == idx) { go = x; break; } }
        } else if ((grp == BM_ABIL && g == "Battle.Ability") || (grp == BM_ITEM && g == "Battle.Item")) {
            bmGroup = grp; bmIndex = idx; bmFrames = 0; bmSelectOnly = true;
            BattlePending();
            return;
        } else if ((grp == BM_ENEMY || grp == BM_PLAYER) && g == "Battle.Target" && CursorKind(hud) == 0) {
            if (Get(Get(Get(hud, "_targetPanel"), grp == BM_ENEMY ? "Enemies" : "Players"), "Entries") is Array a && idx < a.Length) go = GoOf(a.GetValue(idx));
        }
        if (!Usable(go)) { Log.Info($"panel: d-pad {grp}:{idx} in {g}: not there"); return; }
        BGS!.GetProperty("ActiveButton")!.SetValue(null, go);
    }

    /// The target cursor: 0 one target, 1 all enemies, 2 the whole party, 3 everyone (BattleHUD._cursorType).
    static int CursorKind(object hud) => (Get(hud, "_cursorType")?.ToString() ?? "") switch {
        "AllEnemy" => 1, "AllPlayer" => 2, "All" => 3, _ => 0 };

    /// The action can switch between one target and all of a side (TargetType ManyAny / ManyEnemy / ManyAlly).
    static bool Many(object hud) => (Get(hud, "_targetCursor")?.ToString() ?? "").StartsWith("Many");

    /// An ability or item row: scrolled into the list's view first (only the visible rows exist), then confirmed.
    static void BattlePending() {
        if (bmGroup == 0) return;
        try {
            var hud = Hud();
            string want = bmGroup == BM_ABIL ? "Battle.Ability" : "Battle.Item";
            if (hud == null || S(Get(BGS, "ActiveGroup")) != want || bmFrames > 20) { bmGroup = 0; bmSelectOnly = false; return; }
            var pop = Get(hud, bmGroup == BM_ABIL ? "_abilityScrollList" : "_itemScrollList");
            if (CallOn(pop, "GetItem", bmIndex) is UnityEngine.Transform row && row.gameObject.activeInHierarchy) {
                int grp = bmGroup;
                bmGroup = 0;
                if (bmSelectOnly) { bmSelectOnly = false; BGS!.GetProperty("ActiveButton")!.SetValue(null, row.gameObject); return; }
                // a disabled ability (too little MP) only buzzes: not pressed again
                bool on = grp != BM_ABIL || (CallOn(hud, "CheckAbilityStatus", bmIndex)?.ToString() ?? "Enable") == "Enable";
                bool was = retrying;
                retrying = bmRetry || !on;
                bmRetry = false;
                Confirm(hud, row.gameObject, grp, bmIndex);
                retrying = was;
                return;
            }
            if (bmFrames == 0) CallOn(pop, "JumpToIndex", bmIndex, false, false);
            bmFrames++;
        } catch (Exception e) { bmGroup = 0; bmSelectOnly = false; Log.Warn("panel battle row: " + e.Message); }
    }

    static string Label(object? navButton) => Clean(S(Get(Get(Get(navButton, "Name"), "Label"), "text")));

    static void ElementNamesOf(StringBuilder b, string key, object? elementSet) {
        object? flags = null;
        try { flags = elementSet == null ? null : CallOn(elementSet, "ToEffectElement"); } catch { }
        Elements(b, key, flags);
    }

    /// The battle menu as the game shows it now: "bm" (see CompanionView's battle menu).
    static void BattleMenu(StringBuilder outer, object? battle) {
        var hud = Hud();
        if (hud == null) return;
        var b = new StringBuilder(512);   // appended whole, so a failure halfway leaves the JSON sound
        try {
            string g = S(Get(BGS, "ActiveGroup"));
            string kind = g switch { "Battle.Command" => "cmd", "Battle.Ability" => "abil", "Battle.Item" => "item", "Battle.Target" => "tgt", _ => "" };
            int who = (int)L(Get(hud, "CurrentPlayerIndex"));
            if (who < 0) kind = "";
            var active = Get(BGS, "ActiveButton") as UnityEngine.GameObject;
            b.Append(",\"bm\":{\"g\":\"").Append(kind).Append("\",\"who\":").Append(who);
            if (kind == "") { outer.Append(b).Append('}'); return; }
            var unit = CallOn(battle, "GetUnit", who);
            bool trance = Get(unit, "InTrance") is true;
            b.Append(",\"trance\":").Append(trance ? 1 : 0);
            // the command buttons, as the game labels them (mods' commands and Trance's included)
            b.Append(",\"cmds\":[");
            bool first = true;
            int cur = -1;
            if (CallOn(Get(hud, "_commandPanel"), "EnumerateButtons", true) is IEnumerable buttons)
                foreach (var nb in buttons) {
                    var go = GoOf(nb);
                    if (go == null || !go.activeInHierarchy) continue;
                    int menu = go.transform.GetSiblingIndex();
                    if (go == active && kind == "cmd") cur = menu;
                    string id = "";
                    try { id = Call(T("BattleHUD"), "GetCommandFromCommandIndex", Enum.ToObject(T("Memoria.Data.BattleCommandMenu")!, menu), who)?.ToString() ?? ""; } catch { }
                    bool changed = false;
                    if (!trance) baseCommand[(who, menu)] = id;
                    else if (baseCommand.TryGetValue((who, menu), out var was)) changed = was != id;
                    else changed = TranceOnly(who, menu);      // in Trance since the battle's start: its usual commands were never seen
                    if (!first) b.Append(',');
                    first = false;
                    // the button's own label, else the command's name in the game's text (mods' and Trance's included)
                    string label = Label(nb);
                    if (label.Length == 0) try { label = Clean(S(Call(TextTool, "CommandName", Enum.Parse(T("Memoria.Data.BattleCommandId")!, id)))); } catch { }
                    if (label.Length == 0) Log.Once("bmlabel" + id, $"companion: no label for {id}");
                    b.Append("{\"m\":").Append(menu).Append(",\"n\":"); Str(b, label);
                    b.Append(",\"id\":"); Str(b, id);
                    // where the game's command window has it (its grid and D-pad order: FF7Recomp 2.0.30's parity)
                    var lp = go.transform.localPosition;
                    b.Append(",\"x\":").Append((int)Math.Round(lp.x)).Append(",\"y\":").Append((int)Math.Round(lp.y));
                    b.Append(",\"on\":").Append(Usable(go) ? 1 : 0).Append(",\"tr\":").Append(changed ? 1 : 0).Append('}');
                }
            b.Append(']');
            var cmdId = Get(hud, "_currentCommandId");
            if (kind != "cmd") { b.Append(",\"title\":"); Str(b, Clean(S(Call(TextTool, "CommandName", cmdId)))); }
            if (kind == "abil" || kind == "item") {
                var pop = Get(hud, kind == "abil" ? "_abilityScrollList" : "_itemScrollList");
                if (active != null && active.GetComponent(T("RecycleListItem")!) is object rli) {
                    cur = (int)L(Get(rli, "ItemDataIndex"));
                    // the game's window's columns (its rows' x places), so the panels' grid and D-pad match it (as FF7Recomp 2.0.32)
                    var parent = active.transform.parent;
                    if (parent != null) {
                        var xs = new HashSet<int>();
                        for (int k = 0; k < parent.childCount; k++) {
                            var ch = parent.GetChild(k);
                            if (ch.gameObject.activeInHierarchy && ch.gameObject.GetComponent(T("RecycleListItem")!) != null) xs.Add((int)Math.Round(ch.localPosition.x));
                        }
                        if (xs.Count > 0) { b.Append(",\"cols\":").Append(xs.Count); Log.Once("bmcols" + kind + xs.Count, $"companion: the {kind} window has {xs.Count} column(s)"); }
                    }
                }
                b.Append(",\"list\":[");
                if (Get(pop, "dataList") is IList data) for (int i = 0; i < data.Count; i++) {
                    if (i > 0) b.Append(',');
                    if (kind == "abil") AbilityRow(b, hud, unit, who, cmdId, i);
                    else {
                        var id = Get(data[i], "Id")!;
                        b.Append("{\"n\":"); Str(b, ItemName(id));
                        b.Append(",\"c\":").Append(L(Get(data[i], "Count"))).Append(",\"on\":1");
                        var items = Get(T("ff9item"), "_FF9Item_Data") as IDictionary;
                        if (items != null && items.Contains(id)) {
                            var d = items[id];
                            b.Append(",\"icon\":"); Str(b, WantSprite("Icon", $"item{L(Get(d, "shape")):00}_{L(Get(d, "color")):00}"));
                        }
                        b.Append('}');
                    }
                }
                b.Append(']');
            }
            if (kind == "tgt") {
                var panel = Get(hud, "_targetPanel");
                int ck = CursorKind(hud);
                b.Append(",\"all\":").Append(ck != 0 || Get(BGS, "AllTargetEnabled") is true ? 1 : 0);
                b.Append(",\"ct\":").Append(ck).Append(",\"many\":").Append(Many(hud) ? 1 : 0);
                // the side the action is meant for (the game's first cursor side: item / ability DefaultAlly), as FF7Recomp 2.0.25
                b.Append(",\"ally\":").Append(Get(hud, "_defaultTargetAlly") is true ? 1 : 0);
                foreach (var (key, field, ids) in new[] { ("en", "Enemies", "_matchBattleIdEnemyList"), ("pl", "Players", "_matchBattleIdPlayerList") }) {
                    b.Append(",\"").Append(key).Append("\":[");
                    var idList = Get(hud, ids) as IList;
                    bool f2 = true;
                    if (Get(Get(panel, field), "Entries") is Array a) for (int i = 0; i < a.Length; i++) {
                        var nb = a.GetValue(i);
                        var go = GoOf(nb);
                        if (go == null || !go.activeInHierarchy) continue;
                        if (go == active) cur = (key == "en" ? 0 : 1000) + i;
                        if (!f2) b.Append(',');
                        f2 = false;
                        // the lists hold battle indexes (FF9StateBattleSystem.GetUnit); the name is the unit's
                        int bi = idList != null && i < idList.Count ? Convert.ToInt32(idList[i]) : -1;
                        string name = Label(nb);
                        if (name.Length == 0 && bi >= 0) try { name = Clean(S(Get(CallOn(battle, "GetUnit", bi), "Name"))); } catch { }
                        b.Append("{\"i\":").Append(i).Append(",\"n\":"); Str(b, name);
                        b.Append(",\"bi\":").Append(bi);
                        b.Append(",\"on\":").Append(Usable(go) ? 1 : 0).Append('}');
                    }
                    b.Append(']');
                }
                // the chosen ability's elements, for the targets' Weak / Half / Immune / Absorbs chips
                try {
                    if (Get(hud, "_subMenuType")?.ToString() != "Ability") b.Append(",\"el\":[]");
                    else {
                        selAbility ??= Array.Find(T("BattleHUD")!.GetMethods(F), x => x.Name == "GetSelectedActiveAbility");
                        object?[] args = { who, cmdId, (int)L(Get(hud, "_currentSubMenuIndex")), 0, Enum.ToObject(selAbility!.GetParameters()[4].ParameterType.GetElementType()!, 0) };
                        var aa = selAbility.Invoke(hud, args);
                        ElementNamesOf(b, "el", Get(Get(aa, "Ref"), "Elements"));
                        string spell = Clean(S(Call(TextTool, "ActionAbilityName", args[4])));
                        if (spell.Length > 0) { b.Append(",\"spell\":"); Str(b, spell); }
                    }
                } catch { b.Append(",\"el\":[]"); }
            }
            b.Append(",\"cur\":").Append(cur).Append('}');
            outer.Append(b);
        } catch (Exception e) {
            Log.Once("companionbm", "companion battle menu: " + e);
            outer.Append(",\"bm\":{\"g\":\"\",\"who\":-1}");
        }
    }

    static MethodInfo? selAbility, mpCost;

    static void AbilityRow(StringBuilder b, object hud, object? unit, int who, object? cmdId, int i) {
        string name = ""; long mp = 0; bool on = true;
        var tmp = new StringBuilder();
        try {
            selAbility ??= Array.Find(T("BattleHUD")!.GetMethods(F), x => x.Name == "GetSelectedActiveAbility");
            mpCost ??= Array.Find(T("BattleHUD")!.GetMethods(F), x => x.Name == "GetActionMpCost");
            object?[] args = { who, cmdId, i, 0, Enum.ToObject(selAbility!.GetParameters()[4].ParameterType.GetElementType()!, 0) };
            var aa = selAbility.Invoke(hud, args);
            var abilId = args[4];
            name = Clean(S(Call(TextTool, "ActionAbilityName", abilId)));
            if (name.Length == 0) name = Clean(S(Get(aa, "Name")));
            mp = Convert.ToInt64(mpCost!.Invoke(hud, new[] { aa, unit, abilId, (object)true }));
            ElementNamesOf(tmp, "el", Get(Get(aa, "Ref"), "Elements"));
            string st = CallOn(hud, "CheckAbilityStatus", i)?.ToString() ?? "Enable";
            if (st == "None") name = "";
            on = st == "Enable";
        } catch (Exception e) { Log.Once("companionabil", "companion ability row: " + e.Message); }
        b.Append("{\"n\":"); Str(b, name);
        b.Append(",\"mp\":").Append(mp).Append(",\"on\":").Append(on ? 1 : 0).Append(tmp).Append('}');
    }

    // ---- the Speed button's steps (as FF8Recomp 0.2.12): FF9_SPEED_STEPS 0 = on / off at the
    // Speed-up booster's factor (as before), 1 = 1.5x, 2x, 3x, back to 1x, 2 = 1.5x on / off.
    // 2x and 3x are the game's own High Speed booster with Cheats.SpeedFactor set to it; Memoria's
    // factor is a whole number, so 1.5x is the engine's clock running 1.5 times as fast with the
    // booster off (every loop Memoria counts comes from Time.deltaTime: FPSManager.AdvanceUpdateCounter).
    static readonly int speedSteps = int.TryParse(Environment.GetEnvironmentVariable("FF9_SPEED_STEPS"), out int ss) ? ss : 0;
    static int savedFactor = -1;   // the player's Speed-up booster factor, put back at 1x

    static object? SpeedIni() {
        var cfg = Get(T("Memoria.Configuration"), "Instance");
        return Get(Get(cfg, "_cheats"), "SpeedFactor");
    }

    static void SetBooster(int type, bool on) {
        var settings = Get(typeof(FF9StateSystem), "Settings")!;
        var active = (bool[])Get(settings, "IsBoosterButtonActive")!;
        if (active[type] == on) return;
        var bt = T("BoosterType")!;
        object boosterValue = Enum.ToObject(bt, type);
        settings.GetType().GetMethod("CallBoosterButtonFuntion", F)!.Invoke(settings, new object[] { boosterValue, on });
        active[type] = on;
        var ui = typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")!).GetProperty("Instance")!.GetValue(null)!;
        Get(ui, "Booster")?.GetType().GetMethod("SetBoosterHudIcon", F)?.Invoke(Get(ui, "Booster"), new object[] { boosterValue, on });
    }

    /// What the game runs at now: 1, 1.5, or the High Speed booster's factor.
    static float SpeedNow() {
        var settings = Get(typeof(FF9StateSystem), "Settings");
        if (Get(settings, "IsBoosterButtonActive") is bool[] act && act.Length > 1 && act[1])
            return Convert.ToInt32(Get(SpeedIni(), "Value") ?? 2);
        return Clock.SpeedMul;
    }

    static void StepSpeed() {
        float cur = SpeedNow(), next;
        if (speedSteps == 2) next = cur == 1 ? 1.5f : 1;
        else next = cur < 1.5f ? 1.5f : cur < 2 ? 2 : cur < 3 ? 3 : 1;
        var ini = SpeedIni();
        var valueField = ini?.GetType().GetField("Value");
        if (savedFactor < 0 && valueField != null) savedFactor = (int)valueField.GetValue(ini)!;
        if (next == 1.5f || next == 1) {
            SetBooster(1, false);
            Clock.SpeedMul = next;
            if (next == 1 && savedFactor > 0) valueField?.SetValue(ini, savedFactor);
        } else {
            Clock.SpeedMul = 1;
            valueField?.SetValue(ini, (int)next);
            SetBooster(1, true);
        }
        Log.Info($"panel: speed {next}x");
    }

    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;
    static readonly bool enabled = Environment.GetEnvironmentVariable("FF9_COMPANION") != null;
    static float next, nextSlow;
    static bool failedOnce;

    // ---- cached reflection
    static readonly Dictionary<(Type, string), MemberInfo?> members = new();
    static readonly Dictionary<string, Type?> types = new();
    static readonly Dictionary<(Type, string), MethodInfo?> methods = new();

    internal static Type? T(string name) {
        if (!types.TryGetValue(name, out var t)) types[name] = t = Type.GetType(name + ", Assembly-CSharp");
        return t;
    }

    static bool lastCine;

    internal static object? Get(object? o, string name) {
        if (o == null) return null;
        var t = o as Type ?? o.GetType();
        var target = o is Type ? null : o;
        if (!members.TryGetValue((t, name), out var m))
            members[(t, name)] = m = (MemberInfo?)t.GetField(name, F) ?? t.GetProperty(name, F, null, null, Type.EmptyTypes, null);
        return m switch { FieldInfo f => f.GetValue(target), PropertyInfo p => p.GetValue(target), _ => null };
    }

    internal static object? Call(Type? t, string name, params object?[] args) {
        if (t == null) return null;
        if (!methods.TryGetValue((t, name), out var m))
            methods[(t, name)] = m = Array.Find(t.GetMethods(F), x => x.Name == name && x.GetParameters().Length == args.Length);
        return m?.Invoke(null, args);
    }

    internal static object? Singleton(string type) => Get(typeof(PersistenSingleton<>).MakeGenericType(T(type)!), "Instance");

    internal static object? CallOn(object? o, string name, params object?[] args) {
        if (o == null) return null;
        var t = o.GetType();
        if (!methods.TryGetValue((t, name), out var m))
            methods[(t, name)] = m = Array.Find(t.GetMethods(F), x => x.Name == name && x.GetParameters().Length == args.Length);
        return m?.Invoke(o, args);
    }

    internal static long L(object? v) => v == null ? 0 : Convert.ToInt64(v);
    static string S(object? v) => v as string ?? "";

    public static void Tick() {
        if (!enabled) return;
        RunCommands();
        SaveNowTimeout();
        long pt = Prof.T0(); BattleWindows(); Prof.Call(14, pt);
        if (Clock.Unscaled < next) return;
        next = Clock.Unscaled + 0.1f;
        bool slow = Clock.Unscaled >= nextSlow;
        if (slow) nextSlow = Clock.Unscaled + 1f;
        try {
            pt = Prof.T0();
            string feed = Build(slow);
            ff9_companion_set(feed);
            if (FeedDump.On && slow) { FeedDump.Write("state.json", feed); FeedDump.Atlases(); }
            Prof.Call(13, pt);
        } catch (Exception e) {
            if (!failedOnce) { failedOnce = true; Log.Warn("companion: " + e); }
        }
        ExportQueued();
    }

    // ---- the world map and UI sprites on the panels: saved from the player's own copy into FF9_WORLDMAP_DIR
    static readonly string? mapDir = Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR");
    static readonly HashSet<string> exported = new();
    static readonly Queue<(string atlas, string sprite)> spriteQueue = new();
    static readonly HashSet<string> spriteSeen = new();

    static void WorldMapInfo(StringBuilder b) {
        var ui = T("WMUIData");
        if (ui == null) return;
        try {
            int active = Convert.ToInt32(Get(ui, "ActiveMapNo") ?? 1);
            string name = active == 1 ? "world_map_full_all" : "world_map_full_mistcontinent";
            b.Append(",\"wmap\":"); Str(b, name);
            if (Get(ui, "MainCharacterPosition") is UnityEngine.Vector2 pos) { var q = OnPicture(pos, active); b.Append(",\"wx\":").Append(Fl(q.x)).Append(",\"wy\":").Append(Fl(q.y)); }
            b.Append(",\"wrot\":").Append(Fl(Convert.ToSingle(Get(ui, "MainCharacterRotationY") ?? 0f)));
            try {
                if (Get(ui, "ChocoboIsAvailable") is true && Get(ui, "ChocoboPosition") is UnityEngine.Vector2 c)
                { c = OnPicture(c, active); b.Append(",\"chx\":").Append(Fl(c.x)).Append(",\"chy\":").Append(Fl(c.y)); }
                if (Get(ui, "PlaneIsAvailable") is true && Get(ui, "PlanePosition") is UnityEngine.Vector2 a)
                { a = OnPicture(a, active); b.Append(",\"asx\":").Append(Fl(a.x)).Append(",\"asy\":").Append(Fl(a.y)); }
            } catch { }
            Places(b, ui, active);
            if (mapDir != null && exported.Add(name)) ExportMap(name);
        } catch (Exception e) { if (!failedOnce) { failedOnce = true; Log.Warn("companion world map: " + e.Message); } }
    }

    // ---- the places on the world map (FF7Recomp 2.0.66/2.0.67's): the game's own full map's location points
    // (WMUIData.NavigationLocaition[map, i], in the full map's dots), whether the game shows each one yet
    // (LocationAvailable: found), and their names (FF9TextTool.GetTableText(0)[i + 1]; 63 is 49's, as WorldHUD.DisplayLocationName)
    static string placesJson = "";
    static string placesSig = "";
    static readonly bool naviLog = Environment.GetEnvironmentVariable("FF9_TEST_NAVI") != null;

    static void Places(StringBuilder b, Type ui, int active) {
        try {
            if (Get(ui, "NavigationLocaition") is not Array nav || nav.Rank != 2 || active < 0 || active >= nav.GetLength(0)) return;
            var avail = ui.GetMethod("LocationAvailable", F);
            var sig = new StringBuilder().Append(active).Append(PanelLang());
            var got = new bool[Math.Min(64, nav.GetLength(1))];
            for (int i = 0; i < got.Length; i++) { got[i] = avail?.Invoke(null, new object[] { i }) is true; sig.Append(got[i] ? '1' : '0'); }
            if (sig.ToString() != placesSig) {
                placesSig = sig.ToString();
                var names = Call(TextTool, "GetTableText", 0u) as string[];
                var p = new StringBuilder();
                for (int i = 0; i < got.Length; i++) {
                    var n = nav.GetValue(active, i);
                    long vx = L(Get(n, "vx")), vy = L(Get(n, "vy"));
                    if (vx == 0 && vy == 0) continue;
                    int id = i == 63 ? 49 : i;
                    string name = names != null && id + 1 < names.Length ? Clean(names[id + 1]) : "";
                    if (p.Length > 0) p.Append(',');
                    p.Append('[').Append(i + 1).Append(',').Append(Fl(DotX(vx, active))).Append(',').Append(Fl(DotY(vy))).Append(',').Append(got[i] ? 1 : 0).Append(',');   // as Memoria.WorldPlace (the dots' index + 1)
                    Str(p, name);
                    p.Append(']');
                }
                placesJson = p.ToString();
                if (naviLog) Log.Info("navi places: " + placesJson);
            }
            b.Append(",\"wpl\":[").Append(placesJson).Append(']');
            if (naviLog && Clock.Frame % 60 == 0) NaviLog(ui);
        } catch (Exception e) { Log.Once("companionplaces", "companion world places: " + e.Message); }
    }

    // Where the game's full map (WorldHUD.DisplayFullmap) draws a navigation fraction, as a fraction of the map picture (1273 x 1080,
    // y up as WMUIData gives it). Fitted on the Thor with the map open (docs/NOTES.md, 1.0.64): its pointers stand 360.4 dots right of
    // the picture's left edge less 323.5 and 1044.5 down from its top, the map's room being the widget less (96, 80) less (-18, 14).
    // The Mist Continent's map (ActiveMapNo 0, until the party leaves it) by the same code: room less (100, 90), offset (0, 32), 10 more.
    static UnityEngine.Vector2 OnPicture(UnityEngine.Vector2 f, int active) {
        float w = active == 1 ? 1182 : 1178, h = active == 1 ? 1000 : 990, ox = active == 1 ? -18 : 10, oy = active == 1 ? 14 : 32;
        float sx = w * f.x + ox + 36.9f, sy = 1044.5f - (h * f.y + oy);
        return new UnityEngine.Vector2(sx / 1273f, 1 - sy / 1080f);
    }

    // the location dots, as fractions of the picture (y down)
    static float DotX(long vx, int active) => (4.82f * vx + 49.5f + (active == 1 ? 0 : 10)) / 1273f;
    static float DotY(long vy) => (4.82f * vy + 57f) / 1080f;

    static string PanelLang() { try { var loc = T("Memoria.Assets.Localization"); return S(Get(loc, "CurrentSymbol")); } catch { return ""; } }

    // test only (FF9_TEST_NAVI=1): the game's full map, to fit its location dots to the map picture
    static void NaviLog(Type ui) {
        var hud = Get(Singleton("UIManager"), "WorldHUDScene");
        var w = Get(hud, "mapWidget"); var pp = Get(hud, "mapPlayerPointer");
        var tw = Get(w, "transform") as UnityEngine.Transform; var tp = Get(pp, "transform") as UnityEngine.Transform;
        var sb = new StringBuilder($"navi: full map {(Get(hud, "FullMapPanel") as UnityEngine.GameObject)?.activeInHierarchy} RXM {Get(T("UIManager"), "ResourceXMultipier")} RYM {Get(T("UIManager"), "ResourceYMultipier")} widget {Get(w, "width")}x{Get(w, "height")} pivot {Get(w, "pivot")} at {tw?.position} player {Get(ui, "MainCharacterPosition")} pointer {tp?.position} local {tp?.localPosition} parent {tp?.parent?.name}");
        if (Get(hud, "locationPointerList") is IList l)
            foreach (var d in l) { var t = Get(d, "transform") as UnityEngine.Transform; sb.Append($" | {Get(d, "locationId")}: {t?.position} local {t?.localPosition} parent {t?.parent?.name}"); }
        Log.Info(sb.ToString());
    }

    static string Fl(float v) => v.ToString("0.####", CultureInfo.InvariantCulture);

    /// A mod's own file for the map (Moguri's painted one) is copied as it is: the asset loaded by its
    /// resource name is the game's original. True when there is one.
    static bool ModPicture(string name, string outPath) {
        try {
            if (Get(T("AssetManager"), "FolderHighToLow") is not Array folders) return false;
            foreach (var f in folders) {
                string root = S(Get(f, "FolderPath"));
                if (root.Length == 0) continue;
                foreach (var dir in new[] { "FF9_Data/EmbeddedAsset/UI/Sprites/", "FF9_Data/EmbeddedAsset/ui/sprites/" }) {
                    string src = System.IO.Path.Combine(root, dir + name + ".png");
                    if (!System.IO.File.Exists(src)) continue;
                    if (!System.IO.File.Exists(outPath) || new System.IO.FileInfo(outPath).Length != new System.IO.FileInfo(src).Length) {
                        System.IO.Directory.CreateDirectory(mapDir!);
                        System.IO.File.Copy(src, outPath, true);
                        Log.Info($"world map {name}: {src}");
                    }
                    return true;
                }
            }
        } catch (Exception e) { Log.Once("modmap" + name, $"world map {name} from a mod: {e.Message}"); }
        return false;
    }

    static void ExportMap(string name) {
        string outPath = System.IO.Path.Combine(mapDir!, name + ".png");
        if (ModPicture(name, outPath) || System.IO.File.Exists(outPath)) return;
        var am = T("AssetManager")!;
        var load = Array.Find(am.GetMethods(F), m => m.Name == "Load" && m.IsGenericMethodDefinition && m.GetParameters().Length == 2)!
            .MakeGenericMethod(typeof(UnityEngine.Sprite));
        var sprite = load.Invoke(null, new object[] { "EmbeddedAsset/UI/Sprites/" + name, false }) as UnityEngine.Sprite;
        var ns = Gfx.Sprites.Of(sprite);
        var tex = ns?.Texture == null ? null : Gfx.Textures.OfOrNull(ns.Texture);
        if (tex != null && tex.Pixels == null) {      // a mod's picture, already on the GPU
            if (tex.GlTex == 0) tex.Bind();
            if (tex.Pixels == null) tex.EnsurePixels();
        }
        if (ns == null || tex?.Pixels == null) { Log.Warn($"world map {name}: no pixels"); return; }
        int x0 = (int)ns.TextureRect.x, y0 = (int)ns.TextureRect.y, w = (int)ns.TextureRect.width, h = (int)ns.TextureRect.height;
        if (w <= 0 || h <= 0) { x0 = 0; y0 = 0; w = tex.Width; h = tex.Height; }
        var px = new byte[w * h * 4];
        for (int y = 0; y < h; y++) Buffer.BlockCopy(tex.Pixels, ((y0 + y) * tex.Width + x0) * 4, px, y * w * 4, w * 4);
        System.IO.Directory.CreateDirectory(mapDir!);
        Gfx.Png.Write(outPath, px, w, h, flipY: true);
        if (!tex.Readable) tex.Pixels = null;
        Log.Info($"world map {name} {w}x{h} -> {outPath}");
    }

    /// A sprite of one of the game's UI atlases (Face, Icon) is wanted on the panels: queue its export.
    static string WantSprite(string atlas, string sprite) {
        if (mapDir == null || string.IsNullOrEmpty(sprite)) return "";
        string file = "ui_" + atlas + "_" + sprite;
        if (spriteSeen.Add(file)) spriteQueue.Enqueue((atlas, sprite));
        return file;
    }

    // a few per tick: an atlas is read back from the GPU once, then cut
    static void ExportQueued() {
        if (spriteQueue.Count == 0) { if (atlasPixels.Count > 0) atlasPixels.Clear(); return; }   // the atlases' pixels: megabytes each
        for (int n = 0; n < 4 && spriteQueue.Count > 0; n++) {
            var (atlas, sprite) = spriteQueue.Dequeue();
            try { ExportSprite(atlas, sprite); }
            catch (Exception e) { Log.Once("uisprite" + atlas + sprite, $"ui sprite {atlas}/{sprite}: {e.Message}"); }
        }
    }

    static readonly Dictionary<Gfx.NTexture, byte[]> atlasPixels = new();

    static void ExportSprite(string atlasName, string sprite) {
        string outPath = System.IO.Path.Combine(mapDir!, "ui_" + atlasName + "_" + sprite + ".png");
        if (System.IO.File.Exists(outPath)) return;
        // FF9_TEST_FACE_FALLBACK=1: the older Memorias' way, on a newer one
        var atlas = (atlasName == "Face" && faceFallbackTest ? null : Get(T("Assets.Sources.Scripts.UI.Common.FF9UIDataTool"), atlasName + "Atlas"))
            ?? (atlasName == "Face" ? StatusFaceAtlas() : null);
        var sd = CallOn(atlas, "GetSprite", sprite);
        if (sd == null) { Log.Once("uisprite" + atlasName + sprite, $"ui sprite {atlasName}/{sprite}: not in the atlas"); return; }
        var tex = (Get(sd, "texture") ?? Get(atlas, "texture")) as UnityEngine.Texture;
        var nt = Gfx.Textures.OfOrNull(tex);
        if (nt == null) return;
        if (!atlasPixels.TryGetValue(nt, out var pix)) {
            if (nt.Pixels == null && nt.GlTex == 0) nt.Bind();
            if (nt.Pixels != null) pix = nt.Pixels;
            else {
                nt.EnsurePixels();
                pix = nt.Pixels!;
                if (!nt.Readable) nt.Pixels = null;
            }
            atlasPixels[nt] = pix;
        }
        int sx = (int)L(Get(sd, "x")), sy = (int)L(Get(sd, "y")), w = (int)L(Get(sd, "width")), h = (int)L(Get(sd, "height"));
        if (w <= 0 || h <= 0 || sx < 0 || sy < 0 || sx + w > nt.Width || sy + h > nt.Height) return;
        // the sprite's y counts from the atlas's top; the pixels are stored bottom-up
        var px = new byte[w * h * 4];
        int bottom = nt.Height - (sy + h);
        for (int r = 0; r < h; r++) Buffer.BlockCopy(pix, ((bottom + r) * nt.Width + sx) * 4, px, r * w * 4, w * 4);
        System.IO.Directory.CreateDirectory(mapDir!);
        Gfx.Png.Write(outPath, px, w, h, flipY: true);
    }

    /// Memorias before late 2024 have no FF9UIDataTool.FaceAtlas (GitHub issue 32: no portraits on
    /// the panels): the atlas of the status screen's portrait, which is where the newer getter
    /// takes it from too.
    /// FF9_TEST_SC=n: the panels are told the story is at n (only the panels: the game's own counter is untouched).
    internal static readonly int testSc = int.TryParse(Environment.GetEnvironmentVariable("FF9_TEST_SC"), out int tsc) ? tsc : 0;
    static readonly bool faceFallbackTest = Environment.GetEnvironmentVariable("FF9_TEST_FACE_FALLBACK") == "1";

    static object? StatusFaceAtlas() {
        var ui = Get(typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")!), "Instance");
        var panel = Get(Get(ui, "StatusScene"), "CharacterDetailPanel") as UnityEngine.GameObject;
        if (panel == null || panel.transform.childCount == 0) return null;
        var first = panel.transform.GetChild(0);
        if (first.childCount == 0) return null;
        var sprite = first.GetChild(0).gameObject.GetComponent(T("UISprite")!);
        return Get(sprite, "atlas");
    }

    internal static void Str(StringBuilder b, string s) {
        b.Append('"');
        foreach (char c in s) {
            if (c == '"' || c == '\\') b.Append('\\').Append(c);
            else if (c < 0x20) b.Append(' ');
            else b.Append(c);
        }
        b.Append('"');
    }

    /// The game's text tags ([FEED=1], {W123H4}) and control characters out of a name.
    internal static string Clean(string? text) {
        if (string.IsNullOrEmpty(text)) return "";
        var sb = new StringBuilder(text.Length);
        int depth = 0;
        foreach (char c in text) {
            if (c == '[' || c == '{') { depth++; continue; }
            if ((c == ']' || c == '}') && depth > 0) { depth--; continue; }
            if (depth > 0 || c < ' ') continue;
            sb.Append(c);
        }
        return sb.ToString().Trim();
    }

    internal static Type? TextTool => T("Assets.Sources.Scripts.UI.Common.FF9TextTool");
    internal static string ItemName(object item) { try { return Clean(S(Call(TextTool, "ItemName", item))); } catch { return ""; } }
    static bool NoItem(object? item) => item == null || item.ToString() == "NoItem";

    // ---- per party member, refreshed once a second: portrait, gear, and what the gear still teaches
    static readonly Dictionary<object, string> gearJson = new(ReferenceEqualityComparer.Instance);

    static string Gear(object p, bool refresh) {
        if (!refresh && gearJson.TryGetValue(p, out var cached)) return cached;
        var b = new StringBuilder();
        try {
            var info = Get(p, "info");
            var serial = Get(info, "serial_no");
            if (serial != null) {
                string face = S(Call(T("Assets.Sources.Scripts.UI.Common.FF9UIDataTool"), "AvatarSpriteName", serial));
                b.Append(",\"face\":"); Str(b, WantSprite("Face", face));
            }
            var equip = Get(p, "equip");
            var names = new List<string>();
            var items = new List<object>();
            for (int s = 0; s < 5; s++) {
                var it = CallOn(equip, "get_Item", s);
                if (NoItem(it)) continue;
                items.Add(it!);
                names.Add(ItemName(it!));
            }
            b.Append(",\"gear\":"); Str(b, string.Join(" · ", names));
            b.Append(",\"row\":").Append(L(Get(info, "row")));      // 1 front, 0 back
            if (dsView) { b.Append(",\"gearI\":["); for (int i = 0; i < items.Count; i++) { if (i > 0) b.Append(','); Str(b, ItemIcon(items[i])); } b.Append(']'); }
            b.Append(",\"learn\":[");
            var abil = T("FF9.ff9abil");
            var data = Get(T("ff9item"), "_FF9Item_Data") as IDictionary;
            if (abil != null && data != null && Call(abil, "FF9Abil_HasAp", p) is true) {
                var seen = new HashSet<int>();
                bool first = true;
                foreach (var it in items) {
                    if (!data.Contains(it) || Get(data[it], "ability") is not int[] ids) continue;
                    foreach (int id in ids) {
                        if (id == 0 || !seen.Add(id) || Convert.ToInt32(Call(abil, "FF9Abil_GetIndex", p, id)) < 0) continue;
                        bool active = Call(abil, "IsAbilityActive", id) is true;
                        string name = active
                            ? S(Call(TextTool, "ActionAbilityName", Call(abil, "GetActiveAbilityFromAbilityId", id)))
                            : S(Call(TextTool, "SupportAbilityName", Call(abil, "GetSupportAbilityFromAbilityId", id)));
                        if (!first) b.Append(',');
                        first = false;
                        b.Append("{\"n\":"); Str(b, Clean(name));
                        b.Append(",\"ap\":").Append(L(Call(abil, "FF9Abil_GetAp", p, id)));
                        b.Append(",\"max\":").Append(L(Call(abil, "FF9Abil_GetMax", p, id)));
                        b.Append(",\"done\":").Append(Call(abil, "FF9Abil_IsMaster", p, id) is true ? 1 : 0);
                        b.Append(",\"by\":").Append(items.IndexOf(it));     // which of the gear teaches it
                        b.Append(",\"sa\":").Append(active ? 0 : 1).Append('}');
                    }
                }
            }
            b.Append(']');
        } catch (Exception e) { Log.Once("companiongear", "companion gear: " + e.Message); }
        return gearJson[p] = b.ToString();
    }

    // ---- the DS view (DsView.java; Settings > Screens > Second screen look): more of the game's own art
    static readonly bool dsView = Environment.GetEnvironmentVariable("FF9_DS_VIEW") == "1";
    static bool dsAsked;

    static string ItemIcon(object id) {
        if (Get(T("ff9item"), "_FF9Item_Data") is not IDictionary data || !data.Contains(id)) return "";
        return WantSprite("Icon", $"item{L(Get(data[id], "shape")):00}_{L(Get(data[id], "color")):00}");
    }

    static void DsArt() {
        if (dsAsked || mapDir == null) return;
        dsAsked = true;
        foreach (var n in "cursor_hand_choice mbook_01 menu_bg ap_bar_bg ap_bar_complete ap_bar_complete_star ap_bar_frame ap_bar_progress battle_bar_bg battle_bar_trance world_map_mini_pointer_character".Split(' ')) WantSprite("General", n);
        foreach (var n in "dialog_bg dialog_frame_info dialog_hilight".Split(' ')) WantSprite("Blue", n);
        WantSprite("Gray", "dialog_frame_chat");
        foreach (var n in "help_mog_dialog help_mog_hand_1 help_mog_hand_2 skill_stone_on ability_stone icon_world_map icon_new_exclamation icon_time icon_equip_1 virtual_map item22_06 item35_03".Split(' ')) WantSprite("Icon", n);
        try { if (exported.Add("world_map_full_all")) ExportMap("world_map_full_all"); }   // its paper is the ground of the areas' charts
        catch (Exception e) { Log.Once("dsmap", "ds view map: " + e.Message); }
    }

    static readonly string[] ElementNames = { "Fire", "Ice", "Thunder", "Earth", "Water", "Wind", "Holy", "Shadow" };

    static void Elements(StringBuilder b, string key, object? flags) {
        int v = flags == null ? 0 : Convert.ToInt32(flags);
        b.Append(",\"").Append(key).Append("\":[");
        bool first = true;
        for (int i = 0; i < 8; i++) {
            if ((v & (1 << i)) == 0) continue;
            if (!first) b.Append(',');
            first = false;
            Str(b, ElementNames[i]);
        }
        b.Append(']');
    }

    static void ItemList(StringBuilder b, string key, object? arr) {
        b.Append(",\"").Append(key).Append("\":[");
        bool first = true;
        if (arr is IEnumerable e) foreach (var it in e) {
            if (NoItem(it)) continue;
            if (!first) b.Append(',');
            first = false;
            Str(b, ItemName(it!));
        }
        b.Append(']');
    }

    /// What Scan would tell: elements, what is left to steal, what the enemy drops.
    static void EnemyInfo(StringBuilder b, object u) {
        try {
            b.Append(",\"lv\":").Append(L(Get(u, "Level")));
            Elements(b, "weak", Get(u, "WeakElement"));
            Elements(b, "absorb", Get(u, "AbsorbElement"));
            Elements(b, "immune", Get(u, "GuardElement"));
            Elements(b, "half", Get(u, "HalfElement"));
            var enemy = Get(u, "Enemy");
            ItemList(b, "steal", Get(enemy, "StealableItems"));
            if (dsView && Get(enemy, "StealableItems") is IEnumerable st) {
                b.Append(",\"stealI\":[");
                bool f1 = true;
                foreach (var it in st) { if (NoItem(it)) continue; if (!f1) b.Append(','); f1 = false; Str(b, ItemIcon(it!)); }
                b.Append(']');
            }
            ItemList(b, "drop", Get(enemy, "DroppableItems"));
            b.Append(",\"exp\":").Append(L(Get(enemy, "BonusExperience"))).Append(",\"gilw\":").Append(L(Get(enemy, "BonusGil")));
            // the statuses it is immune to (the game's names, its own custom ones left out)
            b.Append(",\"resist\":[");
            bool first = true;
            foreach (var s in (Get(u, "ResistStatus")?.ToString() ?? "").Split(','))
                if (s.Trim() is string t && t.Length > 0 && !t.StartsWith("Custom") && t != "0" && t != "None" && t != "ChangeStat") {
                    if (!first) b.Append(',');
                    first = false;
                    Str(b, t);
                }
            b.Append(']');
        } catch (Exception e) { Log.Once("companionenemy", "companion enemy: " + e.Message); }
    }

    // ---- the inventory: rebuilt only when it changes
    static int itemSig = int.MinValue, keySig = int.MinValue;
    static string itemsJson = "[]", keysJson = "[]";

    static string Items(object ff9) {
        if (Get(ff9, "item") is not IList list) return "[]";
        int sig = 17;
        foreach (var it in list) { if (it == null) continue; long n = L(Get(it, "count")); if (n > 0) sig = sig * 31 + (Convert.ToInt32(Get(it, "id")) * 257 + (int)n); }
        if (sig == itemSig) return itemsJson;
        var b = new StringBuilder("[");
        var data = Get(T("ff9item"), "_FF9Item_Data") as IDictionary;
        bool first = true;
        foreach (var it in list) {
            if (it == null) continue;
            long n = L(Get(it, "count"));
            if (n <= 0) continue;
            var id = Get(it, "id")!;
            if (!first) b.Append(',');
            first = false;
            b.Append("{\"n\":"); Str(b, ItemName(id));
            b.Append(",\"c\":").Append(n);
            if (data != null && data.Contains(id)) {
                var d = data[id];
                b.Append(",\"icon\":"); Str(b, WantSprite("Icon", $"item{L(Get(d, "shape")):00}_{L(Get(d, "color")):00}"));
            }
            b.Append('}');
        }
        itemSig = sig;
        return itemsJson = b.Append(']').ToString();
    }

    static string KeyItems(object ff9) {
        if (Get(ff9, "rare_item_obtained") is not IEnumerable got) return "[]";
        var used = Get(ff9, "rare_item_used") as IEnumerable;
        var usedSet = new HashSet<int>();
        if (used != null) foreach (var x in used) usedSet.Add(Convert.ToInt32(x));
        var ids = new List<int>();
        foreach (var x in got) ids.Add(Convert.ToInt32(x));
        ids.Sort();
        int sig = 23;
        foreach (int id in ids) sig = sig * 31 + id * 2 + (usedSet.Contains(id) ? 1 : 0);
        if (sig == keySig) return keysJson;
        var b = new StringBuilder("[");
        for (int i = 0; i < ids.Count; i++) {
            if (i > 0) b.Append(',');
            string name = "";
            try { name = Clean(S(Call(TextTool, "ImportantItemName", ids[i]))); } catch { }
            b.Append("{\"n\":"); Str(b, name);
            b.Append(",\"used\":").Append(usedSet.Contains(ids[i]) ? 1 : 0).Append('}');
        }
        keySig = sig;
        return keysJson = b.Append(']').ToString();
    }

    /// The counters the game keeps but never shows.
    static void Counters(StringBuilder b, object ff9) {
        try {
            b.Append(",\"counters\":{");
            b.Append("\"steals\":").Append(L(Get(ff9, "steal_no")));
            b.Append(",\"frogs\":").Append(L(Get(Get(ff9, "Frogs"), "Number")));
            try {
                var dragon = Enum.Parse(T("Memoria.Data.EnemyCategoryToken")!, "Dragon");
                b.Append(",\"dragons\":").Append(L(CallOn(Get(ff9, "categoryKillCount"), "get_Item", dragon)));
            } catch { }
            var ev = Get(typeof(FF9StateSystem), "EventState");
            try { b.Append(",\"treasure\":").Append(L(CallOn(ev, "GetTreasureHunterPoints"))); } catch { }
            if (Get(ev, "gEventGlobal") is byte[] g && g.Length > 189) {
                int choco = 0;
                for (int i = 187; i <= 189; i++) for (int v = g[i]; v != 0; v >>= 1) choco += v & 1;
                b.Append(",\"chocographs\":").Append(choco);
            }
            var mg = Get(Get(typeof(FF9StateSystem), "MiniGame"), "SavedData");
            if (mg != null) b.Append(",\"cardW\":").Append(L(Get(mg, "sWin"))).Append(",\"cardL\":").Append(L(Get(mg, "sLose"))).Append(",\"cardD\":").Append(L(Get(mg, "sDraw")));
            b.Append('}');
        } catch (Exception e) { Log.Once("companioncounters", "companion counters: " + e.Message); b.Append('}'); }
    }

    static bool AnyMember(Array a) { foreach (var x in a) if (x != null) return true; return false; }

    static string Build(bool slow) {
        var b = new StringBuilder(1024);
        b.Append('{');
        var ssType = typeof(FF9StateSystem);
        object? ff9 = Get(Get(ssType, "Common"), "FF9");
        var inst = typeof(PersistenSingleton<>).MakeGenericType(ssType).GetProperty("Instance")?.GetValue(null);
        int mode = (int)L(Get(inst, "mode"));
        object? party = Get(ff9, "party");
        // in play only: a field, the world map or a battle, not the title screen and its menus
        // (the party data exists there too) nor the opening movie (field 70)
        string scene = Player.LastSceneLoaded;
        bool inPlay = scene is "FieldMap" or "WorldMap" or "BattleMap";
        bool opening = (mode == 1 || mode == 5) && L(Get(ff9, "fldMapNo")) == 70;
        // any member: the first slot can be empty (a party arranged that way, saves from other
        // versions: GitHub #46, #49), and the panels then stayed blank
        bool ready = inPlay && !opening && party != null && Get(party, "member") is Array mem && AnyMember(mem);
        string m = mode == 2 ? "battle" : mode == 3 ? "world" : mode == 1 || mode == 5 ? "field" : "other";
        b.Append("\"ready\":").Append(ready ? 1 : 0).Append(",\"mode\":"); Str(b, m);
        b.Append(",\"asv\":").Append(saveSeq).Append(",\"asvr\":").Append(saveResult);
        // the game's language (US UK JP GR FR IT ES): the panels' own words follow it (GitHub #80)
        // (Memoria's static Memoria.Assets.Localization; there is no Localization class outside that namespace)
        try { var loc = T("Memoria.Assets.Localization") ?? T("Localization");
              if ((Get(loc, "CurrentSymbol") ?? Call(loc, "GetSymbol")) is string sym && sym.Length > 0) { b.Append(",\"lang\":"); Str(b, sym); } }
        catch (Exception e) { Log.Once("companionlang", "companion lang: " + e.Message); }
        if (ff9 != null) {
            b.Append(",\"gil\":").Append(L(Get(party, "gil")));
            string loc = S(Get(ff9, "mapNameStr"));
            if (mode == 3) {
                // on the world map: the region's name, as Memoria's window title shows it
                try { loc = S(Call(T("ff9"), "w_worldLocationName")); } catch { loc = ""; }
            }
            b.Append(",\"loc\":"); Str(b, loc);
            b.Append(",\"fld\":").Append(L(Get(ff9, "fldMapNo")));
            AreaMap.Live(b, ff9, mode);   // the area map's live part (Core/AreaMap.cs)
            // the story's progress (EventState.ScenarioCounter, gEventGlobal bytes 0-1): the panels'
            // missable warnings key on it
            if (Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal") is byte[] g0 && g0.Length > 1)
                b.Append(",\"sc\":").Append(testSc > 0 ? testSc : g0[1] << 8 | g0[0]);
            if (testSc > 0) b.Append(",\"sctest\":1");   // the panels then don't remember stretches as seen
        }
        // a movie playing (MBG): the panels dim
        bool cine = false;
        try {
            var mbg = Get(typeof(MBG), "Instance") ?? Get(typeof(MBG), "instance");
            // "played": set while a movie (FMV or a field's movie background) runs, cleared at Stop
            cine = mbg != null && Get(mbg, "played") is true && mode != 2;
        } catch { }
        // or a field or world map scene that has taken the player's control (an event, a talk):
        // the game's own HUD is up (not a menu) and its player control is off
        if (!cine && ready && mode != 2) {
            try {
                var ui = Get(typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")!), "Instance");
                string? st = Get(ui, "State")?.ToString();
                cine = st is "FieldHUD" or "WorldHUD" && Get(ui, "IsPlayerControlEnable") is false;
            } catch { }
        }
        if (cine != lastCine) { lastCine = cine; Log.Info($"panels: {(cine ? "dim (no control)" : "lit (control)")}"); }
        b.Append(",\"cine\":").Append(cine ? 1 : 0);
        // boosters and play time (the panels' buttons and header)
        try {
            var settings = Get(ssType, "Settings")!;
            if (Get(settings, "IsBoosterButtonActive") is bool[] act && act.Length > 4 && act[1] && Clock.SpeedMul != 1)
                Clock.SpeedMul = 1;   // the booster turned on elsewhere (its menu, a hotkey) wins over the 1.5x clock
            b.Append(",\"speedx\":\"").Append(SpeedNow().ToString("0.##", System.Globalization.CultureInfo.InvariantCulture)).Append('"');
            if (Get(settings, "IsBoosterButtonActive") is bool[] act2 && act2.Length > 4)
                b.Append($",\"speed\":{(act2[1] || Clock.SpeedMul > 1 ? 1 : 0)},\"noenc\":{(act2[4] ? 1 : 0)},\"bplus\":{(act2[0] ? 1 : 0)},\"dmg\":{(act2[3] ? 1 : 0)}");
            double t = Convert.ToDouble(Get(settings, "time")) + (Clock.Now - Convert.ToDouble(Get(settings, "StartGameTime")));
            b.Append(",\"time\":").Append((long)Math.Max(0, t));
        } catch { }
        if (!ready) { b.Append('}'); return b.ToString(); }
        // FF9's classic grey window skin for the panels (GrayAtlas: its stone texture and silver frame)
        b.Append(",\"skinBg\":"); Str(b, WantSprite("Gray", "dialog_bg"));
        b.Append(",\"skinFrame\":"); Str(b, WantSprite("Gray", "dialog_frame_info"));
        if (dsView) {
            DsArt();
            b.Append(",\"ui\":"); Str(b, Get(Get(typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")!), "Instance"), "State")?.ToString() ?? "");
        }
        if (!listedAtlases) {   // once: the UI atlases' sprite names in the log (for the panels' window skin)
            listedAtlases = true;
            foreach (var an in new[] { "Window", "General", "Gray", "Blue" }) {
                try {
                    var atlas = Get(T("Assets.Sources.Scripts.UI.Common.FF9UIDataTool"), an + "Atlas");
                    var names = new List<string>();
                    if (Get(atlas, "spriteList") is IEnumerable sl) foreach (var sd in sl) names.Add($"{S(Get(sd, "name"))}:{L(Get(sd, "width"))}x{L(Get(sd, "height"))}");
                    Log.Info($"atlas {an}: " + string.Join(" ", names));
                } catch (Exception e) { Log.Info($"atlas {an}: {e.Message}"); }
            }
        }
        if (mode == 3) WorldMapInfo(b);
        // the party (outside battle) from the save data; in battle, from the battle units
        if (mode == 2) {
            object? battle = Get(Get(ssType, "Battle"), "FF9Battle");
            var en = CallOn(battle, "EnumerateBattleUnits") as IEnumerable;
            var pl = new StringBuilder(); var em = new StringBuilder();
            if (en != null) foreach (var u in en) {
                bool isPlayer = Get(u, "IsPlayer") is true;
                if (!isPlayer && (Get(u, "IsDisappear") is true || Get(u, "IsTargetable") is not true)) continue;
                var sb = isPlayer ? pl : em;
                if (sb.Length > 0) sb.Append(',');
                sb.Append("{\"name\":"); Str(sb, Clean(S(Get(u, "Name"))));
                sb.Append(",\"hp\":").Append(L(Get(u, "CurrentHp"))).Append(",\"mhp\":").Append(L(Get(u, "MaximumHp")));
                if (isPlayer) {
                    sb.Append(",\"mp\":").Append(L(Get(u, "CurrentMp"))).Append(",\"mmp\":").Append(L(Get(u, "MaximumMp")));
                    sb.Append(",\"atb\":").Append(L(Get(u, "CurrentAtb"))).Append(",\"matb\":").Append(Math.Max(1, L(Get(u, "MaximumAtb"))));
                    sb.Append(",\"lv\":").Append(L(Get(u, "Level")));
                    sb.Append(",\"trance\":").Append(Get(u, "HasTrance") is true ? L(Get(u, "Trance")) : -1);
                    var p = Get(u, "Player");
                    if (p != null) sb.Append(Gear(p, slow));
                } else {
                    sb.Append(",\"target\":1");
                    sb.Append(",\"mp\":").Append(L(Get(u, "CurrentMp"))).Append(",\"mmp\":").Append(L(Get(u, "MaximumMp")));
                    EnemyInfo(sb, u);
                }
                // the battle menu's links: the unit's battle id and its index (BattleHUD.CurrentPlayerIndex)
                long uid = L(Get(u, "Id"));
                sb.Append(",\"id\":").Append(uid);
                { int bi = 0; while (uid > 1) { uid >>= 1; bi++; } sb.Append(",\"bi\":").Append(bi); }
                sb.Append('}');
            }
            b.Append(",\"party\":[").Append(pl).Append("],\"enemies\":[").Append(em).Append(']');
            BattleMenu(b, battle);
        } else if (party != null && Get(party, "member") is Array members) {
            b.Append(",\"party\":[");
            bool first = true;
            foreach (var p in members) {
                if (p == null) continue;
                if (!first) b.Append(',');
                first = false;
                object? cur = Get(p, "cur"), max = Get(p, "max");
                b.Append("{\"name\":"); Str(b, Clean(S(Get(p, "Name"))));
                b.Append(",\"lv\":").Append(L(Get(p, "level")));
                b.Append(",\"hp\":").Append(L(Get(cur, "hp"))).Append(",\"mhp\":").Append(L(Get(max, "hp")));
                b.Append(",\"mp\":").Append(L(Get(cur, "mp"))).Append(",\"mmp\":").Append(L(Get(max, "mp")));
                b.Append(",\"trance\":").Append(L(Get(p, "trance")));
                b.Append(Gear(p, slow));
                b.Append('}');
            }
            b.Append(']');
        }
        if (ff9 != null) {
            try { b.Append(",\"items\":").Append(Items(ff9)); } catch { b.Append(",\"items\":[]"); }
            try { b.Append(",\"keys\":").Append(KeyItems(ff9)); } catch { b.Append(",\"keys\":[]"); }
            if (slow || lastCounters == null) {
                var cb = new StringBuilder();
                Counters(cb, ff9);
                lastCounters = cb.ToString();
            }
            b.Append(lastCounters);
        }
        b.Append('}');
        return b.ToString();
    }

    static string? lastCounters;
    static bool listedAtlases;
}
