// .NET Framework (Unity 5.2's Mono) behaviour the game relies on that .NET 8 changed: the methods
// are patched at their compiled entry to jump to replacements here.
using System;
using System.IO;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Runtime.Loader;

namespace FF9Engine.Native;

public static class Compat {
    [DllImport("__Internal")] static extern int ff9_jump_patch(IntPtr from, IntPtr to);

    public static void Detour(MethodBase target, MethodInfo replacement) {
        RuntimeHelpers.PrepareMethod(target.MethodHandle);
        RuntimeHelpers.PrepareMethod(replacement.MethodHandle);
        IntPtr from = target.MethodHandle.GetFunctionPointer(), to = replacement.MethodHandle.GetFunctionPointer();
        if (ff9_jump_patch(from, to) != 0) Log.Warn($"detour of {target.DeclaringType?.Name}.{target.Name} failed");
    }

    static MethodInfo M(string name) => typeof(Compat).GetMethod(name, BindingFlags.Static | BindingFlags.NonPublic)!;

    public static void Install() {
        Detour(typeof(Assembly).GetMethod(nameof(Assembly.LoadFile), new[] { typeof(string) })!, M(nameof(LoadFile)));
        InstallThreadStart();
        InstallCloudFolder();
        InstallMovieClock();
        InstallNoWalkmeshFix();
        InstallSoundBackend();
        InstallSoloudRestart();
        InstallVoiceBoost();
        Core.BattleActors.Install();      // Cinna, Marcus and Blank in the battle scripts (GitHub #29)
        Core.AbilityCosts.Install();      // abilities stay on when a mod changes their cost (GitHub #114)
        Core.AbilityLists.Install();      // saves keep the AP of abilities left out of the lists (GitHub #115)
        ProfPostRender.Install();
    }

    // The launcher's Language (FF9_LANGUAGE 0-6: US, UK, JP, German, French, Italian, Spanish;
    // GitHub issue 4). The game keeps its language in its system save data (SettingsState.
    // ReadSystemData), and Memoria's [VoiceActing] ForceLanguage replaces that at each start, but
    // Memoria reads no key of a section whose Enabled is 0, and turning voice acting on changes how
    // dialogs close. So Configuration.VoiceActing.ForceLanguage (a static field, filled from the ini
    // when the class is first used) is set here at the end of the first frame, before the scene with
    // GUIManager, whose Awake reads the system data, is loaded. The title's language button then
    // answers with Memoria's "forced" sound, as it does with ForceLanguage set in the ini.
    static bool languageDone;
    public static void LanguageTick() {
        if (languageDone) return;
        languageDone = true;
        if (!int.TryParse(Environment.GetEnvironmentVariable("FF9_LANGUAGE"), out int n) || n < 0 || n > 6) return;
        try {
            var f = Type.GetType("Memoria.Configuration+VoiceActing, Assembly-CSharp")?.GetField("ForceLanguage", BindingFlags.Static | BindingFlags.Public);
            if (f == null || f.FieldType != typeof(int)) { Log.Warn("language: this Memoria has no VoiceActing.ForceLanguage; the game's own choice stays"); return; }
            f.SetValue(null, n);
            Log.Info($"language: {n}, the launcher's choice");
        } catch (Exception e) { Log.Warn("language: " + (e.InnerException ?? e).Message); }
    }

    // SoLoud (2) is the only sound backend there is on Android. The launcher writes Backend = 2
    // into the main Memoria.ini, but Memoria reads each active mod's own Memoria.ini over it, and
    // Ferny Fantasy IX's sets [Audio] Backend = 1 (SaXAudio, a Windows DLL): SoundLib.Awake threw,
    // the title's set-up with it, and the title showed no cursor and took no input (GitHub issue
    // 35, as issue 20 was without the line). Configuration.Audio.Backend is answered with 2 here,
    // whatever the files say.
    static void InstallSoundBackend() {
        var get = Type.GetType("Memoria.Configuration+Audio, Assembly-CSharp")?.GetProperty("Backend", BindingFlags.Static | BindingFlags.Public)?.GetGetMethod();
        if (get == null || get.ReturnType != typeof(int)) { Log.Warn("sound backend: this Memoria's Configuration.Audio differs; left as it is"); return; }
        Detour(get, M(nameof(SoundBackend)));
    }

