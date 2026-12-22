// The second screen's area map (CompanionView, Map tab in a field): built on the device from the
// field the party is in, never shipped. Shared with FF7/FF8 Recomp and PSXRecomp's room maps:
//   geometry (only when "rev" changes, ff9_companion_map_set):
//     {rev, id, name, s:[[kind, corner, v..., label?]...]}
//     kind 0 floor (x,z pairs: the walkmesh's triangles), 4 exit (x,z,w,d box, label = where it leads),
//     5 item lying in the field (x,z,0,0), 6 treasure chest (w = 1: opened), 7 save point (a moogle),
//     8 a hidden find not taken yet, 9 something else that shows ! or ?: marks only, unnamed,
//     13 a scene of the story waits here (FF7Recomp's number; only while its script's tests pass, see Story)
//   live, in the panels' state every 0.1 s: "map":{rev, id, p:[x,z,deg], a:[[x,z]...]}
//     deg: facing, 0 = +z, clockwise; a: the other people in the field
// The map is turned so that up is where the field's camera looks (its matrix's third row): up on the
// map is up on the screen. Field units (the walkmesh's: BGI vertices + floor origin + BGI origin, the actors' pos[0], pos[2]).
// The exits are the script's regions (QUAD objects) whose code jumps to another field (MAPJUMP);
// items are objects whose code adds one (ITEMADD); chests and moogles by their model's name. What has
// no model (hidden finds, things to look at: GitHub #111) is read from the script too, see Code.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;

namespace FF9Engine.Core;

public static class AreaMap {
    [DllImport("__Internal")] static extern void ff9_companion_map_set([MarshalAs(UnmanagedType.LPUTF8Str)] string json);

    static object? Get(object? o, string n) => Companion.Get(o, n);
    static long L(object? v) => Companion.L(v);

    static int rev, field = -1, cam = -1;
    static float cs = 1, sn = 0, yawDeg;
    static object? bgiOf;
    static string floor = "", things = "";
    static float nextScan;
    static readonly bool log = Environment.GetEnvironmentVariable("FF9_TEST_MAP") != null;

    /// The live part of the panels' state; rebuilds the geometry when the field (or what is in it) changes.
    // test only (FF9_TEST_DUMP_EB=1 in env.txt): every field's script, as the game loads it, into files/ebdump
    static bool dumped;
    static void DumpScripts() {
        dumped = true;
        try {
            var db = typeof(FF9DBAll).GetField("EventDB")?.GetValue(null) as IDictionary;
            var load = Array.Find(typeof(AssetManager).GetMethods(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static),
                m => m.Name == "LoadEventScriptFiles" && m.GetParameters().Length == 2);
            if (db == null || load == null) { Log.Info("eb dump: no EventDB or LoadBytes"); return; }
            string dir = System.IO.Path.Combine(Environment.GetEnvironmentVariable("FF9_WORLDMAP_DIR") ?? ".", "..", "ebdump");
            System.IO.Directory.CreateDirectory(dir);
            int n = 0;
            string lang = Companion.T("Memoria.Assets.Localization")?.GetProperty("CurrentSymbol")?.GetValue(null) as string ?? "US";
            foreach (DictionaryEntry e in db) {
                if (load.Invoke(null, new object[] { "CommonAsset/EventEngine/EventBinary/Field/" + lang + "/" + e.Value + ".eb", false }) is IList list && list.Count > 0 && list[list.Count - 1] is byte[] d) {
                    System.IO.File.WriteAllBytes(System.IO.Path.Combine(dir, e.Key + "_" + e.Value + ".eb"), d); n++;
                }
            }
            Log.Info($"eb dump: {n} of {db.Count} fields ({lang}, e.g. {db.Values.Cast<object>().FirstOrDefault()}) into {dir}");
        } catch (Exception x) { Log.Info("eb dump: " + x); }
    }

