// The game's bundles hold their objects in the order of a hash: what one battle needs (~16 MB) lies in ~300 places of
// files of up to 535 MB. Read through the mapping, each place waits for the one before it and brings 128 KB of
// neighbours along: 5.6 s of black screen on an SD card (GitHub #120). Here the ranges are asked for ahead:
//  - each object's own pages, all of them at once, just before it is read;
//  - what an asset depends on (the bundle's own preload table) as soon as the game asks for the asset;
//  - what the last battle read (the party, mostly) at the first map of a session and when a battle is about to
//    start, and what the last world map read as it loads, in the files' order. Both lists are kept in cache/.
// The last two on a thread of their own.
using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using FF9Engine.Core;

namespace FF9Engine.Assets;

public static unsafe class ReadAhead {
    [DllImport("__Internal")] static extern void ff9_read_ahead(byte* p, long n);
    // FF9_TEST_NO_READ_AHEAD=1 (tests): as before 1.0.65
    public static readonly bool On = Environment.GetEnvironmentVariable("FF9_TEST_NO_READ_AHEAD") == null;
    static readonly bool trace = Environment.GetEnvironmentVariable("FF9_TRACE_HITCH") != null;
    const long Gap = 64 << 10;          // nearer than this, two ranges are read as one: quicker than a new request
    const int MaxNames = 6000;

    static readonly BlockingCollection<Action> work = new();
    static Thread? thread;
    static readonly HashSet<(NBundle, string)> asked = new();       // since the scene was loaded (main thread)
    static readonly Dictionary<string, string[]> last = new();      // scene -> "bundle path|asset", what it read the last time
    static readonly List<string> reading = new();                   // the same, of the scene now loaded
    static string scene = "";
    static bool warmed;

    static string ListFile(string scene) => Path.Combine(Directory.GetCurrentDirectory(), "cache", "read-" + scene + ".txt");
    static bool Listed(string scene) => scene is "BattleMap" or "WorldMap";

    static void Queue(Action a) {
        if (thread == null) {
            thread = new Thread(() => { foreach (var w in work.GetConsumingEnumerable()) try { w(); } catch (Exception e) { Log.Once("readahead", "read ahead: " + e); } }) { IsBackground = true, Name = "read ahead" };
            thread.Start();
        }
        work.Add(a);
    }

    /// An object of a bundle is about to be read: its own pages, not the 128 KB around them. Not the world map's
    /// thousands of blocks (game objects, transforms, renderers, filters, meshes): they lie close enough together
    /// that the neighbours are wanted too, and one request each took 2 s longer.
    public static void Object(Mem m, ObjectInfo o) {
        if (On && !(scene == "WorldMap" && o.ClassId is (1 or 4 or 23 or 33 or 43))) ff9_read_ahead(m.Ptr + o.Offset, o.Size);
    }

    /// The game asks for an asset of a bundle (its full name there).
    public static void Asset(NBundle b, string key) {
        if (!On || !asked.Add((b, key))) return;
        if (Listed(scene) && reading.Count < MaxNames) reading.Add(b.Path + "|" + key);
        if (b.Preload.TryGetValue(key, out var p) && p.count > 1) Queue(() => Ask(new[] { (b, key) }));
    }

    static (long bytes, int ranges) Ask(IEnumerable<(NBundle b, string key)> assets) {
        var by = new Dictionary<NBundle, List<(long at, long end)>>();
        foreach (var (b, key) in assets) {
            if (!by.TryGetValue(b, out var l)) by[b] = l = new();
            void Add(int fi, long pi) { if (fi == 0 && b.File.Objects.TryGetValue(pi, out var o)) l.Add((o.Offset, o.Offset + o.Size)); }
            if (b.Container.TryGetValue(key, out var own)) foreach (var (fi, pi) in own) Add(fi, pi);
            if (b.Preload.TryGetValue(key, out var p)) {
                var r = new BinReader(b.File.Memory, b.PreloadAt + p.start * 12L);
                for (int i = 0; i < p.count; i++) { var (fi, pi) = r.PPtr(); Add(fi, pi); }
            }
        }
        long bytes = 0; int n = 0;
        foreach (var (b, l) in by) {
            l.Sort();
            for (int i = 0; i < l.Count;) {
                var (at, end) = l[i++];
                while (i < l.Count && l[i].at - end < Gap) end = Math.Max(end, l[i++].end);
                ff9_read_ahead(b.File.Memory.Ptr + at, end - at);
                bytes += end - at; n++;
            }
        }
        return (bytes, n);
    }

    /// A scene is loading (Player.LoadLevel, before its scripts wake).
    public static void SceneLoaded(string name) {
        if (!On) return;
        if (reading.Count > 0) {
            string of = scene;
            var l = last[of] = reading.ToArray();
            reading.Clear();
            Queue(() => { Directory.CreateDirectory(Path.GetDirectoryName(ListFile(of))!); File.WriteAllLines(ListFile(of), l); });
        }
        asked.Clear();
        scene = name;
        if (name == "WorldMap") Warm("WorldMap");
        if (name == "SwirlScene" || (!warmed && name is ("FieldMap" or "WorldMap"))) {
            // at the first map only once the map itself has been read
            if (name != "SwirlScene") { warmed = true; warmAt = Clock.Unscaled + 4; } else Warm("BattleMap");
        }
    }

    static double warmAt = double.MaxValue;
    /// Each frame (Player.Frame).
    public static void Tick() { if (Clock.Unscaled >= warmAt) { warmAt = double.MaxValue; if (scene != "BattleMap") Warm("BattleMap"); } }

    static void Warm(string of) {
        if (!last.TryGetValue(of, out var names)) {
            try { names = File.Exists(ListFile(of)) ? File.ReadAllLines(ListFile(of)) : Array.Empty<string>(); }
            catch (Exception e) { Log.Warn("read ahead: " + e.Message); names = Array.Empty<string>(); }
            last[of] = names;
        }
        var l = new List<(NBundle, string)>();
        foreach (string s in names) {
            int bar = s.IndexOf('|');
            if (bar > 0 && Bundles.Opened(s[..bar]) is { } b) l.Add((b, s[(bar + 1)..]));
        }
        if (l.Count == 0) return;
        Queue(() => {
            long t0 = Stopwatch.GetTimestamp();
            // in the order the game wants them, a part at a time: what it waits for now comes first
            long bytes = 0; int n = 0;
            for (int i = 0; i < l.Count; i += 40) { var a = Ask(l.GetRange(i, Math.Min(40, l.Count - i))); bytes += a.bytes; n += a.ranges; }
            if (trace) Log.Info($"read ahead: {of}'s {l.Count} assets, {bytes >> 10} KB in {n} ranges, {Stopwatch.GetElapsedTime(t0).TotalMilliseconds:F0} ms");
        });
    }
}