    static bool backendLogged;
    static int SoundBackend() {
        if (!backendLogged) {
            backendLogged = true;
            try {
                const BindingFlags I = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
                var cfg = Type.GetType("Memoria.Configuration, Assembly-CSharp");
                object? inst = cfg?.GetField("Instance", BindingFlags.Static | BindingFlags.NonPublic)?.GetValue(null);
                object? audio = inst == null ? null : cfg!.GetField("_audio", I)?.GetValue(inst);
                object? ini = audio?.GetType().GetField("Backend", I)?.GetValue(audio);
                object? v = ini?.GetType().GetField("Value", I)?.GetValue(ini);
                if (v is int n && n != 2) Log.Info($"sound backend: Memoria.ini (or a mod's) asks for {n}; SoLoud (2) is used, the only one on Android");
            } catch (Exception e) { Log.Info("sound backend: " + e.Message); }
        }
        return 2;
    }

    // The launcher's Voice acting boost (FF9_VOICE_BOOST, percent; GitHub issue 23): voice mods'
    // lines (KupoMail) could be lost under the music. Memoria plays a voice at
    // Configuration.VoiceActing.Volume / 100 (VoicePlayer.Volume, the in-game Config slider, at
    // most 100), with no way to go louder. VoicePlayer.get_Volume is replaced by the same value
    // times the boost; SoLoud takes a volume up to 5 (SdLibAPIWithSoloud.SoundCtrl_SetVolume
    // clamps there) and its output clipper keeps loud peaks from wrapping. Music and effects
    // are left as they are.
    static float voiceBoost = 1;
    static FieldInfo? vaVolume;

    static void InstallVoiceBoost() {
        if (!int.TryParse(Environment.GetEnvironmentVariable("FF9_VOICE_BOOST"), out int pct) || pct <= 100) return;
        voiceBoost = Math.Min(pct, 400) / 100f;
        const BindingFlags I = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly;
        var get = Type.GetType("VoicePlayer, Assembly-CSharp")?.GetMethod("get_Volume", I, null, Type.EmptyTypes, null);
        vaVolume = Type.GetType("Memoria.Configuration+VoiceActing, Assembly-CSharp")?.GetField("Volume", BindingFlags.Static | BindingFlags.Public);
        if (get == null || get.ReturnType != typeof(float) || vaVolume == null || vaVolume.FieldType != typeof(int)) {
            Log.Warn("voice boost: this Memoria's VoicePlayer differs; voices play at Memoria's volume");
            return;
        }
        Detour(get, M(nameof(VoiceVolume)));
        Log.Info($"voice boost: voices at {pct}% of Memoria's voice volume");
    }

    static float VoiceVolume(object self) => (int)vaVolume!.GetValue(null)! / 100f * voiceBoost;

    // A sound effect played again while it is still playing (the menu cursor, GitHub issue 48).
    // The game keeps one sound per effect and reuses it while it exists (SoundPlayer.StaticCreateSound
    // returns early when SoundCtrl_IsExist), then calls SoundCtrl_Start on it again. Memoria's
    // SaXAudio backend (the PC's) starts the voice over from the start (SaXAudio.StartAtTime). Its
    // SoLoud one only unpauses it, which does nothing to a voice that is playing: the sound ran to
    // its end and the presses in between were silent. SdLibAPIWithSoloud.SdSoundSystem_SoundCtrl_Start
    // is replaced by the same steps, and a voice that is already playing is sought back to the start
    // (or to the offset asked for) as on the PC.
    static FieldInfo? slSounds, slSoloud, slBankID, slPauseStack;
    static MethodInfo? slValid, slGetPause, slTime, slStop, slFade, slSchedStop, slSeek, slSetPause;

