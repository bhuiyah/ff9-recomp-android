// The second screen's area map (CompanionView, Map tab in a field): built on the device from the
// field the party is in, never shipped. Shared with FF7/FF8 Recomp and PSXRecomp's room maps:
//   geometry (only when "rev" changes, ff9_companion_map_set):
//     {rev, id, name, s:[[kind, corner, v..., label?]...]}
//     kind 0 floor (x,z pairs: the walkmesh's triangles), 4 exit (x,z,w,d box, label = where it leads),
//     5 item lying in the field (x,z,0,0), 6 treasure chest (w = 1: opened), 7 save point (a moogle),
//     8 a hidden find not taken yet, 9 something else that shows ! or ?: marks only, unnamed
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
    internal static void Live(StringBuilder b, object? ff9, int mode) {
        int fld = (int)L(Get(ff9, "fldMapNo"));
        b.Append(",\"map\":{");
        try {
            var ee = Companion.Singleton("EventEngine");
            var fm = Get(ee, "fieldmap");
            var bgi = Get(fm, "bgi");
            bool inField = mode is 1 or 5 && bgi != null;
            if (inField) {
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
        if (code.Count > 2000) code.Clear();
        return code[c] = r;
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
                if (jump >= 0) Add(4, x0, z0, x1 - x0, z1 - z0, Where(jump));
                else if (item >= 0 || w.taken.Count > 0) Add(8, (x0 + x1) / 2, (z0 + z1) / 2, 0, 0, "");
                else Look((x0 + x1) / 2, (z0 + z1) / 2);
            } else if (cid == 4 && Get(ob, "pos") is float[] p && p.Length > 2) {
                int kind = Kind(ob);
                int x = TX(p[0], p[2]), z = TZ(p[0], p[2]);
                lvNow = LevelAt(p[0], p[2], -p[1]);
                if (kind == 7) Add(7, x, z, 0, 0, "");
                else if (kind == 6) Add(6, x, z, taken ? 1 : 0, 0, "");   // a mark only, not what it is
                else if (item >= 0 && !taken) Add(5, x, z, 0, 0, "");
            } else if (cid != 3 && cid != 4 && w.icon && w.at && !taken) {
                int x = TX(w.x, w.z), z = TZ(w.x, w.z);
                lvNow = LevelAt(w.x, w.z, null);
                if (w.find || item >= 0) Add(8, x, z, 0, 0, ""); else Look(x, z);
            }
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
