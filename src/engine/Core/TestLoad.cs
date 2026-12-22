// FF9_LOAD_FILE=frame:slot:file (tests): at that frame (on the title screen) load a save the way
// the Load Game screen does (FF9StateSystem.Serializer.Load, then SaveLoadUI's finish steps).
// slot and file are 0-based (the screen's "slot 2" / "FILE03" are 1 / 2). Reflection: the game's
// delegate and enum types are built against the old mscorlib.
using System;
using System.Collections.Generic;
using System.Linq;
using System.Linq.Expressions;
using System.Reflection;

namespace FF9Engine.Core;

public static class TestLoad {
    static readonly string? spec = Environment.GetEnvironmentVariable("FF9_LOAD_FILE");
    static bool done;
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;

    static Type T(string n) => typeof(FF9StateSystem).Assembly.GetType(n)!;

    // FF9_AUTOLOAD=1 (the launcher's "Play from here" and Start: Continue): Memoria's autosave,
    // loaded from the title screen once it is up. Memoria's own -memoria-autoload loads it while
    // the title skips its intro, then waits for a fade that the skip has taken over, so the
    // screen stayed black.
    static readonly bool autoload = Environment.GetEnvironmentVariable("FF9_AUTOLOAD") == "1";
    static bool autoloadDone;
    static long titleSince = -1;

    // FF9_TEST_SAVE=slot:file (tests): once a field has been up for 300 frames, saves the game there,
    // as a moogle's Save does (FF9StateSystem.Serializer.Save). 0-based, as FF9_LOAD_FILE.
    static readonly string? saveSpec = Environment.GetEnvironmentVariable("FF9_TEST_SAVE");
    static bool saveDone;
    static long fieldSince = -1;

    static void TestSave() {
        if (saveSpec == null || saveDone) return;
        if (Player.LastSceneLoaded != "FieldMap") { fieldSince = -1; return; }
        if (fieldSince < 0) { fieldSince = Clock.Frame; return; }
        if (Clock.Frame - fieldSince < 300) return;
        saveDone = true;
        var p = saveSpec.Split(':');
        int slot = int.Parse(p[0]), file = int.Parse(p[1]);
        try {
            object ser = typeof(FF9StateSystem).GetProperty("Serializer", F)!.GetValue(null)!;
            var save = Array.Find(ser.GetType().GetMethods(F), m => m.Name == "Save" && m.GetParameters().Length == 4)!;
            var finishType = save.GetParameters()[3].ParameterType;
            var ps = Array.ConvertAll(finishType.GetMethod("Invoke")!.GetParameters(), q => Expression.Parameter(q.ParameterType, q.Name));
            var call = Expression.Call(typeof(TestLoad).GetMethod(nameof(Saved), F)!, Expression.Convert(ps[0], typeof(object)), ps[3]);
            save.Invoke(ser, new object?[] { slot, file, null, Expression.Lambda(finishType, call, ps).Compile() });
            Log.Info($"test save: slot {slot} file {file}");
        } catch (Exception e) { Log.Warn("test save failed: " + e); }
    }

    // FF9_TEST_QUADMIST=opponent (tests): once a field has been up for 300 frames, a game of
    // Tetra Master against that opponent, as a card player's event does (SetMiniGame, then the
    // QuadMist scene).
    static readonly string? quadmist = Environment.GetEnvironmentVariable("FF9_TEST_QUADMIST");
    static bool quadmistDone;
    static long qmSince = -1;

    static string? qmState;