    internal static void Live(StringBuilder b, object? ff9, int mode) {
        int fld = (int)L(Get(ff9, "fldMapNo"));
        b.Append(",\"map\":{");
        try {
            var ee = Companion.Singleton("EventEngine");
            var fm = Get(ee, "fieldmap");
            var bgi = Get(fm, "bgi");
            bool inField = mode is 1 or 5 && bgi != null;
            if (inField) {
                if (!dumped && Environment.GetEnvironmentVariable("FF9_TEST_DUMP_EB") != null) DumpScripts();
                int camIdx = (int)L(Get(fm, "camIdx"));
                if (fld != field || !ReferenceEquals(bgi, bgiOf) || camIdx != cam) {
                    field = fld; bgiOf = bgi; cam = camIdx; View(fm, camIdx); floor = Floor(bgi!); things = ""; logObjs = true;
                    // the floor at once; the field's objects once its scripts have set them up (until
                    // then the list still holds the last field's)
                    Publish(fld); nextScan = Clock.Unscaled + 1f;
                }
                if (Clock.Unscaled >= nextScan) {
                    nextScan = Clock.Unscaled + 1f;
                    string t = Things(ee);
                    if (t != things) { things = t; Publish(fld); }
                }
            }
            b.Append("\"rev\":").Append(inField ? rev : 0).Append(",\"id\":").Append(fld);
            if (!inField) { b.Append('}'); return; }
            var me = Companion.CallOn(ee, "GetControlChar");
            if (Get(me, "pos") is float[] p && p.Length > 2) {
                // the model's rotation: 0 faces -z (the camera, in most fields), so half a turn more
                float deg = Get(me, "rotAngle") is UnityEngine.Vector3 r ? r.y : 0;
                if (log && Clock.Frame % 30 == 0) Log.Info($"area map player {p[0]:0} {p[2]:0} rot {deg:0}");
                b.Append(",\"p\":["); XZ(b, p[0], p[2]); b.Append(',').Append((((int)(deg + 180 - yawDeg)) % 360 + 360) % 360).Append(']');
                if (levels.Count > 1) {
                    int lv = LevelAt(p[0], p[2], -p[1]);
                    b.Append(",\"lv\":").Append(lv);
                    if (log && Clock.Frame % 30 == 0) {
                        string under = "";
                        foreach (var t in tris) {
                            float d0 = (t.x[1] - t.x[0]) * (p[2] - t.z[0]) - (t.z[1] - t.z[0]) * (p[0] - t.x[0]), d1 = (t.x[2] - t.x[1]) * (p[2] - t.z[1]) - (t.z[2] - t.z[1]) * (p[0] - t.x[1]), d2 = (t.x[0] - t.x[2]) * (p[2] - t.z[2]) - (t.z[0] - t.z[2]) * (p[0] - t.x[2]);
                            if ((d0 >= 0 && d1 >= 0 && d2 >= 0) || (d0 <= 0 && d1 <= 0 && d2 <= 0)) under += $" [{t.level}: {t.y[0]:0} {t.y[1]:0} {t.y[2]:0}]";
                        }
                        Log.Info($"area map player level {lv} at {p[0]:0} {p[1]:0} {p[2]:0}, under it:{under}");
                    }
                }
            }
            b.Append(",\"a\":[");
            int n = 0;
            for (var l = Get(Get(ee, "_context"), "activeObj"); l != null && n < 24; l = Get(l, "next")) {
                var ob = Get(l, "obj");
                if (ob == null || ReferenceEquals(ob, me) || L(Get(ob, "cid")) != 4 || L(Get(ob, "model")) == 0xFFFF) continue;
                if (Get(ob, "go") is not UnityEngine.GameObject go || go == null || !go.activeInHierarchy) continue;
                if (Get(ob, "pos") is not float[] q || q.Length < 3) continue;
                if (Kind(ob) != 0) continue;      // chests and moogles are drawn as their own marks
                if (log && Clock.Frame % 300 == 0) Log.Info($"area map actor model {L(Get(ob, "model"))} at {q[0]:0} {q[2]:0} rot {(Get(ob, "rotAngle") is UnityEngine.Vector3 ra ? ra.y : -1):0}");
                b.Append(n++ > 0 ? ",[" : "["); XZ(b, q[0], q[2]); b.Append(']');
            }
            b.Append(']');
        } catch (Exception e) { Log.Once("areamap", "area map: " + e.Message); }
        b.Append('}');
    }

    static void Publish(int fld) {
        rev++;
        var b = new StringBuilder(floor.Length + things.Length + 128);
        b.Append("{\"rev\":").Append(rev).Append(",\"id\":").Append(fld).Append(",\"name\":");
        Companion.Str(b, Companion.Clean(Companion.Call(Companion.TextTool, "LocationName", fld) as string));
        b.Append(",\"s\":[").Append(floor);
        if (things.Length > 0) b.Append(floor.Length > 0 ? "," : "").Append(things);
        b.Append(']');
        if (levels.Count > 1) {     // one level: the geometry as before
            b.Append(",\"lv\":[").Append(string.Join(",", floorLv)).Append(floorLv.Count > 0 && thingLv.Count > 0 ? "," : "").Append(string.Join(",", thingLv)).Append(']');
            b.Append(",\"levels\":[").Append(string.Join(",", levels.Select(l => $"[{(int)l.lo},{(int)l.hi}]"))).Append(']');
        }
        b.Append('}');
        string json = b.ToString();
        if (log) Log.Info($"area map {fld} rev {rev}: {json.Length} bytes, {things}");
        FeedDump.Write($"map-{fld}.json", json);
        try { ff9_companion_map_set(json); } catch (Exception e) { Log.Once("areamapset", "area map: " + e.Message); }
    }