    static void InstallSoloudRestart() {
        const BindingFlags I = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
        var t = Type.GetType("Global.Sound.SoLoud.SdLibAPIWithSoloud, Assembly-CSharp");
        var start = t?.GetMethod("SdSoundSystem_SoundCtrl_Start", I, null, new[] { typeof(int), typeof(int) }, null);
        var sound = t?.GetNestedType("Sound", BindingFlags.NonPublic | BindingFlags.Public);
        var so = Type.GetType("SoLoud.Soloud, Assembly-CSharp");
        slSounds = t?.GetField("sounds", I);
        slSoloud = t?.GetField("soloud", BindingFlags.Static | BindingFlags.NonPublic | BindingFlags.Public);
        slBankID = sound?.GetField("bankID", I);
        slPauseStack = sound?.GetField("pauseStack", I);
        MethodInfo? S(string n, params Type[] a) => so?.GetMethod(n, BindingFlags.Instance | BindingFlags.Public, null, a, null);
        var u = typeof(uint);
        slValid = S("isValidVoiceHandle", u); slGetPause = S("getPause", u); slTime = S("getStreamTime", u);
        slStop = S("stop", u); slFade = S("fadeVolume", u, typeof(float), typeof(double));
        slSchedStop = S("scheduleStop", u, typeof(double)); slSeek = S("seek", u, typeof(double));
        slSetPause = S("setPause", u, typeof(int));
        if (start == null || slSounds == null || slSoloud == null || slBankID == null || slPauseStack == null || slValid == null || slGetPause == null
            || slTime == null || slStop == null || slFade == null || slSchedStop == null || slSeek == null || slSetPause == null) {
            Log.Warn("sound restart: this Memoria's SoLoud backend differs; left as it is");
            return;
        }
        Detour(start, M(nameof(SoloudStart)));
        slNative = so!.GetField("objhandle", I);
        var stop = t!.GetMethod("SdSoundSystem_SoundCtrl_Stop", I, null, new[] { typeof(int), typeof(int) }, null);
        if (stop != null && stop.ReturnType == typeof(void) && Environment.GetEnvironmentVariable("FF9_TEST_OLD_STOP") == null) Detour(stop, M(nameof(SoloudStop)));
        if (Environment.GetEnvironmentVariable("FF9_TEST_NO_EFFECT_VOICES") == null) InstallEffectVoices(so!);
    }

    // A one-shot effect played again while it still rings gets a voice of its own, over the first
    // (GitHub issue 86). Memoria up to 2025 made a voice for every play, as the PlayStation did; since
    // 2026 (a leak fix) SoundPlayer.StaticCreateSound keeps the profile's voice while it exists, and
    // the next start cuts the sound off and begins it again. Gizamaluke's Grotto plays its hand bell
    // (sound 1314, 1.5 s) seven times 0.2 s apart, each quieter, to ring over one another: only the
    // last, faint one rang out. Effects that loop keep their one voice (it would never be stopped),
    // and so does music, voice acting and the battle effects, whose player counts on it.
    // A voice told to stop fades for 0.1 s or more and is then gone: no sound of any kind goes back
    // to it. A field's stream (FF9SOUND_STREAM_PLAY) is stopped and played again by its script while
    // it rings: the great bell of the grotto (stream 27, every second) and the Tantalus hideout's in
    // Lindblum (stream 6). Started over on the fading voice, every other strike was silent after 0.1 s.
    [System.Runtime.InteropServices.DllImport("__Internal")] static extern int ff9_voice_stopping(IntPtr soloud, uint voice);
    static FieldInfo? slNative;
    static readonly bool reuseStopping = Environment.GetEnvironmentVariable("FF9_TEST_REUSE_STOPPING") != null;   // tests: as before 1.0.23
    static FieldInfo? spSoundID, spBankID, spType;
    static MethodInfo? slLooping, sdCreate;
    static PropertyInfo? sdInstance;
    static object? effectType;

    static void InstallEffectVoices(Type soloud) {
        const BindingFlags I = BindingFlags.Instance | BindingFlags.Public, S = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
        var profile = Type.GetType("SoundProfile, Assembly-CSharp");
        var create = profile == null ? null : Type.GetType("SoundPlayer, Assembly-CSharp")?.GetMethod("StaticCreateSound", S, null, new[] { profile }, null);
        spSoundID = profile?.GetField("SoundID", I);
        spBankID = profile?.GetField("BankID", I);
        spType = profile?.GetField("SoundProfileType", I);
        slLooping = soloud.GetMethod("getLooping", I, null, new[] { typeof(uint) }, null);
        slNative = soloud.GetField("objhandle", I);
        sdInstance = Type.GetType("ISdLibAPIProxy, Assembly-CSharp")?.GetProperty("Instance", S);
        sdCreate = sdInstance?.PropertyType.GetMethod("SdSoundSystem_CreateSound", I | BindingFlags.NonPublic, null, new[] { typeof(int) }, null);
        if (create == null || create.ReturnType != typeof(void) || spSoundID?.FieldType != typeof(int) || spBankID?.FieldType != typeof(int)
            || spType == null || !spType.FieldType.IsEnum || !Enum.IsDefined(spType.FieldType, "SoundEffect") || slLooping == null || sdCreate == null || slNative?.FieldType != typeof(IntPtr)) {
            Log.Warn("effect voices: this Memoria's SoundPlayer differs; left as it is");
            return;
        }
        effectType = Enum.Parse(spType.FieldType, "SoundEffect");
        Detour(create, M(nameof(CreateSound)));
    }