    static void TestQuadMist() {
        // the card game's state as it changes (the coin toss, whose turn, ...)
        if (quadmist != null && Player.LastSceneLoaded == "QuadMist" && Clock.Frame % 15 == 0)
            foreach (var b in Player.Behaviours.ToArray())
                if (b.Managed?.GetType() is { Name: "QuadMistGame" } ty) {
                    string st = string.Join(" ", new[] { "StartState", "GameState", "PlayState", "yourTurn" }.Select(n => n + "=" + ty.GetField(n, F)?.GetValue(b.Managed)));
                    if (st != qmState) Log.Info("tetra master: " + st);
                    qmState = st;
                }
        if (quadmistEnd && Player.LastSceneLoaded == "QuadMist") QuadMistEnd();
        if (quadmist == null || quadmistDone) return;
        if (Player.LastSceneLoaded != "FieldMap") { qmSince = -1; return; }
        if (qmSince < 0) { qmSince = Clock.Frame; return; }
        if (Clock.Frame - qmSince < 300) return;
        quadmistDone = true;
        try {
            T("EventService").GetMethod("SetMiniGame", F)!.Invoke(null, new object[] { ushort.Parse(quadmist) });
            var dir = T("Assets.Scripts.Common.SceneDirector");
            var replace = Array.Find(dir.GetMethods(F), m => m.Name == "Replace" && m.GetParameters().Length == 3)!;
            replace.Invoke(null, new[] { "QuadMist", Enum.ToObject(replace.GetParameters()[1].ParameterType, 1), (object)true });
            Log.Info("test: Tetra Master against " + quadmist);
        } catch (Exception e) { Log.Warn("test quadmist failed: " + e); }
    }

    // FF9_TEST_QUADMIST_END=player:enemy (tests, GitHub issue 98): at the player's first turn the match ends with
    // that score (6:4 a win, 4:6 a loss, 5:5 a draw, 10:0 perfect), as if the board were full; then logs the
    // result text (WIN/LOSE/DRAW/PERFECT) as it fades in.
    static readonly string? quadmistEndSpec = Environment.GetEnvironmentVariable("FF9_TEST_QUADMIST_END");
    static readonly bool quadmistEnd = quadmistEndSpec != null;
    static bool quadmistEnded;
    static int qmLogged, qmReady;

    static void QuadMistEnd() {
        var g = T("QuadMistGame").GetField("main", F)!.GetValue(null);
        if (g == null) return;
        var ty = g.GetType();
        if (!quadmistEnded) {
            if (Convert.ToInt32(ty.GetField("GameState", F)!.GetValue(g)) != 2 || Convert.ToInt32(ty.GetField("PlayState", F)!.GetValue(g)) != 0
                || !(bool)ty.GetField("yourTurn", F)!.GetValue(g)! || (bool)ty.GetField("isAnimating", F)!.GetValue(g)!) { qmReady = 0; return; }
            if (++qmReady < 120) return;
            var sc = quadmistEndSpec!.Split(':');
            ty.GetField("playerScore", F)!.SetValue(g, int.Parse(sc[0]));
            ty.GetField("enemyScore", F)!.SetValue(g, int.Parse(sc[1]));
            ty.GetField("EndState", F)!.SetValue(g, Enum.ToObject(ty.GetField("EndState", F)!.FieldType, 0));
            ty.GetField("GameState", F)!.SetValue(g, Enum.ToObject(ty.GetField("GameState", F)!.FieldType, 3));
            quadmistEnded = true;
            Log.Info($"test: Tetra Master ends {quadmistEndSpec}");
            return;
        }
        if (qmLogged >= 4 || Clock.Frame % 30 != 0) return;
        qmLogged++;
        try {
            var rt = (UnityEngine.Component)ty.GetMethod("get_resultText", F)!.Invoke(g, null)!;
            var sr = ((UnityEngine.Component?)rt.GetType().GetField("content", F)!.GetValue(rt))?.GetComponent<UnityEngine.SpriteRenderer>();
            Log.Info($"tetra master result: active={rt.gameObject.activeInHierarchy} sprite={(sr?.sprite == null ? "none" : sr.sprite.rect.ToString())} shader={sr?.sharedMaterial?.shader?.name}");
        } catch (Exception e) { Log.Warn("tetra master result: " + e.Message); qmLogged = 4; }
    }

    static void Saved(object err, bool ok) => Log.Info($"test save finished: {err} ok={ok}");

