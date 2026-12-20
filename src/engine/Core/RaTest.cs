// FF9_TEST_RA=name (tests, with FF9_TEST_RA_DIR, FF9_TEST_SC and often FF9_TEST_FIELDS): brings about what an
// achievement waits for, the way the game would leave it: the script's counter, the item, the song.
using System;
using System.Collections;
using System.Reflection;

namespace FF9Engine.Core;

static class RaTest {
    static readonly string name = Environment.GetEnvironmentVariable("FF9_TEST_RA") ?? "";
    public static bool On => name != "";
    static int at;
    static string place = "";
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;

    static object? Get(object? o, string n) => Companion.Get(o, n);
    static void Set(object? o, string n, object v) => o!.GetType().GetField(n, F)!.SetValue(o, Convert.ChangeType(v, o.GetType().GetField(n, F)!.FieldType));

    static void Scene(string to) {
        var sd = Companion.T("Assets.Scripts.Common.SceneDirector")!;
        var m = Array.Find(sd.GetMethods(F), x => x.Name == "Replace" && x.GetParameters().Length == 3 && x.GetParameters()[0].ParameterType == typeof(string))!;
        m.Invoke(null, new object[] { to, Enum.ToObject(m.GetParameters()[1].ParameterType, 5), true });
        Log.Info("ra test: scene " + to);
    }

    public static void Tick() {
        if (!On) return;
        var ff9 = Get(Get(typeof(FF9StateSystem), "Common"), "FF9");
        int map = (int)Companion.L(Get(ff9, "fldMapNo"));
        string now = Player.LastSceneLoaded + map;
        if (now != place) { place = now; at = 0; }
        at++;
        if (name == "table" && Player.LastSceneLoaded == "QuadMist") { try { Table(); } catch (Exception e) { Log.Once("ratest", "ra test: " + e); } return; }
        try { Step(ff9!, map); } catch (Exception e) { Log.Once("ratest", "ra test: " + e); }
    }

    // a won game at a real table (FF9_TEST_QUADMIST opens one): the result as the game writes it, perfect or (PLAIN) not
    static void Table() {
        var main = Get(Companion.T("QuadMistGame"), "main");
        if (main == null || at is not (400 or 500)) return;
        if (at == 500) { Scene("FieldMap"); return; }
        var r = Activator.CreateInstance(Companion.T("MatchResult")!)!;
        Set(r, "perfect", Environment.GetEnvironmentVariable("FF9_TEST_RA_PLAIN") == null);
        main.GetType().GetField("matchResult", F)!.SetValue(main, r);      // its type starts as WIN
        var db = Companion.T("QuadMistDatabase");
        Companion.Call(db, "set_WinCount", (short)(Companion.L(Companion.Call(db, "get_WinCount")) + 1));
        Companion.Call(db, "SaveData");
        Log.Info("ra test: won at the table");
    }

