// Resources.UnloadUnusedAssets (GitHub issue 16). FF9 calls it on every scene change
// (SceneDirector.ChangeScene) and leaves the rest to it: each field's background textures, meshes
// and materials are made at runtime and never destroyed. With it a stub, a field change kept about
// 40 MB (the Moguri Mod's backgrounds) and ~1100 meshes; after an hour the game had 1.6-2 GB and the
// GPU driver crashed in a draw.
//
// Unity's rule: an asset is unused when nothing reaches it from the scenes' objects or from
// scripts (statics, stacks). Here components and scripts hold assets through their managed
// objects (Mesh, Texture, Material, Sprite), and the registry holds every record. So: take each
// candidate out of the registry and drop its record's link to its managed object, let the GC run
// with a weak handle on that object, then put back the ones still reached and remove the rest. A
// material or sprite holds its textures in its record: for the GC they hang on its managed object
// instead (a ConditionalWeakTable), so one collection finds both. It took up to five, 0.4 s on a
// Helio G99, twice at each battle's start (GitHub #91). Copies of the
// game files' assets (Renderer.material's "(Instance)" materials, which hold each field model's
// 512x512 render texture) are NAsset records and count too.
// FF9_TEST_FIELDS (Core/TestLoad.cs) changes fields over and over and logs memory: 68 changes kept
// ~70 textures and ~2000 meshes, against 290 and 53000 (and climbing) before.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using FF9Engine.Gfx;
using UnityEngine;
using UObject = UnityEngine.Object;

namespace FF9Engine.Core;

public static class Unloader {
    static readonly bool off = Environment.GetEnvironmentVariable("FF9_TEST_NO_UNLOAD") != null;

    /// Made at runtime (not read from the game's files, which stay cached), not kept on purpose,
    /// and of a kind Unity unloads. Render textures too (each field model's 512x512 one piled up),
    /// but not temporary ones (RenderTexture.GetTemporary's pool) or the one being drawn into.
    static bool Candidate(NObject o) =>
        o.Managed != null && !o.IsAsset && !o.DontDestroy && (o.HideFlags & HideFlags.DontUnloadUnusedAsset) == 0 &&
        Kind(o is Assets.NAsset a ? a.Data : o);

    static bool Kind(object? o) => o switch {
        NRenderTexture rt => !rt.Temporary && rt != RenderTargets.Active,
        NTexture or NMesh or NMaterial or NSprite => true,
        _ => false,
    };

    // What a material's or sprite's record holds, off the record while the GC runs and back on after.
    static object? TakeHeld(NObject n) {
        switch (n is Assets.NAsset a ? a.Data : n) {
            case NMaterial m when m.Textures.Count > 0: { var t = m.Textures; m.Textures = new(); return t; }
            case NSprite { Texture: { } t } s: s.Texture = null; return t;
            default: return null;
        }
    }

    static void GiveBack(NObject n, object held) {
        switch (n is Assets.NAsset a ? a.Data : n) {
            case NMaterial m: m.Textures = (Dictionary<int, Texture?>)held; break;
            case NSprite s: s.Texture = (Texture2D)held; break;
        }
    }

    // Not inlined: no managed object may stay in Run's frame, which the GC scans.
    [MethodImpl(MethodImplOptions.NoInlining)]
    static List<(NObject n, GCHandle h)> HideAll(ConditionalWeakTable<UObject, object> held) {
        var list = new List<(NObject n, GCHandle h)>();
        foreach (var o in Registry.All)
            if (Candidate(o)) list.Add((o, default));
        for (int i = 0; i < list.Count; i++) {
            var n = list[i].n;
            var m = n.Managed!;
            list[i] = (n, GCHandle.Alloc(m, GCHandleType.Weak));
            if (TakeHeld(n) is { } t) held.Add(m, t);
            n.Managed = null;
            Registry.Hide(n);
        }
        return list;
    }

    /// Resources.UnloadUnusedAssets. The game asks for it as it opens the battle swirl's scene, while the field or
    /// world map is still there: nothing much is free yet (Unity's runs in the background, after the scene is
    /// gone), and SceneDirector.ChangeScene asks again as the swirl ends, so that one does it all (GitHub #91).
    public static void Asked() {
        if (Player.SwirlNext) { Clock.Resync(); return; }
        Run();
    }

    // FF9_TEST_UNLOAD_ROUNDS=3 (tests): as before 1.0.46, over and over with the finalizers run in between
    static readonly int rounds = int.TryParse(Environment.GetEnvironmentVariable("FF9_TEST_UNLOAD_ROUNDS"), out var v) ? v : 1;

    public static void Run() {
        if (off) return;
        for (int i = 1; i < rounds; i++) { Once(); GC.WaitForPendingFinalizers(); GC.Collect(); }
        Once();
    }

    static void Once() {
        var sw = Stopwatch.StartNew();
        int freed = 0;
        long texBytes = 0, gcMs;
        Registry.Hiding = true;
        try {
            Pipeline.ForgetDeadMaterials();
            var held = new ConditionalWeakTable<UObject, object>();
            var list = HideAll(held);
            long g0 = sw.ElapsedMilliseconds;
            if (list.Count > 0) GC.Collect();
            gcMs = sw.ElapsedMilliseconds - g0;
            foreach (var (n, h) in list) {
                var m = h.Target as UObject;
                h.Free();
                if (m is not null) {
                    n.Managed = m;
                    if (held.TryGetValue(m, out var t)) GiveBack(n, t);
                    Registry.Unhide(n);
                    continue;
                }
                freed++;
                Registry.MarkGone(n);
                if ((n is Assets.NAsset a ? a.Data : n) is NTexture x) texBytes += (long)x.Width * x.Height * 4;
                if (Device.Ready) n.FreeGpu();
            }
        } finally { Registry.Hiding = false; }
        Registry.Compact();
        Pipeline.ForgetDeadMaterials();
        Log.Info($"unloaded {freed} unused assets ({texBytes >> 20} MB of textures), {sw.ElapsedMilliseconds} ms (GC {gcMs}); objects {Registry.Count}");
        // Unity unloads in the background; this takes ~100 ms at once. The game's own time
        // shouldn't jump by it: the battle swirl (SceneDirector._Swirl unloads as the swirl
        // starts) caught up several 30 fps steps in its first frame, by when its fade had already
        // turned the screen black (GitHub issue 24).
        Clock.Resync();
    }
}