    static void CreateSound(object profile) {
        int id = (int)spSoundID!.GetValue(profile)!;
        if (id > 0) {
            uint h = (uint)id;
            object so = slSoloud!.GetValue(null)!;
            int Int(MethodInfo m) => Convert.ToInt32(m.Invoke(so, new object[] { h }));
            if (Int(slValid!) != 0 && (reuseStopping || ff9_voice_stopping((IntPtr)slNative!.GetValue(so)!, h) == 0)) {
                bool ringing = spType!.GetValue(profile)!.Equals(effectType) && Int(slGetPause!) == 0 && Int(slLooping!) == 0;
                // started a frame or two ago: the same sound asked for twice (issue 53), see SoloudStart
                bool soon = slStartFrame.TryGetValue(h, out long f0) && Core.Clock.Frame - f0 <= RestartMinFrames;
                if (!ringing || soon) return;
            }
            spSoundID.SetValue(profile, 0);
        }
        int made = (int)sdCreate!.Invoke(sdInstance!.GetValue(null), new[] { spBankID!.GetValue(profile) })!;
        if (made > 0) spSoundID.SetValue(profile, made);
    }

    // SoLoud mixes 16 voices at once by default, the loudest ones: the rest, the music first as it is
    // set quieter than the effects, go silent until voices end (GitHub issue 108)
    static readonly int voiceLimit = int.TryParse(Environment.GetEnvironmentVariable("FF9_TEST_VOICE_LIMIT"), out int vl) ? vl : 64;
    static IntPtr voiceLimitSet;
    [System.Runtime.InteropServices.DllImport("__Internal")] static extern void ff9_voice_limit(IntPtr soloud, int voices);

    static void RaiseVoiceLimit(object so) {
        if (slNative?.FieldType != typeof(IntPtr)) return;
        var h = (IntPtr)slNative.GetValue(so)!;
        if (h == voiceLimitSet || h == IntPtr.Zero) return;
        voiceLimitSet = h;
        ff9_voice_limit(h, voiceLimit);
    }

    // SdLibAPIWithSoloud.SdSoundSystem_SoundCtrl_Stop's steps without its log line, which looks the
    // sound's data up and throws when that has been unloaded (the effects' data is, 20 effects later or
    // at the next battle effect). SoundEffectPlayer.Update stops each voice that has ended, so the
    // throw came back every frame until another sound was made, and no player after it was updated.
    static void SoloudStop(object self, int soundID, int transTimeMSec) {
        var sounds = (System.Collections.IDictionary)slSounds!.GetValue(self)!;
        if (!sounds.Contains(soundID)) return;
        object so = slSoloud!.GetValue(null)!;
        uint h = (uint)soundID;
        if ((int)slGetPause!.Invoke(so, new object[] { h })! != 0) {
            slStop!.Invoke(so, new object[] { h });
            sounds.Remove(soundID);
            return;
        }
        double time = Math.Max(transTimeMSec, 100) / 1000.0;
        slFade!.Invoke(so, new object[] { h, 0f, time });
        slSchedStop!.Invoke(so, new object[] { h, time });
    }

    static int SoloudStart(object self, int soundID, int offsetTimeMSec) {
        var sounds = (System.Collections.IDictionary)slSounds!.GetValue(self)!;
        if (!sounds.Contains(soundID)) return 0;
        object so = slSoloud!.GetValue(null)!;
        RaiseVoiceLimit(so);
        int Int(MethodInfo m, uint v) => (int)m.Invoke(so, new object[] { v })!;
        object me = sounds[soundID]!;
        int bank = (int)slBankID!.GetValue(me)!;
        uint h = (uint)soundID;
        // started before: a voice is made paused (SdSoundSystem_CreateSound) and unpaused here
        bool again = Int(slValid!, h) != 0 && Int(slGetPause!, h) == 0;
        // as Memoria: the other voices of this sound that have only just started stop. Memoria fades
        // out the one furthest along with two playing; that cut a bell's first, loudest rings (issue 86)
        var others = new System.Collections.Generic.List<uint>();
        foreach (System.Collections.DictionaryEntry e in sounds) {
            uint k = Convert.ToUInt32(e.Key);
            if (k != h && (int)slBankID.GetValue(e.Value)! == bank && Int(slGetPause!, k) == 0) others.Add(k);
        }
        int playing = 0;
        uint oldest = 0;
        double oldestTime = 0;
        foreach (uint k in others) {
            double time = (double)slTime!.Invoke(so, new object[] { k })!;
            if (time < 0.01) { slStop!.Invoke(so, new object[] { k }); continue; }
            playing++;
            if (time > oldestTime) { oldest = k; oldestTime = time; }
        }
        if (playing >= MaxSameEffect) {
            slFade!.Invoke(so, new object[] { oldest, 0f, 0.1 });
            slSchedStop!.Invoke(so, new object[] { oldest, 0.1 });
        }
        // started again on the next frame or so (GitHub issue 53: A on Blk Mag plays the select
        // sound, building the spell list makes that frame ~100 ms long, and on the next one the
        // list's cursor plays it again): no button was pressed twice that fast, and starting over
        // would be heard as a second beep. Counted in frames, as a long frame passes sound time.
        double now = again ? (double)slTime!.Invoke(so, new object[] { h })! : 0;
        long frame = Core.Clock.Frame;
        bool soon = again && offsetTimeMSec <= 0 && slStartFrame.TryGetValue(h, out long f0) && frame - f0 <= RestartMinFrames;
        if (!soon) {
            if (slStartFrame.Count > 512) slStartFrame.Clear();
            slStartFrame[h] = frame;
        }
        if (traceSfx) Log.Info($"sfx start {h:x} bank {bank} again={again} f{frame} t={now:0.000} offset={offsetTimeMSec}{(soon ? " (just started: kept)" : "")}");
        if (offsetTimeMSec > 0 || (again && !soon)) slSeek!.Invoke(so, new object[] { h, offsetTimeMSec / 1000.0 });
        if ((int)slPauseStack!.GetValue(me)! == 0) slSetPause!.Invoke(so, new object[] { h, 0 });
        return 1;
    }

