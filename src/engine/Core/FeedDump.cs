using System;
using System.Collections.Generic;
using System.Collections;
using System.Text;

namespace FF9Engine.Core;

/// FF9_TEST_FEED=1 (files/env.txt, tests): what the second screen is given is written to files/feed, so a
/// layout can be drawn on the PC with real values: state.json (once a second), map-<field>.json, and once the
/// game's UI atlases as pictures with their sprites' places (from the player's copy: never commit them).
static class FeedDump {
    public static readonly bool On = Environment.GetEnvironmentVariable("FF9_TEST_FEED") == "1";
    static readonly string? dir = Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR") is { Length: > 0 } m
        ? System.IO.Path.Combine(System.IO.Path.GetDirectoryName(m.TrimEnd('/'))!, "feed") : null;
    static readonly HashSet<string> done = new();

    public static void Write(string name, string text) {
        if (!On || dir == null) return;
        try { System.IO.Directory.CreateDirectory(dir); System.IO.File.WriteAllText(System.IO.Path.Combine(dir, name), text); }
        catch (Exception e) { Log.Once("feeddump", "feed dump: " + e.Message); }
    }

    public static void Atlases() {
        if (!On || dir == null) return;
        foreach (var n in new[] { "General", "Gray", "Blue", "Icon", "Face" }) {
            if (done.Contains(n)) continue;
            try {
                var atlas = Companion.Get(Companion.T("Assets.Sources.Scripts.UI.Common.FF9UIDataTool"), n + "Atlas");
                if (atlas == null) continue;
                done.Add(n);
                var nt = Gfx.Textures.OfOrNull(Companion.Get(atlas, "texture") as UnityEngine.Texture);
                if (nt == null) { Log.Info($"feed dump: {n} has no texture"); continue; }
                if (nt.Pixels == null && nt.GlTex == 0) nt.Bind();
                if (nt.Pixels == null) nt.EnsurePixels();
                System.IO.Directory.CreateDirectory(dir);
                Gfx.Png.Write(System.IO.Path.Combine(dir, n + ".png"), nt.Pixels!, nt.Width, nt.Height, flipY: true);
                if (!nt.Readable) nt.Pixels = null;
                var b = new StringBuilder();
                if (Companion.Get(atlas, "spriteList") is IEnumerable list)
                    foreach (var s in list) {
                        b.Append(Companion.Get(s, "name"));
                        foreach (var f in new[] { "x", "y", "width", "height", "borderLeft", "borderRight", "borderTop", "borderBottom" }) b.Append('\t').Append(Companion.Get(s, f));
                        b.Append('\n');
                    }
                Write(n + ".txt", b.ToString());
                Log.Info($"feed dump: {n} {nt.Width}x{nt.Height}");
                return;   // one per tick
            } catch (Exception e) { Log.Once("feedatlas" + n, $"feed dump {n}: {e.Message}"); }
        }
    }
}
