// Saves made by the mobile versions carry their controller map (Settings.cfg.control_data_joystick)
// in that platform's Unity names: Android "JoystickButton10" (Start), "Empty" (no Select),
// "LeftTrigger Android" / "RightTrigger Android"; iOS JoystickButton8-15 and 0. With Config >
// Controller: Normal the game uses the PC defaults, but as soon as it is set to custom
// HonoInputManager.SetPrimaryKeys takes that map as it is: Control.Pause waited for
// JoystickButton10, which this engine never sends (joyButtons stops at 9), so Start did nothing on
// the button config screen and the changes could not be saved. Pause and Select are not in the
// screen's list, so the player cannot fix them there. Memoria notes the case in SetPrimaryKeys
// ("a game save generated on another machine (eg. iOS)").
// Here a foreign map is translated slot by slot to the PC names (the platform's default list ->
// the PC default at the same index; "Empty" -> the PC default for that control), which keeps the
// player's own swaps (the Japanese layout's confirm/cancel). The next save writes the PC names.
using System;
using System.Linq;
using System.Reflection;

namespace FF9Engine.Core;

public static class ControllerMapFix {
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;
    static Type T(string n) => typeof(FF9StateSystem).Assembly.GetType(n)!;

    // HonoInputManager's default lists, before the Japanese layout swaps their first two
    static readonly string[] Pc = { "JoystickButton0", "JoystickButton1", "JoystickButton3", "JoystickButton2",
        "JoystickButton4", "JoystickButton5", "LeftTrigger", "RightTrigger", "JoystickButton7", "JoystickButton6" };
    static readonly string[] Android = { "JoystickButton0", "JoystickButton1", "JoystickButton3", "JoystickButton2",
        "JoystickButton4", "JoystickButton5", "LeftTrigger Android", "RightTrigger Android", "JoystickButton10", "Empty" };
    static readonly string[] Ios = { "JoystickButton13", "JoystickButton14", "JoystickButton12", "JoystickButton15",
        "JoystickButton8", "JoystickButton9", "JoystickButton10", "JoystickButton11", "JoystickButton0", "Empty" };

    static long nextCheck;

    /// Called every frame; looks at the map twice a second (a load fills the array in place).
    public static void Tick() {
        if (Clock.Frame < nextCheck) return;
        nextCheck = Clock.Frame + 30;
        try { Check(); } catch (Exception e) { Log.Warn("controller map fix: " + e.Message); nextCheck = long.MaxValue; }
    }

    static void Check() {
        object? settings = typeof(FF9StateSystem).GetProperty("Settings", F)?.GetValue(null);
        object? cfg = settings?.GetType().GetField("cfg", F)?.GetValue(settings);
        if (cfg?.GetType().GetField("control_data_joystick", F)?.GetValue(cfg) is not string[] map || map.Length == 0) return;

        string[]? fixedMap = Translate(map);
        if (fixedMap == null) return;
        Log.Info($"controller map from another platform: [{string.Join(", ", map)}] -> [{string.Join(", ", fixedMap)}]");
        Array.Copy(fixedMap, map, Math.Min(map.Length, fixedMap.Length));

        // custom controls (cfg.control != 0) use the map now: apply it at once
        if (Convert.ToUInt64(cfg.GetType().GetField("control", F)!.GetValue(cfg)) != 0) {
            object? input = typeof(PersistenSingleton<>).MakeGenericType(T("HonoInputManager")).GetProperty("Instance")!.GetValue(null);
            input?.GetType().GetMethod("SetPrimaryKeys", F, Type.EmptyTypes)?.Invoke(input, null);
        }
    }

    /// The map in PC names, or null when it already is (or isn't recognised).
    public static string[]? Translate(string[] map) {
        bool ios = map.Any(n => n is "JoystickButton12" or "JoystickButton13" or "JoystickButton14" or "JoystickButton15");
        bool android = !ios && map.Any(n => n != null && (n.EndsWith(" Android", StringComparison.Ordinal) || n is "JoystickButton10" or "JoystickButton11"));
        bool empty = map.Any(n => string.IsNullOrEmpty(n) || n == "Empty");
        if (!ios && !android && !empty) return null;

        string[] from = ios ? Ios : Android;
        var result = new string[map.Length];
        for (int i = 0; i < map.Length; i++) {
            string n = map[i];
            if (string.IsNullOrEmpty(n) || n == "Empty") { result[i] = i < Pc.Length ? Pc[i] : n; continue; }
            int j = (ios || android) ? Array.IndexOf(from, n) : -1;
            if (j >= 0) result[i] = Pc[j];
            else if (android && n == "JoystickButton11") result[i] = "JoystickButton6";   // Android's other Select
            else result[i] = n;
        }
        return result.SequenceEqual(map) ? null : result;
    }
}