    // the camera's heading: its matrix's third row, (x, z), from +z clockwise
    static void View(object? fm, int camIdx) {
        yawDeg = 0;
        try {
            if (Get(Get(fm, "scene"), "cameraList") is IList cams && camIdx >= 0 && camIdx < cams.Count && Get(cams[camIdx], "r") is short[,] r) {
                double yaw = Math.Atan2(r[2, 0], r[2, 2]);
                if (r[2, 0] != 0 || r[2, 2] != 0) yawDeg = (float)(yaw * 180 / Math.PI);
                if (log) Log.Info($"area map camera {camIdx}: r2 {r[2, 0]} {r[2, 1]} {r[2, 2]} r0 {r[0, 0]} {r[0, 2]} -> {yawDeg:0}");
            }
        } catch (Exception e) { Log.Once("areamapcam", "area map camera: " + e.Message); }
        double a = yawDeg * Math.PI / 180;
        cs = (float)Math.Cos(a); sn = (float)Math.Sin(a);
    }

    // a point turned so the camera looks up the map
    static void XZ(StringBuilder b, float x, float z) =>
        b.Append((int)(x * cs - z * sn)).Append(',').Append((int)(x * sn + z * cs));

    static short[] C(object? vec) => Get(vec, "coord") as short[] ?? new short[3];

    // ---- levels (FF7Recomp 2.0.62's): the walkmesh in pieces that no walk joins (only a script: a ladder,
    // a jump, a lift). Each piece is a level, with its heights; the map draws the player's, the rest faint.
    sealed class Tri { public readonly float[] x = new float[3], y = new float[3], z = new float[3]; public int level; }
    static readonly List<Tri> tris = new();
    static readonly List<(float lo, float hi)> levels = new();

    // the level of a place: the piece under it (the nearest in height when there are several, -1 when
    // nobody can tell: a region has no height); off the floor, the nearest piece
    static int LevelAt(float x, float z, float? y) {
        if (levels.Count < 2) return levels.Count - 1;
        int best = -1, near = -1; float bestD = float.MaxValue, nearD = float.MaxValue; bool split = false;
        foreach (var t in tris) {
            float d0 = (t.x[1] - t.x[0]) * (z - t.z[0]) - (t.z[1] - t.z[0]) * (x - t.x[0]);
            float d1 = (t.x[2] - t.x[1]) * (z - t.z[1]) - (t.z[2] - t.z[1]) * (x - t.x[1]);
            float d2 = (t.x[0] - t.x[2]) * (z - t.z[2]) - (t.z[0] - t.z[2]) * (x - t.x[2]);
            bool inside = (d0 >= 0 && d1 >= 0 && d2 >= 0) || (d0 <= 0 && d1 <= 0 && d2 <= 0);
            float cy = (t.y[0] + t.y[1] + t.y[2]) / 3;
            if (inside) {
                float d = y.HasValue ? Math.Abs(cy - y.Value) : 0;
                if (best >= 0 && t.level != best && !y.HasValue) split = true;
                if (d < bestD) { bestD = d; best = t.level; }
            } else {
                float cx = (t.x[0] + t.x[1] + t.x[2]) / 3 - x, cz = (t.z[0] + t.z[1] + t.z[2]) / 3 - z, dy = y.HasValue ? cy - y.Value : 0;
                float d = cx * cx + cz * cz + dy * dy * 4;
                if (d < nearD) { nearD = d; near = t.level; }
            }
        }
        return split ? -1 : best >= 0 ? best : y.HasValue ? near : -1;
    }

