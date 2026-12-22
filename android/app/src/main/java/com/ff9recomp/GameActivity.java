package com.ff9recomp;

import android.app.Activity;
import android.os.Bundle;
import android.system.Os;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import java.io.File;

/**
 * The game: a SurfaceView for the EGL window, the engine on its own thread (libff9.so), and the
 * controller as an XInput-style pad (the game reads XInput).
 */
public class GameActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "FF9Recomp";
    private static boolean started;

    static native void nativeSetSurface(Object surface);
    static native int nativeRun(String dir, String log);
    static native String nativeCompanion();
    static native String nativeCompanionMap();
    static native int nativeRumble();
    static native void nativeCommand(int cmd);
    static native void nativeBattleMenuShown();
    static native int nativeFrames();
    static native void nativePad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry);

    // XInput button bits
    static final int UP = 0x1, DOWN = 0x2, LEFT = 0x4, RIGHT = 0x8, START = 0x10, BACK = 0x20, LTHUMB = 0x40, RTHUMB = 0x80,
            LB = 0x100, RB = 0x200, A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    private int buttons, lt, rt, lx, ly, rx, ry, dpad;

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private android.widget.FrameLayout root;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        System.loadLibrary("ff9");      // before the panels and the poller call into it (the surface may come much later)
        current = this;
        Reports.installCrashHandler(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        android.content.SharedPreferences prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        root = new GameFrame(this);
        SurfaceView v = new SurfaceView(this);
        gameView = v;
        v.getHolder().addCallback(this);
        // The surface's buffer, from the size the view is laid out at:
        // - Settings > Resolution: a smaller buffer, scaled up by the display hardware (no cost)
        // - Settings > Picture > Stretch everything (GitHub issue 4, as FF7Recomp's): on a screen
        //   wider than 16:9 the game draws 16:9 and the display stretches it sideways
        int res = prefs.getInt("resolution", 0);
        int stretch = prefs.getInt("stretch", 0);
        float f = res == 1 ? 0.75f : res == 2 ? 0.5f : res == 3 ? 0.25f : 1f;
        // adb tests: FF9_TEST_SURFACE=1240x1080 in files/env.txt draws the game at another screen's
        // size, shown stretched to this one (GitHub issue 50: the Retroid Pocket Classic's screen)
        int[] testSurface = testSurface();
        v.addOnLayoutChangeListener((x, l, t, r, bt, ol, ot, or, ob) -> {
            int w = r - l, h = bt - t;
            if (w <= 0 || h <= 0) return;
            if (testSurface != null) { v.getHolder().setFixedSize(testSurface[0], testSurface[1]); return; }
            int bw = stretch == 2 && w * 9 > h * 16 + 9 ? Math.round(h * 16f / 9f) : w;
            if (f == 1f && bw == w) v.getHolder().setSizeFromLayout();
            else v.getHolder().setFixedSize(Math.max(2, Math.round(bw * f) & ~1), Math.max(2, Math.round(h * f) & ~1));
        });
        root.addView(v);
        // the battle's HP over the game while the touch battle menu has the game's windows (BattleHud)
        root.addView(new BattleHud(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        // Settings > Portrait (GitHub issues 2 and 8): the game on top, the panels and pad under it
        portrait = prefs.getBoolean("portrait", false);
        // Settings > Side by side (FF7Recomp's 1.1.35/1.1.36): on a window wider than tall the game
        // and the panels beside each other; held upright, Portrait's layout
        side = prefs.getBoolean("side", false);
        sideLeft = prefs.getBoolean("side_left", false);
        sideHidden = side && prefs.getBoolean("side_hidden", false);
        sideRatio = prefs.getBoolean("widescreen", true) ? 9f / 16f : 3f / 4f;
        // one screen: a button over the game, or one of the controller's, opens the panels (PanelButton)
        panelsButton = prefs.getBoolean("panel_button", false);
        int pk = prefs.getInt("panel_key", 0);   // Off, Start, L3, R3
        panelKeyBit = pk == 1 ? START : pk == 2 ? LTHUMB : pk == 3 ? RTHUMB : 0;
        if (side) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
            panel = new CompanionView(this);
        } else if (portrait) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            panel = new CompanionView(this);
        } else if (panelsButton || panelKeyBit != 0) {
            panel = new CompanionView(this);
        }
        boolean below = Settings.get(this, Settings.find("ds_view_below")) == 1;
        if (panel != null) panel.setOneScreen(below && (portrait || side));
        // Settings > Display > Lock rotation (GitHub #94, as FF7Recomp's #73): a phone lying flat can turn the game by
        // itself. Portrait needs a layout that has one (Portrait, Side by side).
        int lock = prefs.getInt("rotation_lock", 0);
        if (lock == 1) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        else if (lock == 2 && (portrait || side)) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        pip = prefs.getBoolean("pip", false);
        // the on-screen pad (Settings > Touch controls: Auto shows it when no controller is connected)
        // Settings > Hotkeys: a button of the player's own for each hotkey (GitHub #51)
        touchMode = prefs.getInt("touch_controls", 0);
        Haptics.setMode(Haptics.saved(prefs));   // Vibrate when pressed (as FF7Recomp's GitHub #98)
        Haptics.setStrength(prefs.getInt("touch_haptic_strength", Haptics.MEDIUM));   // GitHub #88
        if (touchMode != 2) {
            touch = new TouchControls(this, (tb, tl, tr, tlx, tly, trx, try_) -> { touchButtons = tb; touchLt = tl; touchRt = tr; touchLx = tlx; touchLy = tly; touchRx = trx; touchRy = try_; send(); });
            touch.setExtra(prefs.getBoolean("touch_extra", false));   // right stick, L3, R3 (as FF7Recomp's GitHub #62)
            touch.setLeftMode(TouchControls.leftMode(prefs));   // GitHub #44, FF7Recomp's #95
            touch.setFloating(prefs.getBoolean("touch_float", false),     // floating sticks (FF7Recomp's #95)
                    prefs.getInt("touch_float_l", 100) / 100f, prefs.getInt("touch_float_r", 100) / 100f);
            touch.setHidden(prefs.getString("touch_hidden", ""));   // Buttons shown (as FF7Recomp's GitHub #88)
            touch.setPadStyle(prefs.getInt("touch_dpad", 0));   // ring, cross, four buttons (as FF7Recomp's #147)
            touch.setLayout(prefs.getString("touch_layout", ""));
            touch.setAutoHide(new int[] { 0, 3, 5, 10 }[Math.max(0, Math.min(3, prefs.getInt("touch_autohide", 0)))]);   // fade out after a while (FF7Recomp's #98)
            root.addView(touch, new android.widget.FrameLayout.LayoutParams(-1, -1));
            ((android.hardware.input.InputManager) getSystemService(INPUT_SERVICE)).registerInputDeviceListener(deviceListener, null);
        }
        // the CRT filter over the game is the engine's (Gfx/Crt.cs, FF9_CRT; GitHub #74); CrtOverlay stays for the panels
        if (prefs.getBoolean("show_fps", false)) {
            fpsView = new android.widget.TextView(this);
            fpsView.setTextColor(android.graphics.Color.YELLOW);
            fpsView.setTextSize(14);
            fpsView.setShadowLayer(3, 1, 1, android.graphics.Color.BLACK);
            fpsView.setPadding(16, 8, 16, 8);
            root.addView(fpsView, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP | android.view.Gravity.END));
        }
        readControls(prefs);
        rumble = prefs.getInt("rumble", 1);
        crt = prefs.getBoolean("crt_filter", false);
        arrange((portrait || side) && isTall());
        // the whole screen: draw behind the (hidden) system bars and into display cutouts, so devices
        // with a navigation bar don't keep its strip empty; anything uncovered is black, not the theme's grey
        getWindow().setDecorFitsSystemWindows(false);
        WindowManager.LayoutParams cut = getWindow().getAttributes();
        cut.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(cut);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK));
        // Smooth 120: ask the display for its fastest mode at this resolution (the Thor's 120 Hz)
        preferRefreshRate(prefs.getInt("fps", 1) == 2 ? 120 : 60);
        startDisplayWatch(prefs.getInt("fps", 1));
        if (prefs.getBoolean("bottom_screen", true) && !portrait && !side) showCompanion();
        ui.post(poller);
        updateTouch();
        hideSystemUi();
        android.content.IntentFilter padFilter = new android.content.IntentFilter("com.ff9recomp.test.PAD");
        if (android.os.Build.VERSION.SDK_INT >= 33)
            registerReceiver(testPad, padFilter, android.Manifest.permission.DUMP, null, RECEIVER_EXPORTED);
        else
            registerReceiver(testPad, padFilter, android.Manifest.permission.DUMP, null);
    }

    // ---- Portrait (GitHub issues 2 and 8; FF7Recomp's layout). The window held upright: the game
    // across the top at 16:9; under it the panels the AYN Thor shows on its second screen
    // (CompanionView, with its command deck), then the on-screen pad. A controller in use hides
    // the pad and the panels take its room. Held sideways (or before the turn), the usual layout.
    private boolean portrait, arrangedTall;
    private CompanionView panel;
    /** Settings > Display > Button for the panels: over the game, in the usual (landscape) layout. */
    private boolean panelsButton;
    private PanelButton.Layer panelLayer;

    /** The game's frame: the whole window, or (tall) the window's width at 16:9, or (side) as tall
     *  as the window at the picture's shape, leaving at least a quarter of the width to the panels. */
    private static final class GameFrame extends android.widget.FrameLayout {
        boolean fill = true;
        boolean side, sideFull;   // sideFull: the panels hidden, the whole window
        float ratio = 9f / 16f;   // side: height / width
        GameFrame(android.content.Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            if (side && sideFull) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w), MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(h), MeasureSpec.EXACTLY));
                return;
            }
            if (side) {
                int maxW = Math.round(MeasureSpec.getSize(w) * 0.75f), maxH = MeasureSpec.getSize(h);
                int width = Math.min(maxW, Math.round(maxH / ratio));
                int height = Math.min(maxH, Math.round(width * ratio));
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
                return;
            }
            if (fill) { super.onMeasure(w, h); return; }
            int width = MeasureSpec.getSize(w);
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.round(width * 9f / 16f), MeasureSpec.EXACTLY));
        }
    }

    private boolean isTall() {
        return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
    }

    private void arrange(boolean tall) {
        arrangedTall = tall;
        if (panelLayer != null) {          // its game view and panels go to the new layout
            panelLayer.setOpen(false);
            panelLayer.removeAllViews();
            panelLayer = null;
        }
        for (View x : new View[] { root, panel, touch, sidePanels, showTab })
            if (x != null && x.getParent() != null) ((android.view.ViewGroup) x.getParent()).removeView(x);
        ((GameFrame) root).fill = !tall;
        ((GameFrame) root).side = false;
        ((GameFrame) root).sideFull = false;
        if (panel != null) panel.setOnHide(null, false);
        if (!tall && side) { arrangeSide(); return; }
        if (!tall) {
            if (touch != null) root.addView(touch, 1, new android.widget.FrameLayout.LayoutParams(-1, -1));   // over the game, under the CRT lines and FPS
            if (panelsButton || panelKeyBit != 0) {
                panelLayer = new PanelButton.Layer(this, root, panel, touch, panelsButton);
                updatePanelButton();
                setContentView(panelLayer);
            } else setContentView(root);
            return;
        }
        android.widget.LinearLayout col = new android.widget.LinearLayout(this);
        col.setOrientation(android.widget.LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF000000);
        col.addView(root, new android.widget.LinearLayout.LayoutParams(-1, -2));
        col.addView(panel, new android.widget.LinearLayout.LayoutParams(-1, 0, 2f));
        if (touch != null) col.addView(touch, new android.widget.LinearLayout.LayoutParams(-1, 0, 3f));
        setContentView(col);
        Log.i(TAG, "portrait: the game on top, the panels and pad under it");
    }

    /** The panels over the game only while no second screen shows them. */
    private void updatePanelButton() {
        if (panelLayer != null) panelLayer.setUsable(companion == null && companionHost == null && !hostStarting);
    }

    /** Swapped screens: the panels' activity on the main display is on its way. */
    private boolean hostStarting;

    void hostChanged(Activity host) {
        hostStarting = false;
        companionHost = host;
        updatePanelButton();
    }

    // Settings > Controls > Open the panels with: that button opens and closes the panels over the
    // game, or hides and shows Side by side's, when it is let go; the game does not get it. With
    // Select or the other stick's button held it stays the game's (Select+Start leaves), as where no
    // panels can open (a second screen shows them).
    private int panelKeyBit;
    private boolean panelKeyDown, panelKeyAlone;

    private int panelKey(int held) {
        int bit = panelKeyBit;
        boolean over = panelLayer != null && panelLayer.usable(), beside = side && !arrangedTall;
        if (bit == 0 || !(over || beside)) { panelKeyDown = false; return held; }
        boolean down = (held & bit) != 0;
        boolean combo = (held & (BACK | LTHUMB | RTHUMB) & ~bit) != 0;
        if (down && !panelKeyDown) panelKeyAlone = !combo;
        if (down && combo) panelKeyAlone = false;
        boolean act = !down && panelKeyDown && panelKeyAlone;
        panelKeyDown = down;
        if (act) {
            if (over) panelLayer.setOpen(!panelLayer.open());
            else setPanelsHidden(!sideHidden);
        }
        return combo ? held : held & ~bit;
    }

    // ---- Side by side (FF7Recomp's 1.1.35/1.1.36). A window wider than tall: the game at its
    // shape, as tall as the window (at most three quarters of the width, centred), and beside it,
    // at its right or (sideLeft) its left, the panels the AYN Thor shows on its second screen
    // (CompanionView, which lays itself out for a tall, narrow area). Their hide button gives the
    // game the whole window and shows a small tab at that edge to bring them back; only visibility
    // and the game frame's size change (the SurfaceView is never re-parented), so the game runs
    // on and its surface just resizes. The on-screen pad, when it shows, lies over the game.
    private boolean side, sideLeft, sideHidden;
    private float sideRatio = 9f / 16f;
    private android.widget.FrameLayout sidePanels;
    private View showTab;

    private void arrangeSide() {
        GameFrame g = (GameFrame) root;
        g.fill = false;
        g.side = true;
        g.ratio = sideRatio;
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setBackgroundColor(0xFF000000);
        android.widget.LinearLayout.LayoutParams glp = new android.widget.LinearLayout.LayoutParams(-2, -2);
        glp.gravity = android.view.Gravity.CENTER_VERTICAL;
        if (sidePanels == null) {
            sidePanels = new android.widget.FrameLayout(this);
            if (crt) sidePanels.addView(new CrtOverlay(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        sidePanels.addView(panel, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));
        android.widget.LinearLayout.LayoutParams plp = new android.widget.LinearLayout.LayoutParams(0, -1, 1f);
        if (sideLeft) { row.addView(sidePanels, plp); row.addView(root, glp); }
        else { row.addView(root, glp); row.addView(sidePanels, plp); }
        // the hide button sits at the panels' edge next to the game
        panel.setOnHide(() -> setPanelsHidden(true), !sideLeft);
        android.widget.FrameLayout win = new android.widget.FrameLayout(this);
        win.setBackgroundColor(0xFF000000);
        win.addView(row, new android.widget.FrameLayout.LayoutParams(-1, -1));
        if (showTab == null) {
            showTab = new ShowTab(this, sideLeft);
            showTab.setOnClickListener(x -> setPanelsHidden(false));
        }
        float d = getResources().getDisplayMetrics().density;
        win.addView(showTab, new android.widget.FrameLayout.LayoutParams(Math.round(30 * d), Math.round(76 * d),
                android.view.Gravity.CENTER_VERTICAL | (sideLeft ? android.view.Gravity.LEFT : android.view.Gravity.RIGHT)));
        // the on-screen pad over the game (over the whole window while the panels are hidden), not the panels
        if (touch != null) root.addView(touch, 1, new android.widget.FrameLayout.LayoutParams(-1, -1));
        applyPanelsHidden();
        setContentView(win);
        Log.i(TAG, "side by side: the panels at the game's " + (sideLeft ? "left" : "right") + (sideHidden ? " (hidden)" : ""));
    }

    /** Side by side: hide the panels (the game takes the whole window) or bring them back. */
    void setPanelsHidden(boolean hidden) {
        if (sideHidden == hidden) return;
        sideHidden = hidden;
        getSharedPreferences("launcher", MODE_PRIVATE).edit().putBoolean("side_hidden", hidden).apply();
        applyPanelsHidden();
        Log.i(TAG, "side by side: panels " + (hidden ? "hidden" : "shown"));
    }

    private void applyPanelsHidden() {
        if (sidePanels == null || showTab == null) return;
        boolean small = isInPictureInPictureMode(), hide = sideHidden || small;   // the small window has the game only
        ((GameFrame) root).sideFull = hide;
        sidePanels.setVisibility(hide ? View.GONE : View.VISIBLE);
        showTab.setVisibility(hide && !small ? View.VISIBLE : View.GONE);
        root.requestLayout();
    }

    /** The tab at the screen's edge that brings the hidden panels back: a chevron pointing in. */
    private static final class ShowTab extends View {
        private final boolean left;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF box = new android.graphics.RectF();
        ShowTab(android.content.Context c, boolean left) {
            super(c);
            this.left = left;
            setContentDescription("Show the panels");
        }
        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), r = w * 0.45f;
            // rounded on the inner side only: a tab sticking out of the screen's edge
            box.set(left ? -r : 0, 0, left ? w : w + r, h);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(0xB0182850);
            c.drawRoundRect(box, r, r, paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(w * 0.07f);
            paint.setColor(0xD0C7CFE3);
            c.drawRoundRect(box, r, r, paint);
            paint.setStrokeWidth(w * 0.1f);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setColor(0xFFFFFFFF);
            float cx = w / 2, cy = h / 2, dx = w * 0.16f, dy = h * 0.14f;
            float tip = left ? cx + dx : cx - dx, back = left ? cx - dx : cx + dx;   // pointing into the screen
            c.drawLine(back, cy - dy, tip, cy, paint);
            c.drawLine(tip, cy, back, cy + dy, paint);
        }
    }

    // ---- the second screen (AYN Thor's bottom screen): the panels, in a Presentation that never
    // takes focus; keys and sticks that reach it go to the game
    private android.app.Presentation companion;
    private static volatile boolean companionOn;
    static volatile GameActivity current;
    Activity companionHost;      // the panels on the main display when the screens are swapped

    /** The area map's geometry (Core/AreaMap.cs), or null. */
    static String companionMap() {
        if (feedDir != null) return recorded("map.json");
        try { return nativeCompanionMap(); } catch (UnsatisfiedLinkError e) { return null; }
    }

    /** adb tests: the panels draw a recorded state (FF9_TEST_FEED's files) with no game running (LauncherActivity, test_panels). */
    static volatile File feedDir;
    private static String recorded(String name) {
        try { return new String(java.nio.file.Files.readAllBytes(new File(feedDir, name).toPath()), java.nio.charset.StandardCharsets.UTF_8); }
        catch (java.io.IOException e) { return null; }
    }

    /** The game's latest panel state (JSON) for CompanionView, or null. */
    static String companionState() {
        if (feedDir != null) return recorded("state.json");
        try { return nativeCompanion(); } catch (UnsatisfiedLinkError e) { return null; }
    }

    /** The index in ds of the first display that isn't display notId, or -1. */
    static int otherScreen(android.view.Display[] ds, int notId) {
        int[] ids = new int[ds.length];
        for (int i = 0; i < ds.length; i++) ids[i] = ds[i].getDisplayId();
        return otherScreen(ids, notId);
    }

    static int otherScreen(int[] ids, int notId) {
        for (int i = 0; i < ids.length; i++) if (ids[i] != notId) return i;
        return -1;
    }

    private void showCompanion() {
        android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
        android.view.Display[] ds = dm.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        logControllers();
        if (ds.length == 0) { Log.i(TAG, "no second display"); return; }
        android.view.Display mine = getDisplay();
        // the Ayaneo Pocket DS lists its main screen as a presentation display too, first
        // (GitHub issue 31): the second screen is the first one that isn't the game's own
        int other = otherScreen(ds, mine != null ? mine.getDisplayId() : android.view.Display.DEFAULT_DISPLAY);
        android.view.Display d = ds[other >= 0 ? other : 0];
        panelsFor = mine != null ? mine.getDisplayId() : -1;
        // which screens there are and where the game went (Report a problem has display.txt):
        // the Ayaneo Pocket DS doesn't always put the game where it was asked (GitHub issue 31)
        StringBuilder s = new StringBuilder("screens:");
        for (android.view.Display x : dm.getDisplays()) {
            android.graphics.Point p = new android.graphics.Point();
            x.getRealSize(p);
            s.append(' ').append(x.getDisplayId()).append(" \"").append(x.getName()).append("\" ")
             .append(p.x).append('x').append(p.y).append(" flags ").append(x.getFlags());
        }
        s.append("; second screen ").append(d.getDisplayId()).append("; game on ").append(panelsFor)
         .append("; swap screens ").append(getSharedPreferences("launcher", MODE_PRIVATE).getBoolean("swap_screens", false) ? "on" : "off");
        displayLog(s.toString());
        // a desktop (Samsung DeX, or the game in a window on a monitor) is not a two-screen
        // handheld: the phone's own screen gets no panels unless Swap screens is on. An activity
        // there took the key focus from the game's window, so a controller did nothing (GitHub #117).
        boolean swap = getSharedPreferences("launcher", MODE_PRIVATE).getBoolean("swap_screens", false);
        if (mine != null && mine.getDisplayId() != android.view.Display.DEFAULT_DISPLAY && !swap && (desktopMode() || isInMultiWindowMode())) {
            displayLog("desktop mode (" + (desktopMode() ? "DeX" : "window") + "): no panels on the main display");
            return;
        }
        if (mine != null && mine.getDisplayId() != android.view.Display.DEFAULT_DISPLAY) {
            // swapped: the game is on the second display, the panels go to the main one
            displayLog("screens swapped: panels on the main display");
            try {
                hostStarting = true;
                android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                o.setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);
                startActivity(new android.content.Intent(this, CompanionHostActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION), o.toBundle());
                companionOn = true;
                try { Os.setenv("FF9_COMPANION", "1", true); } catch (Exception ignored) { }
            } catch (RuntimeException e) { hostStarting = false; Log.w(TAG, "panels not shown on the main display: " + e); }
            return;
        }
        if (mine != null && mine.getDisplayId() == d.getDisplayId()) { displayLog("the game is on the second screen itself: no panels"); return; }
        displayLog("panels on display " + d.getDisplayId() + " \"" + d.getName() + "\"");
        companion = new android.app.Presentation(this, d) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) { return GameActivity.this.dispatchKeyEvent(e); }
            @Override public boolean dispatchGenericMotionEvent(MotionEvent e) { return GameActivity.this.dispatchGenericMotionEvent(e); }
        };
        companion.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        android.widget.FrameLayout panels = new android.widget.FrameLayout(companion.getContext());
        panels.addView(new CompanionView(companion.getContext()));
        // the guide (Settings > Guide page): a web page the player chose, on this screen, swapped
        // with the panels by Select+L1, the book or its own button (GuidePage)
        String guideUrl = getSharedPreferences("launcher", MODE_PRIVATE).getString("guide_url", "");
        if (!guideUrl.isEmpty()) {
            guide = new GuidePage(companion.getContext(), guideUrl, this::toggleGuide);
            guide.setVisibility(View.GONE);
            panels.addView(guide, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        if (crt) panels.addView(new CrtOverlay(companion.getContext()), new android.widget.FrameLayout.LayoutParams(-1, -1));
        companion.setContentView(panels);
        try {
            companion.show();
            companionOn = true;
            try { Os.setenv("FF9_COMPANION", "1", true); } catch (Exception ignored) { }
        } catch (RuntimeException e) {
            Log.w(TAG, "panels not shown: " + e);
            companion = null;
        }
    }

    // ---- Pixel Guide on the bottom screen (as FF7Recomp): the book opens it there; the panels
    // step aside (a Presentation is drawn above activities) and a small back button over the
    // guide brings them back, the guide staying where it was left.

    /** Pixel Guide is opening on the bottom screen: the panels step aside, and the game is put
     *  back in front on the top screen so the pad keeps playing it while the guide stays in view. */
    static void guideOpened() {
        GameActivity a = current;
        if (a == null) return;
        a.runOnUiThread(() -> {
            if (a.companion != null) a.companion.hide();
            a.showGuideTab(true);
            a.ui.postDelayed(() -> {
                // Android gives keys to the display that last started an activity: starting the
                // game again on the top screen (singleTask: onNewIntent) makes it the focused one
                try {
                    android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                    if (a.getDisplay() != null) o.setLaunchDisplayId(a.getDisplay().getDisplayId());
                    a.startActivity(new android.content.Intent(a, GameActivity.class).putExtra("refocus", true)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION), o.toBundle());
                } catch (RuntimeException e) { Log.w(TAG, "game not brought back in front: " + e); }
            }, 900);
        });
    }

    /** A focus hand-back from guideOpened: nothing to change, the game keeps running. */
    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        Log.i(TAG, "back in front" + (intent.getBooleanExtra("refocus", false) ? " (guide open)" : ""));
    }

    /** Android's install confirmation for Pixel Guide is on the bottom screen: the panels step aside. */
    static void panelsAside() {
        GameActivity a = current;
        if (a == null) return;
        a.runOnUiThread(() -> { if (a.companion != null) a.companion.hide(); });
    }

    /** Pixel Guide's install ended: the panels come back. */
    static void guideClosed() {
        GameActivity a = current;
        if (a == null) return;
        a.runOnUiThread(() -> { a.showGuideTab(false); a.showPanels(); });
    }

    private android.app.Presentation guideTab;

    private void showPanels() {
        if (companion == null || companion.isShowing()) return;
        companion.show();
    }

    private void showGuideTab(boolean on) {
        if (!on) { if (guideTab != null) guideTab.hide(); return; }
        if (companion == null) return;
        if (guideTab == null) {
            guideTab = new android.app.Presentation(this, companion.getDisplay()) {
                @Override public boolean dispatchKeyEvent(KeyEvent e) { return GameActivity.this.dispatchKeyEvent(e); }
                @Override public boolean dispatchGenericMotionEvent(MotionEvent e) { return GameActivity.this.dispatchGenericMotionEvent(e); }
            };
            float dp = getResources().getDisplayMetrics().density;
            View tab = GuidePage.panelsButton(guideTab.getContext(), () -> { showGuideTab(false); showPanels(); });
            guideTab.setContentView(tab, new android.view.ViewGroup.LayoutParams((int) (52 * dp), (int) (52 * dp)));
            android.view.Window w = guideTab.getWindow();
            // a small window: touches beside it go to the guide, keys stay with the game
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.END;
            lp.x = (int) (16 * dp);
            lp.y = (int) (16 * dp);
            w.setAttributes(lp);
            guideTab.setCanceledOnTouchOutside(false);
        }
        guideTab.show();
    }

    // ---- FPS counter and rumble (polled from the host every 50 ms)
    private android.widget.TextView fpsView;
    private int rumble, lastFrames = -1, lastRumble;
    private boolean crt;
    private long lastFpsAt, lastRumbleAt;
    private final Runnable poller = new Runnable() {
        @Override public void run() {
            try {
                long now = android.os.SystemClock.uptimeMillis();
                if (fpsView != null && now - lastFpsAt >= 500) {
                    int f = nativeFrames();
                    if (lastFrames >= 0) fpsView.setText(Math.round((f - lastFrames) * 1000.0 / (now - lastFpsAt)) + " FPS");
                    lastFrames = f;
                    lastFpsAt = now;
                }
                if (touch != null) touch.setMods(nativeGuiShown());
                // a text field selected (a character's name): Android's keyboard when there is no controller
                String text = nativeTextRequest();
                boolean mod = text != null && text.startsWith("\u0002");     // a mod's field (OnGUI): a controller can't type in it
                if (text != null && (mod || touchMode == 1 || !gamepadConnected())) showTextDialog(mod ? text.substring(1) : text, mod);
                if (textDialog != null && !nativeTextOpen()) { textDialog.dismiss(); textDialog = null; }
                if (rumble != 0) {
                    int r = nativeRumble();
                    // a level held by the game is renewed in slices; zero stops it
                    if (r != lastRumble || (r != 0 && now - lastRumbleAt >= 100)) { lastRumble = r; lastRumbleAt = now; vibrate(Math.max(r >> 8, r & 0xFF)); }
                }
            } catch (UnsatisfiedLinkError ignored) { }
            ui.postDelayed(this, 50);
        }
    };

    // ---- text fields (issue 6): the game's naming screen expects a PC keyboard
    static native String nativeTextRequest();
    static native boolean nativeTextOpen();
    static native void nativeTextReply(String text);

    // ---- touches on the game's picture, for mods that draw with OnGUI (GitHub #92); on-screen buttons get them as before
    static native void nativeTouch(float x, float y, int what);     // 0 to 1 from the top left; 0 down, 1 move, 2 up
    static native boolean nativeGuiShown();     // such a mod is there
    private android.view.View gameView;
    private int touchId = -1;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        try { touchGame(e); } catch (UnsatisfiedLinkError ignored) { }
        return super.dispatchTouchEvent(e);
    }

    private void touchGame(android.view.MotionEvent e) {
        if (gameView == null || gameView.getWidth() == 0) return;
        int act = e.getActionMasked();
        boolean down = act == android.view.MotionEvent.ACTION_DOWN || act == android.view.MotionEvent.ACTION_POINTER_DOWN;
        int i = down ? e.getActionIndex() : touchId < 0 ? -1 : e.findPointerIndex(touchId);
        if (i < 0) return;
        int[] at = new int[2];
        gameView.getLocationInWindow(at);
        float x = (e.getX(i) - at[0]) / gameView.getWidth(), y = (e.getY(i) - at[1]) / gameView.getHeight();
        if (down) {
            if (x < 0 || y < 0 || x > 1 || y > 1) return;
            // on an on-screen button: that button's alone, unless MODS has put the pad away
            if (touch != null && touch.getVisibility() == View.VISIBLE) {
                touch.getLocationInWindow(at);
                if (touch.keeps(e.getX(i) - at[0], e.getY(i) - at[1])) return;
            }
            if (touchId >= 0) nativeTouch(x, y, 2);     // the newest finger is the one that points
            touchId = e.getPointerId(i);
            nativeTouch(x, y, 0);
        } else if (act == android.view.MotionEvent.ACTION_MOVE) nativeTouch(x, y, 1);
        else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL || e.getPointerId(e.getActionIndex()) == touchId) { nativeTouch(x, y, 2); touchId = -1; }
    }
    private android.app.AlertDialog textDialog;

    /** Android's keyboard for the game's selected text field. OK puts the text in the field and
     *  confirms it (GitHub issue 6); Cancel keeps what was there (Cancel in the game opens this again). */
    private void showTextDialog(String current, boolean mod) {
        if (textDialog != null) textDialog.dismiss();
        android.widget.EditText e = new android.widget.EditText(this);
        e.setSingleLine(true);
        e.setText(current);
        e.setSelection(current.length());
        e.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(mod ? 250 : 12) });
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(e);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(mod ? "Text" : "Name")
                .setView(box)
                .setPositiveButton("OK", (x, w) -> nativeTextReply("" + e.getText().toString()))   // : OK confirms the name
                .setNegativeButton("Cancel", (x, w) -> nativeTextReply(current))
                .setOnCancelListener(x -> nativeTextReply(current))
                .create();
        e.setOnEditorActionListener((v, action, ev) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            nativeTextReply("" + e.getText().toString());
            d.dismiss();
            return true;
        });
        d.setOnDismissListener(x -> { if (textDialog == d) textDialog = null; hideSystemUi(); });
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        textDialog = d;
        d.show();
        e.requestFocus();
    }

    /** The game's rumble on the controller's motor when it has one, else the device's. */
    private void vibrate(int strength) {
        android.os.Vibrator v = null;
        if (android.os.Build.VERSION.SDK_INT >= 31) {   // VibratorManager is Android 12+ (GitHub #52)
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (isGamepad(d) && d.getVibratorManager().getVibratorIds().length > 0) { v = d.getVibratorManager().getDefaultVibrator(); break; }
            }
            if (v == null) v = ((android.os.VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE)).getDefaultVibrator();
        } else {
            for (int id : InputDevice.getDeviceIds()) {
                InputDevice d = InputDevice.getDevice(id);
                if (isGamepad(d) && d.getVibrator().hasVibrator()) { v = d.getVibrator(); break; }
            }
            if (v == null) v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
        }
        if (v == null || !v.hasVibrator()) return;
        if (strength == 0) { v.cancel(); return; }
        int amp = Math.max(1, Math.min(255, rumble == 2 ? strength : strength * 2 / 3));   // Light: two thirds
        // the game sets a motor level and later zero: vibrate in short slices while it is on
        v.vibrate(android.os.VibrationEffect.createOneShot(120, v.hasAmplitudeControl() ? amp : android.os.VibrationEffect.DEFAULT_AMPLITUDE));
    }

    /** The display mode at this resolution nearest the game's frame rate: 120 Hz for Smooth 120,
     *  else 60 (the Thor defaults to 120; 60 saves power when the game draws 60 or fewer). */
    private void preferRefreshRate(float want) {
        android.view.Display d = getDisplay();
        if (d == null) return;
        android.view.Display.Mode cur = d.getMode(), best = null;
        for (android.view.Display.Mode m : d.getSupportedModes())
            if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                    && (best == null || Math.abs(m.getRefreshRate() - want) < Math.abs(best.getRefreshRate() - want))) best = m;
        if (best == null) return;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(lp);
        Log.i(TAG, "display mode " + best.getRefreshRate() + " Hz");
    }

    // ---- touch controls and controller detection
    private TouchControls touch;
    private int touchMode, touchButtons, touchLt, touchRt, touchLx, touchLy, touchRx, touchRy;

    private static boolean isGamepad(InputDevice d) {
        if (d == null || d.isVirtual()) return false;
        int src = d.getSources();
        return (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private static boolean gamepadConnected() {
        for (int id : InputDevice.getDeviceIds()) if (isGamepad(InputDevice.getDevice(id))) return true;
        return false;
    }

    private void updateTouch() {
        updatePanelButton();
        if (touch == null) return;
        boolean show = touchMode == 1 || (touchMode == 0 && companion == null && companionHost == null && !gamepadConnected());
        show &= !isInPictureInPictureMode();   // not over the small window (GitHub #94)
        touch.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show && (touchButtons | touchLt | touchRt | touchLx | touchLy | touchRx | touchRy) != 0) { touchButtons = touchLt = touchRt = touchLx = touchLy = touchRx = touchRy = 0; send(); }
    }

    private final android.hardware.input.InputManager.InputDeviceListener deviceListener =
            new android.hardware.input.InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) { updateTouch(); }
        @Override public void onInputDeviceRemoved(int id) { updateTouch(); }
        @Override public void onInputDeviceChanged(int id) { updateTouch(); }
    };

    // ---- the screen's real refresh rate (FF7Recomp #46): the game draws one frame per vsync, so
    // when the system holds the screen at 60 Hz (power saving, a refresh-rate setting, a game
    // booster) 120 can't go above 60 however the app asks. Every 10 s the rate is counted over one
    // second of vsyncs; changes go to files/display.txt, which Report a problem includes. With
    // 120 chosen and the screen held at 60 Hz, the player is told once.
    private static final long DISPLAY_EVERY_MS = 10_000;
    private int displayHzSeen = -1, displayLowSamples, displayFps;
    private boolean displayToldLow, displayWatching, displayFileStarted;
    private final Runnable displaySample = this::sampleDisplayRate;

    private void startDisplayWatch(int fps) {
        displayFps = fps;
        android.view.Display d = getDisplay();
        StringBuilder s = new StringBuilder();
        s.append("display ").append(d == null ? "?" : d.getDisplayId());
        if (d != null) {
            s.append(": mode ").append(d.getMode().getModeId()).append(" @ ").append(Math.round(d.getMode().getRefreshRate())).append(" Hz; modes");
            for (android.view.Display.Mode m : d.getSupportedModes())
                s.append(' ').append(m.getModeId()).append('=').append(m.getPhysicalWidth()).append('x')
                 .append(m.getPhysicalHeight()).append('@').append(Math.round(m.getRefreshRate()));
        }
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) s.append("; power saving ").append(pm.isPowerSaveMode() ? "on" : "off")
                         .append(", thermal status ").append(pm.getCurrentThermalStatus());
        s.append("; frame rate setting ").append(fps);
        displayLog(s.toString());
        displayWatching = true;
        ui.postDelayed(displaySample, 3000);
    }

    private void sampleDisplayRate() {
        if (!displayWatching) return;
        final android.view.Choreographer ch = android.view.Choreographer.getInstance();
        ch.postFrameCallback(new android.view.Choreographer.FrameCallback() {
            long first; int frames;
            @Override public void doFrame(long t) {
                if (!displayWatching) return;
                if (first == 0) first = t;
                else frames++;
                if (t - first < 1_000_000_000L) { ch.postFrameCallback(this); return; }
                displayMeasured(Math.round(frames * 1e9f / (t - first)));
                ui.postDelayed(displaySample, DISPLAY_EVERY_MS);
            }
        });
    }

    private void displayMeasured(int rate) {
        android.view.Display d = getDisplay();
        int modeHz = d == null ? 0 : Math.round(d.getMode().getRefreshRate());
        if (Math.abs(rate - displayHzSeen) > 5) {
            displayHzSeen = rate;
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            displayLog("screen at " + rate + " Hz (mode " + modeHz + " Hz" + (pm != null && pm.isPowerSaveMode() ? ", power saving on" : "") + ")");
        }
        float best = 0;
        if (d != null) for (android.view.Display.Mode m : d.getSupportedModes()) best = Math.max(best, m.getRefreshRate());
        boolean low = displayFps == 2 && rate <= 70 && best >= 90;      // 120 chosen, the screen held at 60
        displayLowSamples = low ? displayLowSamples + 1 : 0;
        if (displayLowSamples >= 2 && !displayToldLow && hasWindowFocus()) {
            displayToldLow = true;
            displayLog("told the player: 120 chosen, the screen is held at " + rate + " Hz");
            android.widget.Toast.makeText(this, "Your screen is running at 60 Hz, so 120 FPS can't go above 60. "
                    + "Turn off power saving and set the screen's refresh rate to its highest, or choose 60 FPS.",
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** Samsung DeX is on (its Configuration field; false elsewhere). */
    private boolean desktopMode() {
        try {
            android.content.res.Configuration c = getResources().getConfiguration();
            Class<?> k = c.getClass();
            return k.getField("semDesktopModeEnabled").getInt(c) == k.getField("SEM_DESKTOP_MODE_ENABLED").getInt(k);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    /** The controllers Android sees, in display.txt (Report a problem), for controller reports (GitHub #117). */
    private void logControllers() {
        StringBuilder s = new StringBuilder("input:");
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int src = d.getSources();
            if ((src & (InputDevice.SOURCE_GAMEPAD | InputDevice.SOURCE_JOYSTICK | InputDevice.SOURCE_DPAD)) == 0) continue;
            s.append(" [").append(d.getName()).append(" sources 0x").append(Integer.toHexString(src))
             .append(isGamepad(d) ? " gamepad" : "").append(']');
        }
        s.append("; desktop ").append(desktopMode() ? "DeX" : isInMultiWindowMode() ? "window" : "no");
        displayLog(s.toString());
    }

    private void displayLog(String line) {
        Log.i(TAG, line);
        File f = new File(new GameInstall(this).files, "display.txt");
        boolean append = displayFileStarted;   // a new file each run
        displayFileStarted = true;
        try (java.io.FileWriter w = new java.io.FileWriter(f, append)) {
            w.write(new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + line + "\n");
        } catch (java.io.IOException e) {
            Log.w(TAG, "display.txt: " + e);
        }
    }

    // Home (or any switch away from the game): the panels go with it. A Presentation belongs to
    // the activity but stays on its display when the activity is stopped, so the bottom screen
    // kept showing them over Android's home screen (GitHub issue 16).
    private boolean panelsHidden, guideTabHidden, hostSentBack;

    // ---- the game moved to the other screen after the panels were placed (the Ayaneo Pocket DS
    // can move it after it starts; FF7Recomp's GitHub #49 saw the panels left covering the game):
    // the panels go to the screen the game is not on.
    private int panelsFor = -1;

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (isInPictureInPictureMode()) return;   // GitHub #94: the small window is not a new layout
        if ((portrait || side) && isTall() != arrangedTall) arrange(isTall());   // turned upright or sideways
        ui.post(this::followGameDisplay);
    }

    private void followGameDisplay() {
        if (panelsFor < 0 || isFinishing()) return;
        android.view.Display mine = getDisplay();
        if (mine == null || mine.getDisplayId() == panelsFor) return;
        displayLog("game moved from display " + panelsFor + " to " + mine.getDisplayId() + ": panels placed again");
        if (companion != null) { companion.dismiss(); companion = null; }
        if (guideTab != null) { guideTab.dismiss(); guideTab = null; }
        if (companionHost != null) { Activity h = companionHost; companionHost = null; h.finish(); }
        companionOn = false;
        panelsFor = -1;
        showCompanion();
        updatePanelButton();
    }

    // ---- Picture-in-picture (Settings > Display, GitHub #94, as FF7Recomp's #106). Switching to another app puts the
    // game in a small window on top instead of the background, where Android's low-memory killer closes it
    // first on phones with little RAM. It goes on running and drawing into the smaller surface; the pad and the
    // panels step aside while it is small. Main screen only: with Swap screens it goes to the background as before.
    private boolean pip;

    private boolean pipAllowed() {
        android.view.Display d = getDisplay();
        return pip && (d == null || d.getDisplayId() == android.view.Display.DEFAULT_DISPLAY)
                && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private android.app.PictureInPictureParams pipParams() {
        int w = Math.max(1, root.getWidth()), h = Math.max(1, root.getHeight());
        android.graphics.Rect from = new android.graphics.Rect();
        boolean seen = root.getGlobalVisibleRect(from);
        if (w < 2 || h < 2) { w = 16; h = 9; }
        if (w * 100 > h * 239) w = h * 239 / 100;           // Android takes 1:2.39 to 2.39:1
        if (h * 100 > w * 239) h = w * 239 / 100;
        android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder().setAspectRatio(new android.util.Rational(w, h));
        if (seen) b.setSourceRectHint(from);
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(pipAllowed()).setSeamlessResizeEnabled(false);
        return b.build();
    }

    /** Android 12+: the small window opens by itself on the Home gesture; before that onUserLeaveHint opens it. */
    private void updatePip() {
        if (!pip || isInPictureInPictureMode()) return;
        try { setPictureInPictureParams(pipParams()); } catch (RuntimeException e) { Log.w(TAG, "pip: " + e); }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!pipAllowed() || isInPictureInPictureMode() || android.os.Build.VERSION.SDK_INT >= 31) return;
        try { enterPictureInPictureMode(pipParams()); } catch (RuntimeException e) { Log.w(TAG, "pip: " + e); }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean in, android.content.res.Configuration c) {
        super.onPictureInPictureModeChanged(in, c);
        Log.i(TAG, in ? "picture-in-picture" : "full screen again");
        if (in && panelLayer != null) panelLayer.setOpen(false);
        if (fpsView != null) fpsView.setVisibility(in ? View.GONE : View.VISIBLE);
        if (arrangedTall && panel != null) panel.setVisibility(in ? View.GONE : View.VISIBLE);
        applyPanelsHidden();
        updateTouch();
        if (!in) ui.post(() -> onConfigurationChanged(getResources().getConfiguration()));
    }

    @Override
    protected void onStop() {
        if (companion != null && companion.isShowing()) { companion.hide(); panelsHidden = true; }
        if (guideTab != null && guideTab.isShowing()) { guideTab.hide(); guideTabHidden = true; }
        if (companionHost != null && !companionHost.isFinishing()) { companionHost.moveTaskToBack(true); hostSentBack = true; }
        super.onStop();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (panelsHidden && companion != null) companion.show();
        if (guideTabHidden && guideTab != null) guideTab.show();
        if (hostSentBack && companionHost != null && !companionHost.isFinishing()) {
            try {
                android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                o.setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY);
                startActivity(new android.content.Intent(this, CompanionHostActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION), o.toBundle());
            } catch (RuntimeException e) { Log.w(TAG, "panels not brought back: " + e); }
        }
        panelsHidden = guideTabHidden = hostSentBack = false;
    }

    // ---- Steam Cloud: Upload goes to Steam at once (GitHub issue 21)
    // The title screen's Upload writes FF9_CloudSaveFile_ww.sav into the Cloud folder (engine
    // Native/Compat.cs); the launcher used to send it to Steam only after the game closed, so a
    // device left running or asleep kept it. Now the write itself starts the launcher's sync
    // (SteamFiles.syncCloud, both directions as before), with a toast. The launcher's syncs
    // before Play and after the game stay as the safety net. Nothing is written to the launcher's
    // settings from here: this process's copy of them could overwrite the launcher's.
    private android.os.FileObserver cloudWatch;
    private final Object cloudLock = new Object();
    private boolean cloudBusy, cloudAgain;
    private static final java.util.regex.Pattern CLOUD_SAVE = java.util.regex.Pattern.compile("(?i)ff9_cloudsavefile_(ww|jp)\\.sav");

    private void watchCloud(File dir) {
        if (cloudWatch != null) return;
        cloudWatch = new android.os.FileObserver(dir, android.os.FileObserver.CLOSE_WRITE) {   // not MOVED_TO: the sync's own download is a rename
            @Override public void onEvent(int event, String path) {
                if (path != null && CLOUD_SAVE.matcher(path).matches()) uploadCloud(dir);
            }
        };
        cloudWatch.startWatching();
        android.util.Log.i(TAG, "cloud: uploads go to Steam at once (" + dir + ")");
    }

    /** RetroAchievements (src/host/ra.c): a notice for each unlock, then it goes to RetroAchievements (Casual). */
    private volatile boolean raRunning;

    private void startRa() {
        RetroAchievementsLink ra = new RetroAchievementsLink(this);
        if (!ra.signedIn() || raRunning) return;
        raRunning = true;
        File log = new File(RetroAchievementsLink.dir(this), "ra-unlocks.txt");
        Thread t = new Thread(() -> {
            long seen = log.length(), retryAt = 0;
            while (raRunning) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                long len = log.length();
                if (len > seen) try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(log, "r")) {
                    byte[] b = new byte[(int) (len - seen)];
                    f.seek(seen);
                    f.readFully(b);
                    for (String l : new String(b, java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                        String[] p = l.split("\t");
                        if (p.length > 2) cloudToast("Achievement unlocked: " + p[2]);
                    }
                    retryAt = 0;
                } catch (Exception ignored) { }
                seen = len;
                long now = android.os.SystemClock.uptimeMillis();
                if (now < retryAt || ra.waiting() == 0) continue;
                try { ra.sync(); } catch (Exception e) {
                    android.util.Log.w(RetroAchievementsLink.TAG, "unlocks wait for the next try: " + e.getMessage());
                    retryAt = now + 30_000;
                }
            }
        }, "ra");
        t.setDaemon(true);
        t.start();
    }

    private void cloudToast(String m) {
        ui.post(() -> android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_LONG).show());
    }

    private boolean online() {
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkCapabilities c = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return c != null && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void uploadCloud(File dir) {
        synchronized (cloudLock) {
            if (cloudBusy) { cloudAgain = true; return; }     // written again while sending: send once more after
            cloudBusy = true;
        }
        new Thread(() -> {
            while (true) {
                synchronized (cloudLock) { cloudAgain = false; }
                String m;
                if (!online()) {
                    m = "Steam Cloud: you're offline. Your Cloud save goes to Steam when you leave the game while online.";
                } else {
                    cloudToast("Sending your Cloud save to Steam...");
                    try {
                        SteamFiles.CloudResult r = new SteamFiles(new SteamLink(this)).syncCloud(dir);
                        m = !r.up.isEmpty() && r.down.isEmpty() ? "Your Cloud save is on Steam." : "Steam Cloud: " + r;
                    } catch (Exception e) {
                        android.util.Log.w(TAG, "cloud upload", e);
                        m = "Steam Cloud upload failed: " + SteamLink.message(e) + ". The launcher tries again when you leave the game.";
                    }
                }
                android.util.Log.i(TAG, "cloud: " + m);
                cloudToast(m);
                synchronized (cloudLock) {
                    if (!cloudAgain) { cloudBusy = false; return; }
                }
            }
        }, "cloud-upload").start();
    }

    @Override
    protected void onDestroy() {
        if (cloudWatch != null) { cloudWatch.stopWatching(); cloudWatch = null; }
        raRunning = false;
        displayWatching = false;
        ui.removeCallbacks(displaySample);
        try { unregisterReceiver(testPad); } catch (Exception ignored) { }
        if (companion != null) { companion.dismiss(); companion = null; }
        if (guideTab != null) { guideTab.dismiss(); guideTab = null; }
        if (companionHost != null) { companionHost.finish(); companionHost = null; }
        if (current == this) current = null;
        super.onDestroy();
    }

    /** Setup failed before the game could start: say what happened instead of a black screen. */
    private void showError(String title, String detail) {
        runOnUiThread(() -> {
            android.widget.TextView t = new android.widget.TextView(this);
            t.setText(title + "\n\n" + detail + "\n\nPress B to go back. Report a problem in the launcher sends the details.");
            t.setTextColor(android.graphics.Color.WHITE);
            t.setTextSize(18);
            t.setPadding(60, 60, 60, 60);
            t.setBackgroundColor(android.graphics.Color.rgb(12, 14, 24));
            root.addView(t);
            failed = true;
        });
    }
    private boolean failed;

    private void hideSystemUi() {
        // hide the status and navigation bars; a swipe from the edge shows them for a moment
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(android.view.WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        System.loadLibrary("ff9");
        nativeSetSurface(h.getSurface());
        if (started) return;
        started = true;
        GameInstall gi = new GameInstall(this);
        new Thread(() -> {
            try {
                gi.extractRuntime();
                String nat = getApplicationInfo().nativeLibraryDir;
                Os.setenv("FF9_BCL", new File(gi.runtime, "bcl").getPath(), true);
                Os.setenv("FF9_ENGINE", new File(gi.runtime, "engine").getPath(), true);
                Os.setenv("FF9_NATIVE", nat, true);
                Os.setenv("FF9_MANAGED", new File(gi.game, "x64/FF9_Data/Managed").getPath(), true);
                Os.setenv("FF9_GAME", gi.game.getPath(), true);
                Os.setenv("LD_LIBRARY_PATH", nat, true);
                Os.setenv("FF9_COMPANION", "1", true);
                Os.setenv("FF9_SPEED_STEPS", String.valueOf(Settings.get(GameActivity.this, Settings.find("speed_steps"))), true);   // Core/Companion.cs
                File fg = FrameGen.active(getSharedPreferences("launcher", MODE_PRIVATE), gi.files);
                if (fg != null) Os.setenv("FF9_FRAMEGEN", fg.getPath(), true); else Os.unsetenv("FF9_FRAMEGEN");
                PanelPictures.refresh(gi);
                Os.setenv("FF9_WORLDMAP_DIR", new File(gi.files, "worldmap").getPath(), true);   // the panels' world map (Core/Companion.cs)
                // Game files > Storage > Mods folder: the host answers the mod folders from there (src/host/modsdir.c)
                if (Storage.modsInUse(GameActivity.this) != null) Os.setenv("FF9_MODS_DIR", gi.mods.getPath(), true);
                else Os.unsetenv("FF9_MODS_DIR");
                Os.setenv("FF9_UI_SOUNDS", Sfx.dir(this).getPath(), true);   // the launcher's menu sounds (Core/UiSounds.cs)
                // Settings > Language (engine Native/Compat.cs; -1: the game's own choice)
                Os.setenv("FF9_LANGUAGE", String.valueOf(getSharedPreferences("launcher", MODE_PRIVATE).getInt("language", -1)), true);
                // Settings > Sound > Voice acting boost (engine Native/Compat.InstallVoiceBoost; GitHub issue 23)
                Os.setenv("FF9_VOICE_BOOST", String.valueOf(Settings.voiceBoost(this)), true);
                Os.setenv("FF9_GUI_SCALE", String.valueOf(Settings.modOverlay(this)), true);   // Mod overlay size (engine Gfx/Imgui.cs; GitHub #92)
                // Settings > Picture: narrow (4:3) areas stretched to the screen (engine Gfx/Pipeline.cs)
                // Settings > Display > CRT filter: its style and switches (engine Gfx/Crt.cs; GitHub #74)
                Os.setenv("FF9_CRT", Settings.crtEnv(getSharedPreferences("launcher", MODE_PRIVATE)), true);
                Os.setenv("FF9_SHARPEN", String.valueOf(Settings.get(this, Settings.find("sharpen"))), true);   // GitHub #94
                Os.setenv("FF9_SATURATION", String.valueOf(Settings.saturation(this)), true);   // GitHub #113
                Os.setenv("FF9_BATTLE_CAMERA", Settings.get(this, Settings.find("battle_camera")) != 0 ? "1" : "0", true);   // Core/BattleCamera.cs
                Os.setenv("FF9_BPLUS_REVIVE", Settings.get(this, Settings.find("bplus_revive")) != 0 ? "1" : "0", true);   // Core/BattlePlus.cs
                {   // Settings > RetroArch shaders: the preset and its changed parameters (src/host/slang.c)
                    String sp = SlangShaders.ENABLED ? getSharedPreferences("launcher", MODE_PRIVATE).getString("slang_preset", "") : "";
                    SlangShaders.write(gi.files, sp, SlangShaders.decode(getSharedPreferences("launcher", MODE_PRIVATE).getString("slang_params:" + sp, "")));
                    if (new File(SlangShaders.dir(gi.files), "settings.txt").isFile()) Os.setenv("FF9_SLANG", SlangShaders.dir(gi.files).getPath(), true);
                    else Os.unsetenv("FF9_SLANG");
                }
                Os.setenv("FF9_STRETCH", String.valueOf(getSharedPreferences("launcher", MODE_PRIVATE).getInt("stretch", 0)), true);
                Os.setenv("FF9_ACHIEVEMENTS", Achievements.file(this).getPath(), true);   // src/host/win32.c     // the game's state for the panels and save-state names
                // RetroAchievements: the set the launcher got (src/host/ra.c, engine Core/RetroAchievements.cs)
                if (new RetroAchievementsLink(this).signedIn()) { Os.setenv("FF9_RA_DIR", RetroAchievementsLink.dir(this).getPath(), true); startRa(); }
                else Os.unsetenv("FF9_RA_DIR");
                // Steam Cloud saves. Turns on the title screen's Cloud menu (src/host/win32.c) and tells the engine which folder it should use (Native/Compat.cs).
                // The launcher syncs that folder with Steam.
                if (Settings.cloudSaves(this) && new SteamLink(this).signedIn()) {
                    File cloud = SteamFiles.cloudDir(this);
                    cloud.mkdirs();
                    Os.setenv("FF9_CLOUD_ENABLED", "1", true);
                    Os.setenv("FF9_CLOUD_DIR", cloud.getPath(), true);
                    if (Settings.cloudUploadNow(this)) watchCloud(cloud);
                } else {     // Clear them, in case this process ran the game earlier with them set.
                    Os.unsetenv("FF9_CLOUD_ENABLED");
                    Os.unsetenv("FF9_CLOUD_DIR");
                }
                // resume a save state, or Settings > Start: Continue (Memoria loads its autosave at once)
                boolean autoload = getIntent().getBooleanExtra("autoload", false)
                        || getSharedPreferences("launcher", MODE_PRIVATE).getInt("start", 0) == 1;
                if (autoload && SaveStates.autosave(this).isFile()) Os.setenv("FF9_AUTOLOAD", "1", true);   // loaded from the title (engine Core/TestLoad.cs)
                if (Settings.get(this, Settings.find("second_style")) == 1 || Settings.get(this, Settings.find("ds_view_below")) == 1) Os.setenv("FF9_DS_VIEW", "1", true);   // the DS view's art (DsView)
                else Os.unsetenv("FF9_DS_VIEW");
                String testLoad = getIntent().getStringExtra("test_load");
                if (testLoad != null && testLoad.matches("\\d+:\\d+")) Os.setenv("FF9_LOAD_FILE", "900:" + testLoad, true);
                String testArgs = getIntent().getStringExtra("test_args");
                if (testArgs != null) Os.setenv("FF9_ARGS", testArgs.trim().replace(' ', '+'), true);
                // adb tests: files/env.txt, one FF9_TEST_NAME=value per line (FF9_TEST_MAX_TEXTURE=4096
                // tries the large-texture fallback on the Thor, whose GPU takes 16384)
                File env = new File(gi.files, "env.txt");
                if (env.isFile())
                    for (String l : new String(java.nio.file.Files.readAllBytes(env.toPath()), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                        int eq = l.indexOf('=');
                        if (eq > 0 && (l.startsWith("FF9_TEST_") || l.startsWith("FF9_TRACE_"))) Os.setenv(l.substring(0, eq).trim(), l.substring(eq + 1).trim(), true);
                    }
            } catch (Exception e) {
                Log.e(TAG, "runtime setup failed", e);
                Reports.writeText(new File(gi.files, "setup-error.txt"), Log.getStackTraceString(e));
                showError("The game could not start", "Setting up the runtime failed: " + e.getMessage());
                return;
            }
            File log = new File(gi.files, "ff9.log");
            if (log.isFile()) log.renameTo(new File(gi.files, "ff9.prev.log"));   // the run before, for reports
            int r = nativeRun(gi.files.getPath(), log.getPath());
            Log.i(TAG, "game exited " + r);
            runOnUiThread(this::finish);
            android.os.Process.killProcess(android.os.Process.myPid());
        }, "FF9").start();
    }

    private int[] testSurface() {
        try {
            File env = new File(new GameInstall(this).files, "env.txt");
            if (!env.isFile()) return null;
            for (String l : new String(java.nio.file.Files.readAllBytes(env.toPath()), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("FF9_TEST_SURFACE=(\\d+)x(\\d+)").matcher(l.trim());
                if (m.matches()) return new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) };
            }
        } catch (Exception e) { Log.w(TAG, "env.txt", e); }
        return null;
    }

    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { nativeSetSurface(h.getSurface()); }
    /** The window goes (sleep, background): the engine drops its surface and the game pauses
     *  until a new one comes (src/host/android_jni.c, Gfx/Device.cs). */
    @Override public void surfaceDestroyed(SurfaceHolder h) { nativeSetSurface(null); }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) { hideSystemUi(); updatePip(); }
    }

    private static int bit(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_A: return A;
            case KeyEvent.KEYCODE_BUTTON_B: return B;
            case KeyEvent.KEYCODE_BUTTON_X: return X;
            case KeyEvent.KEYCODE_BUTTON_Y: return Y;
            case KeyEvent.KEYCODE_BUTTON_L1: return LB;
            case KeyEvent.KEYCODE_BUTTON_R1: return RB;
            case KeyEvent.KEYCODE_BUTTON_START: return START;
            case KeyEvent.KEYCODE_BUTTON_SELECT: case KeyEvent.KEYCODE_BACK: return BACK;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return LTHUMB;
            case KeyEvent.KEYCODE_BUTTON_THUMBR: return RTHUMB;
            case KeyEvent.KEYCODE_DPAD_UP: return UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return RIGHT;
        }
        return 0;
    }

    // ---- a physical keyboard: arrows/WASD move, Enter/Space confirm, Esc/Backspace cancel,
    // Tab = menu, Q/E = L1/R1, Shift = the fourth button, Backslash = Select, P = Start
    private int keyButtons;

    private static int keyboardBit(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_W: return UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_S: return DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_A: return LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_D: return RIGHT;
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_NUMPAD_ENTER: return A;
            case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_DEL: return B;
            case KeyEvent.KEYCODE_TAB: return Y;
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT: return X;
            case KeyEvent.KEYCODE_Q: return LB;
            case KeyEvent.KEYCODE_E: return RB;
            case KeyEvent.KEYCODE_BACKSLASH: return BACK;
            case KeyEvent.KEYCODE_P: return START;
        }
        return 0;
    }

    private int[] buttonMap = ButtonMap.parse("");
    private boolean buttonMapTouch;

    private void send() {
        // the controller's own buttons, as Settings > Buttons has them
        int[] pad = ButtonMap.apply(buttonMap, buttons | testPhysical, Math.max(lt, keyLt), Math.max(rt, keyRt));
        // the on-screen buttons too when Settings > Buttons says so (GitHub #82)
        int[] tpad = buttonMapTouch ? ButtonMap.apply(buttonMap, touchButtons, touchLt, touchRt) : new int[] { touchButtons, touchLt, touchRt };
        int all = pad[0] | dpad | testButtons | keyButtons | tpad[0] | backButtons;
        // L1+R1+L2+R2 held: the game's own soft-reset combo (Memoria's [Control] SoftReset, with
        // Start+Select), so none of the Select combos below are ours then (GitHub #100)
        int ltAll = Math.max(testLt, Math.max(pad[1], tpad[1])), rtAll = Math.max(pad[2], tpad[2]);
        boolean shoulders = (all & (LB | RB)) == (LB | RB) && ltAll > 128 && rtAll > 128;
        // Select+Start together is ours (leave the game): the game sees neither while both are held
        int toGame = panelKey(all);
        if ((all & (START | BACK)) == (START | BACK) && !shoulders) toGame &= ~(START | BACK);
        toGame = battleMenuDirections(all, toGame);
        // the on-screen sticks when the real ones are centred
        boolean realStick = rx != 0 || ry != 0, realLeft = lx != 0 || ly != 0;
        if (testPhysical != 0) Log.i(TAG, "test pad " + Integer.toHexString(testPhysical) + " as " + Integer.toHexString(toGame) + " lt " + ltAll + " rt " + rtAll);
        nativePad(toGame, ltAll, rtAll, realLeft ? lx : touchLx, realLeft ? ly : touchLy,
                  testRx != 0 ? testRx : realStick ? rx : touchRx, testRy != 0 ? testRy : realStick ? ry : touchRy);
        // Select+L1: the guide or the panels on the second screen
        boolean guideCombo = (all & (BACK | LB)) == (BACK | LB) && !shoulders;
        if (guideCombo && !guideHeld) toggleGuide();
        guideHeld = guideCombo;
        // Select+R1: keep the current place in a save-state slot
        boolean keepCombo = (all & (BACK | RB)) == (BACK | RB) && !shoulders;
        if (keepCombo && !keepHeld) keepState();
        keepHeld = keepCombo;
        // Select+R2: the High Speed booster on or off (L3 does it too, but not every device has
        // sticks to click, GitHub #51)
        boolean speedCombo = (all & BACK) != 0 && rtAll > 128 && !shoulders;
        if (speedCombo && !speedHeld) commandFromPanel(1);
        speedHeld = speedCombo;
        // Select+Start held for a second: the leave-the-game dialog
        boolean combo = (all & (START | BACK)) == (START | BACK) && !shoulders;
        if (combo != quitHeld) {
            quitHeld = combo;
            if (combo) ui.postDelayed(askQuit, 1000);
            else ui.removeCallbacks(askQuit);
        }
    }

    // ---- the D-pad on the touch battle menu (as FF7Recomp 2.0.22): while the second screen shows it
    // with the game's windows hidden, the directions move the game's cursor through the entries as the
    // panels draw them (CompanionView.navMove), not as the hidden windows lie. Held, they repeat.
    private static final int DIRS = UP | DOWN | LEFT | RIGHT;
    private int navDirs, navHeld;
    private final Runnable navRepeat = new Runnable() {
        @Override public void run() {
            if (navHeld == 0 || (navDirs & navHeld) == 0 || CompanionView.nav() == null) { navHeld = 0; return; }
            navStep(navHeld);
            ui.postDelayed(this, 130);
        }
    };

    private int battleMenuDirections(int all, int toGame) {
        int dirs = all & DIRS;
        if (CompanionView.nav() == null) { navDirs = 0; navHeld = 0; return toGame; }
        int down = dirs & ~navDirs;
        navDirs = dirs;
        for (int bit : new int[] { UP, DOWN, LEFT, RIGHT })
            if ((down & bit) != 0) {
                navStep(bit);
                navHeld = bit;
                ui.removeCallbacks(navRepeat);
                ui.postDelayed(navRepeat, 400);
            }
        return toGame & ~DIRS;
    }

    private void navStep(int bit) {
        int code = CompanionView.navMove(bit == LEFT ? -1 : bit == RIGHT ? 1 : 0, bit == UP ? -1 : bit == DOWN ? 1 : 0);
        if (code <= 0) return;
        CompanionView.navSent(code);
        commandFromPanel(NAV_SELECT + code);
    }

    /** A battle menu entry for the game's cursor without pressing it (Core/Companion.cs BattleSelect). */
    static final int NAV_SELECT = 100000;

    // ---- leaving the game: Select+Start held, then Leave. Ends the game's process (":game");
    // the launcher (its own process) is back. Unsaved progress is lost, as the dialog says.
    // ---- the panels' deck and book (CompanionView), on the UI thread
    static boolean hasGuide() { GameActivity g = current; return g != null && g.guide != null; }
    /** Leave the game, on the panels' Extras tab and the DS view's More page: the same question as Select + Start. */
    static void leaveFromPanel() { GameActivity g = current; if (g != null) g.ui.post(g.askQuit); }
    static void toggleGuideFromPanel() { GameActivity g = current; if (g != null) g.toggleGuide(); }
    static void commandFromPanel(int cmd) { if (feedDir != null) Log.i(TAG, "panel command " + cmd); try { nativeCommand(cmd); } catch (UnsatisfiedLinkError ignored) { } }
    /** The second screen is drawing the touch battle menu (Settings > Screens > Battle menu: second
     *  screen only): the game hides its own battle windows until these stop for half a second. */
    static void battleMenuShown() { try { nativeBattleMenuShown(); } catch (UnsatisfiedLinkError ignored) { } }

    /** The game's own button, pressed for a moment (Menu: Y, the game's menu button). */
    static void tapFromPanel(int bits) {
        GameActivity g = current;
        if (g == null) return;
        g.ui.removeCallbacks(g.testRelease);
        g.testButtons = bits;
        g.send();
        g.ui.postDelayed(g.testRelease, 120);
    }

    /** The panels' Save into slot (1-10; 0: the first empty one, else the oldest). */
    static void keepStateFromPanel(java.util.function.Consumer<String> note, int slot) {
        GameActivity g = current;
        if (g != null) g.keepState(note, slot);
    }

    /** Load slot (1-10; 0: the newest), put back as Memoria's autosave and loaded in game. */
    static void loadFromPanel(java.util.function.Consumer<String> note, int slot) {
        GameActivity g = current;
        if (g == null) return;
        int best = slot >= 1 && slot <= SaveStates.SLOTS && SaveStates.used(g, slot) ? slot : -1;
        long newest = 0;
        for (int i = 1; i <= SaveStates.SLOTS && slot < 1; i++)
            if (SaveStates.used(g, i) && SaveStates.data(g, i).lastModified() > newest) { newest = SaveStates.data(g, i).lastModified(); best = i; }
        if (best < 0) { note.accept("No save states yet (Save keeps one)"); return; }
        try {
            SaveStates.restore(g, best);
            commandFromPanel(3);
            String d = SaveStates.describe(g, best);
            note.accept("Loading slot " + best + (d == null ? "" : ": " + d.split(",")[0]));
        } catch (Exception e) {
            note.accept("Could not load: " + e.getMessage());
        }
    }

    // ---- Settings > Hotkeys: one button of the player's own choice per hotkey, on its own
    // (controllers with buttons the game doesn't use, like the Retroid Pocket Classic's C and Z,
    // GitHub #51). The key codes are in the launcher's settings; 0 = none. That button then does
    // only the hotkey; the Select combos keep working.
    static final String[] HOTKEYS = { "hk_speed", "hk_keep", "hk_guide", "hk_quit" };
    private final int[] hotkeyCode = new int[HOTKEYS.length];

    /** What the on-screen pad writes under a button that does a hotkey (TouchControls.setHotkeys). */
    static final String[] HOTKEY_SHORT = { "Speed", "Save", "Screen", "Leave" };

    private boolean hotkey(KeyEvent e) {
        int code = e.getKeyCode();
        if (code == 0) return false;
        int which = -1;
        for (int i = 0; i < hotkeyCode.length; i++) if (hotkeyCode[i] == code) { which = i; break; }
        if (which < 0) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) hotkeyAction(which, true);
        else if (e.getAction() == KeyEvent.ACTION_UP) hotkeyAction(which, false);
        return true;
    }

    /** A hotkey's button went down or up: the controller's (hotkey) or the on-screen pad's (GitHub #82). */
    private void hotkeyAction(int which, boolean down) {
        if (which == 3) {                       // leave the game: held for a second, as Select+Start
            if (down) ui.postDelayed(askQuit, 1000); else ui.removeCallbacks(askQuit);
            return;
        }
        if (!down) return;
        Log.i(TAG, "hotkey " + HOTKEYS[which] + " (" + KeyEvent.keyCodeToString(hotkeyCode[which]) + ")");
        if (which == 0) commandFromPanel(1);
        else if (which == 1) keepState();
        else toggleGuide();
    }

    /** The controls' settings: at the start, and again whenever the game comes back in front, since
     *  the launcher (its own process) can change them while the game keeps running, and Play then only
     *  brings the running game back (GitHub #82: a hotkey set that way did nothing). MODE_MULTI_PROCESS
     *  reads the file again when the launcher's process changed it. */
    @SuppressWarnings("deprecation")
    private void readControls(android.content.SharedPreferences prefs) {
        if (prefs == null) prefs = getSharedPreferences("launcher", MODE_MULTI_PROCESS);
        for (int i = 0; i < HOTKEYS.length; i++) hotkeyCode[i] = prefs.getInt(HOTKEYS[i], 0);
        buttonMap = ButtonMap.read(prefs);
        buttonMapTouch = prefs.getBoolean("button_map_touch", false);
        // Swap confirm and cancel is Memoria's (Memoria.ini, read when the game starts): as it started
        if (!resumedOnce) swapConfirm = prefs.getBoolean("swap_confirm", false);
        if (touch != null) {
            touch.setHotkeys(hotkeyCode, HOTKEY_SHORT, this::hotkeyAction);
            touch.setSwap(swapConfirm);
            touch.setSpeedOnly(prefs.getBoolean("speed_only", false));
        }
    }

    private boolean swapConfirm, resumedOnce;

    @Override
    protected void onResume() {
        super.onResume();
        if (resumedOnce) readControls(null);
        ui.postDelayed(this::updatePip, 500);   // once the game's frame has its size
        resumedOnce = true;
    }

    // ---- Android's Back (the navigation bar's button or the back gesture, GitHub #82): the game's
    // cancel, as the touch pad's B. A controller's own Back/View button stays Select (bit()).
    private int backButtons;

    private boolean systemBack(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK) return false;
        if ((e.getSource() & (InputDevice.SOURCE_GAMEPAD | InputDevice.SOURCE_JOYSTICK)) != 0 || isGamepad(e.getDevice())) return false;
        int cancel = swapConfirm ? A : B;   // XInput B is FF9's cancel (A confirms); Swap confirm and cancel turns it round
        if (e.getAction() == KeyEvent.ACTION_DOWN) backButtons = cancel;
        else if (e.getAction() == KeyEvent.ACTION_UP) backButtons = 0;
        send();
        return true;
    }

    private boolean keepHeld, guideHeld, speedHeld;
    private int keyLt, keyRt;
    private GuidePage guide;

    private void toggleGuide() {
        if (guide == null) return;
        guide.open();
        guide.setVisibility(guide.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    private void keepState() { keepState(null, 0); }

    /** Engine Core/Companion.cs SaveNow: Memoria's autosave written at this moment (GitHub #84). */
    static final int CMD_SAVE_NOW = 7;

    private static org.json.JSONObject stateNow() {
        try { return new org.json.JSONObject(String.valueOf(companionState())); } catch (Exception e) { return new org.json.JSONObject(); }
    }

    /** A save state: the game first autosaves at this moment when the player walks freely (the
     *  engine says when it is done, "asv"/"asvr"), then the autosave is copied into the slot. */
    private void keepState(java.util.function.Consumer<String> note, int slot) {
        String p = CompanionView.clean(stateNow().optString("loc"));
        int seq = stateNow().optInt("asv", -1);
        if (seq >= 0) commandFromPanel(CMD_SAVE_NOW);
        new Thread(() -> {
            String msg;
            int result = 0;
            if (seq >= 0) {      // up to 4 s for the engine's answer
                for (int i = 0; i < 80; i++) {
                    org.json.JSONObject st = stateNow();
                    if (st.optInt("asv", seq) != seq) { result = st.optInt("asvr"); break; }
                    try { Thread.sleep(50); } catch (InterruptedException e) { break; }
                }
            }
            Log.i(TAG, "save state: save now " + (result == 1 ? "done" : result == 3 ? "not now" : result == 2 ? "failed" : "no answer"));
            try {
                int n = SaveStates.keep(this, p, slot);
                msg = "Save state " + n + ": " + (p.isEmpty() ? "kept" : p) + (result == 1 || seq < 0 ? "" : " (from when you got here)");
            }
            catch (Exception e) { msg = "No save state: " + e.getMessage(); }
            String m = msg;
            runOnUiThread(() -> {
                if (note != null) note.accept(m);
                else android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private final Runnable askQuit = this::askQuit;
    private boolean quitHeld;
    private android.app.AlertDialog quitDialog;

    private void askQuit() {
        quitHeld = false;
        if (isFinishing() || (quitDialog != null && quitDialog.isShowing())) return;
        buttons = dpad = testButtons = backButtons = 0;
        lt = rt = keyLt = keyRt = 0;
        nativePad(0, 0, 0, lx, ly, rx, ry);
        quitDialog = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Leave the game?")
                .setMessage((getIntent().getBooleanExtra("close_after", false) ? "Leave: the app closes. " : "Leave: you go back to the launcher. ") + "Back to the title: the game's soft reset, to its title screen. "
                        + "Either way, anything since your last save is lost.")
                .setPositiveButton("Leave", (d, w) -> leaveGame())
                .setNegativeButton("Keep playing", null)
                .setNeutralButton("Back to the title", (d, w) -> backToTitle())
                .show();
        android.widget.Button keep = quitDialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE);
        android.widget.Button leave = quitDialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        android.widget.Button title = quitDialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL);
        // a pad drives it: left/right pick (in the order they are drawn), A presses, B keeps playing;
        // the picked one is underlined
        android.widget.Button[] order = { title, keep, leave };
        Runnable mark = () -> {
            for (android.widget.Button bt : order)
                if (bt != null) bt.setPaintFlags(bt.isFocused() ? bt.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG
                                                                : bt.getPaintFlags() & ~android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        };
        for (android.widget.Button bt : order) if (bt != null) bt.setFocusableInTouchMode(true);
        if (keep != null) keep.requestFocus();
        mark.run();
        java.util.function.IntConsumer move = step -> {
            int at = 1;
            for (int i = 0; i < order.length; i++) if (order[i] != null && order[i].isFocused()) at = i;
            for (int i = at + step; i >= 0 && i < order.length; i += step)
                if (order[i] != null) { order[i].requestFocus(); break; }
            mark.run();
        };
        quitDialog.setOnKeyListener((d, code, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_BUTTON_B;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: move.accept(-1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: move.accept(1); return true;
                case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_DPAD_CENTER:
                    if (leave != null && leave.isFocused()) leave.performClick();
                    else if (title != null && title.isFocused()) title.performClick();
                    else d.dismiss();
                    return true;
                case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BACK: d.dismiss(); return true;
            }
            return false;
        });
    }

    /** Memoria's soft reset, from the leave-the-game dialog (src/engine/Core/TestLoad.cs TitleFromApp). */
    static final int CMD_TITLE = 8;

    private void backToTitle() {
        Log.i(TAG, "back to the title (Select+Start)");
        commandFromPanel(CMD_TITLE);
    }

    private void leaveGame() {
        Log.i(TAG, "leaving the game (Select+Start)");
        // back to the launcher that started the game (it is under the game in its task) rather than a new one on
        // top of it: each new one stacked another launcher, so Quit had to be pressed once per game played (issue 105)
        startActivity(new android.content.Intent(this, LauncherActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
        ui.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
    }

    // ---- test API: adb holds pad buttons for a set time (`input keyevent` is too short for the
    // game to see reliably). Only the shell can send it (DUMP):
    //   am broadcast -a com.ff9recomp.test.PAD -p com.ff9recomp --ei buttons 0x1000 --ei ms 100
    // --ez physical true: as the controller's own buttons, through Settings > Buttons
    // --ei rx / ry -32767..32767: the right stick; --ei lt 0..255: L2
    private int testButtons, testPhysical, testRx, testRy, testLt;
    private final Runnable testRelease = () -> { testButtons = testPhysical = testRx = testRy = testLt = 0; send(); };
    private final android.content.BroadcastReceiver testPad = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, android.content.Intent i) {
            ui.removeCallbacks(testRelease);
            boolean physical = i.getBooleanExtra("physical", false);
            testButtons = physical ? 0 : i.getIntExtra("buttons", 0);
            testPhysical = physical ? i.getIntExtra("buttons", 0) : 0;
            testRx = i.getIntExtra("rx", 0); testRy = i.getIntExtra("ry", 0); testLt = i.getIntExtra("lt", 0);
            send();
            ui.postDelayed(testRelease, Math.max(16, Math.min(10000, i.getIntExtra("ms", 100))));
        }
    };

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (failed) {
            if (e.getAction() == KeyEvent.ACTION_UP && (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B || e.getKeyCode() == KeyEvent.KEYCODE_BACK)) finish();
            return true;
        }
        if (hotkey(e)) return true;
        if (systemBack(e)) return true;
        InputDevice dev = e.getDevice();
        if (dev != null && !dev.isVirtual() && !isGamepad(dev) && dev.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
            int kb = keyboardBit(e.getKeyCode());
            if (kb == 0) return super.dispatchKeyEvent(e);
            if (e.getAction() == KeyEvent.ACTION_DOWN) keyButtons |= kb; else if (e.getAction() == KeyEvent.ACTION_UP) keyButtons &= ~kb;
            send();
            return true;
        }
        // L2/R2 as keys (handhelds whose triggers are plain buttons, GitHub #51): full pull
        if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L2 || e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_R2) {
            int v = e.getAction() == KeyEvent.ACTION_UP ? 0 : 255;
            if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L2) keyLt = v; else keyRt = v;
            send();
            return true;
        }
        int b = bit(e.getKeyCode());
        if (b == 0) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) buttons |= b; else if (e.getAction() == KeyEvent.ACTION_UP) buttons &= ~b;
        send();
        return true;
    }

    private static int axis(float v) { return Math.max(-32767, Math.min(32767, Math.round(v * 32767))); }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) == 0) return super.onGenericMotionEvent(e);
        lx = axis(e.getAxisValue(MotionEvent.AXIS_X));
        ly = -axis(e.getAxisValue(MotionEvent.AXIS_Y));       // XInput: up is positive
        rx = axis(e.getAxisValue(MotionEvent.AXIS_Z));
        ry = -axis(e.getAxisValue(MotionEvent.AXIS_RZ));
        lt = Math.round(Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) * 255);
        rt = Math.round(Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) * 255);
        float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X), hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        dpad = (hx < -0.5f ? LEFT : 0) | (hx > 0.5f ? RIGHT : 0) | (hy < -0.5f ? UP : 0) | (hy > 0.5f ? DOWN : 0);
        send();
        return true;
    }
}