    // FF9_TEST_FIELDS=map,map,...[:frames[:transition]] (tests, GitHub issues 16, 24): once a field is up, goes to the
    // next map in the list every so many frames (default 240), round and round, as a field exit
    // does (fldMapNo, then SceneDirector.Replace), and logs memory and live objects at each.
    // With FF9_TEST_STORY=n the story is put at n (the game's own counter) before each change.
    static readonly int story = int.TryParse(Environment.GetEnvironmentVariable("FF9_TEST_STORY"), out int st) ? st : 0;
    static readonly string? fieldsSpec = Environment.GetEnvironmentVariable("FF9_TEST_FIELDS");
    static readonly bool once = Environment.GetEnvironmentVariable("FF9_TEST_FIELDS_ONCE") != null;
    static long fieldsSince = -1;
    static int fieldsAt, fieldsDone;

    static void TestFields() {
        if (fieldsSpec == null) return;
        if (fieldsSince < 0) {
            if (Player.LastSceneLoaded != "FieldMap") return;
            fieldsSince = Clock.Frame;
            return;
        }
        var p = fieldsSpec.Split(':');
        int every = p.Length > 1 ? int.Parse(p[1]) : 240;
        if (Clock.Frame - fieldsSince < every || Player.LastSceneLoaded != "FieldMap") return;
        Log.Info($"test fields: {fieldsDone} changes, {Memory()}");
        var maps = p[0].Split(',');
        if ((RaTest.On || once) && fieldsDone >= maps.Length) return;   // RetroAchievements tests stay there; FF9_TEST_FIELDS_ONCE=1 too
        short map = short.Parse(maps[fieldsAt++ % maps.Length]);
        fieldsDone++;
        fieldsSince = Clock.Frame;
        try {
            if (story > 0 && Companion.Get(Companion.Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal") is byte[] ev) { ev[0] = (byte)story; ev[1] = (byte)(story >> 8); }
            FF9StateSystem.Common.FF9.fldMapNo = map;
            var sd = T("Assets.Scripts.Common.SceneDirector");
            var replace = Array.Find(sd.GetMethods(F), m => m.Name == "Replace" && m.GetParameters().Length == 3 && m.GetParameters()[0].ParameterType == typeof(string))!;
            var transition = replace.GetParameters()[1].ParameterType;
            int how = p.Length > 2 ? int.Parse(p[2]) : 0;      // SceneTransition (6: SwirlInBlack, the battle swirl)
            replace.Invoke(null, new object[] { "FieldMap", Enum.ToObject(transition, how), true });
        } catch (Exception e) { Log.Warn("test fields failed: " + e); }
    }

    /// The process's memory and the engine's live objects, for leak checks.
    static string Memory() {
        string rss = "?";
        try { rss = System.IO.File.ReadAllLines("/proc/self/status").FirstOrDefault(l => l.StartsWith("VmRSS"))?.Substring(6).Trim() ?? "?"; } catch { }
        int tex = 0, mesh = 0; long texMB = 0;
        foreach (var o in Registry.All) {
            if (o is Gfx.NTexture t) { tex++; texMB += (long)t.Width * t.Height * 4; }
            else if (o is Gfx.NMesh) mesh++;
        }
        var names = Registry.All.OfType<Gfx.NTexture>().GroupBy(t => $"{t.Name}:{t.Width}x{t.Height}:{(t.IsAsset ? "a" : "r")}")
            .OrderByDescending(g => g.Count()).Take(6).Select(g => $"{g.Key}x{g.Count()}");
        return $"RSS {rss}, objects {Registry.Count}, textures {tex} ({texMB >> 20} MB at 4 bytes a pixel), meshes {mesh}, managed {GC.GetTotalMemory(false) >> 20} MB; most: {string.Join(" ", names)}";
    }

    // FF9_TEST_SOUNDS=id:frames:vol,vol,... (tests, GitHub #86): once a field has been up for 300 frames, plays
    // that effect as a field script's RunSoundCode3 does, so many frames apart, at each volume (0-127) in
    // turn. The bell of Gizamaluke's Grotto: 1314:12:125,95,75,55,45,35,26. With :stream after the volumes, that
    // stream as RunSoundCode2 does (FF9SOUND_STREAM_PLAY). The Tantalus hideout's bell: 6:90:127,127,127,127:stream
    static readonly string? soundsSpec = Environment.GetEnvironmentVariable("FF9_TEST_SOUNDS");
    static long soundsSince = -1;
    static int soundsAt;

    // FF9_TEST_MANY_SOUNDS=first:count:every (tests, GitHub #108): plays count different effects through
    // SoundEffectPlayer, one every so many frames: from the 21st on it unloads the ones still playing
    static readonly string? manySpec = Environment.GetEnvironmentVariable("FF9_TEST_MANY_SOUNDS");
    static int manyAt, manyTried;

    static void TestManySounds() {
        if (manySpec == null || Player.LastSceneLoaded != "FieldMap") return;
        if (soundsSince < 0) { soundsSince = Clock.Frame; return; }
        var p = manySpec.Split(':').Select(int.Parse).ToArray();
        if (manyAt >= p[1] || Clock.Frame - soundsSince < 600 + manyAt * p[2]) return;
        try {
            var known = (System.Collections.IDictionary)T("SoundMetaData").GetField("SoundEffectIndex", F)!.GetValue(null)!;
            while (!known.Contains(p[0] + manyTried) && manyTried < 5000) manyTried++;
            int id = p[0] + manyTried++;
            manyAt++;
            var player = T("SoundLib").GetProperty("SoundEffectPlayer", F)?.GetValue(null) ?? T("SoundLib").GetField("SoundEffectPlayer", F)!.GetValue(null)!;
            var play = player.GetType().GetMethods(F).First(m => m.Name == "PlaySoundEffect" && m.GetParameters().Length == 5);
            play.Invoke(player, new object[] { id, 1f, 0f, 1f, Enum.Parse(play.GetParameters()[4].ParameterType, "SoundEffect") });
            Log.Info($"test sounds: effect {id}, {manyAt} of {p[1]}, f{Clock.Frame}");
        } catch (Exception e) { manyAt = int.MaxValue; Log.Warn("test sounds failed: " + e); }
    }

    static void TestSounds() {
        TestManySounds();
        if (soundsSpec == null) return;
        if (Player.LastSceneLoaded != "FieldMap") { soundsSince = -1; return; }
        if (soundsSince < 0) { soundsSince = Clock.Frame; return; }
        var p = soundsSpec.Split(':');
        var vols = p[2].Split(',');
        if (soundsAt >= vols.Length || Clock.Frame - soundsSince < 300 + soundsAt * int.Parse(p[1])) return;
        try {
            var play = T("FF9Snd").GetMethods(F).First(m => m.Name == "FF9Sound" && m.GetParameters().Length == 5);
            Log.Info($"test sounds: {p[0]} at volume {vols[soundsAt]}, f{Clock.Frame}");
            bool stream = p.Length > 3;
            int vol = int.Parse(vols[soundsAt++]);
            play.Invoke(null, stream ? new object[] { 40960, int.Parse(p[0]), 128, 0, 0 } : new object[] { 53248, int.Parse(p[0]), 0, 128, vol });
        } catch (Exception e) { soundsAt = int.MaxValue; Log.Warn("test sounds failed: " + e); }
    }

    // FF9_TEST_SCRIPT=object:function[:frames] (tests, GitHub #86): once the field after the first has been up
    // for so many frames (default 300), runs that function of the field's own script on that object, as a
    // script's RunScriptAsync does. Field 702's great bell rings in 7:17, its answering bells in 6:14.
    static readonly string? scriptSpec = Environment.GetEnvironmentVariable("FF9_TEST_SCRIPT");
    static long scriptSince = -1;
    static bool scriptDone;

    // FF9_TEST_HURT=1: everyone's HP and MP are 1 just before that, then logged (does an inn's script heal? GitHub #110)
    static readonly bool hurt = Environment.GetEnvironmentVariable("FF9_TEST_HURT") != null;
    static void LogHealth(bool set) {
        var b = new System.Text.StringBuilder(set ? "test hurt:" : "test health:");
        if (Companion.Get(Companion.Get(typeof(FF9StateSystem).GetMethod("get_Common", F)?.Invoke(null, null), "FF9"), "PlayerList") is System.Collections.IEnumerable all)
            foreach (var q in all) {
                object? cur = Companion.Get(q, "cur"), max = Companion.Get(q, "max");
                if (set && cur != null) foreach (var n in new[] { "hp", "mp" }) { var f = cur.GetType().GetField(n, F)!; f.SetValue(cur, Convert.ChangeType(1, f.FieldType)); }
                b.Append($" {Companion.Get(q, "Index")} {Companion.Get(cur, "hp")}/{Companion.Get(max, "hp")} {Companion.Get(cur, "mp")}/{Companion.Get(max, "mp")},");
            }
        Log.Info(b.ToString());
    }

    static void TestScript() {
        if (hurt && scriptDone && Clock.Frame % 120 == 0) LogHealth(false);
        if (scriptSpec == null || scriptDone || fieldsDone == 0 && fieldsSpec != null) return;
        if (Player.LastSceneLoaded != "FieldMap") { scriptSince = -1; return; }
        if (scriptSince < 0) { scriptSince = Clock.Frame; return; }
        var p = scriptSpec.Split(':');
        if (Clock.Frame - scriptSince < (p.Length > 2 ? int.Parse(p[2]) : 300)) return;
        scriptDone = true;
        try {
            if (hurt) LogHealth(true);
            object ee = Inst("PersistenSingleton`1", "EventEngine")!;
            var obj = ee.GetType().GetMethod("FindObjByUID", F)!.Invoke(ee, new object[] { int.Parse(p[0]) });
            var request = ee.GetType().GetMethods(F).First(m => m.Name == "Request" && m.GetParameters().Length == 4);
            // the engine reads the running object's id to return to: any will do here
            var exec = ee.GetType().GetField("gExec", F)!;
            object? was = exec.GetValue(ee);
            if (was == null) exec.SetValue(ee, obj);
            object? ok = obj == null ? "no such object" : request.Invoke(ee, new object[] { obj, 1, int.Parse(p[1]), false });
            exec.SetValue(ee, was);
            Log.Info($"test script: {scriptSpec}: {ok}, f{Clock.Frame}");
        } catch (Exception e) { Log.Warn("test script failed: " + e); }
    }

    // FF9_TEST_WORLD=x,z/x,z/...[:frames[:scenario]] (tests, GitHub #85): once the world map is up, puts the player at
    // each place in turn (the units of Memoria's Environment.txt), staying so many frames (default 600), and logs
    // the weather there. scenario: the story counter set when a save is loaded (the effects depend on it).
    static readonly string? worldSpec = Environment.GetEnvironmentVariable("FF9_TEST_WORLD");
    static long worldSince = -1;
    static int worldAt;

    static void TestWorld() {
        if (worldSpec == null) return;
        if (Player.LastSceneLoaded != "WorldMap") { worldSince = -1; return; }
        if (worldSince < 0) { worldSince = Clock.Frame; return; }
        var p = worldSpec.Split(':');
        int every = p.Length > 1 ? int.Parse(p[1]) : 600;
        var places = p[0].Split('/');
        long t = Clock.Frame - worldSince;
        var ff9 = T("ff9");
        var actor = Member(ff9, "w_moveActorPtr");
        if (actor == null) return;
        try {
            if (t == every - 300)
                Log.Info($"test world: at {Member(actor, "RealPosition")} weather {Member(ff9, "w_weatherMode")} mist {Member(ff9, "w_frameFog")} fog {Icalls.RenderState.FogColor} {Icalls.RenderState.FogStart}-{Icalls.RenderState.FogEnd} ambient {Icalls.RenderState.AmbientLight}");
            if (t < every || worldAt >= places.Length) return;
            worldSince = Clock.Frame;
            var at = places[worldAt++].Split(',');
            Set(T("Memoria.SmoothFrameUpdater_World"), "Skip", 2);     // else the frame smoothing puts the old place back
            Call(Inst("PersistenSingleton`1", "EventEngine"), "SetActorPosition", Member(actor, "originalActor"), float.Parse(at[0]), 2500f, float.Parse(at[1]));
            Log.Info($"test world: to {string.Join(",", at)}");
        } catch (Exception e) { Log.Warn("test world failed: " + e); }
    }

    public static void Tick() {
        TestWorld();
        TestSounds();
        TestScript();
        TestFields();
        TestSave();
        TestQuadMist();
        PanelLoadTick();
        if (autoload && !autoloadDone) {
            if (Player.LastSceneLoaded != "Title") titleSince = -1;
            else if (titleSince < 0) titleSince = Clock.Frame;
            else if (Clock.Frame - titleSince >= 120) {
                autoloadDone = true;
                try { LoadAutosaveNow(); } catch (Exception e) { Log.Warn("autoload failed: " + e); }
            }
        }
        if (spec == null || done) return;
        var p = spec.Split(':');
        if (p.Length < 3 || !int.TryParse(p[0], out int at) || Clock.Frame < at) return;
        // on the title screen (the app reaches it later than the headless host)
        if (Player.LastSceneLoaded != "Title") return;
        done = true;
        int slot = int.Parse(p[1]), file = int.Parse(p[2]);
        Log.Info($"test load: slot {slot} file {file}");
        try {
            object ser = typeof(FF9StateSystem).GetProperty("Serializer", F)!.GetValue(null)!;
            var load = Array.Find(ser.GetType().GetMethods(F), m => m.Name == "Load" && m.GetParameters().Length == 4)!;
            var finishType = load.GetParameters()[3].ParameterType;
            var ps = Array.ConvertAll(finishType.GetMethod("Invoke")!.GetParameters(), q => Expression.Parameter(q.ParameterType, q.Name));
            var call = Expression.Call(typeof(TestLoad).GetMethod(nameof(Finished), F)!,
                Expression.Convert(ps[0], typeof(object)), ps[1], ps[2], ps[3]);
            var del = Expression.Lambda(finishType, call, ps).Compile();
            load.Invoke(ser, new object?[] { slot, file, null, del });
        } catch (Exception e) { Log.Warn("test load failed: " + e); }
    }

    // The panels' Load in game (GitHub #83): the game only ever loads from the title, a clean scene.
    // Loaded over a running field or world map, the old scene's state stayed (player control off, so
    // the panels dimmed; the menu blocked; the moogle's hand pointer tied to the old scene; an
    // EventEngine.ProcessEvents exception). So it goes back to the title first, as Memoria's soft
    // reset does (UIKeyTrigger), and loads there once the title is up, as FF9_AUTOLOAD does.
    static bool panelLoad;
    static long panelTitleSince = -1;

    /// The panels' Load: Memoria's autosave (a save state put there by the app), from the title.
    public static void LoadFromPanel() {
        if (Player.LastSceneLoaded == "Title") { LoadAutosaveNow(); return; }
        if (panelLoad) return;
        panelLoad = true;
        panelTitleSince = -1;
        Log.Info("panel: back to the title to load the autosave");
        SoftReset();
    }

    /// The leave-the-game dialog's "Back to the title" (GitHub #100): Memoria's soft reset, which its
    /// own combo (L1+R1+L2+R2+Start+Select, or F8 while paused) is hard to press on a touch screen.
    public static void TitleFromApp() {
        if (Player.LastSceneLoaded == "Title") return;
        Log.Info("app: soft reset, back to the title");
        SoftReset();
    }

    static void PanelLoadTick() {
        if (!panelLoad) return;
        if (Player.LastSceneLoaded != "Title") { panelTitleSince = -1; return; }
        if (panelTitleSince < 0) { panelTitleSince = Clock.Frame; return; }
        if (Clock.Frame - panelTitleSince < 120) return;
        panelLoad = false;
        try { LoadAutosaveNow(); } catch (Exception e) { Log.Warn("panel load failed: " + e); }
    }

    // Memoria's soft reset (Assembly-CSharp/Global/UI/UIKey/UIKeyTrigger.cs), step by step through
    // reflection; a step this Memoria doesn't have is skipped.
    static void SoftReset() {
        object? ui = Inst("PersistenSingleton`1", "UIManager");
        Type uiT = T("UIManager");
        void Step(string what, Action a) { try { a(); } catch (Exception e) { Log.Info($"soft reset: {what}: {(e.InnerException ?? e).Message}"); } }
        Step("world map", () => {
            if (Member(ui, "UnityScene")?.ToString() != "World") return;
            var hud = Member(ui, "WorldHUDScene");
            if (hud is UnityEngine.Object o && o == null || hud == null) return;
            foreach (var n in new[] { "MiniMapPanel", "FullMapPanel", "MapButtonGameObject" })
                (Member(hud, n) as UnityEngine.GameObject)?.SetActive(false);
            if (Member(hud, "CurrentState")?.ToString() == "FullMap") Call(hud, "OnKeySelect", (object?)null);
            Call(hud, "ClearFullMapLocations");
            Call(Member(uiT, "Input"), "ResetKeyCode");
            Set(T("EIcon"), "IsProcessingFIcon", true);
            object? ee = Inst("PersistenSingleton`1", "EventEngine");
            Call(ee, "SetUserControl", true);
            Call(Member(ee, "eBin"), "setVarManually", 9173, 0);
            Call(Inst("Singleton`1", "BubbleUI"), "SetGameObjectActive", false);
            Call(ui, "SetPlayerControlEnable", true, null);
            Call(ui, "SetMenuControlEnable", true);
            Set(T("ff9"), "w_naviMode", 0);
        });
        Step("dialogs", () => Call(Member(ui, "Dialogs"), "PauseAllDialog", true));
        Step("HUD", () => Call(ui, "HideAllHUD"));
        Step("dialog manager", () => Call(Inst("Singleton`1", "DialogManager"), "CloseAll"));
        Step("buttons", () => Call(T("ButtonGroupState"), "DisableAllGroup", true));
        Step("battle menu", () => Call(Member(uiT, "Battle"), "FF9BMenu_EnableMenu", false));
        Step("pause", () => {
            if (Member(ui, "IsPause") is true) Call(Call(ui, "GetSceneFromState", Member(ui, "State")), "OnKeyPause", (object?)null);
        });
        Step("battle", () => Set(Member(Member(typeof(FF9StateSystem), "Battle"), "FF9Battle"), "btl_seq", 1));
        Step("auto battle", () => Call(Member(uiT, "Battle"), "DisableAutoBattle"));
        Step("event HUD", () => Call(T("EventHUD"), "Cleanup"));
        Step("pad mask", () => Call(T("EventInput"), "ClearPadMask"));
        Step("timer", () => Call(T("TimerUI"), "SetEnable", false));
        var sd = T("Assets.Scripts.Common.SceneDirector");
        Step("fade colour", () => {
            var m = Array.Find(sd.GetMethods(F), x => x.Name == "FadeEventSetColor" && x.GetParameters().Length == 2)!;
            var colour = m.GetParameters()[1].ParameterType == typeof(UnityEngine.Color32) ? (object)new UnityEngine.Color32(0, 0, 0, 255) : UnityEngine.Color.black;
            m.Invoke(null, new[] { Enum.Parse(m.GetParameters()[0].ParameterType, "Sub"), colour });
        });
        var replace = Array.Find(sd.GetMethods(F), m => m.Name == "Replace" && m.GetParameters().Length == 3 && m.GetParameters()[0].ParameterType == typeof(string))!;
        replace.Invoke(null, new object[] { "Title", Enum.Parse(replace.GetParameters()[1].ParameterType, "FadeOutToBlack_FadeIn"), true });
    }

    static object? Inst(string generic, string type) =>
        typeof(FF9StateSystem).Assembly.GetType(generic)?.MakeGenericType(T(type)).GetProperty("Instance", F)?.GetValue(null);

    static object? Member(object? on, string name) {
        if (on == null) return null;
        var t = on as Type ?? on.GetType();
        object? target = on is Type ? null : on;
        if (t.GetProperty(name, F) is { } p) return p.GetValue(target);
        return t.GetField(name, F)?.GetValue(target);
    }

    static void Set(object? on, string name, object value) {
        if (on == null) return;
        var t = on as Type ?? on.GetType();
        object? target = on is Type ? null : on;
        if (t.GetField(name, F) is { } f) f.SetValue(target, Convert.ChangeType(value, f.FieldType));
        else if (t.GetProperty(name, F) is { } p) p.SetValue(target, Convert.ChangeType(value, p.PropertyType));
        else throw new MissingMemberException(t.Name, name);
    }

    static object? Call(object? on, string name, params object?[] args) {
        if (on == null) return null;
        var t = on as Type ?? on.GetType();
        object? target = on is Type ? null : on;
        var m = Array.Find(t.GetMethods(F), x => x.Name == name && x.GetParameters().Length == args.Length && (target != null || x.IsStatic))
            ?? throw new MissingMethodException(t.Name, name);
        return m.Invoke(target, args);
    }

    /// Memoria's autosave (a save state put there by the app) loaded now.
    public static void LoadAutosaveNow() {
        object ser = typeof(FF9StateSystem).GetProperty("Serializer", F)!.GetValue(null)!;
        var load = Array.Find(ser.GetType().GetMethods(F), m => m.Name == "Autoload" && m.GetParameters().Length == 2)!;
        var finishType = load.GetParameters()[1].ParameterType;
        var ps = Array.ConvertAll(finishType.GetMethod("Invoke")!.GetParameters(), q => Expression.Parameter(q.ParameterType, q.Name));
        var call = Expression.Call(typeof(TestLoad).GetMethod(nameof(AutoloadFinished), F)!, Expression.Convert(ps[0], typeof(object)), ps[1]);
        load.Invoke(ser, new object?[] { null, Expression.Lambda(finishType, call, ps).Compile() });
        Log.Info("panel: loading the autosave");
    }

    static void AutoloadFinished(object err, bool ok) => Finished(err, 0, 0, ok);

    static void Finished(object err, int slot, int file, bool ok) {
        Log.Info($"test load finished: {err} ok={ok}");
        if (!ok || err.ToString() != "Success") return;
        try {
            if (worldSpec?.Split(':') is { Length: > 2 } ws) Set(Member(typeof(FF9StateSystem), "EventState"), "ScenarioCounter", int.Parse(ws[2]));
            T("SoundLib").GetMethod("StopMovieMusic", F)?.Invoke(null, new object[] { "FMV000", true });
            var settings = typeof(FF9StateSystem).GetProperty("Settings", F)!.GetValue(null)!;
            settings.GetType().GetMethod("SetSound", F, Type.EmptyTypes)?.Invoke(settings, null);
            settings.GetType().GetMethod("SetSoundEffect", F, Type.EmptyTypes)?.Invoke(settings, null);
            var ee = typeof(PersistenSingleton<>).MakeGenericType(T("EventEngine")).GetProperty("Instance")!.GetValue(null)!;
            ee.GetType().GetMethod("ReplaceLoadMap", F)!.Invoke(ee, null);
            var ui = typeof(PersistenSingleton<>).MakeGenericType(T("UIManager")).GetProperty("Instance")!.GetValue(null)!;
            var title = ui.GetType().GetProperty("TitleScene", F)?.GetValue(ui);
            title?.GetType().GetProperty("SplashScreenEnabled", F)?.SetValue(title, true);
            settings.GetType().GetMethod("UpdateSetting", F, Type.EmptyTypes)?.Invoke(settings, null);
            T("ff9").GetMethod("w_frameNewSession", F)?.Invoke(null, null);
        } catch (Exception e) { Log.Warn("test load finish failed: " + e); }
    }
}