    // the walkmesh: every triangle of every floor, in field units
    static string Floor(object bgi) {
        var b = new StringBuilder(16384);
        var o = C(Get(bgi, "orgPos"));
        var tris = Get(bgi, "triList") as IList; var verts = Get(bgi, "vertexList") as IList;
        if (tris == null || verts == null || Get(bgi, "floorList") is not IList floors) return "";
        int n = 0;
        AreaMap.tris.Clear(); levels.Clear(); floorLv.Clear();
        var at = new Dictionary<int, int>();             // the game's triangle -> ours
        var parent = new List<int>();
        int Root(int i) { while (parent[i] != i) i = parent[i] = parent[parent[i]]; return i; }
        foreach (var f in floors) {
            var fo = C(Get(f, "orgPos"));
            if (Get(f, "triNdxList") is not IList idx) continue;
            foreach (var ti in idx) {
                int t = Convert.ToInt32(ti);
                if (t < 0 || t >= tris.Count || Get(tris[t], "vertexNdx") is not short[] vn || at.ContainsKey(t)) continue;
                var tr = new Tri();
                b.Append(n++ > 0 ? ",[0,0" : "[0,0");
                for (int k = 0; k < 3; k++) {
                    var v = C(verts[vn[k]]);
                    tr.x[k] = v[0] + fo[0] + o[0]; tr.y[k] = -(v[1] + fo[1] + o[1]); tr.z[k] = v[2] + fo[2] + o[2];   // y up
                    b.Append(','); XZ(b, tr.x[k], tr.z[k]);
                }
                b.Append(']');
                at[t] = AreaMap.tris.Count; AreaMap.tris.Add(tr); parent.Add(parent.Count);
            }
        }
        // the pieces: triangles that are each other's neighbours (walking from one to the other) are one
        foreach (var (t, i) in at)
            if (Get(tris[t], "neighborNdx") is short[] nb)
                foreach (short m in nb) if (m >= 0 && at.TryGetValue(m, out int j)) { int a = Root(i), c = Root(j); if (a != c) parent[a] = c; }
        // a scrap of a few triangles (a step, a platform for a scene) is no level of its own: it goes with
        // the nearest larger piece
        var size = new Dictionary<int, int>();
        for (int i = 0; i < AreaMap.tris.Count; i++) { int r = Root(i); size[r] = size.TryGetValue(r, out int z) ? z + 1 : 1; }
        float Cx(int i) => (AreaMap.tris[i].x[0] + AreaMap.tris[i].x[1] + AreaMap.tris[i].x[2]) / 3;
        float Cz(int i) => (AreaMap.tris[i].z[0] + AreaMap.tris[i].z[1] + AreaMap.tris[i].z[2]) / 3;
        var big = new List<int>();
        for (int i = 0; i < AreaMap.tris.Count; i++) if (size[Root(i)] >= 6) big.Add(i);
        var home = new int[AreaMap.tris.Count];
        for (int i = 0; i < AreaMap.tris.Count; i++) {
            home[i] = Root(i);
            if (size[home[i]] >= 6 || big.Count == 0) continue;
            float best = float.MaxValue;
            foreach (int j in big) { float dx = Cx(j) - Cx(i), dz = Cz(j) - Cz(i), d = dx * dx + dz * dz; if (d < best) { best = d; home[i] = Root(j); } }
        }
        var num = new Dictionary<int, int>();
        for (int i = 0; i < AreaMap.tris.Count; i++) {
            int r = home[i];
            if (!num.TryGetValue(r, out int lv)) { num[r] = lv = levels.Count; levels.Add((float.MaxValue, float.MinValue)); }
            var tr = AreaMap.tris[i]; tr.level = lv;
            levels[lv] = (Math.Min(levels[lv].lo, tr.y.Min()), Math.Max(levels[lv].hi, tr.y.Max()));
            floorLv.Add(lv);
        }
        if (log) Log.Info($"area map floor: {n} triangles, {levels.Count} levels: {string.Join(" ", levels.Select(l => $"{l.lo:0}..{l.hi:0}"))}");
        return b.ToString();
    }

    static readonly List<int> floorLv = new(), thingLv = new();
    static IDictionary? geo;
    static readonly Dictionary<int, int> kindOfModel = new();
    // 6 treasure chest, 7 a moogle (they save the game), 0 anyone else
    static int Kind(object ob) {
        int m = (int)L(Get(ob, "model"));
        if (kindOfModel.TryGetValue(m, out int k)) return k;
        geo ??= Get(Get(Companion.T("FF9BattleDB"), "GEO"), "_fwdDictionary") as IDictionary;
        string name = geo != null && geo.Contains(m) ? geo[m] as string ?? "" : "";
        k = name.Contains("MOG") ? 7 : name.Contains("TBX") || name.Contains("TRBOX") || name.Contains("CHEST") ? 6 : 0;
        if (log) Log.Info($"area map model {m} {name} -> {k}");
        return kindOfModel[m] = k;
    }

    sealed class What {
        public int jump = -1, item = -1;    // the field it jumps to, the item it gives
        public bool icon, at, find;         // shows ! or ? (FICON), has a place of its own, is a hidden find
        public int x, z;                    // that place, field units
        public readonly List<int> taken = new();   // the treasure bits of gEventGlobal it sets
        public byte[] c = Array.Empty<byte>();
        // each place that moves the story on (sets the ScenarioCounter, to: the constant, -1 another expression) inside at
        // least one test of it: the tests around it, as (expression start, runs when true)
        public readonly List<(int to, List<(int at, bool when)> tests)> story = new();
    }
    static readonly Dictionary<byte[], What> code = new(ReferenceEqualityComparer.Instance);