    static readonly bool traceSfx = Environment.GetEnvironmentVariable("FF9_TRACE_SFX") != null;
    static readonly System.Collections.Generic.Dictionary<uint, long> slStartFrame = new();
    const int MaxSameEffect = 8;
    static readonly int RestartMinFrames =
        int.TryParse(Environment.GetEnvironmentVariable("FF9_TEST_SFX_RESTART_FRAMES"), out int n) ? n : 2;

    // Movies with another frame rate than the game's 15 (Moguri's 30 fps ones). MovieMaterial.Open
    // sets playSpeed = 15 / the movie's rate, right for its fixed step (1/15 s a frame, FMVs with
    // Memoria's VSync off) but not for its other one, the frame's time (VSync on, the default, and
    // all field movies): the movie's clock ran at half speed and only the jumps to the sound's
    // position (when it was 66 ms behind) moved it on: drawn at the movie's rate (MBG.Play sets the
    // frame rate to it), the picture went slow, slow, jump (GitHub issue 27). MovieMaterial.Load (which calls Open) is replaced by
    // the same steps, and then a clock that follows the frame's time runs at speed 1.
    static FieldInfo? mmHasStream, mmFirstFrame, mmCycle, mmKey, mmElapsed, mmAdvance, mmFinished, mmSpeed, mmIsFmv;
    static MethodInfo? mmStop, mmOpen;
    static PropertyInfo? mmVSync;

    static void InstallMovieClock() {
        const BindingFlags I = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
        var t = Type.GetType("Assets.Sources.Graphics.Movie.MovieMaterial, Assembly-CSharp");
        FieldInfo? F(string n) => t?.GetField(n, I);
        mmHasStream = F("hasStream"); mmFirstFrame = F("getFirstFrame"); mmCycle = F("preciseTimeCycleCounter");
        mmKey = F("movieKey"); mmElapsed = F("m_elapsedTime"); mmAdvance = F("advance");
        mmFinished = F("m_hasFinished"); mmSpeed = F("playSpeed"); mmIsFmv = F("isFMV");
        mmStop = t?.GetMethod("Stop", I, null, Type.EmptyTypes, null);
        mmOpen = t?.GetMethod("Open", I, null, Type.EmptyTypes, null);
        mmVSync = Type.GetType("Memoria.Configuration+Graphics, Assembly-CSharp")?.GetProperty("VSync", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic);
        var load = t?.GetMethod("Load", I, null, new[] { typeof(string) }, null);
        if (load == null || mmHasStream == null || mmFirstFrame == null || mmCycle == null || mmKey == null || mmElapsed == null
            || mmAdvance == null || mmFinished == null || mmSpeed == null || mmIsFmv == null || mmStop == null || mmOpen == null || mmVSync == null) {
            if (t != null) Log.Warn("movies: this Memoria's MovieMaterial differs; its clock is left as it is");
            return;
        }
        Detour(load, M(nameof(MovieLoad)));
    }

