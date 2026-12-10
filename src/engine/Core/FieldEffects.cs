// The field's small effects (flames, smoke: Memoria's FieldSPSSystem), hung on a bone of an object.
// GitHub #78: on the stage in Alexandria the flame hangs on Garnet's burning hood. The hood flies off the
// screen and its script deletes it, but never switches the flame off; the hood is back in its first pose for
// the frame before it goes (EventEngine.AnimStop), so the flame stayed beside Garnet until the next field.
// An effect whose object is destroyed goes out here. The only other fields that delete an object with an
// effect on it (shrine_es_sel_2, alex4_ac_sai_d, suna_sp_kkr_0, choco_ch_pds_1) switch it off themselves first.
using System;
using System.Collections;
using System.Collections.Generic;
using System.Reflection;
using UnityEngine;

namespace FF9Engine.Core;

public static class FieldEffects {
    // FF9_TRACE_SPS=1 (tests): the effects that are on, as they change: what they hang on and where they are
    static readonly bool trace = Environment.GetEnvironmentVariable("FF9_TRACE_SPS") != null;
    const BindingFlags F = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static;
    static readonly Dictionary<int, string> last = new();
    /// Set when a GameObject is destroyed: the effects are looked at only then.
    public static bool ObjectGone;

    static IList? Effects() {
        var ee = typeof(PersistenSingleton<>).MakeGenericType(typeof(FF9StateSystem).Assembly.GetType("EventEngine")!).GetProperty("Instance")!.GetValue(null);
        var sys = ee?.GetType().GetField("fieldSps", F)?.GetValue(ee);
        if (sys is not UnityEngine.Object o || o == null) return null;
        var util = sys.GetType().GetField("Utility", F)?.GetValue(sys);
        return util?.GetType().GetField("SpsList", F)?.GetValue(util) as IList;
    }

    static object? Get(object on, string name) => on.GetType().GetField(name, F)?.GetValue(on);

    /// Before the frame is drawn.
    public static void Tick() {
        if (!ObjectGone && !trace) return;
        if (Player.LastSceneLoaded != "FieldMap") { ObjectGone = false; return; }
        try {
            if (ObjectGone) {
                ObjectGone = false;
                if (Effects() is { } list)
                    foreach (var s in list) {
                        if (s is not UnityEngine.Object so || so == null) continue;
                        if (Get(s, "spsBin") == null || Get(s, "charTran") is not UnityEngine.Object hung || hung != null) continue;
                        Log.Info($"field effect {Get(s, "spsId")} out: its object is gone");
                        s.GetType().GetMethod("Unload", F, null, Type.EmptyTypes, null)?.Invoke(s, null);
                    }
            }
            if (trace) Trace();
        } catch (Exception e) { Log.Warn("field effects: " + (e.InnerException ?? e).Message); }
    }

    static void Trace() {
        if (Effects() is not { } list) return;
        for (int i = 0; i < list.Count; i++) {
            object s = list[i]!;
            string now = "off";
            if (Get(s, "spsBin") != null) {
                var ch = Get(s, "charTran") as Transform; var bone = Get(s, "boneTran") as Transform;
                string on = Get(s, "charTran") is null ? "nothing" : ch == null ? "a destroyed object" : ch.name;
                if (ch != null && ch.GetComponent<Animation>() is { } a && a != null)
                    foreach (AnimationState st in a) if (st.enabled) on += $" {st.name}@{st.time:0.00}/{st.length:0.00}";
                if (bone != null) on += $" bone {bone.position}";
                now = $"id {Get(s, "spsId")} attr {Get(s, "attr")} at {Get(s, "pos")} on {on} drawn {(Get(s, "meshRenderer") as Renderer)?.enabled}";
            }
            if (last.TryGetValue(i, out var was) ? was == now : now == "off") continue;
            last[i] = now;
            Log.Info($"sps {i} f{Clock.Frame}: {now}");
        }
    }
}