    // bytes at a place in a script; -1 is any byte
    static bool Is(byte[] c, int i, params int[] p) {
        if (i < 0 || i + p.Length > c.Length) return false;
        for (int k = 0; k < p.Length; k++) if (p[k] >= 0 && c[i + k] != p[k]) return false;
        return true;
    }
    static int S16(byte[] c, int i) => (short)(c[i] | c[i + 1] << 8);

    // what an object's piece of the script does: the field it jumps to (MAPJUMP 0x2B, a constant
    // field number), the item it gives (ITEMADD 0x48, a constant item and count), the bubble over the
    // player's head (FICON 0x68: 0 is ?, 1 is !). The bits 7168 to 7807 of gEventGlobal are the treasures
    // taken: "set G1[bit] = 1" in an object that gives something names its own.
    // A find with no region is a loop that measures how far the player (object 250) is from a constant
    // place. All 204 hidden ones are one macro: place x, place z, taken, item (29999: there is nothing).
    static What Code(byte[] c) {
        if (code.TryGetValue(c, out var r)) return r;
        r = new What();
        bool gives = false, px = false, pz = false;
        for (int i = 0; i + 2 < c.Length; i++) {
            if (Is(c, i, 0x2B, 0, -1, -1) && r.jump < 0) {
                int f = c[i + 2] | c[i + 3] << 8;
                if (f > 0 && f < 4000 && f != 70) r.jump = f;
            } else if (Is(c, i, 0x48, 0, -1, -1, -1)) {
                int it = c[i + 2] | c[i + 3] << 8, cnt = c[i + 4];
                if (it < 1024 && cnt is > 0 and < 100) { gives = true; if (r.item < 0 && it < 512) r.item = it; }
            } else if (c[i] == 0x68 && c[i + 1] == 0 && c[i + 2] < 2) r.icon = true;
            else if (Is(c, i, 0x05, 0xE4, -1, -1, 0x7D, 1, 0, 0x2C, 0x7F)) {
                int bit = c[i + 2] | c[i + 3] << 8;
                if (bit is >= 7168 and < 7808 && !r.taken.Contains(bit)) r.taken.Add(bit);
            } else if (!px && Is(c, i, 0x78, 250, 0, 0x7D, -1, -1, 0x15)) { px = true; if (!r.find) r.x = S16(c, i + 4); }
            else if (!pz && Is(c, i, 0x78, 250, 2, 0x7D, -1, -1, 0x15)) { pz = true; if (!r.find) r.z = S16(c, i + 4); }
            else if (!r.find && Is(c, i, 0x05, 0xD8, 0xDC, 0x7D, -1, -1, 0x2C, 0x7F, 0x05, 0xD8, 0xDE, 0x7D, -1, -1, 0x2C, 0x7F, 0x05, 0xD4, 0xE2, 0xE4, -1, -1, 0x2C, 0x7F, 0x05, 0xD8, 0xE0, 0x7D)) {
                r.find = r.at = true; r.x = S16(c, i + 4); r.z = S16(c, i + 12);
                r.taken.Clear(); r.taken.Add(c[i + 20] | c[i + 21] << 8);
                break;
            }
        }
        if (px && pz) r.at = true;
        if (!gives && !r.find) r.taken.Clear();
        r.c = c;
        Story(c, r.story);
        if (code.Count > 2000) code.Clear();
        return code[c] = r;
    }

    // ---- where the story goes on (kind 13, as FF7Recomp 2.0.65): the script's own tests, on the live variables.
    // An expression is 0x05, reverse Polish tokens, 0x7F: variables 0xC0 | type << 2 | source (0x20: a two-byte
    // index), 0x7D a short, 0x7E an int, 0x78 an object's field (two bytes), 0x79 / 0x7A a system value (one byte),
    // the rest operators (EBin.op_binary). Opcode 2 after it jumps when it is false (an if), 3 when it is true; the
    // short that follows counts from after itself. The ScenarioCounter is the global UInt16 0 (0xDC 0) or Int16 0
    // (0xD8 0). A place that sets it, inside an if that tests it, is a scene of the story.
    static int ExprEnd(byte[] c, int i, out bool sc, out bool setsSc) {
        sc = setsSc = false;
        if (i >= c.Length || c[i] != 0x05) return -1;
        int k = i + 1, n = 0, last = -1;
        bool first = true, firstSc = false;
        while (k < c.Length && n++ < 64) {
            int t = c[k];
            if (t == 0x7F) { if (firstSc && last is >= 44 and <= 69) setsSc = true; return k + 1; }
            if (t >= 0xC0) {
                if (t == 0xD3) return -1;     // Memoria's own
                int idx = c.Length > k + 1 ? c[k + 1] : -1;
                if ((t & 0x20) != 0) { if (k + 2 >= c.Length) return -1; idx |= c[k + 2] << 8; }
                bool isSc = idx == 0 && (t == 0xDC || t == 0xD8);
                if (isSc) sc = true;
                if (first) firstSc = isSc;
                k += (t & 0x20) != 0 ? 3 : 2;
            } else if (t == 0x7D) k += 3;
            else if (t == 0x7E) k += 5;
            else if (t == 0x78) k += 3;
            else if (t is 0x79 or 0x7A) k += 2;
            else if (t < 0x78) { last = t; k++; }
            else return -1;
            first = false;
        }
        return -1;
    }