    static void MovieLoad(object self, string movieKey) {
        if ((bool)mmHasStream!.GetValue(self)!) Invoke(mmStop!, self);
        mmFirstFrame!.SetValue(self, false);
        mmCycle!.SetValue(self, 0);
        mmKey!.SetValue(self, movieKey);
        mmElapsed!.SetValue(self, 0.0);
        try { Invoke(mmOpen!, self); }
        catch (Exception e) { Log.Warn($"[Movie.MovieMaterial.GLPlugin] Error when loading {movieKey}: {e}"); throw; }
        mmAdvance!.SetValue(self, false);
        mmHasStream.SetValue(self, true);
        mmFinished!.SetValue(self, false);
        bool fixedStep = (bool)mmIsFmv!.GetValue(self)! && !(bool)mmVSync!.GetValue(null)!;
        if (!fixedStep) mmSpeed!.SetValue(self, 1f);
    }

    // The opening movie's field (map 70, "Opening-For FMV") has no walkmesh: FieldMap.LoadFieldMap
    // stops before making one. With Memoria's PSXMovementMethod on, FieldMapActorController.MovePC
    // still reads fieldMap.walkMesh for the slope, and the null threw in every frame. The throw left
    // HonoBehaviorSystem's list of new behaviours uncleared, so they were added to its main list
    // again each frame (about 40 more a frame): the game got slower through the whole movie, 30 fps
    // to 15 by its end (GitHub issue 27). While the field has no walkmesh, PSXMovementMethod
    // (the slope, which needs one) is off here; it comes back as it was when there is one.
    static FieldInfo? evInstance, evFieldmap, fmWalkMesh, cfgInstance, cfgControl, ctlPsxMove, iniValue;
    static bool walkFixReady, psxOff;
    static object? psxIni;

    static void InstallNoWalkmeshFix() {
        const BindingFlags I = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
        const BindingFlags S = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
        var asm = Type.GetType("FieldMap, Assembly-CSharp")?.Assembly;
        if (asm == null) return;
        var ev = asm.GetType("EventEngine");
        evInstance = ev == null ? null : asm.GetType("PersistenSingleton`1")?.MakeGenericType(ev).GetField("instance", S);
        evFieldmap = ev?.GetField("fieldmap", I);
        fmWalkMesh = asm.GetType("FieldMap")?.GetField("walkMesh", I);
        var cfg = asm.GetType("Memoria.Configuration");
        cfgInstance = cfg?.GetField("Instance", S);
        cfgControl = cfg?.GetField("_control", I);
        ctlPsxMove = cfgControl?.FieldType.GetField("PSXMovementMethod", I);
        iniValue = ctlPsxMove?.FieldType.GetField("Value", I);
        walkFixReady = evInstance != null && evFieldmap != null && fmWalkMesh != null && cfgInstance != null && cfgControl != null && ctlPsxMove != null && iniValue != null;
        if (!walkFixReady) Log.Warn("fields without a walkmesh: this Memoria differs; MovePC is left as it is");
    }

    /// Before the frame's Update: PSXMovementMethod off while the field has no walkmesh.
    public static void FieldTick() {
        if (!walkFixReady || Core.Player.LastSceneLoaded != "FieldMap") { if (psxOff) RestorePsx(); return; }
        object? fm = evFieldmap!.GetValue(evInstance!.GetValue(null));
        // no field map yet (or the last field's, gone) counts too: the field's first frame comes
        // before EventEngine has the new one
        bool noWalk = !(fm is UnityEngine.Object u && u != null) || fmWalkMesh!.GetValue(fm) == null;
        if (noWalk == psxOff) return;
        if (!noWalk) { RestorePsx(); return; }
        psxIni = ctlPsxMove!.GetValue(cfgControl!.GetValue(cfgInstance!.GetValue(null)));
        if (psxIni == null || !(bool)iniValue!.GetValue(psxIni)!) { psxIni = null; return; }
        iniValue.SetValue(psxIni, false);
        psxOff = true;
    }

    static void RestorePsx() {
        if (psxIni != null) iniValue!.SetValue(psxIni, true);
        psxIni = null;
        psxOff = false;
    }

    static void Invoke(MethodInfo m, object self) {
        try { m.Invoke(self, null); }
        catch (TargetInvocationException e) when (e.InnerException != null) { System.Runtime.ExceptionServices.ExceptionDispatchInfo.Capture(e.InnerException).Throw(); }
    }