    static void Step(object ff9, int map) {
        var ee = Companion.Singleton("EventEngine");
        var mv = RetroAchievements.EventsStarted(map) ? RetroAchievements.MapVar() : null;
        bool then = at == 200;
        switch (name) {
            case "mule": if (map == 52 && mv != null && at > 200 && at % 6 == 0 && mv[25] < 61 && ++mv[25] % 20 == 1) Log.Info($"ra test: refused {mv[25]}"); break;
            case "nero": if (map == 1858 && then && mv != null) { mv[47] = 9; mv[48] = 0; var p = Get(ff9, "party"); Set(p, "gil", Companion.L(Get(p, "gil")) + 25600); Log.Info("ra test: nine wins"); } break;
            case "fish":
                if (map != 107) break;
                var ob = Companion.CallOn(ee, "FindObjByUID", 1);
                if (Get(ob, "buffer") is byte[] b) b[(int)Companion.L(Get(ob, "vofs")) * 4] = 1;
                if (at % 60 == 0 && Get(Get(typeof(Singleton<>).MakeGenericType(Companion.T("DialogManager")!), "Instance"), "ActiveDialogList") is IEnumerable ds)
                    foreach (var d in ds) Log.Info($"ra test: dialog {Get(d, "Id")} text {Get(d, "TextId")}, var {(Get(ob, "buffer") as byte[])?[(int)Companion.L(Get(ob, "vofs")) * 4]}, {RetroAchievements.Shown(297)}");
                if (then) Log.Info("ra test: text 297: " + Companion.Call(Companion.T("Assets.Sources.Scripts.UI.Common.FF9TextTool"), "FieldText", 297));
                break;
            case "fork":
                if (map != 656) break;
                if (at == 100) Get(ff9, "Frogs")!.GetType().GetProperty("Number", F)!.SetValue(Get(ff9, "Frogs"), (short)99);
                if (then) Log.Info("ra test: fork " + Companion.Call(Companion.T("ff9item"), "FF9Item_Add", Enum.ToObject(Companion.T("Memoria.Data.RegularItem")!, 84), 1));
                break;
            case "hundred":
                if (!then || Player.LastSceneLoaded != "FieldMap" || map == 52) break;
                var list = (IList)Get(RetroAchievements.CardData, "MiniGameCard")!;
                list.Clear();
                for (int i = 0; i < 100; i++) list.Add(Companion.Call(Companion.T("CardPool"), "CreateQuadMistCard", Enum.ToObject(Companion.T("Memoria.Data.TetraMasterCardId")!, i)));
                Log.Info("ra test: " + list.Count + " cards");
                break;
            case "perfect":
                if (Player.LastSceneLoaded != "FieldMap" || !then) break;
                Set(RetroAchievements.CardData, "sWin", Companion.L(Get(RetroAchievements.CardData, "sWin")) + 1);
                RetroAchievements.perfect = Environment.GetEnvironmentVariable("FF9_TEST_RA_PLAIN") == null;
                Log.Info("ra test: won, perfect " + RetroAchievements.perfect);
                break;
            case "blackjack":
                if (Player.LastSceneLoaded == "FieldMap" && then) Scene("Ending");
                if (Player.LastSceneLoaded == "Ending" && at == 400) Scene("EndGame");
                break;
            case "theme":
                if (map == 3053 && at % 120 == 0) Log.Info("ra test: song " + Companion.Call(Companion.T("FF9Snd"), "GetCurrentMusicId"));
                if (map == 3053 && at == 101) ((byte[])Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal")!)[372] |= 2;   // not the first time: the short way
                if (map == 3053 && at == 100) foreach (int i in new[] { 40, 41 }) Companion.CallOn(Get(ff9, "rare_item_obtained"), "Add", i);
                break;
            case "lost":      // the pie: the flag and what the script says with it when the try is lost
                if (map == 2204 && then) {
                    ((byte[])Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal")!)[0x7B0B1 - 0x7AEF0] |= 0x80;
                    var m272 = Array.Find(Companion.T("ETb")!.GetMethods(F), x => x.Name == "NewMesWin")!;
                    Log.Info("ra test: " + m272);
                    var at0 = Companion.CallOn(ee, "FindObjByUID", 2);
                    Log.Info("ra test: speaker " + at0);
                    m272.Invoke(Get(ee, "eTb"), new object?[] { 272, 0, 16, at0 });
                }
                if (map == 2204 && at == 400) ((byte[])Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal")!)[0x7B0B1 - 0x7AEF0] &= 0x7F;
                if (map == 2204 && at == 500) ((byte[])Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal")!)[0x7B0B1 - 0x7AEF0] |= 0x80;
                break;
            case "moguo":
                if (Player.LastSceneLoaded == "FieldMap" && then) { ff9.GetType().GetProperty("wldMapNo", F)!.SetValue(ff9, (short)9000); Scene("WorldMap"); }
                if (Player.LastSceneLoaded == "WorldMap" && at == 300) {
                    var o = new System.Text.StringBuilder();
                    for (var l = Get(Get(ee, "_context"), "activeObj"); l != null; l = Get(l, "next")) { var x = Get(l, "obj"); o.Append($" {Get(x, "sid")}/{Get(x, "uid")}:{(Get(x, "ebData") as byte[])?.Length}"); }
                    Log.Info($"ra test: world {Get(ff9, "wldMapNo")}, Moguo {RetroAchievements.moguo != null}, objects{o}");
                }
                if (Player.LastSceneLoaded == "WorldMap" && at > 300 && at % 10 == 0 && RetroAchievements.moguo is object m && Get(m, "buffer") is byte[] mb) {
                    int v = (int)Companion.L(Get(m, "vofs")) * 4 + 24;
                    if (mb[v] < 17) { mb[v]++; Log.Info("ra test: Moguo " + mb[v]); }
                }
                break;
            case "ragtime":
                if (Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal") is byte[] ev) { ev[0x7AFB3 - 0x7AEF0] = 0xFF; ev[0x7AFB4 - 0x7AEF0] = 0xFF; ev[0x7AFB6 - 0x7AEF0] = 0x80; }
                break;
            case "yan":
                if (Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal") is byte[] fr) { fr[194] = 0xFF; fr[198] &= 0xFE; }
                goto case "waltz";    // too quick for the test's party
            case "waltz": {    // the Black Waltz's own attack turned on itself, as its script does in the end
                var fb = Get(Get(typeof(FF9StateSystem), "Battle"), "FF9Battle");
                var cmd = Get(fb, "cur_cmd");
                if (Get(fb, "btl_data") is Array units && units.GetValue(4) is object foe && ReferenceEquals(Get(cmd, "regist"), foe)) Set(cmd, "tar_id", Get(foe, "btl_id")!);
                break;
            }
            case "limit":
                if (Get(Get(typeof(FF9StateSystem), "Settings"), "IsBoosterButtonActive") is bool[] on) on[3] = true;
                break;
        }
    }
}