    // Only what the player sets off: a region's walk-in or [OK] function (entry type 1, tags 2, 3) or a character's
    // talk function (type 2, tag 3). An entry: type, function count, then (tag, offset from byte 2) pairs. A field's own
    // code and its characters' loops move the story too, but as scenes it plays by itself (17 places in the game
    // are left, see docs/NOTES.md).
    static void Story(byte[] c, List<(int to, List<(int at, bool when)> tests)> story) {
        if (c.Length < 6 || c[0] is not (1 or 2) || 2 + c[1] * 4 > c.Length) return;
        var fns = new List<(int tag, int at)>();
        for (int f = 0; f < c[1]; f++) fns.Add((c[2 + f * 4] | c[3 + f * 4] << 8, 2 + (c[4 + f * 4] | c[5 + f * 4] << 8)));
        fns.Sort((a, b) => a.at.CompareTo(b.at));
        bool Ours(int pos) {
            int tag = -1;
            foreach (var (t, at) in fns) if (at <= pos) tag = t;
            return c[0] == 1 ? tag is 2 or 3 : tag == 3;
        }
        var ifs = new List<(int at, int from, int to, bool when, bool sc)>();
        var sets = new List<int>();
        for (int i = 0; i + 1 < c.Length; i++) {
            if (c[i] != 0x05) continue;
            int e = ExprEnd(c, i, out bool sc, out bool setsSc);
            if (e < 0) continue;
            if (setsSc) sets.Add(i);
            else if (e + 2 < c.Length && (c[e] == 2 || c[e] == 3)) {
                int to = e + 3 + S16(c, e + 1);
                if (to > e + 3 && to <= c.Length) ifs.Add((i, e + 3, to, c[e] == 2, sc));
            }
        }
        foreach (int s in sets) {
            if (!Ours(s)) continue;
            var around = ifs.Where(f => f.from <= s && s < f.to).ToList();
            if (!around.Any(f => f.sc)) continue;
            // a key held (B_KEYON 79, B_KEYOFF … B_KEY2 88-92): 41 such places put the story back, debug left-overs
            if (around.Any(f => { int e = ExprEnd(c, f.at, out _, out _); for (int k = f.at + 1; k < e - 1; k++) if (c[k] is 79 or >= 88 and <= 92) return true; return false; })) continue;
            int to = c[s + 3] == 0x7D && c[s + 6] is >= 44 and <= 46 ? (ushort)S16(c, s + 4) : -1;
            story.Add((to, around.Select(f => (f.at, f.when)).ToList()));
        }
    }

    // a variable's value: global or map variables only (null: something else)
    static long? Var(int t, int idx, byte[]? g, byte[]? m) {
        int src = t & 3, type = t >> 2 & 7;
        byte[]? b = src == 0 ? g : src == 1 ? m : null;
        if (b == null) return null;
        if (type <= 1) return idx >> 3 < b.Length ? b[idx >> 3] >> (idx & 7) & 1 : null;
        int size = type <= 3 ? 3 : type <= 5 ? 1 : 2;
        if (idx + size > b.Length) return null;
        long v = b[idx] | (size > 1 ? b[idx + 1] << 8 : 0) | (size > 2 ? b[idx + 2] << 16 : 0);
        if (type == 4) v = (sbyte)v; else if (type == 6) v = (short)v; else if (type == 2 && (v & 0x800000) != 0) v -= 0x1000000;
        return v;
    }