    // Thread.Start(object) on a thread made with a plain ThreadStart: .NET Framework (Unity's
    // Mono) ignored the argument, .NET 8 throws. Memoria's VoicePlayer.StartSound starts its
    // voice watcher that way, so no voice line played and, with AutoDismissDialogAfterCompletion,
    // each dialog closed at once and the next came over it (GitHub issues 22, 23, 26: KupoMail).
    // Thread.Start(object, bool, bool) is replaced by the same steps without that check.
    static FieldInfo? startHelper, startArg, startContext;
    static MethodInfo? startCore, throwIfNoStart;

    static void InstallThreadStart() {
        const BindingFlags I = BindingFlags.Instance | BindingFlags.NonPublic, S = BindingFlags.Static | BindingFlags.NonPublic;
        var t = typeof(System.Threading.Thread);
        var target = t.GetMethod("Start", I, null, new[] { typeof(object), typeof(bool), typeof(bool) }, null);
        startHelper = t.GetField("_startHelper", I);
        var helperType = startHelper?.FieldType;
        startArg = helperType?.GetField("_startArg", BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public);
        startContext = helperType?.GetField("_executionContext", BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public);
        startCore = t.GetMethod("StartCore", I);
        throwIfNoStart = t.GetMethod("ThrowIfNoThreadStart", S);
        if (target == null || startHelper == null || startArg == null || startContext == null || startCore == null) {
            Log.Warn("Thread.Start(object): this runtime's Thread differs; not replaced");
            return;
        }
        Detour(target, M(nameof(ThreadStartWithArg)));
    }

    static void ThreadStartWithArg(System.Threading.Thread self, object? parameter, bool captureContext, bool internalThread) {
        try { throwIfNoStart?.Invoke(null, new object[] { internalThread }); }
        catch (TargetInvocationException e) when (e.InnerException != null) { throw e.InnerException; }
        object? helper = startHelper!.GetValue(self);
        if (helper != null) {
            startArg!.SetValue(helper, parameter);      // used by a ParameterizedThreadStart, ignored by a ThreadStart
            startContext!.SetValue(helper, captureContext ? System.Threading.ExecutionContext.Capture() : null);
        }
        try { startCore!.Invoke(self, null); }
        catch (TargetInvocationException e) when (e.InnerException != null) { throw e.InnerException; }
    }

    /// FF9_TEST_THREADSTART=1: a plain ThreadStart started with an argument, as VoicePlayer does.
    public static void TestThreadStart() {
        if (Environment.GetEnvironmentVariable("FF9_TEST_THREADSTART") == null) return;
        try {
            var done = new System.Threading.ManualResetEventSlim();
            var th = new System.Threading.Thread(() => done.Set());
            th.Start("an argument");
            Log.Info(done.Wait(2000) ? "test thread start: a ThreadStart with an argument ran" : "test thread start: it did not run");
            var got = new object?[1];
            var th2 = new System.Threading.Thread(o => { got[0] = o; });
            th2.Start("passed");
            th2.Join(2000);
            Log.Info($"test thread start: a ParameterizedThreadStart got '{got[0]}'");
        } catch (Exception e) { Log.Warn("test thread start: " + e); }
    }

    /// .NET Framework accepted relative paths (Memoria loads "StreamingAssets/Scripts/Memoria.Scripts.dll").
    static Assembly LoadFile(string path) => AssemblyLoadContext.Default.LoadFromAssemblyPath(ModsPath(Path.GetFullPath(path)));

