// Names for the launcher's achievement list (GitHub #99). The game reports an achievement by its
// Steam API name, an opaque id such as "CgkIgrPmjcATEAIQKA"; without a Steam sign-in the launcher
// had nothing else to show. The player's own game knows each id's name: its gpgsID class holds
// constants such as achievement_over_the_moon = "CgkIgrPmjcATEAIQTQ". Once per run, with
// FF9_ACHIEVEMENTS set, those pairs are written as "id name" lines to achievement-names.txt next
// to the unlock list (no game text ships in the app); Achievements.java reads them.
using System;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;

namespace FF9Engine.Core;

public static class AchievementNames {
    static readonly string? unlocks = Environment.GetEnvironmentVariable("FF9_ACHIEVEMENTS");
    static bool done;

    public static void Tick() {
        if (done || unlocks == null || Clock.Frame < 120) return;
        done = true;
        try { Export(); } catch (Exception e) { Log.Warn("achievement names: " + e.Message); }
    }

    internal static string Lines() {
        var t = typeof(FF9StateSystem).Assembly.GetType("gpgsID");
        if (t == null) return "";
        var sb = new StringBuilder();
        foreach (var f in t.GetFields(BindingFlags.Public | BindingFlags.Static).OrderBy(f => f.MetadataToken)) {
            if (!f.IsLiteral || f.FieldType != typeof(string) || !f.Name.StartsWith("achievement_")) continue;
            if (f.GetRawConstantValue() is string id && id.Length > 0 && id.IndexOfAny(new[] { ' ', '\n', '\r' }) < 0)
                sb.Append(id).Append(' ').Append(f.Name).Append('\n');
        }
        return sb.ToString();
    }

    static void Export() {
        string text = Lines();
        if (text.Length == 0) { Log.Warn("achievement names: the game has no gpgsID table"); return; }
        string path = Path.Combine(Path.GetDirectoryName(unlocks!) ?? ".", "achievement-names.txt");
        if (File.Exists(path) && File.ReadAllText(path) == text) return;
        string tmp = path + ".tmp";
        File.WriteAllText(tmp, text);
        File.Move(tmp, path, true);
        Log.Info($"achievement names: {text.Count(c => c == '\n')} written");
    }
}