    // the expression at i, on the live variables (null: it asks something this can't know)
    static long? Eval(byte[] c, int i, byte[]? g, byte[]? m) {
        var st = new Stack<long?>();
        int k = i + 1;
        while (k < c.Length) {
            int t = c[k];
            if (t == 0x7F) return st.Count == 1 ? st.Pop() : null;
            if (t >= 0xC0) {
                int idx = c[k + 1]; if ((t & 0x20) != 0) idx |= c[k + 2] << 8;
                st.Push(Var(t, idx, g, m)); k += (t & 0x20) != 0 ? 3 : 2; continue;
            }
            if (t == 0x7D) { st.Push(S16(c, k + 1)); k += 3; continue; }
            if (t == 0x7E) { st.Push(BitConverter.ToInt32(c, k + 1) & 0x3FFFFFF); k += 5; continue; }
            if (t is 0x78 or 0x79 or 0x7A) return null;
            k++;
            if (t is 12 or 13 or 14 or 16 or >= 70 and <= 73) {
                if (st.Count < 1) return null;
                long? a = st.Pop();
                st.Push(a == null ? null : t switch { 13 => -a, 14 => a == 0 ? 1 : 0, 16 => ~a, 70 => (sbyte)a, 71 => (byte)a, 72 => (short)a, 73 => (ushort)a, _ => a });
            } else if (t is >= 17 and <= 40) {
                if (st.Count < 2) return null;
                long? b = st.Pop(), a = st.Pop();
                if (a == null || b == null) { st.Push(null); continue; }
                long x = a.Value, y = b.Value;
                st.Push(t switch {
                    17 => x * y, 18 => y == 0 ? 0 : x / y, 19 => y == 0 ? 0 : x % y, 20 => x + y, 21 => x - y, 22 => x << (int)y, 23 => x >> (int)y,
                    24 or 28 => x < y ? 1 : 0, 25 or 29 => x > y ? 1 : 0, 26 or 30 => x <= y ? 1 : 0, 27 or 31 => x >= y ? 1 : 0,
                    32 or 34 => x == y ? 1 : 0, 33 or 35 => x != y ? 1 : 0, 36 => x & y, 37 => x ^ y, 38 => x | y,
                    39 => x != 0 && y != 0 ? 1 : 0, _ => x != 0 || y != 0 ? 1 : 0 });
            } else return null;
        }
        return null;
    }

    // a scene waits here now: one of its places has every test around it passing (a test this can't read counts
    // as passing, but at least one test of the ScenarioCounter has to be read and pass)
    static bool Waits(What w, byte[]? g, byte[]? m) {
        int sc = g != null && g.Length > 1 ? g[0] | g[1] << 8 : -1;
        foreach (var (to, tests) in w.story) {
            if (to >= 0 && to <= sc) continue;        // on, not back
            bool ok = true, read = false;
            foreach (var (at, when) in tests) {
                long? v = Eval(w.c, at, g, m);
                if (v == null) continue;
                read = true;
                if ((v != 0) != when) { ok = false; break; }
            }
            if (ok && read) return true;
        }
        return false;
    }

    // everything it gives has been taken (false when its script keeps no such bit)
    static bool Taken(What w, byte[]? g) {
        if (g == null || w.taken.Count == 0) return false;
        foreach (int bit in w.taken) if (bit >> 3 >= g.Length || (g[bit >> 3] >> (bit & 7) & 1) == 0) return false;
        return true;
    }

    static string ItemLabel(int it) {
        try {
            if (it < 256) return Companion.ItemName(Enum.ToObject(Companion.T("Memoria.Data.RegularItem")!, it));
            return Companion.Clean(Companion.Call(Companion.TextTool, "CardName", Enum.ToObject(Companion.T("Memoria.Data.TetraMasterCardId")!, it - 256)) as string);
        } catch { return ""; }
    }