    // Settings > Storage > Mods folder: System.Native's file calls find a mod in FF9_MODS_DIR
    // (the host's modsdir.c), but Mono opens an assembly itself, so a mod's scripts are mapped here.
    [DllImport("__Internal")] static extern int ff9_mods_map(byte[] path, byte[] buf, int n);
    static readonly bool modsDir = !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("FF9_MODS_DIR"));

    public static string ModsPath(string path) {
        if (!modsDir) return path;
        byte[] p = System.Text.Encoding.UTF8.GetBytes(path + "\0"), buf = new byte[4096];
        int n = ff9_mods_map(p, buf, buf.Length);
        return n > 0 ? System.Text.Encoding.UTF8.GetString(buf, 0, n) : path;
    }

    // Steam Cloud saves. The title screen's Cloud menu (Upload and Download in SiliconStudio.Social)
    // reads and writes one file, FF9_CloudSaveFile_ww.sav (_jp for the Japanese game).
    // On the PC it lives in <My Documents>\Square Enix\FINAL FANTASY IX, where Steam picks it up.
    // That Windows path doesn't work on Android, so the game is pointed at the folder named by
    // FF9_CLOUD_DIR instead. The launcher keeps that folder in step with Steam Cloud (SteamFiles.syncCloud).
    static string? cloudDir;
    static MethodInfo? cloudFileName;

    static void InstallCloudFolder() {
        cloudDir = Environment.GetEnvironmentVariable("FF9_CLOUD_DIR");
        if (string.IsNullOrEmpty(cloudDir)) return;
        const BindingFlags S = BindingFlags.Static | BindingFlags.NonPublic;
        var social = Type.GetType("SiliconStudio.Social, Assembly-CSharp");
        cloudFileName = social?.GetMethod("GetCloudSaveFileName", S);
        var root = social?.GetMethod("GetRootDir_SteamCloud", S);
        var file = social?.GetMethod("GetFilePath_SteamCloud", S);
        if (root == null || file == null || cloudFileName == null) { Log.Warn("cloud saves: the game's Cloud path functions were not found"); return; }
        Detour(root, M(nameof(CloudRootDir)));
        Detour(file, M(nameof(CloudFilePath)));
        // Upload (Steam_Save's iterator) is replaced as well. Mono can copy small functions like those two
        // (16 to 21 bytes of IL, depending on the Memoria build) into the code that calls them, which skips
        // the redirect above. Upload then writes to "/data/Documents\Square Enix\...", which isn't writable,
        // and fails without an error. Its MoveNext is called through IEnumerator, so it is never copied.
        const BindingFlags I = BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic;
        Type? iter = null, response = null;
        foreach (var n in social!.GetNestedTypes(BindingFlags.NonPublic | BindingFlags.Public)) {
            if (n.Name.StartsWith("<Steam_Save>")) iter = n;
            if (n.Name == "ResponseData") response = n;
        }
        var moveNext = iter?.GetMethod("MoveNext", I);
        // The iterator's field names depend on the compiler that built Memoria's Assembly-CSharp:
        // "$PC" and "$current" (Mono's mcs) or "<>1__state" and "<>2__current" (Roslyn). Both work the same way.
        savePC = iter?.GetField("$PC", I) ?? iter?.GetField("<>1__state", I);
        saveCurrent = iter?.GetField("$current", I) ?? iter?.GetField("<>2__current", I);
        saveData = iter?.GetField("data", I);
        responseCtor = response?.GetConstructor(I, null, new[] { typeof(object), typeof(object) }, null);
        responseData = response?.GetField("m_data", I);
        responseStatus = response?.GetField("m_status", I);
        if (moveNext == null || savePC == null || saveCurrent == null || saveData == null || responseCtor == null || responseData == null || responseStatus == null)
            Log.Warn("cloud saves: the game's Upload was not found; it may not reach the cloud folder");
        else Detour(moveNext, M(nameof(CloudSaveMoveNext)));
        Log.Info($"cloud saves: {cloudDir} (My Documents here: '{Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments)}')");
    }

    static FieldInfo? savePC, saveCurrent, saveData, responseData, responseStatus;
    static ConstructorInfo? responseCtor;

    /// Replaces Social.Steam_Save's iterator and works the same way. It writes the Cloud file, returns one
    /// ResponseData (m_data is true on success, m_status is UnknownError on failure), then ends.
    static bool CloudSaveMoveNext(object self) {
        if ((int)savePC!.GetValue(self)! != 0) { savePC.SetValue(self, -1); return false; }
        object resp = responseCtor!.Invoke(new object?[] { null, null });
        bool ok = false;
        try {
            Directory.CreateDirectory(cloudDir!);
            string path = CloudFilePath();
            File.WriteAllBytes(path, (byte[])saveData!.GetValue(self)!);
            ok = true;
            Log.Info("cloud saves: Upload wrote " + path);
        } catch (Exception e) {
            Log.Warn("cloud saves: Upload failed: " + e.Message);
            responseStatus!.SetValue(resp, Enum.ToObject(responseStatus.FieldType, 1));   // ResponseData.Status.UnknownError
        }
        responseData!.SetValue(resp, ok);
        saveCurrent!.SetValue(self, resp);
        savePC.SetValue(self, 1);
        return true;
    }

    /// Replaces the game's GetRootDir_SteamCloud. Returns the Android folder for the Cloud file.
    static string CloudRootDir() { Log.Info("cloud saves: the Cloud menu's folder is " + cloudDir); return cloudDir!; }

    /// Replaces the game's GetFilePath_SteamCloud. Returns the Cloud file's full path in the Android folder.
    static string CloudFilePath() {
        string path = Path.Combine(cloudDir!, (string)cloudFileName!.Invoke(null, null)!);
        Log.Info("cloud saves: the Cloud menu uses " + path);
        return path;
    }
}
