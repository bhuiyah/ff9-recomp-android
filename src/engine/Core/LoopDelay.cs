// The first frames of a world map or a field (GitHub #112). Memoria's scenes put the game's loop off by the time their
// loading took (FPSManager.DelayMainLoop), to make up for the long frame that follows. Here that frame isn't long: the
// unloading between two scenes leaves the clock as after a pause (Unloader, Clock.Resync), and Time.deltaTime is cut to
// 1/3 s anyway. So the loop stood still for as long as the loading had taken: 5 frames on the Thor, about a second on a
// slow phone. The world map's black is only asked for by then (SceneDirector.FF9Wipe_FadeOutEx; the loop's ServiceFade
// sets it), and the camera is where it was before the battle (SmoothFrameUpdater_World): a piece of the sky dome,
// still at the corner of the map, showed on the black when the camera looked that way.
// The delay is held to the frame's own length, so the loop runs once in the first frame, and the world map's black is
// carried out before it: the loop's first run puts the camera there but doesn't get to the fade.
using System;
using System.Reflection;

namespace FF9Engine.Core;

public static class LoopDelay {
    // FF9_TEST_LOOP_DELAY=1 (tests): the delay as Memoria has it, as before 1.0.50
    static readonly bool asWas = Environment.GetEnvironmentVariable("FF9_TEST_LOOP_DELAY") != null;
    static readonly bool trace = Environment.GetEnvironmentVariable("FF9_TEST_MAX_DELTA") != null;
    const BindingFlags F = BindingFlags.NonPublic | BindingFlags.Public | BindingFlags.Static;
    static FieldInfo? next;
    static MethodInfo? serviceFade;
    static bool failed;
    public static bool Loaded;

    /// At the start of a frame, its delta known and no script called yet.
    public static void Tick() {
        if (!Loaded || failed) return;
        Loaded = false;
        try {
            if (next == null) {
                var t = typeof(FF9StateSystem).Assembly.GetType("Memoria.FPSManager");
                next = t?.GetField("_nextLoopTarget", F);
                if (next == null) { failed = true; return; }     // another Memoria: as it is
            }
            float n = (float)next.GetValue(null)!, most = Clock.Delta;
            if (trace) Log.Info($"loop delay f{Clock.Frame}: {n:F3} s, frame {Clock.Delta:F3} s, held to {most:F3}");
            if (n > most && !asWas) next.SetValue(null, most);
            if (!asWas && Player.LastSceneLoaded == "WorldMap") {
                serviceFade ??= typeof(FF9StateSystem).Assembly.GetType("Assets.Scripts.Common.SceneDirector")?.GetMethod("ServiceFade", F, null, Type.EmptyTypes, null);
                serviceFade?.Invoke(null, null);
            }
        } catch (Exception e) { failed = true; Log.Warn("loop delay: " + e.Message); }
    }
}