    // exits, chests, items, moogles, hidden finds and what else can be looked at: the field's objects now
    static string Things(object? ee) {
        var b = new StringBuilder(1024);
        int n = 0;
        thingLv.Clear();
        int lvNow = -1;
        void Add(int kind, int x, int z, int w, int d, string label) {
            thingLv.Add(lvNow);
            b.Append(n++ > 0 ? ",[" : "[").Append(kind).Append(",0,").Append(x).Append(',').Append(z).Append(',').Append(w).Append(',').Append(d);
            if (label.Length > 0) { b.Append(','); Companion.Str(b, label); }
            b.Append(']');
        }
        var me = Companion.CallOn(ee, "GetControlChar");
        var g = Get(Get(typeof(FF9StateSystem), "EventState"), "gEventGlobal") as byte[];
        var mv = Get(Get(ee, "_context"), "mapvar") as byte[];
        var looks = new List<(int x, int z, int n)>();
        // several regions around one thing (the Cargo Room's table has four) are one dot
        void Look(int x, int z) {
            for (int i = 0; i < looks.Count; i++) {
                var (lx, lz, ln) = looks[i];
                long dx = lx / ln - x, dz = lz / ln - z;
                if (dx * dx + dz * dz < 350 * 350) { looks[i] = (lx + x, lz + z, ln + 1); return; }
            }
            looks.Add((x, z, 1));
        }
        int TX(float x, float z) => (int)(x * cs - z * sn);
        int TZ(float x, float z) => (int)(x * sn + z * cs);
        for (var l = Get(Get(ee, "_context"), "activeObj"); l != null; l = Get(l, "next")) {
            var ob = Get(l, "obj");
            if (ob == null || ReferenceEquals(ob, me) || Get(ob, "ebData") is not byte[] c) continue;
            var w = Code(c);
            int jump = w.jump, item = w.item;
            bool taken = Taken(w, g);
            long cid = L(Get(ob, "cid"));
            if (cid == 3 && (jump >= 0 || w.icon && !taken) && Get(ob, "q") is Array q && q.Length > 0) {
                int count = Math.Min(q.Length, Math.Max(1, (int)L(Get(ob, "n"))));
                int x0 = int.MaxValue, z0 = int.MaxValue, x1 = int.MinValue, z1 = int.MinValue;
                for (int i = 0; i < count; i++) {
                    float qx = L(Get(q.GetValue(i), "x")), qz = L(Get(q.GetValue(i), "z"));
                    int x = (int)(qx * cs - qz * sn), z = (int)(qx * sn + qz * cs);
                    x0 = Math.Min(x0, x); x1 = Math.Max(x1, x); z0 = Math.Min(z0, z); z1 = Math.Max(z1, z);
                }
                float sx = 0, sz = 0;
                for (int i = 0; i < count; i++) { sx += L(Get(q.GetValue(i), "x")); sz += L(Get(q.GetValue(i), "z")); }
                lvNow = LevelAt(sx / count, sz / count, null);
                if (w.story.Count > 0 && Waits(w, g, mv)) Add(13, (x0 + x1) / 2, (z0 + z1) / 2, 0, 0, "");
                if (jump >= 0) Add(4, x0, z0, x1 - x0, z1 - z0, Where(jump));
                else if (item >= 0 || w.taken.Count > 0) Add(8, (x0 + x1) / 2, (z0 + z1) / 2, 0, 0, "");
                else Look((x0 + x1) / 2, (z0 + z1) / 2);
            } else if (cid == 4 && Get(ob, "pos") is float[] p && p.Length > 2) {
                int kind = Kind(ob);
                int x = TX(p[0], p[2]), z = TZ(p[0], p[2]);
                lvNow = LevelAt(p[0], p[2], -p[1]);
                if (w.story.Count > 0 && Waits(w, g, mv)) Add(13, x, z, 0, 0, "");
                if (kind == 7) Add(7, x, z, 0, 0, "");
                else if (kind == 6) Add(6, x, z, taken ? 1 : 0, 0, "");   // a mark only, not what it is
                else if (item >= 0 && !taken) Add(5, x, z, 0, 0, "");
            } else if (cid != 3 && cid != 4 && w.icon && w.at && !taken) {
                int x = TX(w.x, w.z), z = TZ(w.x, w.z);
                lvNow = LevelAt(w.x, w.z, null);
                if (w.find || item >= 0) Add(8, x, z, 0, 0, ""); else Look(x, z);
            }
            if (log && logObjs && w.story.Count > 0) Log.Info($"area map story uid {L(Get(ob, "uid"))} cid {cid} sc {(g != null && g.Length > 1 ? g[0] | g[1] << 8 : -1)} places {w.story.Count} waits {Waits(w, g, mv)}: " + string.Join(" | ", w.story.Select(t => t.to + ": " + string.Join(" & ", t.tests.Select(f => (f.when ? "" : "!") + "[" + Convert.ToHexString(w.c, f.at, Math.Min(16, ExprEnd(w.c, f.at, out _, out _) - f.at)) + "]=" + Eval(w.c, f.at, g, mv))))));
            if (log && logObjs && (jump >= 0 || item >= 0 || w.icon)) Log.Info($"area map obj uid {L(Get(ob, "uid"))} cid {cid} model {L(Get(ob, "model"))} jump {jump} item {item} icon {w.icon} find {w.find} at {w.x},{w.z} bits {string.Join("/", w.taken)} taken {taken}");
        }
        lvNow = -1;
        foreach (var (x, z, c) in looks) Add(9, x / c, z / c, 0, 0, "");
        logObjs = false;
        return b.ToString();
    }
    static bool logObjs;

    static string Name(int f) => Companion.Clean(Companion.Call(Companion.TextTool, "LocationName", f) as string);

    // where an exit leads: "Alexandria/Pub" from Alexandria/Main Street is "Pub"
    static string Where(int to) {
        string d = Name(to), here = Name(field);
        int i = d.IndexOf('/'), j = here.IndexOf('/');
        return i > 0 && j > 0 && d.Substring(0, i) == here.Substring(0, j) ? d.Substring(i + 1).Trim() : d;
    }
}
