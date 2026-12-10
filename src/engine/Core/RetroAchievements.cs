// RetroAchievements (Casual): fills a virtual PlayStation RAM with the game's state at the PlayStation
// game's addresses, for src/host/ra.c to evaluate RA's set against. Only what is listed in
// RetroAchievementsLink.MIRRORS is used by the set: the two go together.
using System;
using System.Reflection;
using System.Runtime.InteropServices;

namespace FF9Engine.Core;

public static unsafe class RetroAchievements {
    [DllImport("__Internal")] static extern byte* ff9_ra_init();
    [DllImport("__Internal")] static extern void ff9_ra_frame();
    [DllImport("__Internal")] static extern void ff9_ra_reset();

    static bool inited, inGame;
    static byte* ram;

    public static void Tick() {
        if (!inited) { inited = true; try { ram = ff9_ra_init(); } catch (Exception e) { Log.Warn("ra: " + e.Message); } }
        if (ram == null) return;
        // the title screen and its menus: nothing to judge, and the load that follows must not unlock
        if (Player.LastSceneLoaded is not ("FieldMap" or "WorldMap" or "BattleMap")) { inGame = false; return; }
        try { Fill(); } catch (Exception e) { Log.Once("ra", "ra: " + e); return; }
        if (!inGame) { inGame = true; ff9_ra_reset(); }
        ff9_ra_frame();
    }

    static void Fill() { }
}
