// The second screen's area map (CompanionView, Map tab in a field): built on the device from the
// field the party is in, never shipped. Shared with FF7/FF8 Recomp and PSXRecomp's room maps:
//   geometry (only when "rev" changes, ff9_companion_map_set):
//     {rev, id, name, s:[[kind, corner, v..., label?]...]}
//     kind 0 floor (x,z pairs: the walkmesh's triangles), 4 exit (x,z,w,d box, label = where it leads),
//     5 item lying in the field (x,z,0,0), 6 treasure chest, 7 save point (a moogle): marks only, unnamed
//   live, in the panels' state every 0.1 s: "map":{rev, id, p:[x,z,deg], a:[[x,z]...]}
//     deg: facing, 0 = +z, clockwise; a: the other people in the field
// The map is turned so that up is where the field's camera looks (its matrix's third row): up on the
// map is up on the screen. Field units (the walkmesh's: BGI vertices + floor origin + BGI origin, the actors' pos[0], pos[2]).
// The exits are the script's regions (QUAD objects) whose code jumps to another field (MAPJUMP);
// items are objects whose code adds one (ITEMADD); chests and moogles by their model's name.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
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
        b.Append("]}");
        string json = b.ToString();
        if (log) Log.Info($"area map {fld} rev {rev}: {json.Length} bytes, {things}");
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

    // the walkmesh: every triangle of every floor, in field units
    static string Floor(object bgi) {
        var b = new StringBuilder(16384);
        var o = C(Get(bgi, "orgPos"));
        var tris = Get(bgi, "triList") as IList; var verts = Get(bgi, "vertexList") as IList;
        if (tris == null || verts == null || Get(bgi, "floorList") is not IList floors) return "";
        int n = 0;
        foreach (var f in floors) {
            var fo = C(Get(f, "orgPos"));
            if (Get(f, "triNdxList") is not IList idx) continue;
            foreach (var ti in idx) {
                int t = Convert.ToInt32(ti);
                if (t < 0 || t >= tris.Count || Get(tris[t], "vertexNdx") is not short[] vn) continue;
                b.Append(n++ > 0 ? ",[0,0" : "[0,0");
                for (int k = 0; k < 3; k++) {
                    var v = C(verts[vn[k]]);
                    b.Append(','); XZ(b, v[0] + fo[0] + o[0], v[2] + fo[2] + o[2]);
                }
                b.Append(']');
            }
        }
        if (log) Log.Info($"area map floor: {n} triangles");
        return b.ToString();
    }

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

    static readonly Dictionary<byte[], (int jump, int item)> code = new(ReferenceEqualityComparer.Instance);
    // what an object's piece of the script does: the field it jumps to (MAPJUMP 0x2B, a constant
    // field number), the item it gives (ITEMADD 0x48, a constant item and count)
    static (int jump, int item) Code(byte[] c) {
        if (code.TryGetValue(c, out var r)) return r;
        int jump = -1, item = -1;
        for (int i = 0; i + 4 < c.Length; i++) {
            if (c[i] == 0x2B && c[i + 1] == 0 && jump < 0) {
                int f = c[i + 2] | c[i + 3] << 8;
                if (f > 0 && f < 4000 && f != 70) jump = f;
            } else if (c[i] == 0x48 && c[i + 1] == 0 && item < 0 && i + 4 < c.Length) {
                int it = c[i + 2] | c[i + 3] << 8, cnt = c[i + 4];
                if (it < 512 && cnt is > 0 and < 100) item = it;
            }
        }
        if (code.Count > 2000) code.Clear();
        return code[c] = (jump, item);
    }

    static string ItemLabel(int it) {
        try {
            if (it < 256) return Companion.ItemName(Enum.ToObject(Companion.T("Memoria.Data.RegularItem")!, it));
            return Companion.Clean(Companion.Call(Companion.TextTool, "CardName", Enum.ToObject(Companion.T("Memoria.Data.TetraMasterCardId")!, it - 256)) as string);
        } catch { return ""; }
    }

    // exits, chests, items and moogles: what the field's objects are now
    static string Things(object? ee) {
        var b = new StringBuilder(1024);
        int n = 0;
        void Add(int kind, int x, int z, int w, int d, string label) {
            b.Append(n++ > 0 ? ",[" : "[").Append(kind).Append(",0,").Append(x).Append(',').Append(z).Append(',').Append(w).Append(',').Append(d);
            if (label.Length > 0) { b.Append(','); Companion.Str(b, label); }
            b.Append(']');
        }
        var me = Companion.CallOn(ee, "GetControlChar");
        for (var l = Get(Get(ee, "_context"), "activeObj"); l != null; l = Get(l, "next")) {
            var ob = Get(l, "obj");
            if (ob == null || ReferenceEquals(ob, me) || Get(ob, "ebData") is not byte[] c) continue;
            var (jump, item) = Code(c);
            long cid = L(Get(ob, "cid"));
            if (cid == 3 && jump >= 0 && Get(ob, "q") is Array q && q.Length > 0) {
                int count = Math.Min(q.Length, Math.Max(1, (int)L(Get(ob, "n"))));
                int x0 = int.MaxValue, z0 = int.MaxValue, x1 = int.MinValue, z1 = int.MinValue;
                for (int i = 0; i < count; i++) {
                    float qx = L(Get(q.GetValue(i), "x")), qz = L(Get(q.GetValue(i), "z"));
                    int x = (int)(qx * cs - qz * sn), z = (int)(qx * sn + qz * cs);
                    x0 = Math.Min(x0, x); x1 = Math.Max(x1, x); z0 = Math.Min(z0, z); z1 = Math.Max(z1, z);
                }
                Add(4, x0, z0, x1 - x0, z1 - z0, Where(jump));
            } else if (cid == 4 && Get(ob, "pos") is float[] p && p.Length > 2) {
                int kind = Kind(ob);
                int x = (int)(p[0] * cs - p[2] * sn), z = (int)(p[0] * sn + p[2] * cs);
                if (kind == 7) Add(7, x, z, 0, 0, "");
                else if (kind == 6 || item >= 0) Add(kind == 6 ? 6 : 5, x, z, 0, 0, "");   // a mark only, not what it is
            }
            if (log && logObjs && (jump >= 0 || item >= 0)) Log.Info($"area map obj uid {L(Get(ob, "uid"))} cid {cid} model {L(Get(ob, "model"))} jump {jump} item {item}");
        }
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
