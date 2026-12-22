package com.ff9recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The entry point, laid out like FF7Recomp's launcher (the game runs in its own ":game" process,
 * so the launcher survives a crash): the command window on the left (Play, Mods, Save states,
 * Achievements, Settings, Game files, Report a problem, Quit), a one-line help window on top,
 * and the page's window on the right. FF9's look: slate windows with a pale border, gold accents,
 * the hand cursor on the commands. Everything works with a controller: the D-pad moves, A
 * confirms, B goes back to the commands.
 */
public class LauncherActivity extends Activity {
    private static final int PICK_GAME = 1, PICK_SAVE = 2, EXPORT_SAVES = 3, PICK_STORAGE = 4, PICK_LOSSLESS = 5, PICK_SHORTCUT_IMAGE = 6, PICK_FONT = 7, PICK_MODS_FOLDER = 8;
    private static final int BG = Color.rgb(8, 9, 14), TEXT = 0xFFF2EEE2, DIM = 0xFFAEB0BC, ACCENT = 0xFFE8C66A;
    private static final int WIN_TOP = 0xFF5E6478, WIN_BOTTOM = 0xFF22252F, HOT_TOP = 0xFF8A8466, HOT_BOTTOM = 0xFF3E3A2A,
            BTN_TOP = 0xFF4A4F60, BTN_BOTTOM = 0xFF262935, BORDER = 0xFFDCD6C4, INNER = 0xFF3A3F50;

    private GameInstall install;
    private TextView status;
    private FrameLayout content;
    private Button playButton;
    private final Map<String, Button> nav = new HashMap<>();
    private String page = "home";
    /** Settings opens as a page of its own (as FF8Recomp 0.2.10): its window takes the menu's place,
     *  with Back and a table of contents, one entry per heading of the page; the section in view is
     *  lit as the page scrolls, a tap scrolls to its heading. */
    private LinearLayout settingsToc, settingsSide, mainMenu;
    private android.widget.FrameLayout sideScroll;   // the left side (the top in portrait); back to its start when Settings opens or closes
    /** Laid out upright: Launcher rotation is Follow the device and the device is upright. The menu goes across the top. */
    private boolean portraitLayout, relayoutWaiting;
    /** Quick Launch (or a profile's home shortcut) started the game in this process: once only. */
    private static boolean quickLaunched;
    /** GitHub #118: the game was started by Quick Launch or a home shortcut with "Close the app after the game"
     *  on: when it ends (not when it crashes), the app closes instead of showing this launcher. */
    private static boolean closeAfterGame, gameStartedToClose;
    private static long gameStartedAt;
    private String shortcutProfile;   // the profile a home shortcut is being made for, while its image is picked
    private Button settingsBack;
    private String pageBeforeSettings = "mods";   // where Back from Settings goes
    private java.util.List<TextView> tocHeadings;  // heading() adds to it while settingsPage() runs
    private final java.util.List<Button> tocEntries = new java.util.ArrayList<>();
    private int tocCurrent = -1;
    private boolean busy, withSaves, smallScreen;
    /** A Steam sign-in dialog is waiting for Steam (#102): the launcher is not rebuilt meanwhile, so leaving
     *  for the Steam app (or turning the device) and coming back doesn't drop the sign-in. */
    private int steamSigningIn;
    private ModCatalog.Mod modShown;
    private String testArgs, testLoad;

    private static final int SMALL_WIDTH_DP = 600, COMPACT_WIDTH_DP = 560;
    private int testW, testH;

    /** Under 600dp wide (640x480 handhelds): the launcher laid out as about 560dp, so the side
     *  menu, text and buttons fit (FF7Recomp #47). TestControl SCREEN lays it out as another
     *  screen would, in the top-left corner. */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        android.util.DisplayMetrics dm = base.getResources().getDisplayMetrics();
        int wPx = Math.max(dm.widthPixels, dm.heightPixels), dpi = dm.densityDpi;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)x(\\d+)@(\\d+)")
                .matcher(base.getSharedPreferences("launcher", MODE_PRIVATE).getString(TestControl.TEST_SCREEN, ""));
        if (m.matches()) {
            testW = Integer.parseInt(m.group(1));
            testH = Integer.parseInt(m.group(2));
            wPx = Math.max(testW, testH);
            dpi = Integer.parseInt(m.group(3));
        }
        if (wPx * 160f / dpi >= SMALL_WIDTH_DP) {
            if (testW == 0) return;
        } else smallScreen = true;
        int want = smallScreen ? Math.max(120, Math.round(wPx * 160f / COMPACT_WIDTH_DP)) : dpi;
        if (want < dpi || testW > 0) {
            android.content.res.Configuration o = new android.content.res.Configuration();
            o.densityDpi = Math.min(want, dpi);
            applyOverrideConfiguration(o);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Reports.installCrashHandler(this);
        install = new GameInstall(this);
        setups = new Setups(this, install.files);
        community = new Community(getSharedPreferences("launcher", MODE_PRIVATE), install.files);
        catByName = getSharedPreferences("launcher", MODE_PRIVATE).getBoolean("catalog_by_name", false);

        applyRotation();
        portraitLayout = wantPortrait(getResources().getConfiguration());
        if (b != null) { String p = b.getString("page"); if (p != null && !p.equals("mod")) page = p; }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(portraitLayout ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        root.setBackgroundColor(BG);
        if (smallScreen) root.setPadding(dp(8), dp(6), dp(8), dp(6));
        else root.setPadding(dp(24), dp(20), dp(24), dp(20));

        // left: the title and the command window
        LinearLayout side = column();
        side.setPadding(0, 0, portraitLayout ? 0 : dp(14), portraitLayout ? dp(8) : 0);
        TextView title = text("FINAL FANTASY IX", smallScreen ? 13 : 17, TEXT);
        title.setTypeface(Typeface.create("serif", Typeface.BOLD));
        title.setLetterSpacing(0.04f);
        title.setSingleLine(true);
        side.addView(title);
        side.addView(text("native ARM64 · Memoria" + (install.hasMoguri() ? " · Moguri" : ""), 11, ACCENT));
        side.addView(space(portraitLayout ? 4 : 10));
        LinearLayout menu = column();
        if (portraitLayout) menu.setOrientation(LinearLayout.HORIZONTAL);
        menu.setBackground(window(WIN_TOP, WIN_BOTTOM, 8));
        menu.setPadding(dp(8), dp(6), dp(8), dp(6));
        // 2026-12-19 redesign (the user; as FF8Recomp 0.4.28): seven entries, what were entries of their
        // own are tabs (L1 / R1). Quit was on Help from 1.0.56 to 1.0.64 (GitHub #123: back in the menu)
        playButton = menuItem("Play", "home");
        playButton.setTextSize(19);
        playButton.setTypeface(Typeface.DEFAULT_BOLD);
        menu.addView(playButton);
        menu.addView(menuItem("Mods", "mods"));
        menu.addView(menuItem("Saves", "states"));
        menu.addView(menuItem("Settings", "settings"));
        menu.addView(menuItem("Controls", "controls"));
        menu.addView(menuItem("Game", "game"));
        menu.addView(menuItem("Help", "report"));
        Button quitB = menuItem("Quit", null);
        quitB.setTextSize(smallScreen ? 13 : 16);
        quitB.getLayoutParams().height = dp(smallScreen ? 26 : 30);
        quitB.setOnClickListener(v -> quit());
        helpOf.put(quitB, "Closes FF9Recomp (it asks first if the game is still running).");
        menu.addView(quitB);
        for (String[] h : MENU_HELP) { Button mb = nav.get(h[0]); if (mb != null) helpOf.put(mb, h[1]); }
        LinearLayout bar = side;   // portrait: the menu and Settings' window side by side in a row that scrolls
        if (portraitLayout) { bar = new LinearLayout(this); bar.setOrientation(LinearLayout.HORIZONTAL); }
        int sideW = portraitLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : dp(smallScreen ? 150 : 200);
        bar.addView(menu, new LinearLayout.LayoutParams(sideW, ViewGroup.LayoutParams.WRAP_CONTENT));
        mainMenu = menu;
        // Settings' own window, in the menu's place while it is open: Back (B too) and its sections
        settingsSide = column();
        if (portraitLayout) { settingsSide.setOrientation(LinearLayout.HORIZONTAL); settingsSide.setGravity(Gravity.CENTER_VERTICAL); }
        settingsSide.setBackground(window(WIN_TOP, WIN_BOTTOM, 8));
        settingsSide.setPadding(dp(smallScreen ? 4 : 8), dp(6), dp(smallScreen ? 4 : 8), dp(6));
        settingsBack = menuItem("\u2039  Back", null);
        settingsBack.setTextSize(smallScreen ? 15 : 18);
        settingsBack.setTypeface(Typeface.DEFAULT_BOLD);
        settingsBack.setOnClickListener(v -> leaveSettings());
        settingsSide.addView(settingsBack);
        TextView sTitle = text("Settings", smallScreen ? 12 : 13, ACCENT);
        sTitle.setPadding(dp(8), dp(2), 0, dp(2));
        if (!portraitLayout) settingsSide.addView(sTitle);
        settingsToc = column();
        if (portraitLayout) settingsToc.setOrientation(LinearLayout.HORIZONTAL);
        settingsSide.addView(settingsToc);
        settingsSide.setVisibility(View.GONE);
        bar.addView(settingsSide, new LinearLayout.LayoutParams(sideW, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (portraitLayout) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(bar);
            side.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sideScroll = hs;
            root.addView(side, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            ScrollView vs = new ScrollView(this);
            vs.setVerticalScrollBarEnabled(false);
            vs.addView(side);
            sideScroll = vs;
            root.addView(sideScroll, new LinearLayout.LayoutParams(dp(smallScreen ? 160 : 214), ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // right: the help window over the page's window
        LinearLayout right = column();
        status = text("", 14, TEXT);
        status.setBackground(window(WIN_TOP, WIN_BOTTOM, 8));
        status.setPadding(dp(16), dp(8), dp(16), dp(8));
        status.setMaxLines(3);
        status.setMinLines(2);     // the HELP line: two lines, so the page doesn't jump as the cursor moves
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        right.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        right.addView(space(smallScreen ? 4 : 8));
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setVisibility(View.GONE);
        right.addView(tabBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content = new FrameLayout(this);
        content.setBackground(window(WIN_TOP, WIN_BOTTOM, 10));
        if (smallScreen) content.setPadding(dp(10), dp(8), dp(10), dp(8));
        else content.setPadding(dp(22), dp(16), dp(22), dp(16));
        right.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(right, portraitLayout ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        if (testW > 0) {   // TestControl SCREEN: that screen's size, in the top-left corner
            FrameLayout outer = new FrameLayout(this);
            outer.setBackgroundColor(0xFF303030);
            outer.addView(root, portraitLayout ? new FrameLayout.LayoutParams(testW, testH)
                    : new FrameLayout.LayoutParams(Math.max(testW, testH), Math.min(testW, testH)));
            setContentView(outer);
        } else setContentView(root);
        hideSystemBars();
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> showHelp(now));

        if (!install.hasGame()) page = "game";
        refresh();
        if (Storage.sdMissing(this)) content.post(() -> message("SD card not found",
                "Your game, mods and saves are on an SD card that isn't inserted. Put it back in, or move the files to internal storage under Settings > Storage."));
        String customProblem = Storage.customProblem(this);
        if (customProblem != null) content.post(() -> message("Your folder can't be used",
                customProblem + ". Until that is fixed the launcher uses the app's own folder, so your game, mods and saves are missing. "
                + "Settings > Storage > Choose another folder asks for the access again."));
        String modsProblem = customProblem == null ? Storage.modsProblem(this) : null;
        if (modsProblem != null) content.post(() -> message("Your mods folder can't be used",
                modsProblem + ". Until that is fixed your mods are missing and the game starts without them. "
                + "Settings > Storage > Mods folder asks for the access again, or moves the mods back."));
        (ready() ? playButton : nav.get(page)).requestFocus();
        handleTestIntent(getIntent());
        if (!handleShortcut(getIntent()) && b == null && !quickLaunched && Settings.get(this, Settings.find("quick_launch")) != 0
                && ready() && TestControl.gamePid(this) <= 0 && !Storage.sdMissing(this) && customProblem == null) {
            quickLaunched = true;     // Quick Launch: once per process, so leaving the game stays in the launcher
            closeAfterGame = Settings.get(this, Settings.find("close_after_game")) != 0;
            content.post(this::play);
        }
        if (!Updater.busy && System.currentTimeMillis() - Updater.lastCheck > 3600_000L) checkUpdates(false);
        DownloadQueue.get(this).setListener(this::queueChanged);
        if (ModCatalog.age(this) > 24 * 3600_000L) refreshCatalog(false);     // quietly, once a day
        // If the launcher was closed while the game was running, sync now so an Upload made then still reaches Steam.
        if (cloudSaves() && TestControl.gamePid(this) <= 0) cloudAfterGame = true;
        new Thread(() -> {    // achievements earned while playing go to Steam when the launcher is back
            try { SteamLink sl = new SteamLink(this); if (sl.signedIn() && sl.waiting() > 0) sl.sync(); } catch (Exception ignored) { }
        }).start();
    }

    @Override protected void onDestroy() {
        DownloadQueue.get(this).setListener(null);
        ticker.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleTestIntent(i); handleShortcut(i); }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); out.putString("page", page); }

    // ------------------------------------------------------------------ launcher rotation

    private boolean followDevice() { return Settings.get(this, Settings.find("launcher_rotation")) == 1; }

    private void applyRotation() {
        setRequestedOrientation(followDevice() ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private boolean wantPortrait(android.content.res.Configuration c) {
        if (testW > 0) return testW < testH;   // TestControl SCREEN given upright (e.g. 1080x1920@420): the portrait layout
        return followDevice() && c.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
    }

    /** Turned upright or back: built again for the other layout (the page is kept), once nothing is running. */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        relayoutIfTurned();
    }

    private void relayoutIfTurned() {
        if (wantPortrait(getResources().getConfiguration()) == portraitLayout) { relayoutWaiting = false; return; }
        if (busy || steamSigningIn > 0) { relayoutWaiting = true; return; }
        relayoutWaiting = false;
        recreate();
    }

    // ------------------------------------------------------------------ home shortcuts

    /** A profile's home shortcut: that profile, then the game. False when the intent isn't one. */
    private boolean handleShortcut(Intent i) {
        String name = i == null ? null : i.getStringExtra(EXTRA_PROFILE);
        if (name == null) return false;
        i.removeExtra(EXTRA_PROFILE);
        quickLaunched = true;
        String found = null;
        for (String n : ModProfiles.names(this)) if (n.equalsIgnoreCase(name)) found = n;
        if (found == null) {
            final String gone = name;
            content.post(() -> message("Profile not found", "This shortcut is for the profile “" + gone + "”, which is no longer here (renamed or deleted). "
                    + "Make a new one under Mods > Home shortcut, and remove this one from the home screen."));
            return true;
        }
        if (!found.equalsIgnoreCase(ModProfiles.active(this))) {
            if (TestControl.gamePid(this) > 0) {
                final String f = found;
                content.post(() -> message("The game is running", "Quit the game first, then the shortcut can switch to “" + f + "”."));
                return true;
            }
            try { ModProfiles.switchTo(this, found); }
            catch (Exception e) { final String m = e.getMessage(); content.post(() -> message("Could not switch the profile", m)); return true; }
            refresh();
        }
        status.setText("Profile: " + found);
        if (ready() && TestControl.gamePid(this) <= 0) {
            closeAfterGame = Settings.get(this, Settings.find("close_after_game")) != 0;
            content.post(this::play);
        }
        return true;
    }

    static final String EXTRA_PROFILE = "com.ff9recomp.PROFILE";

    private void shortcutDialog() {
        List<String> names = ModProfiles.names(this);
        String[] items = names.toArray(new String[0]);
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Home shortcut: which profile?")
                .setItems(items, (d, w) -> shortcutIconDialog(names.get(w)))
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void shortcutIconDialog(String profile) {
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("“" + profile + "”: its icon")
                .setMessage("The shortcut switches to this profile and starts the game.")
                .setPositiveButton("The app's icon", (d, w) -> pinShortcut(profile, null))
                .setNeutralButton("Choose an image...", (d, w) -> {
                    shortcutProfile = profile;
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICK_SHORTCUT_IMAGE);
                })
                .setNegativeButton("Cancel", null)
                .show());
    }

    /** The picked image, cut to a square from its middle and scaled for an icon; null if it can't be read. */
    private android.graphics.Bitmap shortcutImage(Uri u) {
        try {
            android.graphics.Bitmap src = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(getContentResolver(), u),
                    (dec, info, s) -> {
                        int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                        if (big > 1024) dec.setTargetSampleSize(big / 1024);
                        dec.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
            int side = Math.min(src.getWidth(), src.getHeight());
            android.graphics.Bitmap sq = android.graphics.Bitmap.createBitmap(src, (src.getWidth() - side) / 2, (src.getHeight() - side) / 2, side, side);
            return android.graphics.Bitmap.createScaledBitmap(sq, 256, 256, true);
        } catch (Exception e) { android.util.Log.w("FF9Recomp", "shortcut image: " + e); return null; }
    }

    private void pinShortcut(String profile, android.graphics.Bitmap image) {
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            message("Home shortcuts aren't available", "This device's home screen doesn't take shortcuts from apps.");
            return;
        }
        Intent go = new Intent(this, LauncherActivity.class).setAction(Intent.ACTION_VIEW)
                .putExtra(EXTRA_PROFILE, profile).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        android.graphics.drawable.Icon icon = image != null ? android.graphics.drawable.Icon.createWithBitmap(image)
                : android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher);
        String label = profile.length() > 25 ? profile.substring(0, 24) + "…" : profile;
        android.content.pm.ShortcutInfo si = new android.content.pm.ShortcutInfo.Builder(this, "profile:" + profile.toLowerCase(java.util.Locale.ROOT) + ":" + System.currentTimeMillis())
                .setShortLabel(label).setLongLabel("FF9 · " + profile).setIcon(icon).setIntent(go).build();
        try {
            if (sm.requestPinShortcut(si, null)) status.setText("Home shortcut for “" + profile + "”: confirm it on the home screen's prompt.");
            else message("Could not add the shortcut", "The home screen didn't take it.");
        } catch (Exception e) { message("Could not add the shortcut", String.valueOf(e.getMessage())); }
    }

    @Override protected void onResume() {
        super.onResume();
        Sfx.load(this);
        hideSystemBars();
        if (wantStorageFolder) storageAccessBack();   // back from Android's All files access screen
        if (relayoutWaiting && !busy) { relayoutIfTurned(); return; }
        if (!busy) { View f = getCurrentFocus(); refresh(); if (f != null && !inContent(f)) f.requestFocus(); }
        // Back from the game. Once it has closed (not just gone to the background), send what Upload wrote to Steam.
        afterGame.run();
        closeAfterGame(0);
        content.removeCallbacks(tempLater);
        content.postDelayed(tempLater, 1500);
    }

    /** Back from the game: once it has closed, send what Upload wrote to Steam. Leave brings this launcher back while
     *  the game's process is still ending, so it looks again until it has (only while the launcher is in front). */
    private final Runnable afterGame = this::afterGame;
    private void afterGame() {
        if (!cloudAfterGame || busy || !cloudSaves()) return;
        if (TestControl.gamePid(this) > 0) { content.removeCallbacks(afterGame); content.postDelayed(afterGame, 1000); return; }
        cloudAfterGame = false;
        syncCloud(null);
    }

    /** GitHub #118: back from a game started by Quick Launch or a home shortcut: close the app, as a game would.
     *  Not after a crash (the launcher says what happened), and only once the game's process has gone. Steam
     *  sync waits for the game too (afterGame), so with cloud saves the app stays until that sync is done. */
    private void closeAfterGame(int tries) {
        if (!gameStartedToClose) return;
        if (TestControl.gamePid(this) > 0 || (cloudAfterGame && cloudSaves()) || busy) {   // still ending, on top again, or syncing
            if (tries < 40) content.postDelayed(() -> { if (!isFinishing()) closeAfterGame(tries + 1); }, 500);
            return;
        }
        gameStartedToClose = closeAfterGame = false;
        if (Reports.lastGameCrash(this) >= gameStartedAt) return;
        android.util.Log.i("FF9Recomp", "game left: closing the app (close_after_game)");
        finishAndRemoveTask();
    }

    @Override protected void onPause() { super.onPause(); if (content != null) { content.removeCallbacks(afterGame); content.removeCallbacks(tempLater); } }

    /** adb test API: am start ... --ez test_play true presses Play once the launcher is ready. */
    private void handleTestIntent(Intent i) {
        if (i != null && i.getBooleanExtra("test_write", false)) {   // adb tests: the move's write test on the SD card (or the app's folder)
            i.removeExtra("test_write");
            File d = Storage.sdRoot(this) != null ? Storage.sdRoot(this) : Storage.internalRoot(this);
            new Thread(() -> { String p = Storage.writeTest(d); Storage.noteWriteTest(this, d, p); android.util.Log.i("FF9Recomp", "write test " + d + ": " + (p == null ? "ok" : p)); }).start();
        }
        if (i != null && i.getBooleanExtra("test_panels", false)) {   // adb tests: the panels alone, on the recorded state in files/feed
            i.removeExtra("test_panels");
            GameActivity.feedDir = new File(new GameInstall(this).files, "feed");
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            setContentView(new CompanionView(this));
            return;
        }
        if (i != null && i.getStringExtra("test_guide") != null) {   // adb tests: the guide page alone, with this address
            GuidePage g = new GuidePage(this, i.getStringExtra("test_guide"), () -> android.util.Log.i("FF9Recomp", "guide: to the panels"));
            i.removeExtra("test_guide");
            setContentView(g);
            g.open();
            return;
        }
        if (i != null && i.getBooleanExtra("test_steam_sign_in", false)) {   // adb tests: the Steam sign-in dialog, even when signed in
            i.removeExtra("test_steam_sign_in");
            content.post(this::steamSignIn);
        }
        if (i != null && i.getStringExtra("test_page") != null) {    // adb tests: open a page (e.g. "memoria")
            String pg = i.getStringExtra("test_page");
            i.removeExtra("test_page");
            content.post(() -> show(pg));
        }
        if (i != null && i.getBooleanExtra(TestControl.EXTRA_PLAY, false)) {
            i.removeExtra(TestControl.EXTRA_PLAY);
            testArgs = i.getStringExtra("test_args");     // adb tests: Memoria's launch options (e.g. "-memoria-battle 336")
            i.removeExtra("test_args");
            testLoad = i.getStringExtra("test_load");     // adb tests: "slot:file" (0-based) loaded from the title (FF9_LOAD_FILE)
            i.removeExtra("test_load");
            content.post(this::play);
        }
    }

    private boolean ready() { return install.hasGame() && install.missingMessage() == null; }

    // ------------------------------------------------------------------ pages

    private void show(String which) {
        boolean backToRow = "catalog".equals(which) && "mod".equals(page) && catReturnFocus != null;
        page = which;
        refresh();
        if (!backToRow) focusContent();
    }

    /** Back from the Settings page to the menu and the page before it. */
    private void leaveSettings() {
        String to = pageBeforeSettings == null || pageBeforeSettings.equals("settings") || pageBeforeSettings.equals("memoria") ? "mods" : pageBeforeSettings;
        page = to;
        refresh();
        Button s = nav.get("settings");
        if (s != null) s.requestFocus();
    }

    private String shownPage, builtPage;      // the page on screen, and the one before this build

    // what the status line says about the game, looked up once per refresh(): checking every bundle
    // and asking Android how the game last closed is slow, and moving the cursor over the commands
    // changes neither (GitHub issue 59)
    private String gameState = "", gameMissing, gameExit;
    private boolean gameReady, gameNeedsMemoria, gameJob;

    private void checkGame() {
        gameJob = JobService.busy();      // an import or a download changes the answer: ask again after it
        boolean has = install.hasGame();
        gameNeedsMemoria = install.needsMemoria();
        gameMissing = has ? install.missingMessage() : null;
        gameReady = has && gameMissing == null;
        gameState = !has ? "not imported" : gameNeedsMemoria ? "Memoria missing" : gameMissing != null ? "files missing" : "ready";
        gameExit = Reports.lastGameExit(this);
    }

    // The cursor moves over the commands at once; the page follows when it rests on one, so holding
    // the d-pad doesn't build every page on the way (GitHub issue 59).
    private static final int PAGE_DELAY_MS = 120;
    private boolean pageWaiting;
    private final Runnable buildWaiting = this::buildWaitingPage;

    private void openSoon(String which) {
        page = which;
        pageWaiting = true;
        for (Map.Entry<String, Button> e : nav.entrySet()) e.getValue().setSelected(e.getKey().equals(menuOf(which)));
        ticker.removeCallbacks(buildWaiting);
        ticker.postDelayed(buildWaiting, PAGE_DELAY_MS);
    }

    /** The page the cursor is on, now if it is still waiting. */
    private void flushPage() { if (pageWaiting) buildWaitingPage(); }

    private void buildWaitingPage() {
        if (page.equals(shownPage)) {                // the cursor came back to the page on screen
            ticker.removeCallbacks(buildWaiting);
            pageWaiting = false;
            return;
        }
        if (gameJob || JobService.busy() || page.equals("game")) checkGame();
        buildPage();
    }

    private void refresh() {
        checkGame();
        buildPage();
    }

    /** A page is being built: the focus falling onto a menu entry meanwhile is not the player moving the cursor. */
    private boolean building;

    private void buildPage() {
        building = true;
        try { buildPageNow(); } finally { building = false; }
    }

    private void buildPageNow() {
        long t0 = android.os.SystemClock.uptimeMillis();
        ticker.removeCallbacks(buildWaiting);
        pageWaiting = false;
        // the cursor and the scroll position stay where they were when the same page is rebuilt
        // (a mod switched on, a download finished): FF7Recomp #32/#47
        boolean same = page.equals(shownPage);
        String keepFocus = same ? focusKey() : null;
        // back from a mod's page to Get mods: as it was when the mod was opened (GitHub issue 67)
        boolean back = !same && page.equals("catalog") && "mod".equals(shownPage) && catReturnFocus != null;
        int keepY = same && content.getChildCount() > 0 && content.getChildAt(0) instanceof ScrollView ? content.getChildAt(0).getScrollY() : 0;
        // Get mods scrolls its list and its categories on their own (the page itself doesn't)
        int keepList = same && catScroll != null ? catScroll.getScrollY() : 0, keepCats = same && catsScroll != null ? catsScroll.getScrollY() : 0;
        if (back) { keepList = catReturnList; keepCats = catReturnCats; }
        if (!page.equals("mod") && !back) catReturnFocus = null;
        catScroll = catsScroll = null;
        builtPage = shownPage;
        shownPage = page;
        updateStatus();
        updateDownloadsLabel();
        playButton.setEnabled(gameReady && !busy);
        catBuild++;
        content.removeAllViews();
        View v;
        switch (page) {
            case "mods": v = modsPage(); break;
            case "catalog": v = catalogPage(); break;
            case "downloads": v = downloadsPage(); break;
            case "mod": v = modPage(modShown); break;
            case "states": v = statesPage(); break;
            case "achievements": v = achievementsPage(); break;
            case "game": v = gamePage(); break;
            case "home": v = homePage(); break;
            case "savefiles": v = saveFilesPage(); break;
            case "cloud": v = cloudPage(); break;
            case "controls": v = shortcutsPage(); break;
            case "buttons": v = buttonsPage(); break;
            case "onscreen": v = onScreenPage(); break;
            case "report": v = reportPage(); break;
            case "memoria": v = memoriaPage(); break;
            default: v = settingsPage(); break;
        }
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        if (page.equals("catalog")) {
            content.addView(v, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            sv = catScroll;
            keepY = keepList;
            if ((same || back) && catsScroll != null) { final ScrollView cs = catsScroll; final int cy = keepCats; cs.post(() -> cs.scrollTo(0, cy)); }
        } else {
            sv.addView(v);
            content.addView(sv);
        }
        theme(content);
        boolean toc = false;     // Settings has groups now, not a table of contents (2026-12-19 redesign)
        settingsToc.removeAllViews();
        tocEntries.clear();
        tocHeadings = null;
        // the section list scrolls the left side along: the menu would come back scrolled down,
        // its title cut off (FF8Recomp 0.2.11)
        boolean wasToc = settingsSide.getVisibility() == View.VISIBLE;
        settingsSide.setVisibility(toc ? View.VISIBLE : View.GONE);
        mainMenu.setVisibility(toc ? View.GONE : View.VISIBLE);
        if (wasToc != toc && sideScroll != null) sideScroll.post(() -> sideScroll.scrollTo(0, 0));
        String sel = menuOf(page);
        for (Map.Entry<String, Button> e : nav.entrySet()) e.getValue().setSelected(e.getKey().equals(sel));
        fillTabs();
        showHelp(getCurrentFocus());
        if (back) { keepFocus = catReturnFocus; catReturnFocus = null; }
        if ((same || back) && sv != null) {
            View f = keepFocus == null ? null : restoreFocus(keepFocus);
            final int y = keepY;
            final ScrollView sv2 = sv;
            sv2.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    sv2.getViewTreeObserver().removeOnPreDrawListener(this);
                    sv2.scrollTo(0, y);
                    if (f != null && f.getWidth() > 0) f.requestRectangleOnScreen(new android.graphics.Rect(0, 0, f.getWidth(), f.getHeight()), true);
                    return true;
                }
            });
        }
        android.util.Log.i("FF9Launcher", "page " + page + " built in " + (android.os.SystemClock.uptimeMillis() - t0) + " ms");
    }

    /** Where the focus is inside the page: a view's "focus:" tag, else its child-index path. */
    private String focusKey() {
        View f = getCurrentFocus();
        if (f == null || !inContent(f)) return null;
        StringBuilder path = new StringBuilder();
        for (View v = f; v != content; ) {
            if (v.getTag() instanceof String && ((String) v.getTag()).startsWith("focus:") && path.length() == 0) return (String) v.getTag();
            if (!(v.getParent() instanceof ViewGroup)) return null;
            ViewGroup g = (ViewGroup) v.getParent();
            path.insert(0, "/" + g.indexOfChild(v));
            v = g;
        }
        return path.toString();
    }

    /** Puts the focus back (a tag, else the same path, else the nearest earlier focusable). */
    private View restoreFocus(String key) {
        View target = null;
        if (key.startsWith("focus:")) target = content.findViewWithTag(key);
        else {
            View v = content;
            for (String part : key.substring(1).split("/")) {
                if (!(v instanceof ViewGroup)) break;
                ViewGroup g = (ViewGroup) v;
                int i = Integer.parseInt(part);
                if (i >= g.getChildCount()) { v = g.getChildAt(g.getChildCount() - 1); break; }
                v = g.getChildAt(i);
            }
            target = v;
        }
        if (target != null && !(target.isFocusable() && target.isEnabled())) target = firstFocusable(target);
        if (target == null) target = firstFocusable(content);
        if (target != null) target.requestFocus();
        return target;
    }

    private void updateStatus() {
        int on = ModCatalog.enabled(this).size();
        StringBuilder s = new StringBuilder("Game: " + gameState + "   ·   Mods: " + on + " on   ·   Frame rate: " + Settings.valueText(this, Settings.find("fps")));
        Updater.Release up = Updater.available;
        if (up != null) s.append("   ·   Update ").append(up.version).append(" is out (Game)");
        String exit = gameExit;
        String pend = JobService.pending(this);
        if (JobService.busy()) s.append("\n").append(JobService.status);
        else if (pend != null) s.append("\n").append(JobService.title(pend)).append(" is paused: Continue is under Game.");
        if (exit != null && exit.startsWith("crashed")) s.append("\nThe game last ").append(exit).append(": Report a problem sends the details.");
        statusText = s.toString();
        showHelp(getCurrentFocus());
        // mod updates are out (as FF7Recomp's GitHub #94): a gold dot beside Mods and Get mods
        int modUps = ModCatalog.updates(this).size();
        for (String which : new String[] { "mods" }) {
            Button nb = nav.get(which);
            if (nb == null) continue;
            String label = "Mods";
            if (modUps > 0) {
                android.text.SpannableString t = new android.text.SpannableString(label + "  \u25CF");
                t.setSpan(new ForegroundColorSpan(0xFFFFD24A), t.length() - 1, t.length(), 0);
                nb.setText(t);
                nb.setContentDescription(label + ", " + modUps + (modUps == 1 ? " mod update" : " mod updates"));
            } else {
                nb.setText(label);
                nb.setContentDescription(null);
            }
        }
        // the app itself has an update (GitHub #109): the same dot beside Game files, where its Update button is
        Button gb = nav.get("game");
        if (gb != null) {
            if (up != null) {
                android.text.SpannableString t = new android.text.SpannableString("Game  \u25CF");
                t.setSpan(new ForegroundColorSpan(0xFFFFD24A), t.length() - 1, t.length(), 0);
                gb.setText(t);
                gb.setContentDescription("Game, FF9Recomp " + up.version + " is out");
            } else {
                gb.setText("Game");
                gb.setContentDescription(null);
            }
        }
    }

    private void focusContent() {
        content.post(() -> {
            View f = firstFocusable(content);
            // Settings' search box: the cursor starts on the first group, so the keyboard doesn't open by itself
            if (f instanceof android.widget.EditText && page.equals("settings")) { View n = f.focusSearch(View.FOCUS_DOWN); if (n != null && inContent(n)) f = n; }
            if (f != null) f.requestFocus();
        });
    }

    private static View firstFocusable(View v) {
        // a settings row (a name and its value) is a layout that takes the cursor itself
        if (v instanceof LinearLayout && v.isFocusable() && v.getVisibility() == View.VISIBLE && v.isEnabled()) return v;
        if (v instanceof ViewGroup && !(v instanceof CompoundButton)) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { View f = firstFocusable(g.getChildAt(i)); if (f != null) return f; }
            return null;
        }
        return v.isFocusable() && v.getVisibility() == View.VISIBLE && v.isEnabled() ? v : null;
    }

    // ------------------------------------------------------------------ play / quit

    private void play() { play(false); }

    private void play(boolean autoload) {
        if (busy) return;
        if (JobService.busy()) { status.setText(JobService.title(JobService.running) + ": wait for it to finish, or pause it (Game)."); return; }
        if (!ready()) { show("game"); return; }
        try {
            Settings.apply(this, install.game);
            ModCatalog.sync(this);          // mods' options: Memoria's defaults for a mod new to Memoria.ini
        } catch (Exception e) {
            status.setText("Could not write the settings into Memoria.ini: " + e.getMessage());
            return;
        }
        Intent g = new Intent(this, GameActivity.class).putExtra("autoload", autoload);
        if (testArgs != null) { g.putExtra("test_args", testArgs); testArgs = null; }
        if (testLoad != null && testLoad.matches("\\d+:\\d+")) { g.putExtra("test_load", testLoad); testLoad = null; }
        // Fetch Steam's copy before the game starts so Download on the title screen gets it. If the sync fails, the game starts anyway.
        Runnable start = () -> raBeforeGame(() -> startGame(g));
        if (cloudSaves()) {
            syncCloud(() -> { cloudAfterGame = true; start.run(); });
            return;
        }
        start.run();
    }

    /** Signed in to RetroAchievements: its set and your unlocks before the game starts (offline: the last ones). */
    private void raBeforeGame(Runnable then) {
        RetroAchievementsLink ra = new RetroAchievementsLink(this);
        if (!ra.signedIn()) { ra.signOut(); then.run(); return; }
        busy = true;
        status.setText("Getting your RetroAchievements...");
        new Thread(() -> {
            try { ra.prepare(); } catch (Exception e) {
                android.util.Log.w(RetroAchievementsLink.TAG, "offline: " + e.getMessage());
                try { ra.writeRunnable(); } catch (Exception ignored) { }
            }
            runOnUiThread(() -> {
                busy = false;
                status.setText("");
                if (ra.signInExpired()) android.widget.Toast.makeText(this, "RetroAchievements: sign in again (Achievements page). Your unlocks are kept until then.", android.widget.Toast.LENGTH_LONG).show();
                then.run();
            });
        }).start();
    }

    private void startGame(Intent g) {
        Settings.prefs(this).edit().putBoolean("temp_played", true).apply();
        gameStartedToClose = closeAfterGame;
        gameStartedAt = System.currentTimeMillis();
        g.putExtra("close_after", closeAfterGame);   // #118: the leave dialog says the app closes
        if (Settings.prefs(this).getBoolean("swap_screens", false)) {
            android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            android.view.Display[] ds = dm.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
            // not the main screen, which the Ayaneo Pocket DS also lists as a presentation display (issue 31)
            int other = GameActivity.otherScreen(ds, android.view.Display.DEFAULT_DISPLAY);
            if (other >= 0) {
                android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
                o.setLaunchDisplayId(ds[other].getDisplayId());
                startActivity(g.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK), o.toBundle());
                return;
            }
        }
        startActivity(g);
    }

    private void quit() {
        int pid = TestControl.gamePid(this);
        if (pid <= 0) { finishAndRemoveTask(); return; }
        ask("Close the game too?", "The game is still running. Anything since your last save (or the autosave) is lost.", "Close both", () -> {
            int p2 = TestControl.gamePid(this);
            if (p2 > 0) android.os.Process.killProcess(p2);
            finishAndRemoveTask();
        });
    }

    // ------------------------------------------------------------------ settings

    /** A short note beside a choice, as FF7Recomp's frame-rate list has. */
    private static String choiceNote(String key, int i) {
        switch (key) {
            case "fps": return new String[] { "As shipped: fields 30, battles 15", "Memoria fills in frames: everything at 60", "Fields and battles at 120 (experimental, warmer)" }[i];
            case "start": return new String[] { "As shipped", "Straight back to the place you were last" }[i];
            case "resolution": return new String[] { "The screen's own", "Cooler, a little softer", "Coolest, for weaker devices", "Blocky: only when the GPU is what holds it back" }[i];
            case "touch_controls": return new String[] { "Only when no controller is connected", "Always on screen", "Never" }[i];
            case "panel_key": return new String[] { null, "Pauses the game without this", "The High Speed booster without this, unless Memoria's settings changed it", "Fast dialog without this, unless Memoria's settings changed it" }[i];
            case "stretch": return new String[] { "Black bars where the picture is narrower than the screen",
                    "Areas drawn 4:3 are stretched sideways to the screen's width",
                    "Also the 16:9 picture on wider screens (most phones), and the bars above and below on squarer ones" }[i];
            default: return null;
        }
    }

    // ---- the game's language, before it starts (GitHub issue 4, as FF7Recomp has it). The game
    // keeps its language in its system save data, which its title screen's language button
    // changes; a choice here replaces it each time the game starts (FF9_LANGUAGE: engine
    // Native/Compat.cs sets Memoria's ForceLanguage). -1 leaves it to the game.
    static final String[][] LANGUAGES = {
        { "-1", "As chosen on the title screen" }, { "0", "English (US)" }, { "1", "English (UK)" }, { "2", "日本語" },
        { "3", "Deutsch" }, { "4", "Français" }, { "5", "Italiano" }, { "6", "Español" },
    };

    private void languageSection(LinearLayout col) {
        TextView h = heading("Language");
        h.setPadding(0, dp(14), 0, dp(4));
        col.addView(h);
        col.addView(note("The game's text and menus, set each time the game starts. \"As chosen on the title screen\" leaves it to the game's own language button."));
        RadioGroup rg = new RadioGroup(this);
        String cur = String.valueOf(Settings.prefs(this).getInt("language", -1));
        for (String[] l : LANGUAGES) {
            RadioButton r = new RadioButton(this);
            r.setId(View.generateViewId());
            r.setText(l[1]);
            rg.addView(r);
            if (l[0].equals(cur)) r.setChecked(true);
            r.setOnClickListener(x -> {
                Settings.prefs(this).edit().putInt("language", Integer.parseInt(l[0])).apply();
                status.setText(l[0].equals("-1") ? "The game starts in the language chosen on its title screen." : "The game starts in " + l[1] + ".");
            });
        }
        col.addView(rg);
    }

    // ------------------------------------------------------------- the 2026-12-19 redesign (the user)
    // As FF8Recomp 0.4.28, in FF9's look: seven entries (Play, Mods, Saves, Settings, Controls, Game, Help);
    // pages that were entries of their own are tabs (L1 / R1). The window at the top is the HELP line: it
    // says what the row under the cursor does, so the pages show names and values only. Settings is seven
    // groups of rows, a name and its value each: A (or a tap) opens the choices, Left / Right step through
    // them. The rows are made from Settings.OPTIONS, so every setting keeps its key and what it does.

    private final java.util.WeakHashMap<View, String> helpOf = new java.util.WeakHashMap<>();
    private String statusText = "";
    private LinearLayout tabBar;
    private String settingsGroup;              // a group's title, or null: the list of groups
    private String settingsQuery = "";

    private static final String[][] MENU_HELP = {
        { "home", "Start the game. The settings people change most are below it." },
        { "mods", "Your mods, more mods to get, and their downloads. L1 / R1 switch between them." },
        { "states", "Save states, the game's own saves, and Steam Cloud. L1 / R1 switch between them." },
        { "settings", "Seven groups; each shows what it is set to. Or find a setting by name." },
        { "controls", "Every button shortcut in one place, the controller's buttons and the on-screen pad." },
        { "game", "Your copy of FINAL FANTASY IX, the app's update, and achievements." },
        { "report", "Report a problem: makes a zip with the logs for the developer." } };

    /** Settings' groups: title, what HELP says, then its rows: Settings.OPTIONS keys, or "@" rows built here. */
    private static final String[][] SETTING_GROUPS = {
        { "Picture", "How the game looks: shape, sharpness, colour, filters and shaders.",
            "widescreen", "stretch", "resolution", "saturation", "sharpen", "@crt", "@slang", "mod_overlay", "show_fps" },
        { "Speed and frame rate", "How fast and how smoothly the game runs.",
            "fps", "@framegen", "speed", "speed_steps", "speed_only" },
        { "Game rules", "The game's boosters, battles and dialog, and Memoria's own settings.",
            "boosters", "bplus_revive", "turbo_dialog", "battle_camera", "rumble", "@memoria", "@memoria_ini" },
        { "Second screen", "The lower screen of a two-screen device, or the space beside or below the game on one screen.",
            "bottom_screen", "second_style", "@layout", "ds_view_below", "panel_button", "bottom_buttons", "battle_ui", "battle_full",
            "panel_dim", "missables", "swap_screens", "guide_button", "@guide" },
        { "Sound and text", "Language, volumes, voices and the launcher's sounds.",
            "@language", "music_volume", "sound_volume", "voice_boost", "menu_sounds" },
        { "Start and updates", "What happens when you open FF9Recomp, the launcher's rotation, and updates.",
            "quick_launch", "close_after_game", "start", "skip_intros", "launcher_rotation", "rotation_lock", "pip", "@update" },
        { "Storage", "Where your game files, mods and saves are kept, and the temporary files.", "@storage" } };

    /** The Controls tabs' rows (searched with Settings). */
    private static final String[] BUTTON_ROWS = { "swap_confirm", "analog_run", "@buttonmap", "@keyboard" };
    private static final String[] ONSCREEN_ROWS = { "touch_controls", "touch_dpad", "touch_autohide", "touch_haptic", "touch_haptic_strength", "@arrange", "@shown" };

    /** The tabs of each menu entry: page, name, ... (the first is the entry's own page). */
    private static final String[][] TABS = {
        { "mods", "Installed", "catalog", "Get mods", "downloads", "Downloads" },
        { "states", "Save states", "savefiles", "Save files", "cloud", "PC and Steam Cloud" },
        { "controls", "Shortcuts", "buttons", "Buttons", "onscreen", "On-screen pad" },
        { "game", "Files", "achievements", "Achievements" } };

    private static String[] tabsOf(String p) {
        for (String[] t : TABS) for (int i = 0; i < t.length; i += 2) if (t[i].equals(p)) return t;
        return null;
    }

    /** The menu entry a page belongs to. */
    private String menuOf(String p) {
        if (p.equals("mod")) p = modBack;
        if (p.equals("memoria")) return "settings";
        String[] t = tabsOf(p);
        return t != null ? t[0] : p;
    }

    private void fillTabs() {
        if (tabBar == null) return;
        tabBar.removeAllViews();
        String[] t = tabsOf(page.equals("mod") ? modBack : page);
        if (t == null) { tabBar.setVisibility(View.GONE); return; }
        tabBar.setVisibility(View.VISIBLE);
        int waiting = DownloadQueue.get(this).pendingCount();
        for (int i = 0; i < t.length; i += 2) {
            final String to = t[i];
            String name = t[i + 1] + (to.equals("downloads") && waiting > 0 ? " (" + waiting + ")" : "");
            Button b = small(name, v -> show(to));
            boolean on = to.equals(page) || page.equals("mod") && to.equals(modBack);
            b.setTextColor(on ? ACCENT : DIM);
            b.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            if (!on) b.setBackground(hot(6));
            helpOf.put(b, t[i + 1] + (on ? "" : ".") + "  L1 / R1 switch the tabs.");
            tabBar.addView(b);
        }
        TextView keys = text("L1  R1", smallScreen ? 12 : 13, DIM);
        keys.setPadding(dp(10), 0, 0, 0);
        tabBar.addView(keys);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) tabBar.getLayoutParams();
        if (lp != null) { lp.bottomMargin = dp(smallScreen ? 4 : 8); tabBar.setLayoutParams(lp); }
    }

    private void switchTab(int dir) {
        String cur = page.equals("mod") ? modBack : page;
        String[] t = tabsOf(cur);
        if (t == null) return;
        for (int i = 0; i < t.length; i += 2) if (t[i].equals(cur)) {
            int n = t.length / 2, k = ((i / 2 + dir) % n + n) % n;
            Sfx.play(this, Sfx.CURSOR);
            boolean inPage = inContent(getCurrentFocus());
            show(t[2 * k]);
            if (!inPage) { Button m = nav.get(t[0]); if (m != null) m.requestFocus(); }
            return;
        }
    }

    /** The HELP line: what the focused view (or what holds it) is for, else the launcher's state. */
    private void showHelp(View focused) {
        if (status == null) return;
        String h = null;
        for (View v = focused; v != null && h == null; v = v.getParent() instanceof View ? (View) v.getParent() : null) h = helpOf.get(v);
        status.setText(h != null ? h : statusText);
    }

    // ---- rows: a name and its value, lit under the cursor ----

    private LinearLayout settingRow(String label, String value, String help, View.OnClickListener l) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setFocusable(true);
        r.setClickable(true);
        r.setMinimumHeight(dp(smallScreen ? 34 : 42));
        r.setPadding(dp(10), dp(4), dp(12), dp(4));
        TextView a = text(label, smallScreen ? 15 : 17, TEXT);
        r.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = text(value == null ? "" : value, smallScreen ? 14 : 16, ACCENT);
        v.setSingleLine(true);
        v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        v.setMaxWidth(dp(smallScreen ? 200 : 380));
        v.setPadding(dp(12), 0, 0, 0);
        r.addView(v);
        r.setBackground(hot(6));
        sounds(r);
        r.setOnClickListener(x -> { showHelp(x); if (l != null) l.onClick(x); });
        r.setTag("focus:row:" + label);
        if (help != null && !help.isEmpty()) helpOf.put(r, help);
        return r;
    }

    private static void setRowValue(View row, String value) {
        if (row instanceof LinearLayout && ((LinearLayout) row).getChildCount() > 1) ((TextView) ((LinearLayout) row).getChildAt(1)).setText(value);
    }

    /** A small title over a few rows. */
    private TextView rowsTitle(String s, boolean first) {
        TextView t = text(s.toUpperCase(java.util.Locale.ROOT), smallScreen ? 12 : 13, ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.06f);
        t.setPadding(dp(10), first ? 0 : dp(14), 0, dp(2));
        return t;
    }

    /** A row for one of Settings.OPTIONS: A opens its choices (a switch flips), Left / Right step. */
    private View optionRow(Settings.Option o, String where) {
        String help = o.note == null ? "" : o.note;
        if (where != null) help = "(" + where + ") " + help;
        final LinearLayout[] row = new LinearLayout[1];
        row[0] = settingRow(o.label, Settings.valueText(this, o), help, v -> {
            if (o.isBool()) { setOption(o, Settings.get(this, o) == 0 ? 1 : 0); setRowValue(row[0], Settings.valueText(this, o)); return; }
            CharSequence[] items = new CharSequence[o.choices.length];
            for (int i = 0; i < items.length; i++) items[i] = withNote(o.choices[i], choiceNote(o.key, i));
            choose(o.label, items, Settings.get(this, o), w -> { setOption(o, w); setRowValue(row[0], Settings.valueText(this, o)); });
        });
        row[0].setOnKeyListener((v, code, e) -> {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                int n = o.isBool() ? 2 : o.choices.length;
                int to = Settings.get(this, o) + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                if (o.isBool()) to = (to + 2) % 2;
                if (to >= 0 && to < n) { Sfx.play(this, Sfx.CURSOR); setOption(o, to); setRowValue(row[0], Settings.valueText(this, o)); }
            }
            return true;
        });
        return row[0];
    }

    /** Sets an option as its old radio button or checkbox did, with what came with it. */
    private void setOption(Settings.Option o, int v) {
        Settings.set(this, o, v);
        updateStatus();
        if (o.key.equals("touch_haptic_strength") || o.key.equals("touch_haptic")) {   // felt as it is picked
            Haptics.setMode(Haptics.saved(Settings.prefs(this)));
            Haptics.setStrength(Settings.prefs(this).getInt("touch_haptic_strength", Haptics.MEDIUM));
            if (getCurrentFocus() != null) Haptics.tap(getCurrentFocus(), android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        }
        if (o.key.equals("launcher_rotation")) { applyRotation(); content.post(this::relayoutIfTurned); }
        if (o.key.equals("fps") && Settings.prefs(this).getBoolean("framegen", false) && !FrameGen.useful(v))
            status.setText("Frame generation works with Frame rate on Original: the smooth ones already fill in frames.");
    }

    /** A window with the choices, the one in use marked; picking runs then. */
    private void choose(String title, CharSequence[] items, int cur, java.util.function.IntConsumer then) {
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
                .setSingleChoiceItems(items, cur, (d, w) -> { d.dismiss(); Sfx.play(this, Sfx.CURSOR); then.accept(w); })
                .setNegativeButton("Cancel", null).show());
    }

    /** The rows of a group, or of a Controls tab; where: shown in HELP (search). */
    private void addRows(LinearLayout col, String[] keys, int from, String where) {
        for (int i = from; i < keys.length; i++) {
            String k = keys[i];
            if (!k.startsWith("@")) {
                Settings.Option o = Settings.find(k);
                if (o != null) col.addView(optionRow(o, where));
                continue;
            }
            addSpecialRow(col, k.substring(1), where);
        }
    }

    private static final String[] LAYOUTS = { "The game alone", "Portrait (phones)", "Side by side (wide screens)", "Side by side, panels on the left" };
    private static final String[] LAYOUT_NOTES = { "The second screen's panels on a second screen, or over the game with Button for the panels",
            "Hold the phone upright: the game on top, the panels and touch controls under it",
            "The game and the panels beside each other on one screen; held upright it is like Portrait",
            "The same, with the panels at the game's left" };

    private int layoutChoice() {
        android.content.SharedPreferences p = Settings.prefs(this);
        return p.getBoolean("side", false) ? (p.getBoolean("side_left", false) ? 3 : 2) : p.getBoolean("portrait", false) ? 1 : 0;
    }

    private int crtChoice() {
        android.content.SharedPreferences p = Settings.prefs(this);
        return p.getBoolean("crt_filter", false) ? 1 + Settings.crtStyle(p) : 0;
    }

    private String languageName() {
        String cur = String.valueOf(Settings.prefs(this).getInt("language", -1));
        for (String[] l : LANGUAGES) if (l[0].equals(cur)) return l[1];
        return LANGUAGES[0][1];
    }

    /** The rows Settings.OPTIONS doesn't hold one to one. */
    private void addSpecialRow(LinearLayout col, String k, String where) {
        String pre = where == null ? "" : "(" + where + ") ";
        android.content.SharedPreferences p = Settings.prefs(this);
        final LinearLayout[] row = new LinearLayout[1];
        switch (k) {
            case "crt": {
                String[] names = new String[Settings.CRT_STYLES.length + 1];
                CharSequence[] items = new CharSequence[names.length];
                names[0] = "Off";
                items[0] = "Off";
                for (int i = 0; i < Settings.CRT_STYLES.length; i++) { names[i + 1] = Settings.CRT_STYLES[i][0]; items[i + 1] = withNote(names[i + 1], Settings.CRT_STYLES[i][1]); }
                col.addView(settingRow("CRT filter", names[crtChoice()], pre + "An old TV's look over the game (scanlines on its 240 lines), and lines over the panels. One choice: off, or the filter's style.", v -> choose("CRT filter", items, crtChoice(), w -> {
                    if (w == 0) p.edit().putBoolean("crt_filter", false).apply();
                    else p.edit().putBoolean("crt_filter", true).putInt("crt_style", w - 1).apply();
                    updateStatus();
                    refresh();
                })));
                if (crtChoice() > 0 && where == null) {
                    col.addView(row[0] = settingRow("    Curvature", Settings.crtCurvature(p) ? "On" : "Off", "A rounded tube: the picture bulges towards its corners.", v -> {
                        p.edit().putBoolean("crt_curvature", !Settings.crtCurvature(p)).apply();
                        setRowValue(v, Settings.crtCurvature(p) ? "On" : "Off");
                    }));
                    col.addView(settingRow("    Vignette", Settings.crtVignette(p) ? "On" : "Off", "Darker edges and corners.", v -> {
                        p.edit().putBoolean("crt_vignette", !Settings.crtVignette(p)).apply();
                        setRowValue(v, Settings.crtVignette(p) ? "On" : "Off");
                    }));
                }
                return;
            }
            case "layout": {
                CharSequence[] items = new CharSequence[LAYOUTS.length];
                for (int i = 0; i < items.length; i++) items[i] = withNote(LAYOUTS[i], LAYOUT_NOTES[i]);
                col.addView(row[0] = settingRow("On one screen", LAYOUTS[layoutChoice()], pre + "Where the game and the second screen's panels go on a device with one screen. "
                        + "In the game, the button at the top of Side by side's panels hides them; the tab at the screen's edge brings them back.", v -> choose("On one screen", items, layoutChoice(), w -> {
                    android.content.SharedPreferences.Editor ed = p.edit();
                    ed.putBoolean("portrait", w == 1).putBoolean("side", w >= 2);
                    if (w >= 2) ed.putBoolean("side_left", w == 3);
                    ed.apply();
                    updateStatus();
                    setRowValue(row[0], LAYOUTS[layoutChoice()]);
                })));
                return;
            }
            case "language": {
                CharSequence[] items = new CharSequence[LANGUAGES.length];
                int cur = 0;
                String now = String.valueOf(p.getInt("language", -1));
                for (int i = 0; i < items.length; i++) { items[i] = LANGUAGES[i][1]; if (LANGUAGES[i][0].equals(now)) cur = i; }
                final int c0 = cur;
                col.addView(row[0] = settingRow("Language", languageName(), pre + "The game's text and menus, set each time the game starts. \"As chosen on the title screen\" leaves it to the game's own language button.",
                        v -> choose("Language", items, c0, w -> {
                            p.edit().putInt("language", Integer.parseInt(LANGUAGES[w][0])).apply();
                            refresh();
                        })));
                return;
            }
            case "slang": {
                String preset = slangPreset();
                col.addView(settingRow("RetroArch shader", preset.isEmpty() ? "None" : new File(preset).getName().replace(".slangp", ""),
                        pre + "Any RetroArch shader preset (.slangp): CRT-Royale, Guest's CRT shaders, handheld LCDs, upscalers and more. It takes the place of the CRT filter. A opens its page.",
                        v -> { settingsGroup = "Picture"; settingsQuery = ""; subPage = "slang"; shownPage = null; refresh(); focusFirstSetting(); }));
                return;
            }
            case "framegen": {
                boolean have = FrameGen.dll(install.files).isFile();
                col.addView(settingRow("Frame generation", !have ? "needs Lossless.dll" : p.getBoolean("framegen", false) ? "On" : "Off",
                        pre + "Lossless Scaling's frames between the game's own, up to 60 a second, with Frame rate on Original. Needs your own Lossless.dll. A opens its page.",
                        v -> { settingsGroup = "Speed and frame rate"; settingsQuery = ""; subPage = "framegen"; shownPage = null; refresh(); focusFirstSetting(); }));
                return;
            }
            case "memoria":
                col.addView(settingRow("Memoria's own settings", "›", pre + "As Memoria's launcher on the PC has them: shaders, battles, the card game, the world map camera, cheats and more.", v -> show("memoria")));
                return;
            case "memoria_ini":
                col.addView(settingRow("Edit Memoria.ini", "›", pre + "Every Memoria setting as text.", v -> editMemoriaIni()));
                return;
            case "guide": {
                String url = p.getString("guide_url", "");
                col.addView(settingRow("Guide page", url.isEmpty() ? "None" : url, pre + "A walkthrough page of your choice on the second screen: Select + L1, or the book on the panels, opens it. "
                        + "It opens on the page you left it on; a new address starts over.", v -> {
                    LinearLayout box = column();
                    box.setPadding(dp(20), dp(8), dp(20), 0);
                    android.widget.EditText e = new android.widget.EditText(this);
                    e.setSingleLine(true);
                    e.setHint("https://... (a guide page you like)");
                    e.setText(p.getString("guide_url", ""));
                    e.setTextColor(TEXT);
                    e.setHintTextColor(DIM);
                    e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
                    box.addView(e);
                    styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Guide page").setView(box)
                            .setPositiveButton("OK", (d, w) -> { p.edit().putString("guide_url", e.getText().toString().trim()).apply(); refresh(); })
                            .setNeutralButton("None", (d, w) -> { p.edit().putString("guide_url", "").apply(); refresh(); })
                            .setNegativeButton("Cancel", null).show());
                }));
                return;
            }
            case "update": {
                Updater.Release up = Updater.available;
                col.addView(settingRow("Updates", up != null ? up.version + " is out" : "FF9Recomp " + Reports.version(this),
                        pre + (up != null ? "Version " + up.version + " is out: your imported game, mods and saves are kept. A updates." : "Checked when the launcher opens. A checks now."),
                        v -> updateOrCheck()));
                return;
            }
            case "storage":
                if (where != null) { col.addView(settingRow("Storage", storageName(), pre + "Where your game, mods and saves are kept.", v -> openSettingsGroup("Storage"))); return; }
                storageSection(col);
                tempFilesSection(col);
                return;
            case "buttonmap":
                if (where != null) { col.addView(settingRow("Button layout", "›", pre + "Make any button of the controller work as another.", v -> show("buttons"))); return; }
                col.addView(rowsTitle("Button layout", false));
                TextView n = note("Make any button of the controller work as another: the two swap, so none is lost. Swap confirm and cancel comes on top of this, "
                        + "the Select shortcuts follow it, and a shortcut's own button does only its shortcut.");
                n.setPadding(dp(10), 0, 0, 0);
                col.addView(n);
                ViewGroup maps = buttons();
                fillButtonMap(maps, -1);
                col.addView(maps);
                col.addView(row[0] = settingRow("Also on the on-screen pad", p.getBoolean("button_map_touch", false) ? "On" : "Off",
                        pre + "The touch pad's buttons work as you set them here, as the controller's do.", v -> {
                    p.edit().putBoolean("button_map_touch", !p.getBoolean("button_map_touch", false)).apply();
                    setRowValue(row[0], p.getBoolean("button_map_touch", false) ? "On" : "Off");
                }));
                return;
            case "keyboard":
                col.addView(settingRow("Keyboard", "arrows · Enter · Esc · Tab", pre + "Arrows or WASD move, Enter confirm, Esc cancel, Tab menu, Q/E L1/R1, Backslash Select, P Start.", null));
                return;
            case "arrange":
                col.addView(settingRow("Arrange touch controls", "›", pre + "Move and size the on-screen buttons where your thumbs are.", v -> startActivity(new Intent(this, TouchLayoutActivity.class))));
                return;
            case "shown":
                col.addView(settingRow("Buttons shown", "›", pre + "Which buttons the on-screen pad has: the right stick, L3 and R3 too.", v -> TouchLayoutActivity.buttonsShown(this, p, () -> { })));
                return;
            default: break;
        }
    }

    private String storageName() {
        int place = Storage.place(this);
        return place == Storage.CUSTOM ? "Your own folder" : place == Storage.SD ? "SD card" : "Internal storage";
    }

    // ---- Settings: the groups, a group, search ----

    private String subPage;     // a group's page of its own (RetroArch shaders, frame generation), or null

    private View settingsPage() {
        LinearLayout col = column();
        if (settingsGroup != null) {
            String[] g = group(settingsGroup);
            if (g == null) { settingsGroup = null; return settingsPage(); }
            LinearLayout back = settingRow("‹  " + (subPage != null ? g[0] : "Settings"), "", subPage != null ? "Back to " + g[0] + " (B)." : "Back to the seven groups (B).", v -> closeSettingsGroup());
            ((TextView) back.getChildAt(0)).setTextColor(DIM);
            col.addView(back);
            if ("slang".equals(subPage) && SlangShaders.ENABLED) slangSection(col);
            else if ("framegen".equals(subPage)) frameGenSection(col);
            else {
                subPage = null;
                col.addView(rowsTitle(g[0], false));
                addRows(col, g, 2, null);
            }
            return col;
        }
        android.widget.EditText q = new android.widget.EditText(this);
        q.setSingleLine(true);
        q.setHint("Find a setting: speed, DS view, CRT, hotkey…");
        q.setText(settingsQuery);
        q.setTextSize(smallScreen ? 15 : 17);
        q.setTextColor(TEXT);
        q.setHintTextColor(DIM);
        q.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        helpOf.put(q, "Type part of a setting's name or what it does; the settings that match show below.");
        col.addView(q, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout list = column();
        col.addView(list);
        fillSettingsList(list);
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                if (e.toString().equals(settingsQuery)) return;
                settingsQuery = e.toString();
                fillSettingsList(list);
                theme(list);
            }
        });
        return col;
    }

    private static String[] group(String title) {
        for (String[] g : SETTING_GROUPS) if (g[0].equals(title)) return g;
        return null;
    }

    private void openSettingsGroup(String title) {
        settingsGroup = title;
        settingsQuery = "";
        subPage = null;
        if (!page.equals("settings")) page = "settings";
        shownPage = null;            // a new page: from its top
        refresh();
        focusFirstSetting();
    }

    /** In a group the cursor starts on its first setting, under the Back row. */
    private void focusFirstSetting() {
        content.post(() -> {
            View back = firstFocusable(content);
            if (back == null) return;
            View n = back.focusSearch(View.FOCUS_DOWN);
            (n != null && inContent(n) ? n : back).requestFocus();
        });
    }

    private void closeSettingsGroup() {
        String was = settingsGroup;
        if (subPage != null) { subPage = null; shownPage = null; refresh(); focusContent(); return; }
        settingsGroup = null;
        shownPage = null;
        refresh();
        View f = content.findViewWithTag("focus:row:" + was);
        if (f != null) f.post(f::requestFocus); else focusContent();
    }

    private void fillSettingsList(LinearLayout list) {
        list.removeAllViews();
        String q = settingsQuery.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) {
            for (String[] g : SETTING_GROUPS) list.addView(settingRow(g[0], groupSummary(g[0]) + "  ›", g[1], v -> openSettingsGroup(g[0])));
            return;
        }
        // every group's rows and the Controls tabs', those whose name, note or choices have the words
        LinearLayout all = column();
        for (String[] g : SETTING_GROUPS) addRows(all, g, 2, "Settings › " + g[0]);
        addRows(all, BUTTON_ROWS, 0, "Controls › Buttons");
        addRows(all, ONSCREEN_ROWS, 0, "Controls › On-screen pad");
        all.addView(settingRow("Shortcuts (hotkeys)", "›", "(Controls › Shortcuts) Fast-forward, save states, the panels, leaving the game: every button shortcut, each with a button of its own if you like.", v -> show("controls")));
        all.addView(optionRow(Settings.find("panel_key"), "Controls › Shortcuts"));
        java.util.List<View> rows = new java.util.ArrayList<>();
        for (int i = 0; i < all.getChildCount(); i++) rows.add(all.getChildAt(i));
        all.removeAllViews();
        int found = 0;
        for (View v : rows) {
            if (!(v.getTag() instanceof String) || !((String) v.getTag()).startsWith("focus:row:")) continue;
            String name = ((String) v.getTag()).substring(10), help = helpOf.get(v) == null ? "" : helpOf.get(v);
            Settings.Option o = null;
            for (Settings.Option x : Settings.OPTIONS) if (x.label.equals(name)) o = x;
            String hay = (name + " " + help + (o != null && !o.isBool() ? " " + String.join(" ", o.choices) : "")).toLowerCase(java.util.Locale.ROOT);
            if (!hay.contains(q)) continue;
            list.addView(v);
            found++;
        }
        if (found == 0) { TextView t = text("Nothing matches. Try another word.", 15, DIM); t.setPadding(dp(10), dp(12), 0, 0); list.addView(t); }
    }

    /** What a group is set to now, in a few words. */
    private String groupSummary(String g) {
        android.content.SharedPreferences p = Settings.prefs(this);
        switch (g) {
            case "Picture": return (p.getBoolean("widescreen", true) ? "Widescreen" : "4:3") + " · " + Settings.valueText(this, Settings.find("resolution"));
            case "Speed and frame rate": return Settings.valueText(this, Settings.find("fps")) + " · booster " + Settings.valueText(this, Settings.find("speed"));
            case "Game rules": return "Boosters " + Settings.valueText(this, Settings.find("boosters")).toLowerCase(java.util.Locale.ROOT);
            case "Second screen": return !p.getBoolean("bottom_screen", true) ? "Off" : Settings.valueText(this, Settings.find("second_style"));
            case "Sound and text": return languageName();
            case "Start and updates": return Settings.get(this, Settings.find("quick_launch")) != 0 ? "Quick Launch" : "Launcher first";
            case "Storage": return storageName();
            default: return "";
        }
    }

    // ---- Play: start, the newest save state, and the settings people change most ----

    private View homePage() {
        LinearLayout col = column();
        col.addView(rowsTitle(Settings.get(this, Settings.find("start")) != 0 ? "Continue" : "Play", true));
        TextView head = text(!install.hasGame() ? "Import FINAL FANTASY IX first (Game)." : gameMissing != null ? gameMissing
                : Settings.get(this, Settings.find("start")) != 0 ? "Straight back to the place you were last." : "From the title screen.", smallScreen ? 16 : 20, TEXT);
        head.setPadding(dp(10), dp(2), 0, dp(4));
        col.addView(head);
        ViewGroup r = buttons();
        r.setPadding(dp(10), dp(2), 0, dp(6));
        Button pb = button("Play", v -> play());
        pb.setTextSize(smallScreen ? 17 : 21);
        pb.setTypeface(Typeface.DEFAULT_BOLD);
        pb.setEnabled(gameReady && !busy);
        pb.setTag("focus:home:play");
        helpOf.put(pb, gameReady ? "Starts the game with profile " + ModProfiles.active(this) + ". Start on the controller does the same from anywhere." : statusText);
        r.addView(pb);
        int newest = 0;
        long when = 0;
        for (int i = 1; i <= SaveStates.SLOTS; i++)
            if (SaveStates.used(this, i) && SaveStates.data(this, i).lastModified() > when) { when = SaveStates.data(this, i).lastModified(); newest = i; }
        if (newest > 0) {
            final int slot = newest;
            Button here = button("Play from save state " + slot, v -> resume(slot));
            helpOf.put(here, "Slot " + slot + ": " + SaveStates.describe(this, slot) + ". The game starts at the start of that place.");
            here.setEnabled(gameReady && !busy);
            r.addView(here);
        }
        Button saves = button("Saves…", v -> show("states"));
        helpOf.put(saves, "Your save states, the game's saves, and Steam Cloud.");
        r.addView(saves);
        col.addView(r);
        col.addView(rowsTitle("At a glance", false));
        for (String k : new String[] { "fps", "second_style", "speed", "widescreen" }) col.addView(optionRow(Settings.find(k), null));
        col.addView(settingRow("Mod profile", ModProfiles.active(this) + "  ›", "Which mods are on. Mods > Installed switches, makes and shares profiles.", v -> show("mods")));
        return col;
    }

    // ---- Controls > Shortcuts: every button shortcut, one line each ----

    private static final String[] SHORTCUT_NAMES = { "Fast-forward on / off", "Keep a save state", "Guide or party panels", "Leave the game" };
    private static final String[] SHORTCUT_COMBOS = { "Select + R2", "Select + R1", "Select + L1", "hold Select + Start" };
    private static final String[] SHORTCUT_HELP = {
        "The High Speed booster on or off (fast-forward). What it steps through: Settings › Speed and frame rate › Speed button.",
        "Keeps the place the party is in; Saves › Save states plays from it.",
        "On two-screen devices: the guide page or the party panels on the second screen.",
        "Hold for a second: leaves the game." };

    /** What a button does now in game, apart from shortcut `except`'s own button. */
    private String usesOf(int code, int except) {
        java.util.List<String> u = new java.util.ArrayList<>();
        android.content.SharedPreferences p = Settings.prefs(this);
        for (int i = 0; i < GameActivity.HOTKEYS.length; i++)
            if (i != except && p.getInt(GameActivity.HOTKEYS[i], 0) == code) u.add("its own button for " + SHORTCUT_NAMES[i].toLowerCase(java.util.Locale.ROOT));
        int pk = p.getInt("panel_key", 0);
        if (pk == 1 && code == KeyEvent.KEYCODE_BUTTON_START || pk == 2 && code == KeyEvent.KEYCODE_BUTTON_THUMBL || pk == 3 && code == KeyEvent.KEYCODE_BUTTON_THUMBR)
            u.add("opening the panels");
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_THUMBL: if (pk != 2) u.add("High Speed (Memoria's own button)"); break;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                if (pk != 3) u.add("fast dialog (Memoria's own button)");
                if (p.getBoolean("battle_camera", true)) u.add("in battle, the game's camera view");
                break;
            case KeyEvent.KEYCODE_BUTTON_SELECT: u.add("every Select + … shortcut"); u.add("the game's Select"); break;
            case KeyEvent.KEYCODE_BUTTON_START: u.add("the game's pause, and Select + Start"); break;
            case KeyEvent.KEYCODE_BUTTON_L1: u.add("the game's L1"); u.add("Select + L1"); break;
            case KeyEvent.KEYCODE_BUTTON_R1: u.add("the game's R1"); u.add("Select + R1"); break;
            case KeyEvent.KEYCODE_BUTTON_R2: u.add("the game's R2"); u.add("Select + R2"); break;
            case KeyEvent.KEYCODE_BUTTON_L2: u.add("the game's L2"); if (p.getBoolean("battle_camera", true)) u.add("in battle, the camera's zoom"); break;
            default: u.add("the game's " + keyName(code));
        }
        return String.join(", ", u);
    }

    /** A shortcut's own button: press one, or pick one; the list says what each does now, and
     *  taking one that's in use says what it takes over first. */
    private void pickShortcutButton(int i) {
        String key = GameActivity.HOTKEYS[i];
        CharSequence[] items = new CharSequence[HOTKEY_PICK_NAMES.length];
        for (int k = 0; k < items.length; k++) items[k] = withNote(HOTKEY_PICK_NAMES[k], usesOf(HOTKEY_PICK_CODES[k], i));
        AlertDialog d = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(SHORTCUT_NAMES[i] + ": press a controller button, or pick one")
                .setItems(items, (x, w) -> confirmShortcut(i, HOTKEY_PICK_CODES[w]))
                .setPositiveButton("None", (x, w) -> { Settings.prefs(this).edit().putInt(key, 0).apply(); refresh(); })
                .setNegativeButton("Cancel", null)
                .show());
        d.setOnKeyListener((x, code, e) -> {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_BUTTON_A:
                case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN:
                case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_UNKNOWN:
                    return false;
            }
            if (e.getAction() != KeyEvent.ACTION_UP) return true;
            d.dismiss();
            confirmShortcut(i, code);
            return true;
        });
    }

    private void confirmShortcut(int i, int code) {
        if (Settings.prefs(this).getInt(GameActivity.HOTKEYS[i], 0) == code) return;
        ask("Use " + keyName(code) + "?", keyName(code) + " then does only " + SHORTCUT_NAMES[i].toLowerCase(java.util.Locale.ROOT) + " in game, the controller's and the on-screen pad's. "
                + "It stops doing: " + usesOf(code, i) + ".", "Use " + keyName(code), () -> {
            if (code == KeyEvent.KEYCODE_BUTTON_START && Settings.prefs(this).getInt("panel_key", 0) == 1
                    || code == KeyEvent.KEYCODE_BUTTON_THUMBL && Settings.prefs(this).getInt("panel_key", 0) == 2
                    || code == KeyEvent.KEYCODE_BUTTON_THUMBR && Settings.prefs(this).getInt("panel_key", 0) == 3)
                Settings.prefs(this).edit().putInt("panel_key", 0).apply();   // a button does one thing
            setHotkey(i, code);
            refresh();
        });
    }

    private View shortcutsPage() {
        LinearLayout col = column();
        android.content.SharedPreferences p = Settings.prefs(this);
        col.addView(rowsTitle("In the game", true));
        for (int i = 0; i < GameActivity.HOTKEYS.length; i++) {
            final int k = i;
            int code = p.getInt(GameActivity.HOTKEYS[i], 0);
            col.addView(settingRow(SHORTCUT_NAMES[i], SHORTCUT_COMBOS[i] + (code != 0 ? "   or  " + keyName(code) : ""),
                    SHORTCUT_HELP[i] + (code != 0 ? " " + keyName(code) + " does it too, and only that." : "") + " A: give it a button of its own too.", v -> pickShortcutButton(k)));
        }
        Settings.Option pk = Settings.find("panel_key");
        View pr = optionRow(pk, null);
        ((TextView) ((LinearLayout) pr).getChildAt(0)).setText("Open the panels (one screen)");
        col.addView(pr);
        col.addView(rowsTitle("Memoria's own and the battle camera", false));
        String l3 = takenBy(KeyEvent.KEYCODE_BUTTON_THUMBL, 2), r3 = takenBy(KeyEvent.KEYCODE_BUTTON_THUMBR, 3);
        col.addView(settingRow("High Speed", l3 == null ? "L3" : "L3 does " + l3, "Memoria's own button for the High Speed booster, unless a shortcut above takes L3.", null));
        col.addView(settingRow("Fast dialog", r3 == null ? "R3" : "R3 does " + r3, "Memoria's own button for fast dialog, unless a shortcut above takes R3.", null));
        col.addView(settingRow("Battle camera", p.getBoolean("battle_camera", true) ? "right stick · L2 + stick · R3" : "off",
                "In battle the right stick turns the camera, L2 with the right stick zooms, and R3 puts the game's own view back. Settings › Game rules › Battle camera.", v -> openSettingsGroup("Game rules")));
        col.addView(settingRow("Keyboard", "arrows · Enter · Esc · Tab", "Arrows or WASD move, Enter confirm, Esc cancel, Tab menu, Q/E L1/R1, Backslash Select, P Start.", null));
        return col;
    }

    /** The shortcut that has taken a button (its own button, or the panels' with panel_key == pk), or null. */
    private String takenBy(int code, int pk) {
        android.content.SharedPreferences p = Settings.prefs(this);
        for (int i = 0; i < GameActivity.HOTKEYS.length; i++) if (p.getInt(GameActivity.HOTKEYS[i], 0) == code) return SHORTCUT_NAMES[i].toLowerCase(java.util.Locale.ROOT);
        if (p.getInt("panel_key", 0) == pk) return "the panels";
        return null;
    }

    private View buttonsPage() {
        LinearLayout col = column();
        col.addView(rowsTitle("The controller", true));
        addRows(col, BUTTON_ROWS, 0, null);
        return col;
    }

    private View onScreenPage() {
        LinearLayout col = column();
        col.addView(rowsTitle("The on-screen pad", true));
        addRows(col, ONSCREEN_ROWS, 0, null);
        return col;
    }

    // ---- Saves' tabs ----

    private View saveFilesPage() {
        LinearLayout col = column();
        saveFilesSection(col);
        return col;
    }

    private View cloudPage() {
        LinearLayout col = column();
        col.addView(heading("Saves from the PC"));
        col.addView(note("Bring your PC saves: in the PC's AppData/LocalLow/SquareEnix/FINAL FANTASY IX/Steam/EncryptedSavedData, pick all the files at once "
                + "(SavedData_ww.dat and Memoria's SavedData_ww_Memoria_... files), or a zip of them. The saves here are put aside as a backup first. "
                + "Export puts every save here in one zip, to keep, or to bring back later with Import."));
        col.addView(saveFileButtons());
        TextView ch = heading("Steam Cloud");
        ch.setPadding(0, dp(14), 0, dp(4));
        col.addView(ch);
        cloudSavesSection(col);
        return col;
    }
    /** Under Settings > Display > CRT filter: its style, Curvature and Vignette (GitHub #74, as FF7Recomp's #114). */
    private void crtOptions(LinearLayout col, CheckBox crt) {
        android.content.SharedPreferences p = Settings.prefs(this);
        LinearLayout opts = new LinearLayout(this);
        opts.setOrientation(LinearLayout.VERTICAL);
        opts.setPadding(dp(32), 0, 0, 0);
        RadioGroup styles = new RadioGroup(this);
        int cur = Settings.crtStyle(p);
        for (int i = 0; i < Settings.CRT_STYLES.length; i++) {
            RadioButton r = new RadioButton(this);
            r.setId(View.generateViewId());
            r.setText(withNote(Settings.CRT_STYLES[i][0], Settings.CRT_STYLES[i][1]));
            styles.addView(r);
            if (i == cur) r.setChecked(true);
            final int v = i;
            r.setOnCheckedChangeListener((x, on) -> { if (on) { p.edit().putInt("crt_style", v).apply(); updateStatus(); } });
        }
        opts.addView(styles);
        CheckBox curve = new CheckBox(this);
        curve.setText(withNote("Curvature", "A rounded tube: the picture bulges towards its corners"));
        curve.setChecked(Settings.crtCurvature(p));
        curve.setOnCheckedChangeListener((x, on) -> p.edit().putBoolean("crt_curvature", on).apply());
        opts.addView(curve);
        CheckBox vignette = new CheckBox(this);
        vignette.setText(withNote("Vignette", "Darker edges and corners"));
        vignette.setChecked(Settings.crtVignette(p));
        vignette.setOnCheckedChangeListener((x, on) -> p.edit().putBoolean("crt_vignette", on).apply());
        opts.addView(vignette);
        opts.setVisibility(crt.isChecked() ? View.VISIBLE : View.GONE);
        crt.setOnCheckedChangeListener((x, on) -> {
            Settings.set(this, Settings.find("crt_filter"), on ? 1 : 0);
            updateStatus();
            opts.setVisibility(on ? View.VISIBLE : View.GONE);
        });
        col.addView(opts);
    }

    // ---- RetroArch shader presets (GitHub #74, from FF7Recomp's #114): SlangShaders, src/host/slang.c ----

    private static boolean slangBusy;

    private String slangPreset() { return Settings.prefs(this).getString("slang_preset", ""); }

    private void slangSection(LinearLayout col) {
        TextView h = heading("RetroArch shaders");
        h.setPadding(0, dp(14), 0, dp(4));
        col.addView(h);
        col.addView(note("Any RetroArch shader preset (.slangp): CRT-Royale, Guest's CRT shaders, handheld LCDs, upscalers and more, "
                + "with their own settings. It takes the place of the CRT filter above on the game's picture."));
        String cur = slangPreset();
        boolean have = !cur.isEmpty() && new File(SlangShaders.root(install.files), cur).isFile();
        col.addView(text("Shader: " + (have ? SlangShaders.label(cur) : "none"), 15, TEXT));
        String[] st = SlangShaders.lastStatus(install.files);
        if (have && st != null && !"on".equals(st[0]))
            col.addView(note("Last time it did not run (" + st[0] + (st[2].isEmpty() ? "" : ": " + st[2]) + "). The game used its own picture instead."));
        boolean pack = SlangShaders.havePack(install.files);
        boolean any = pack || !SlangShaders.presets(install.files).isEmpty();
        ViewGroup r = buttons();
        r.addView(button(any ? "Choose a shader..." : "Download RetroArch shaders (about 40 MB)", v -> { if (any) slangChooser(); else slangDownload(); }));
        if (have) r.addView(button("Shader settings...", v -> slangParams(cur)));
        if (have) r.addView(button("Turn the shader off", v -> { Settings.prefs(this).edit().putString("slang_preset", "").apply(); show("settings"); }));
        if (pack) r.addView(button("Download RetroArch shaders again", v -> slangDownload()));
        col.addView(r);
        col.addView(note("Your own presets work too: copy their folder into Android/data/com.ff9recomp/files/shaders."));
    }

    private void slangDownload() {
        if (slangBusy || JobService.busy()) return;
        slangBusy = true;
        status.setText("Downloading RetroArch shaders");
        new Thread(() -> {
            String err = SlangShaders.download(install.files, w -> runOnUiThread(() -> status.setText(w)));
            slangBusy = false;
            runOnUiThread(() -> {
                if (!isFinishing() && "settings".equals(page)) show("settings");
                status.setText(err != null ? "RetroArch shaders not downloaded: " + err : "RetroArch shaders downloaded. Choose one with Choose a shader.");
            });
        }).start();
    }

    private void slangChooser() {
        final java.util.List<String> all = SlangShaders.presets(install.files);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);
        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint("Search (crt, royale, guest, lcd...)");
        search.setSingleLine(true);
        search.setTextColor(TEXT);
        search.setHintTextColor(DIM);
        box.addView(search);
        final java.util.List<String> shown = new java.util.ArrayList<>(all);
        final android.widget.ArrayAdapter<String> ad = new android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1) {
            @Override public View getView(int pos, View convert, ViewGroup parent) {
                View v = super.getView(pos, convert, parent);
                if (v instanceof TextView) ((TextView) v).setTextColor(TEXT);
                return v;
            }
        };
        Runnable fill = () -> {
            String q = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            shown.clear();
            ad.clear();
            // every word typed must be in the shown name ("crt royale", "crt / crt-royale")
            String[] words = q.isEmpty() ? new String[0] : q.split("[\\s/]+");
            for (String p : all) {
                String l = SlangShaders.label(p);
                String ll = l.toLowerCase(java.util.Locale.ROOT);
                boolean ok = true;
                for (String w : words) if (!w.isEmpty() && !ll.contains(w)) { ok = false; break; }
                if (ok) { shown.add(p); ad.add(l); }
            }
        };
        fill.run();
        android.widget.ListView list = new android.widget.ListView(this);
        list.setAdapter(ad);
        box.addView(list, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(360)));
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) { fill.run(); }
        });
        final AlertDialog[] dlg = new AlertDialog[1];
        list.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= shown.size()) return;
            Settings.prefs(this).edit().putString("slang_preset", shown.get(pos)).apply();
            if (dlg[0] != null) dlg[0].dismiss();
            show("settings");
        });
        dlg[0] = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Choose a shader (" + all.size() + ")")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void slangParams(String preset) {
        final java.util.List<SlangShaders.Param> ps = SlangShaders.params(new File(SlangShaders.root(install.files), preset));
        final android.content.SharedPreferences p0 = Settings.prefs(this);
        final java.util.Map<String, Float> changed = SlangShaders.decode(p0.getString("slang_params:" + preset, ""));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        if (ps.isEmpty()) box.addView(text("This shader has no settings.", 15, TEXT));
        for (SlangShaders.Param p : ps) {
            final float step = p.step > 0 ? p.step : (p.max - p.min) / 100f;
            final int steps = step > 0 ? Math.max(1, Math.round((p.max - p.min) / step)) : 1;
            Float v0 = changed.get(p.name);
            final float start = v0 != null ? v0 : p.initial;
            final TextView label = text("", 14, TEXT);
            final java.util.function.Consumer<Float> say = v -> label.setText((p.desc.isEmpty() ? p.name : p.desc) + ": " + slangNumber(v));
            say.accept(start);
            box.addView(label);
            android.widget.SeekBar bar = new android.widget.SeekBar(this);
            bar.setMax(steps);
            bar.setProgress(Math.round((start - p.min) / (step > 0 ? step : 1)));
            bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar b, int x, boolean user) {
                    if (!user) return;
                    float v = Math.min(p.max, p.min + x * step);
                    if (Math.abs(v - p.initial) < step / 2) changed.remove(p.name); else changed.put(p.name, v);
                    say.accept(v);
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
                @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
            });
            box.addView(bar);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(SlangShaders.label(preset))
                .setView(sv)
                .setPositiveButton("Save", (d, w) -> p0.edit().putString("slang_params:" + preset, SlangShaders.encode(changed)).apply())
                .setNeutralButton("Defaults", (d, w) -> p0.edit().remove("slang_params:" + preset).apply())
                .setNegativeButton("Cancel", null)
                .show());
    }

    private static String slangNumber(float v) {
        if (v == Math.rint(v)) return String.valueOf((int) v);
        return String.format(java.util.Locale.ROOT, "%.3f", v).replaceAll("0+$", "");
    }

    /** Settings > Frame generation, with the player's own Lossless Scaling (FF8Recomp #8). */
    private void frameGenSection(LinearLayout col) {
        TextView h = heading("Frame generation");
        h.setPadding(0, dp(14), 0, dp(4));
        col.addView(h);
        android.content.SharedPreferences p = Settings.prefs(this);
        boolean have = FrameGen.dll(install.files).isFile();
        CheckBox on = new CheckBox(this);
        on.setText(withNote("Frame generation (Lossless Scaling)", "Shows up to 60 frames a second by making frames between the game's own, "
                + "with Frame rate on Original. Needs your own Lossless Scaling (bought on Steam) and Vulkan 1.3. "
                + "It adds a little delay and uses more battery; fast scenes can look smeared"));
        on.setEnabled(have);
        on.setChecked(have && p.getBoolean("framegen", false));
        on.setOnCheckedChangeListener((b, x) -> {
            p.edit().putBoolean("framegen", x).apply();
            if (x && !FrameGen.useful(p.getInt("fps", 1))) status.setText("Frame generation works with Frame rate on Original: the smooth ones already fill in frames.");
        });
        col.addView(on);
        if (have && !FrameGen.useful(p.getInt("fps", 1)))
            col.addView(note("It does nothing with the smooth frame rates, which already fill in frames. Choose Original above to use it."));
        if (!have) col.addView(note("FF9Recomp does not include it: it uses Lossless.dll (7 MB) from your own copy, downloaded from your Steam account or chosen here."));
        ViewGroup r = buttons();
        if (new SteamLink(this).signedIn()) r.addView(button(have ? "Get Lossless.dll from Steam again" : "Get Lossless.dll from your Steam", v -> losslessFromSteam()));
        else r.addView(button("Sign in to Steam to get Lossless.dll", v -> steamSignIn()));
        r.addView(button("Choose a Lossless.dll on this device", v -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_LOSSLESS)));
        col.addView(r);
    }

    private static boolean losslessBusy;

    private void losslessFromSteam() {
        if (losslessBusy || JobService.busy()) return;
        losslessBusy = true;
        status.setText("Getting Lossless.dll from Steam");
        new Thread(() -> {
            File tmp = new File(FrameGen.dir(install.files), "steam"), f = new File(tmp, "Lossless.dll");
            String err = null, first = null;
            // the first of Lossless Scaling's branches whose Lossless.dll has the Vulkan shaders (FrameGen.BRANCHES)
            for (String b : FrameGen.BRANCHES) {
                try {
                    err = new SteamFiles(new SteamLink(this)).downloadLossless(install, tmp, w -> runOnUiThread(() -> status.setText(w)), new java.util.concurrent.atomic.AtomicBoolean(), b);
                    if (err == null) try (java.io.InputStream in = new java.io.FileInputStream(f)) { err = FrameGen.install(in, install.files); }
                } catch (Exception e) { err = SteamLink.message(e); }
                f.delete();
                new File(tmp, "Lossless.dll.part").delete();
                android.util.Log.i("FF9FrameGen", "Lossless.dll from Steam's " + b + ": " + (err == null ? "added" : err));
                if (err == null) break;
                if (first == null) first = err;
                if (err.startsWith("this Steam account")) break;
            }
            if (err != null && first != null) err = first;
            tmp.delete();
            losslessBusy = false;
            losslessAdded(err);
        }).start();
    }

    private void losslessAdded(String err) {
        runOnUiThread(() -> {
            if (err == null) {
                Settings.prefs(this).edit().putBoolean("framegen", true).apply();
                if (!isFinishing()) show("settings");
            }
            status.setText(err != null ? "Not added: " + err : "Lossless.dll added. Frame generation is on.");
        });
    }

    /** Settings > Buttons: one button per controller button (ButtonMap), and a way back. focus: the one to land on, or -1. */
    private void fillButtonMap(ViewGroup maps, int focus) {
        maps.removeAllViews();
        android.content.SharedPreferences p = Settings.prefs(this);
        int[] map = ButtonMap.read(p);
        for (int i = 0; i < map.length; i++) {
            final int b = i;
            Button row = button(ButtonMap.NAMES[b] + (map[b] == b ? "" : " works as " + ButtonMap.NAMES[map[b]]), v ->
                    styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle(ButtonMap.NAMES[b] + " works as")
                            .setSingleChoiceItems(ButtonMap.NAMES, ButtonMap.read(p)[b], (d, which) -> {
                                ButtonMap.choose(p, b, which);
                                d.dismiss();
                                fillButtonMap(maps, b);
                            })
                            .setNegativeButton("Cancel", null)
                            .show()));
            maps.addView(row);
            if (b == focus) row.requestFocus();
        }
        Button reset = button("Reset the buttons", v -> { ButtonMap.reset(p); fillButtonMap(maps, ButtonMap.NAMES.length); });
        maps.addView(reset);
        if (focus == ButtonMap.NAMES.length) reset.requestFocus();
    }

    private final java.util.List<Runnable> hotkeyLabels = new java.util.ArrayList<>();
    private static final String[] HOTKEY_NAMES = { "Fast-forward", "Save state", "Second screen", "Leave the game" };

    private static String keyName(int code) {
        String n = KeyEvent.keyCodeToString(code);
        if (n.startsWith("KEYCODE_BUTTON_")) n = n.substring(15);
        else if (n.startsWith("KEYCODE_")) n = n.substring(8);
        switch (n) { case "THUMBL": return "L3"; case "THUMBR": return "R3"; }
        return n.replace('_', ' ');
    }

    // the buttons the hotkey dialog lists, for the on-screen pad (GitHub #82)
    private static final String[] HOTKEY_PICK_NAMES = { "L3", "R3", "L1", "R1", "L2", "R2", "X", "Y", "SELECT", "START" };
    private static final int[] HOTKEY_PICK_CODES = { KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START };

    private void setHotkey(int i, int code) {
        android.content.SharedPreferences.Editor ed = Settings.prefs(this).edit();
        for (String other : GameActivity.HOTKEYS) if (Settings.prefs(this).getInt(other, 0) == code) ed.putInt(other, 0);
        ed.putInt(GameActivity.HOTKEYS[i], code);
        // L3 and R3 are on the on-screen pad with its extras (On-screen controls > Right stick, L3 and R3)
        boolean extras = (code == KeyEvent.KEYCODE_BUTTON_THUMBL || code == KeyEvent.KEYCODE_BUTTON_THUMBR)
                && !Settings.prefs(this).getBoolean("touch_extra", false);
        if (extras) ed.putBoolean("touch_extra", true);
        ed.apply();
        status.setText(HOTKEY_NAMES[i] + ": " + keyName(code) + ". That button (the controller's and the on-screen pad's) now does only this in game."
                + (extras ? " L3 and R3 are now on the on-screen pad (with the right stick: hide it in Buttons shown)." : ""));
        for (Runnable r : hotkeyLabels) r.run();
    }

    /** Settings > Hotkeys: press the button to use for one hotkey (GitHub #51). The dialog's own
     *  buttons are driven with the D-pad and A/B, so those can't be picked. */
    private Button hotkeyButton(int i) {
        String key = GameActivity.HOTKEYS[i];
        Button[] b = new Button[1];
        Runnable label = () -> {
            int code = Settings.prefs(this).getInt(key, 0);
            b[0].setText(HOTKEY_NAMES[i] + ": " + (code == 0 ? "none" : keyName(code)));
        };
        b[0] = button("", v -> {
            // without a controller (GitHub #82): pick the button from the list; the on-screen pad's
            // button of that name does the hotkey too
            AlertDialog d = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(HOTKEY_NAMES[i] + ": press a controller button (not the D-pad, A or B), or pick one")
                    .setItems(HOTKEY_PICK_NAMES, (x, w) -> setHotkey(i, HOTKEY_PICK_CODES[w]))
                    .setPositiveButton("None", (x, w) -> { Settings.prefs(this).edit().putInt(key, 0).apply(); label.run(); })
                    .setNegativeButton("Cancel", null)
                    .show());
            d.setOnKeyListener((x, code, e) -> {
                switch (code) {
                    case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_BUTTON_A:
                    case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN:
                    case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_UNKNOWN:
                        return false;
                }
                if (e.getAction() != KeyEvent.ACTION_UP) return true;
                d.dismiss();
                setHotkey(i, code);
                return true;
            });
        });
        label.run();
        hotkeyLabels.add(label);
        return b[0];
    }

    // ------------------------------------------------------------------ Memoria's settings

    /** Memoria's own settings (MemoriaSettings), as switches and choices: each change is written
     *  into Memoria.ini at once, and the game reads it when it starts. */
    private View memoriaPage() {
        LinearLayout col = column();
        col.addView(heading("Memoria settings"));
        File ini = new File(install.game, "Memoria.ini");
        java.util.List<String> lines;
        try { lines = MemoriaSettings.read(ini); }
        catch (Exception e) { col.addView(text("Import the game first (Game): Memoria's settings live in its Memoria.ini.", 16, DIM)); return col; }
        MemoriaSettings.userFonts = new File(install.files, "fonts");     // the player's own fonts (issue 36)
        MemoriaSettings.userFonts.mkdirs();
        col.addView(note("As Memoria's launcher on the PC has them. Changes take effect the next time the game starts. "
                + "Frame rate, widescreen, skip logos, boosters, fast dialog, button layout and volumes are in Settings."));
        for (String g : MemoriaSettings.GROUPS) {
            TextView h = heading(g);
            h.setPadding(0, dp(14), 0, dp(4));
            col.addView(h);
            if (g.equals(MemoriaSettings.CHEATS)) col.addView(note("The boosters here are the ones the in-game booster menu offers; Settings > Boosters turns that menu on."));
            for (MemoriaSettings.Opt o : MemoriaSettings.inGroup(g)) {
                col.addView(memoriaRow(ini, o));
                if (g.equals(MemoriaSettings.INTERFACE) && o.label.equals("Font")) {
                    // a font of the player's own, e.g. for a translation mod's script (GitHub issue 81)
                    ViewGroup fr = buttons();
                    fr.addView(button("Add a font file...", v -> startActivityForResult(
                            new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_FONT)));
                    col.addView(fr);
                }
            }
        }
        ViewGroup r = buttons();
        r.addView(button("Edit Memoria.ini...", v -> editMemoriaIni()));
        col.addView(space(8));
        col.addView(note("Everything else Memoria has, in the file itself:"));
        col.addView(r);
        return col;
    }

    private View memoriaRow(File ini, MemoriaSettings.Opt o) {
        int cur;
        try { cur = MemoriaSettings.current(MemoriaSettings.read(ini), o); } catch (Exception e) { cur = -1; }
        if (o.toggle) {
            CheckBox c = new CheckBox(this);
            c.setText(withNote(o.label, o.note));
            c.setChecked(cur == 1);
            c.setOnCheckedChangeListener((x, on) -> { if (!setMemoria(ini, o, on ? 1 : 0)) x.setChecked(!on); });
            return c;
        }
        int[] at = { cur };
        Button b = listRow("", null);
        Runnable label = () -> b.setText(withNote(o.label + ":   \u25C0 " + (at[0] >= 0 ? o.choices[at[0]].label : "Custom (set in Memoria.ini)") + " \u25B6", o.note));
        label.run();
        java.util.function.IntConsumer step = dir -> {
            int n = o.choices.length;
            int next = at[0] < 0 ? (dir > 0 ? 0 : n - 1) : (at[0] + dir + n) % n;
            if (setMemoria(ini, o, next)) { at[0] = next; label.run(); }
        };
        if (o.choices.length <= 6) b.setOnClickListener(v -> step.accept(1));
        else b.setOnClickListener(v -> {         // a long list (the fonts): pick from it
            String[] names = new String[o.choices.length];
            for (int i = 0; i < names.length; i++) names[i] = o.choices[i].label;
            styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(o.label)
                    .setSingleChoiceItems(names, at[0], (d, w) -> {
                        if (setMemoria(ini, o, w)) { at[0] = w; label.run(); }
                        d.dismiss();
                    })
                    .setNegativeButton("Cancel", null)
                    .show());
        });
        b.setOnKeyListener((v, code, e) -> {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) { Sfx.play(this, Sfx.CURSOR); step.accept(code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1); }
            return true;
        });
        return b;
    }

    /** Writes one choice into Memoria.ini (read again first: the file may have changed). */
    private boolean setMemoria(File ini, MemoriaSettings.Opt o, int choice) {
        try {
            java.util.List<String> lines = MemoriaSettings.read(ini);
            MemoriaSettings.apply(lines, o.choices[choice]);
            MemoriaSettings.write(ini, lines);
            return true;
        } catch (Exception e) {
            message("Could not change Memoria.ini", e.getMessage());
            return false;
        }
    }

    /** Memoria.ini in a text box (GitHub issue 9): Save writes it back. */
    private void editMemoriaIni() {
        File ini = new File(install.game, "Memoria.ini");
        String text;
        try { text = Settings.iniText(ini); }
        catch (Exception e) { message("No Memoria.ini", "Import the game first (Game)."); return; }
        android.widget.EditText ed = new android.widget.EditText(this);
        ed.setText(text.replace("\r\n", "\n"));
        ed.setTypeface(android.graphics.Typeface.MONOSPACE);
        ed.setTextSize(13);
        ed.setTextColor(TEXT);
        ed.setGravity(Gravity.TOP | Gravity.START);
        ed.setHorizontallyScrolling(true);
        ed.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(ed);
        AlertDialog d = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Memoria.ini").setView(sv)
                .setPositiveButton("Save", (x, w) -> {
                    try {
                        Settings.writeIni(ini, Settings.iniBytes(ed.getText().toString()));
                        status.setText("Memoria.ini saved.");
                    } catch (Exception e) { message("Could not write Memoria.ini", e.getMessage()); }
                })
                .setNegativeButton("Cancel", null).show());
        if (d.getWindow() != null) d.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private View stepper(Settings.Option o) {
        Button b = listRow("", null);
        Runnable label = () -> b.setText(withNote(o.label + ":   ◀ " + Settings.valueText(this, o) + " ▶", o.note));
        label.run();
        b.setOnClickListener(v -> { change(o, 1); label.run(); });
        b.setOnKeyListener((v, code, e) -> {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN) { change(o, code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1); label.run(); }
            return true;
        });
        return b;
    }

    private void change(Settings.Option o, int dir) {
        int n = o.isBool() ? 2 : o.choices.length;
        Settings.set(this, o, (Settings.get(this, o) + dir + n) % n);
        updateStatus();
    }

    // ------------------------------------------------------------------ mods (installed)

    private String catQuery = "", catCategory;
    private boolean catInstalledOnly;
    private boolean catByName;                             // Get mods sorted by name (GitHub issue 67)
    private boolean catLatest, catUpdates;                 // Get mods > Latest / Updates (as FF7Recomp's GitHub #94)
    private boolean catSetups, catCommunity, communityNewest;   // Get mods > Setups / Community (as FF7Recomp 2.0)
    private Setups setups;
    private Community community;
    private String modBack = "catalog";            // where B goes from a mod's page

    private View modsPage() {
        LinearLayout col = column();
        LinearLayout head = row();
        head.addView(heading("Mods"));
        col.addView(head);
        col.addView(profileBar());
        List<String> on = ModCatalog.enabled(this);
        List<String> folders = ModCatalog.installedFolders(this);
        col.addView(note("Memoria loads the mods that are on, top first: when two change the same thing, the higher one wins. "
                + "▲▼ change the order. Get mods finds more. A mod with a newer version has an Update button."));
        ViewGroup actions = buttons();
        actions.addView(button("Get mods...", v -> show("catalog")));
        if (!folders.isEmpty()) {
            actions.addView(button("All on", v -> allMods(true)));
            actions.addView(button("All off", v -> allMods(false)));
        }
        List<ModCatalog.Mod> ups = ModCatalog.updates(this);
        if (!ups.isEmpty()) actions.addView(button("Update all (" + ups.size() + ")", v -> queueMods(ups)));
        if (!folders.isEmpty()) {
            Button check = button("Check for updates", v -> refreshCatalog(true));
            check.setTag("focus:checkmods");
            actions.addView(check);
        }
        col.addView(actions);
        if (folders.isEmpty()) col.addView(text("No mods installed yet. Get mods lists Memoria's catalog.", 16, DIM));
        // the ones that are on, in load order, then the ones that are off
        List<String> ordered = new java.util.ArrayList<>();
        for (String f : on) if (folders.stream().anyMatch(f::equalsIgnoreCase)) ordered.add(f);
        for (String f : folders) if (ordered.stream().noneMatch(f::equalsIgnoreCase)) ordered.add(f);
        for (int i = 0; i < ordered.size(); i++) col.addView(installedRow(ordered.get(i), on, i));
        return col;
    }

    /** An installed mod: on/off, its place in the load order, Update, Remove, details. */
    private View installedRow(String folder, List<String> on, int index) {
        ModCatalog.Mod m = ModCatalog.byFolder(this, folder);
        // one copied in by hand: its own ModDescription.xml gives the name, options and Info (issue 15)
        ModCatalog.Mod shown = m != null ? m : ModCatalog.handMod(this, folder);
        boolean enabled = on.stream().anyMatch(folder::equalsIgnoreCase);
        int pos = -1;
        for (int i = 0; i < on.size(); i++) if (on.get(i).equalsIgnoreCase(folder)) pos = i;
        // the buttons wrap onto a second line if even their own line is too narrow
        ViewGroup r = new FlowRow(this);
        CheckBox cb = new CheckBox(this);
        String name = shown.name;
        String have = m == null ? "" : ModCatalog.installedVersion(this, m);
        boolean update = m != null && ModCatalog.updatable(this, m);
        String ver = m == null ? "added by hand" : have.isEmpty() ? (m.version.isEmpty() ? "" : "version not known") : "v" + have;
        if (update) ver += (ver.isEmpty() ? "" : ", ") + "update " + m.version;
        int opts = ModCatalog.choiceCount(this, folder);
        if (opts > 0) ver += (ver.isEmpty() ? "" : ", ") + opts + " options under Info";
        cb.setText(withNote((enabled ? (pos + 1) + ".  " : "") + name, ver));
        cb.setChecked(enabled);
        cb.setTag("focus:on:" + folder);
        cb.setOnCheckedChangeListener((x, isOn) -> {
            try { ModCatalog.setEnabled(this, folder, isOn); } catch (Exception e) { message("Could not change Memoria.ini", e.getMessage()); }
            refresh();
        });
        if (enabled) {
            Button up = small("▲", v -> { moveMod(folder, -1); });
            up.setTag("focus:up:" + folder);
            up.setEnabled(pos > 0);
            Button dn = small("▼", v -> { moveMod(folder, 1); });
            dn.setTag("focus:down:" + folder);
            dn.setEnabled(pos < on.size() - 1);
            r.addView(up);
            r.addView(dn);
        }
        if (update && DownloadQueue.get(this).pending(m) == null)
            r.addView(small("Update", v -> queueMods(java.util.Collections.singletonList(m))));
        Button info = small("Info", v -> { modShown = shown; modBack = "mods"; show("mod"); });
        info.setTag("focus:info:" + folder);
        r.addView(info);
        Button rm = small("Remove", v -> confirmRemove(folder, m));
        rm.setTag("focus:rm:" + folder);
        r.addView(rm);
        // the name, then its buttons beside it; under it when they would leave the name too
        // little width (a 1240x1080 screen gave it a few letters per line, GitHub issue 30)
        View line = new NameAndButtons(this, cb, r, dp(200), dp(8));
        line.setTag("modrow:" + folder);
        return line;
    }

    private void moveMod(String folder, int dir) {
        try { ModCatalog.move(this, folder, dir); } catch (Exception e) { message("Could not change Memoria.ini", e.getMessage()); return; }
        refresh();
    }

    private void allMods(boolean on) {
        try { ModCatalog.setAll(this, on); } catch (Exception e) { message("Could not change Memoria.ini", e.getMessage()); return; }
        refresh();
    }

    private void confirmRemove(String folder, ModCatalog.Mod m) {
        if (TestControl.gamePid(this) > 0) { message("Leave the game first", "The game is using the mod's files. Close it with Select+Start, then remove the mod."); return; }
        ask("Remove " + (m != null ? m.name : folder) + "?", "Its folder (" + folder + ") is deleted from your game.", "Remove", () -> {
            try {
                if (m != null) ModDownloader.remove(this, m);
                else { ModCatalog.setEnabled(this, folder, false); Storage.deleteTree(new File(install.mods, folder)); }
            } catch (Exception e) { message("Could not remove the mod", e.getMessage()); }
            refresh();
            focusContent();
        });
    }

    // ------------------------------------------------------------------ Get mods (the catalog)

    private LinearLayout catList;
    private final java.util.Map<String, LinearLayout> actionSlots = new HashMap<>();
    private final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable searchNow = () -> {
        if (!"catalog".equals(page) || catList == null) return;
        fillCatalogList(true);
        theme(catList);
    };

    /** Get mods' list and categories, each in its own scroll view (refresh keeps where they were). */
    private ScrollView catScroll, catsScroll;
    private String catReturnFocus;           // the mod row opened from Get mods, and where its lists were
    private int catReturnList, catReturnCats;

    private View catalogPage() {
        LinearLayout pageCol = column();
        List<ModCatalog.Mod> all = ModCatalog.mods(this);
        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = heading("Get mods");
        h.setPadding(0, 0, dp(12), 0);
        head.addView(h);
        head.addView(text(all.size() + (all.size() == 1 ? " mod" : " mods"), 15, ACCENT));
        View gap = new View(this);
        head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
        List<ModCatalog.Mod> ups = ModCatalog.updates(this);
        if (!ups.isEmpty()) head.addView(small("Update all (" + ups.size() + ")", v -> queueMods(ups)));
        // the catalog's own order, or by name (GitHub issue 67); Latest stays newest first
        if (!catSetups && !catCommunity && !catLatest) {
            Button so = small(catByName ? "Sort: A–Z" : "Sort: catalog", v -> {
                catByName = !catByName;
                getSharedPreferences("launcher", MODE_PRIVATE).edit().putBoolean("catalog_by_name", catByName).apply();
                refresh();
            });
            so.setTag("focus:sort");
            head.addView(so);
        }
        Button rf = small("⟳ Refresh", v -> refreshCatalog(true));
        rf.setTag("focus:refresh");
        head.addView(rf);
        pageCol.addView(head);

        android.widget.EditText q = new android.widget.EditText(this);
        q.setHint("Search by name, author or word");
        q.setText(catQuery);
        q.setSingleLine(true);
        q.setTextSize(16);
        q.setTextColor(TEXT);
        q.setHintTextColor(DIM);
        q.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        q.setTag("focus:search");
        q.setSelection(catQuery.length());
        // the list follows what is typed: some handhelds' keyboards have no Enter key
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int n) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int n) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                catQuery = e.toString();
                ticker.removeCallbacks(searchNow);
                ticker.postDelayed(searchNow, 300);
            }
        });
        q.setOnEditorActionListener((v, id, ev) -> {
            catQuery = v.getText().toString();
            ticker.removeCallbacks(searchNow);
            searchNow.run();
            ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        pageCol.addView(q, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout split = new LinearLayout(this);
        split.setOrientation(LinearLayout.HORIZONTAL);
        split.setPadding(0, dp(6), 0, 0);
        LinearLayout cats = column();
        int installed = 0;
        java.util.Set<String> names = ModCatalog.gameNames(this);
        java.util.Map<String, Integer> counts = new HashMap<>();
        for (ModCatalog.Mod m : all) {
            counts.merge(m.category.isEmpty() ? "Other" : m.category, 1, Integer::sum);
            if (ModCatalog.maybeInstalled(names, m) && ModCatalog.installed(this, m)) installed++;
        }
        boolean special = catInstalledOnly || catLatest || catUpdates || catSetups || catCommunity;
        // ready-made setups and the ones players shared, above the catalog's own lists (as FF7Recomp 2.0)
        cats.addView(category("Setups", setups.list.size(), catSetups, v -> { catCategory = null; catInstalledOnly = catLatest = catUpdates = catCommunity = false; catSetups = true; refresh(); }));
        cats.addView(category("Community", community.loaded ? community.list.size() : 0, catCommunity, v -> {
            catCategory = null; catInstalledOnly = catLatest = catUpdates = catSetups = false; catCommunity = true; refresh(); }));
        cats.addView(category("All", all.size(), catCategory == null && !special, v -> { catSetups = catCommunity = false; catCategory = null; catInstalledOnly = catLatest = catUpdates = false; refresh(); }));
        // every mod, the most recently released first
        cats.addView(category("Latest", all.size(), catLatest, v -> { catSetups = catCommunity = false; catCategory = null; catInstalledOnly = catUpdates = false; catLatest = true; refresh(); }));
        cats.addView(category("Installed", installed, catInstalledOnly, v -> { catSetups = catCommunity = false; catCategory = null; catLatest = catUpdates = false; catInstalledOnly = true; refresh(); }));
        int upCount = ModCatalog.updates(this).size();
        if (upCount > 0 || catUpdates)
            cats.addView(category("Updates", upCount, catUpdates, v -> { catSetups = catCommunity = false; catCategory = null; catInstalledOnly = catLatest = false; catUpdates = true; refresh(); }));
        View line = new View(this);
        line.setBackgroundColor(0x40FFFFFF);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        llp.setMargins(dp(8), dp(6), dp(8), dp(6));
        cats.addView(line, llp);
        for (String c : ModCatalog.categories(all))
            cats.addView(category(c, counts.getOrDefault(c, 0), c.equals(catCategory) && !special, v -> { catSetups = catCommunity = false; catCategory = c; catInstalledOnly = catLatest = catUpdates = false; refresh(); }));
        // the categories and the list scroll each on their own: the list moves, the categories stay
        catsScroll = new ScrollView(this);
        catsScroll.setVerticalScrollBarEnabled(false);
        catsScroll.addView(cats);
        split.addView(catsScroll, new LinearLayout.LayoutParams(dp(smallScreen ? 104 : 140), ViewGroup.LayoutParams.MATCH_PARENT));
        View vline = new View(this);
        vline.setBackgroundColor(0x40FFFFFF);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.setMargins(dp(smallScreen ? 4 : 8), 0, dp(smallScreen ? 6 : 12), 0);
        split.addView(vline, vlp);
        catList = column();
        // back from a mod's page: every row at once, so the list can scroll back to the one opened
        fillCatalogList(!"catalog".equals(builtPage) && !("mod".equals(builtPage) && catReturnFocus != null));
        catScroll = new ScrollView(this);
        catScroll.addView(catList);
        split.addView(catScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        pageCol.addView(split, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return pageCol;
    }

    private int catBuild;
    private static final int CATALOG_ROWS = 12;

    /** later: only the rows a screen shows now, the others a few at a time between frames (the
     *  whole catalog took most of the page's time, GitHub issue 59); else all at once, so the
     *  focus and the scroll position of a page rebuilt in place can be put back. */
    private void fillCatalogList(boolean later) {
        LinearLayout list = catList;
        int build = ++catBuild;
        list.removeAllViews();
        actionSlots.clear();
        if (catSetups) { fillSetups(list); return; }
        if (catCommunity) { fillCommunity(list); return; }
        List<ModCatalog.Mod> all = ModCatalog.mods(this);
        if (all.isEmpty()) {
            list.addView(text("No catalog yet. Check the internet connection and press Refresh.", 16, DIM));
            return;
        }
        List<ModCatalog.Mod> found = ModCatalog.search(this, all, catQuery, catCategory, catInstalledOnly);
        if (catUpdates) { java.util.Set<ModCatalog.Mod> ups = new java.util.HashSet<>(ModCatalog.updates(this)); found.removeIf(m -> !ups.contains(m)); }
        if (catLatest) ModCatalog.newestFirst(found);
        else if (catByName) ModCatalog.byName(found);
        if (found.isEmpty()) list.addView(text("Nothing matches.", 16, DIM));
        addCatalogRows(list, found, 0, later ? CATALOG_ROWS : found.size(), build);
    }

    private void addCatalogRows(LinearLayout list, List<ModCatalog.Mod> found, int from, int count, int build) {
        if (build != catBuild || isDestroyed()) return;      // the page was left or the list filled again
        int to = Math.min(found.size(), from + count);
        for (int i = from; i < to; i++) {
            if (i > 0) {
                View d = new View(this);
                d.setBackgroundColor(0x30FFFFFF);
                list.addView(d, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
            View row = catalogRow(found.get(i), catCategory == null);
            theme(row);
            list.addView(row);
        }
        if (to < found.size()) ticker.postDelayed(() -> addCatalogRows(list, found, to, 4, build), 16);
    }

    /** A category in Get mods: its name and count; the one shown is lit. */
    private Button category(String label, int count, boolean on, View.OnClickListener l) {
        Button b = new Button(this);
        sounds(b);
        android.text.SpannableString t = new android.text.SpannableString(label + "  " + count);
        t.setSpan(new ForegroundColorSpan(on ? TEXT : DIM), label.length(), t.length(), 0);
        t.setSpan(new RelativeSizeSpan(0.8f), label.length(), t.length(), 0);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(on ? ACCENT : TEXT);
        shadow(b);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(dp(8), 0, dp(4), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_focused }, window(HOT_TOP, HOT_BOTTOM, 6));
        sl.addState(new int[] { android.R.attr.state_pressed }, window(HOT_TOP, HOT_BOTTOM, 6));
        if (on) sl.addState(new int[] {}, window(BTN_TOP, BTN_BOTTOM, 6));
        b.setBackground(sl);
        b.setOnClickListener(l);
        b.setTag("focus:cat:" + label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
        lp.setMargins(0, dp(1), 0, dp(1));
        b.setLayoutParams(lp);
        return b;
    }

    private View catalogRow(ModCatalog.Mod m, boolean showCategory) {
        LinearLayout info = column();
        info.setPadding(dp(8), dp(6), dp(8), dp(6));
        TextView name = text(m.name, 16, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(name);
        StringBuilder b = new StringBuilder();
        // Latest: the date first, so a long author or category line never cuts it off
        if (catLatest && !ModCatalog.dateKey(m).isEmpty()) b.append(ModCatalog.dateKey(m).substring(0, 10));
        if (!m.author.isEmpty()) b.append(b.length() > 0 ? "  ·  " : "").append(m.author);
        if (showCategory && !m.category.isEmpty()) b.append(b.length() > 0 ? "  ·  " : "").append(m.category);
        if (!m.version.isEmpty()) b.append(b.length() > 0 ? "  ·  " : "").append("v").append(m.version);
        if (!m.sizeText().isEmpty()) b.append(b.length() > 0 ? "  ·  " : "").append(m.sizeText());
        TextView meta = text(b.toString(), 13, DIM);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(meta);
        info.setFocusable(true);
        info.setClickable(true);
        info.setTag("focus:mod:" + m.folder);
        info.setOnClickListener(v -> {
            // Back comes to this row, the list and the categories scrolled as they were (GitHub issue 67)
            catReturnFocus = "focus:mod:" + m.folder;
            catReturnList = catScroll != null ? catScroll.getScrollY() : 0;
            catReturnCats = catsScroll != null ? catsScroll.getScrollY() : 0;
            modShown = m; modBack = "catalog"; show("mod");
        });
        GradientDrawable lit = new GradientDrawable();
        lit.setColor(0x33FFFFFF);
        lit.setCornerRadius(dp(6));
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_focused }, lit);
        sl.addState(new int[] { android.R.attr.state_pressed }, lit);
        info.setBackground(sl);
        LinearLayout slot = new LinearLayout(this);
        slot.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        fillAction(slot, m);
        actionSlots.put(m.folder, slot);
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(4), 0, dp(4));
        r.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(slot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    /** A Get mods row's action: Install / Update / Installed, or its place in the queue. */
    private void fillAction(LinearLayout slot, ModCatalog.Mod m) {
        DownloadQueue.Item q = DownloadQueue.get(this).pending(m);
        boolean inst = ModCatalog.installed(this, m), up = inst && ModCatalog.updatable(this, m);
        String label = q != null ? queueLabel(q, false) : !inst ? "\u0001install" : up ? "\u0001update" : "\u0001installed";
        if (label.equals(slot.getTag())) return;                     // unchanged: keep the focus
        boolean hadFocus = slot.hasFocus();
        slot.setTag(label);
        slot.removeAllViews();
        Button b;
        if (q != null) b = small(label, v -> show("downloads"));
        else if (!inst) b = small("Install", v -> queueMods(java.util.Collections.singletonList(m)));
        else if (up) b = small("Update", v -> queueMods(java.util.Collections.singletonList(m)));
        else { slot.addView(text("✓ Installed", 14, ACCENT)); return; }
        b.setTag("focus:act:" + m.folder);
        slot.addView(b);
        if (hadFocus) b.requestFocus();
    }

    /** "Queued", "Downloading 40%", "Unpacking"; long: with sizes. */
    private String queueLabel(DownloadQueue.Item q, boolean longForm) {
        switch (q.state) {
            case QUEUED: return DownloadQueue.get(this).paused() ? "Paused" : "Queued";
            case RUNNING:
                int pc = q.percent();
                if (!"Downloading".equals(q.phase)) return q.phase + (pc >= 0 && longForm ? " " + pc + "%" : "...");
                if (!longForm) return pc >= 0 ? "Downloading " + pc + "%" : "Downloading...";
                return "Downloading " + Storage.human(q.got) + (q.total > 0 ? " of " + Storage.human(q.total) : "") + (pc >= 0 ? "  (" + pc + "%)" : "");
            case DONE: return q.update ? "Updated to " + q.mod.version : "Installed and turned on";
            case CANCELLED: return "Cancelled";
            default: return "Failed: " + q.error;
        }
    }

    /** Queues mods for download; the game must not be running while one is replaced. */
    private void queueMods(List<ModCatalog.Mod> mods) {
        int n = 0;
        StringBuilder clash = new StringBuilder();
        for (ModCatalog.Mod m : mods) {
            if (DownloadQueue.get(this).add(m, ModCatalog.installed(this, m))) n++;
            for (String other : m.incompatible) {
                ModCatalog.Mod o = ModCatalog.byFolder(this, other);
                String on = o != null ? o.folder : other;
                if (ModCatalog.enabled(this).stream().anyMatch(on::equalsIgnoreCase))
                    clash.append("\n· ").append(m.name).append(" does not work with ").append(o != null ? o.name : other).append(", which is on.");
            }
        }
        updateStatus();
        refresh();
        if (clash.length() > 0) message("Check these mods", "Memoria's catalog says:" + clash + "\n\nTurn one of them off under Mods once the download is done.");
        else if (n > 0) status.setText(n == 1 ? "Downloading " + mods.get(0).name + " (Downloads shows the progress)." : n + " mods queued (Downloads shows the progress).");
    }

    // ------------------------------------------------------------------ a mod's page

    private View modPage(ModCatalog.Mod m) {
        LinearLayout col = column();
        if (m == null) return col;
        col.addView(heading(m.name));
        StringBuilder meta = new StringBuilder();
        if (!m.author.isEmpty()) meta.append("by ").append(m.author);
        if (!m.category.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append(m.category);
        if (!m.version.isEmpty()) meta.append(meta.length() > 0 ? "  ·  " : "").append("version ").append(m.version);
        if (!m.releaseDate.isEmpty()) meta.append("  ·  released ").append(m.releaseDate);
        if (!m.sizeText().isEmpty()) meta.append("  ·  ").append(m.sizeText());
        col.addView(text(meta.toString(), 14, ACCENT));
        boolean inst = ModCatalog.installed(this, m), on = inst && ModCatalog.isEnabled(this, m);
        String iv = ModCatalog.installedVersion(this, m);
        col.addView(note(inst ? "Installed" + (iv.isEmpty() ? "" : ": version " + iv) + (on ? ", on" : ", off") + "  ·  folder " + m.folder
                : "Not installed  ·  goes into the folder " + m.folder));
        for (String other : m.incompatible) {
            ModCatalog.Mod o = ModCatalog.byFolder(this, other);
            col.addView(text("Does not work with " + (o != null ? o.name : other) + ".", 14, 0xFFFF9A80));
        }
        if (!m.minMemoria.isEmpty() && m.minMemoria.replaceAll("\\D", "").compareTo(MemoriaInstall.VERSION.replaceAll("\\D", "")) > 0) col.addView(note("Needs Memoria " + m.minMemoria + " or later (the app installs " + MemoriaInstall.VERSION + ")."));
        ViewGroup actions = buttons();
        DownloadQueue.Item q = DownloadQueue.get(this).pending(m);
        if (q != null) actions.addView(button(queueLabel(q, false), v -> show("downloads")));
        else if (!inst) actions.addView(button("Install", v -> queueMods(java.util.Collections.singletonList(m))));
        else {
            actions.addView(button(on ? "Turn off" : "Turn on", v -> {
                try { ModCatalog.setEnabled(this, m, !on); } catch (Exception e) { message("Could not change Memoria.ini", e.getMessage()); return; }
                refresh();
            }));
            if (ModCatalog.updatable(this, m)) actions.addView(button("Update to " + m.version, v -> queueMods(java.util.Collections.singletonList(m))));
            // nothing says which version it is, so no update can be offered by itself (GitHub issue 122)
            else if (iv.isEmpty() && !m.version.isEmpty() && !m.url.isEmpty()) actions.addView(button("Download " + m.version, v ->
                    ask("Download " + m.name + " " + m.version + "?", "The version you have isn't known. The download replaces the mod's folder (" + m.folder + ").", "Download",
                            () -> queueMods(java.util.Collections.singletonList(m)))));
            actions.addView(button("Remove", v -> confirmRemove(m.folder, m)));
        }
        if (!m.website.isEmpty()) actions.addView(button("Mod's web page", v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(m.website))); }
            catch (Exception e) { message("No browser", "Nothing on this device can open " + m.website); }
        }));
        actions.addView(button("Back", v -> show(modBack)));
        col.addView(actions);
        if (inst && ModCatalog.choiceCount(this, m.folder) > 0) col.addView(modOptions(m.folder));
        if (!m.preview.isEmpty()) {
            android.widget.ImageView img = new android.widget.ImageView(this);
            img.setAdjustViewBounds(true);
            img.setScaleType(android.widget.ImageView.ScaleType.FIT_START);
            img.setMaxHeight(dp(220));
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ip.setMargins(0, dp(8), 0, dp(4));
            col.addView(img, ip);
            loadPreview(m, img);
        }
        TextView d = text(m.description.replaceAll("[ \\t]*\\n[ \\t]*", "\n"), 14, TEXT);
        d.setPadding(0, dp(8), 0, 0);
        col.addView(d);
        if (!m.patchNotes.isEmpty()) {
            TextView ph = text("Release notes", 15, ACCENT);
            ph.setPadding(0, dp(10), 0, 0);
            col.addView(ph);
            col.addView(text(m.patchNotes.replaceAll("[ \\t]*\\n[ \\t]*", "\n"), 14, DIM));
        }
        return col;
    }

    /** An installed mod's options (Memoria's sub-mods), as Memoria's Mod Manager lists them: under
     *  their headers, one checkbox each; one of a group replaces the others. */
    private View modOptions(String folder) {
        LinearLayout box = column();
        TextView h = text("Options", 15, ACCENT);
        h.setPadding(0, dp(10), 0, 0);
        box.addView(h);
        box.addView(note("The mod's own choices, as in Memoria's Mod Manager. Choosing one of a group replaces the others in it. "
                + "Changes apply the next time the game starts."));
        java.util.Set<String> chosen = ModCatalog.chosen(this, folder);
        String header = null;
        for (ModCatalog.SubMod s : ModCatalog.subMods(this, folder)) {
            if (s.header) { header = s.name; continue; }
            if (!s.choice()) continue;
            if (header != null) {
                TextView t = text(header, 14, TEXT);
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setPadding(0, dp(8), 0, dp(2));
                box.addView(t);
                String other = ModCatalog.neededOff(this, header);     // GitHub #115
                if (other != null) {
                    TextView w = note("These options are made for " + other + ", which is off. Turn " + other + " on to use them, or choose the mod's other options instead.");
                    w.setTextColor(ACCENT);
                    box.addView(w);
                }
                header = null;
            }
            CheckBox cb = new CheckBox(this);
            cb.setText(withNote(s.name, s.description.replaceAll("\\s*\\n\\s*", " ").trim()));
            cb.setChecked(ModCatalog.isChosen(chosen, s));
            cb.setTag("focus:opt:" + folder + "/" + s.path);
            cb.setOnCheckedChangeListener((x, on) -> {
                try { ModCatalog.choose(this, folder, s, on); } catch (Exception e) { message("Could not change Memoria.ini", e.getMessage()); }
                refresh();
            });
            box.addView(cb);
            // the option's picture (as FF7Recomp's GitHub #94): of a group, only the chosen one's,
            // so it changes with the choice
            if (!s.preview.isEmpty() && (s.group == null || cb.isChecked())) {
                android.widget.ImageView pic = new android.widget.ImageView(this);
                pic.setAdjustViewBounds(true);
                pic.setScaleType(android.widget.ImageView.ScaleType.FIT_START);
                pic.setMaxHeight(dp(smallScreen ? 120 : 180));
                pic.setPadding(dp(32), 0, 0, dp(4));
                pic.setVisibility(View.GONE);
                box.addView(pic, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                loadOptionPreview(new File(new File(ModCatalog.modFolders(this), folder), s.preview), pic);
            }
        }
        return box;
    }

    private final java.util.Map<String, android.graphics.Bitmap> optionPics = new HashMap<>();

    /** An option's picture from the installed mod's folder, read off the UI thread and kept for the
     *  session; left hidden when there is none or it can't be read. */
    private void loadOptionPreview(File f, android.widget.ImageView img) {
        String key = f.getPath() + ":" + f.length() + ":" + f.lastModified();
        android.graphics.Bitmap cached = optionPics.get(key);
        if (cached != null) { img.setImageBitmap(cached); img.setVisibility(View.VISIBLE); return; }
        new Thread(() -> {
            if (!f.isFile()) return;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= 640 || o.outHeight / (o.inSampleSize * 2) >= 640) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(f.getPath(), o);   // png, jpg, webp, bmp
            if (bm == null) return;
            runOnUiThread(() -> { optionPics.put(key, bm); img.setImageBitmap(bm); img.setVisibility(View.VISIBLE); });
        }, "option-preview").start();
    }

    /** The mod's preview picture, downloaded once into files/mods/previews. */
    private void loadPreview(ModCatalog.Mod m, android.widget.ImageView into) {
        File f = new File(new File(ModCatalog.dir(this), "previews"), m.folder.replaceAll("[^A-Za-z0-9._-]", "_") + ".img");
        new Thread(() -> {
            try {
                if (!f.isFile() || f.length() == 0) {
                    f.getParentFile().mkdirs();
                    java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(m.preview).openConnection();
                    h.setRequestProperty("User-Agent", "FF9Recomp");
                    h.setInstanceFollowRedirects(true);
                    h.setConnectTimeout(15000);
                    h.setReadTimeout(30000);
                    if (h.getResponseCode() != 200) return;
                    File tmp = new File(f.getPath() + ".tmp");
                    try (java.io.InputStream in = h.getInputStream(); java.io.OutputStream o = new java.io.FileOutputStream(tmp)) {
                        byte[] b = new byte[1 << 16];
                        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                    }
                    if (!tmp.renameTo(f)) return;
                }
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
                o.inSampleSize = 1;
                while (o.outWidth / (o.inSampleSize * 2) >= 900) o.inSampleSize *= 2;
                o.inJustDecodeBounds = false;
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
                if (bm != null) runOnUiThread(() -> into.setImageBitmap(bm));
            } catch (Exception ignored) { }
        }, "mod-preview").start();
    }

    // ------------------------------------------------------------------ Downloads (the queue)

    private final java.util.Map<DownloadQueue.Item, Object[]> progressViews = new HashMap<>();
    private String queueSig = "";

    private View downloadsPage() {
        LinearLayout col = column();
        col.addView(heading("Downloads"));
        col.addView(note("Mods download one at a time, top first, while the launcher stays usable. A mod being replaced waits for the game to close. "
                + "They go on with the launcher in the background (the notification has Pause). "
                + "If Android stops the app, the queue carries on, and the download resumes, when the launcher opens again."));
        ViewGroup bar = buttons();
        bar.addView(button("Get mods...", v -> show("catalog")));
        bar.addView(button("Clear finished", v -> { DownloadQueue.get(this).clearFinished(); refresh(); }));
        DownloadQueue dq = DownloadQueue.get(this);
        boolean held = dq.paused() && dq.pendingCount() > 0;
        if (held) bar.addView(button("Continue", v -> { askNotifications(); dq.resume(); refresh(); }));
        else if (dq.pendingCount() > 0) bar.addView(button("Pause", v -> { dq.pause(); refresh(); }));
        col.addView(bar);
        if (held) col.addView(text("Paused. Continue goes on where the downloads stopped.", 14, ACCENT));
        progressViews.clear();
        List<DownloadQueue.Item> items = DownloadQueue.get(this).snapshot();
        if (items.isEmpty()) col.addView(text("Nothing downloading. Pick mods under Get mods.", 16, DIM));
        for (DownloadQueue.Item q : items) col.addView(downloadRow(q));
        return col;
    }

    private View downloadRow(DownloadQueue.Item q) {
        LinearLayout whole = column();
        whole.setPadding(0, dp(8), 0, dp(8));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout info = column();
        TextView name = text(q.mod.name + (q.update ? "  (update to " + q.mod.version + ")" : ""), 17, TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(name);
        boolean bad = q.state == DownloadQueue.State.FAILED;
        TextView line = text(queueLabel(q, true) + (q.state == DownloadQueue.State.QUEUED && !q.mod.sizeText().isEmpty() ? "  ·  " + q.mod.sizeText() : ""),
                14, bad ? 0xFFFF9A80 : q.state == DownloadQueue.State.DONE ? ACCENT : DIM);
        info.addView(line);
        top.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        DownloadQueue dq = DownloadQueue.get(this);
        switch (q.state) {
            case QUEUED:
                top.addView(small("▲", v -> dq.move(q, -1)));
                top.addView(small("▼", v -> dq.move(q, 1)));
                top.addView(small("Cancel", v -> dq.cancel(q)));
                break;
            case RUNNING:
                top.addView(small("Cancel", v -> dq.cancel(q)));
                break;
            case FAILED: case CANCELLED:
                top.addView(small("Retry", v -> dq.retry(q)));
                break;
            default:
                break;
        }
        whole.addView(top);
        android.widget.ProgressBar pb = null;
        if (q.state == DownloadQueue.State.RUNNING) {
            pb = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            int pc = q.percent();
            pb.setIndeterminate(pc < 0);
            if (pc >= 0) pb.setProgress(pc);
            whole.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        }
        progressViews.put(q, new Object[] { line, pb });
        return whole;
    }

    private String queueSignature() {
        StringBuilder b = new StringBuilder();
        for (DownloadQueue.Item q : DownloadQueue.get(this).snapshot()) b.append(q.mod.folder).append(':').append(q.state).append(';');
        return b.toString();
    }

    /** The queue moved: the status line always; the page in place when only progress changed. */
    private void queueChanged() {
        String sig = queueSignature();
        boolean structural = !sig.equals(queueSig);
        queueSig = sig;
        updateStatus();
        updateDownloadsLabel();
        switch (page) {
            case "downloads":
                if (structural) { refresh(); return; }
                for (java.util.Map.Entry<DownloadQueue.Item, Object[]> e : progressViews.entrySet()) {
                    DownloadQueue.Item q = e.getKey();
                    ((TextView) e.getValue()[0]).setText(queueLabel(q, true));
                    android.widget.ProgressBar pb = (android.widget.ProgressBar) e.getValue()[1];
                    if (pb != null && q.percent() >= 0) { pb.setIndeterminate(false); pb.setProgress(q.percent()); }
                }
                break;
            case "catalog":
                List<ModCatalog.Mod> all = ModCatalog.mods(this);
                for (ModCatalog.Mod m : all) { LinearLayout slot = actionSlots.get(m.folder); if (slot != null) { fillAction(slot, m); theme(slot); } }
                break;
            case "mods": case "mod":
                if (structural) refresh();
                break;
            default:
                break;
        }
    }

    private void updateDownloadsLabel() {
        if (tabBar != null && ("downloads".equals(page) || "mods".equals(page) || "catalog".equals(page))) fillTabs();   // the Downloads tab counts them
    }

    // ------------------------------------------------------------- profiles and setups (as FF7Recomp 2.0)

    /** A catalog mod's folder is there (installed). */
    private boolean have(String folder) { return new File(install.mods, folder).isDirectory(); }

    /** "3,2GB" / "850 MB" -> bytes; 0 when unknown. */
    private static long sizeBytes(String t) {
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("(?i)([0-9]+(?:[.,][0-9]+)?)\\s*([KMG])B").matcher(t == null ? "" : t);
        if (!mt.find()) return 0;
        double v = Double.parseDouble(mt.group(1).replace(',', '.'));
        String u = mt.group(2).toUpperCase(java.util.Locale.ROOT);
        return (long) (v * (u.equals("G") ? 1L << 30 : u.equals("M") ? 1L << 20 : 1L << 10));
    }

    private static String human(long bytes) {
        if (bytes >= (1L << 30)) return String.format(java.util.Locale.US, "%.1f GB", bytes / (double) (1L << 30));
        if (bytes >= (1L << 20)) return String.format(java.util.Locale.US, "%.0f MB", bytes / (double) (1L << 20));
        return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
    }

    /** Mods page: the profile in use, switching and managing them, and what a setup still waits for. */
    private View profileBar() {
        LinearLayout box = column();
        box.setPadding(0, 0, 0, dp(6));
        try { ModProfiles.resolve(this); } catch (Exception e) { android.util.Log.w("FF9Recomp", "profile: " + e); }
        String active = ModProfiles.active(this);
        List<String> names = ModProfiles.names(this);
        List<ModProfiles.Entry> wait = ModProfiles.waitingFor(this, active);
        ViewGroup r = buttons();
        android.text.SpannableStringBuilder t = new android.text.SpannableStringBuilder("Profile  ");
        int from = t.length();
        t.append(active);
        t.setSpan(new android.text.style.ForegroundColorSpan(ACCENT), from, t.length(), 0);
        t.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), from, t.length(), 0);
        TextView label = text("", 17, DIM);
        label.setText(t);
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setPadding(0, dp(6), dp(10), dp(6));
        r.addView(label);
        if (names.size() > 1) r.addView(small("Switch...", v -> switchProfileDialog()));
        r.addView(small("New...", v -> newProfileDialog()));
        r.addView(small("Rename...", v -> renameProfileDialog(active)));
        if (names.size() > 1) r.addView(small("Delete...", v -> deleteProfileDialog()));
        r.addView(small("Share...", v -> shareProfileDialog()));
        r.addView(small("Home shortcut...", v -> shortcutDialog()));
        r.addView(small("Ready-made setups...", v -> {
            catCategory = null;
            catInstalledOnly = catLatest = catUpdates = catCommunity = false;
            catSetups = true;
            show("catalog");
        }));
        box.addView(r);
        if (!wait.isEmpty()) {
            StringBuilder n = new StringBuilder();
            List<ModCatalog.Mod> missing = new java.util.ArrayList<>();
            boolean allQueued = true;
            for (ModProfiles.Entry e : wait) {
                ModCatalog.Mod cm = ModCatalog.byFolder(this, e.folder);
                n.append(n.length() > 0 ? ", " : "").append(cm != null ? cm.name : e.name.isEmpty() ? e.folder : e.name);
                if (cm != null) {
                    missing.add(cm);
                    if (DownloadQueue.get(this).pending(cm) == null) allQueued = false;
                }
            }
            box.addView(text("⬇ This profile waits for " + wait.size() + (wait.size() == 1 ? " download: " : " downloads: ") + n
                    + (allQueued ? ". Each mod takes its place when it finishes." : "."), 13, 0xFFE0C080));
            if (!allQueued && !missing.isEmpty()) {
                ViewGroup b = buttons();
                b.addView(small("Download them", v -> queueMods(missing)));
                box.addView(b);
            }
        }
        return box;
    }

    private void switchProfileDialog() {
        List<String> names = ModProfiles.names(this);
        String active = ModProfiles.active(this);
        String[] items = new String[names.size()];
        for (int i = 0; i < items.length; i++) items[i] = names.get(i) + (names.get(i).equalsIgnoreCase(active) ? "   ✓" : "");
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Switch profile")
                .setItems(items, (d, w) -> switchTo(names.get(w)))
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void switchTo(String name) {
        if (name.equalsIgnoreCase(ModProfiles.active(this))) return;
        try { ModProfiles.switchTo(this, name); }
        catch (Exception e) { message("Could not switch the profile", e.getMessage()); return; }
        refresh();
        status.setText("Profile: " + name);
    }

    /** A name for a profile, or null (and says why). except: the profile being renamed. */
    private String profileName(String typed, String except) {
        String n = typed.trim().replaceAll("\\s+", " ");
        if (n.length() > 40) n = n.substring(0, 40).trim();
        if (n.isEmpty()) { message("No name", "Give the profile a name."); return null; }
        if (ModProfiles.taken(this, n, except)) { message("Could not use that name", "There is a profile called “" + n + "” already."); return null; }
        return n;
    }

    private android.widget.EditText nameBox(String text, LinearLayout into) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setHint("Name");
        e.setSingleLine(true);
        e.setText(text);
        e.setSelection(text.length());
        into.setPadding(dp(24), dp(8), dp(24), dp(8));
        into.addView(e);
        return e;
    }

    private void newProfileDialog() {
        LinearLayout f = column();
        android.widget.EditText name = nameBox("", f);
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("New profile")
                .setMessage("Start from the mods of “" + ModProfiles.active(this) + "”, or with every mod off. Your mods stay installed either way.")
                .setView(f)
                .setPositiveButton("Copy this one", (d, w) -> makeProfile(name.getText().toString(), true))
                .setNeutralButton("All mods off", (d, w) -> makeProfile(name.getText().toString(), false))
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void makeProfile(String typed, boolean copy) {
        String n = profileName(typed, null);
        if (n == null) return;
        try { ModProfiles.create(this, n, copy); }
        catch (Exception e) { message("Could not make the profile", e.getMessage()); return; }
        refresh();
    }

    private void renameProfileDialog(String from) {
        LinearLayout f = column();
        android.widget.EditText name = nameBox(from, f);
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Rename “" + from + "”")
                .setView(f)
                .setPositiveButton("Rename", (d, w) -> {
                    String n = profileName(name.getText().toString(), from);
                    if (n == null || n.equals(from)) return;
                    try { ModProfiles.rename(this, from, n); }
                    catch (Exception e) { message("Could not rename the profile", e.getMessage()); return; }
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void deleteProfileDialog() {
        String active = ModProfiles.active(this);
        List<String> others = new java.util.ArrayList<>();
        for (String x : ModProfiles.names(this)) if (!x.equalsIgnoreCase(active)) others.add(x);
        if (others.isEmpty()) return;
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Delete a profile")
                .setItems(others.toArray(new String[0]), (d, w) -> {
                    String x = others.get(w);
                    ask("Delete “" + x + "”?", "Only its list goes: the mods stay installed.", "Delete", () -> { ModProfiles.delete(this, x); refresh(); });
                })
                .setNegativeButton("Cancel", null)
                .show());
    }

    private View divider() {
        View d = new View(this);
        d.setBackgroundColor(0x30FFFFFF);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return d;
    }

    /** A setup's mods (✓ installed, • to download, with sizes) and the bytes still to download. */
    private long setupMods(List<Setups.Item> items, StringBuilder out, int[] counts) {
        long bytes = 0;
        for (Setups.Item it : items) {
            ModCatalog.Mod cm = ModCatalog.byFolder(this, it.catalogId);
            if (cm == null) continue;      // not in this catalog
            counts[0]++;
            boolean got = have(cm.folder);
            if (!got) { bytes += sizeBytes(cm.sizeText()); counts[1]++; }
            out.append(out.length() > 0 ? "\n" : "").append(got ? "✓  " : "•  ").append(cm.name)
                    .append(got || cm.sizeText().isEmpty() ? "" : "   " + cm.sizeText());
        }
        return bytes;
    }

    /** Get mods > Setups: each ready-made setup as a card. */
    private void fillSetups(LinearLayout list) {
        TextView intro = text("Mod lists put together and tested on our device. Using one makes a new profile with its mods "
                + "in the right order and downloads what's missing; your other profiles stay as they are.", 14, DIM);
        intro.setPadding(0, 0, 0, dp(6));
        list.addView(intro);
        if (setups.list.isEmpty()) list.addView(text("No setups loaded. Check the internet connection and press Refresh.", 16, DIM));
        for (Setups.Setup st : setups.list) {
            list.addView(divider());
            LinearLayout card = column();
            card.setPadding(0, dp(8), 0, dp(8));
            TextView t = text(st.name, 18, TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t);
            card.addView(text(st.summary, 14, TEXT));
            StringBuilder mods = new StringBuilder();
            int[] n = new int[2];
            long bytes = setupMods(st.mods, mods, n);
            if (mods.length() > 0) {
                TextView ml = text(mods.toString(), 13, DIM);
                ml.setPadding(dp(8), dp(4), 0, dp(4));
                card.addView(ml);
            }
            String line = st.mods.isEmpty() ? "Every mod off"
                    : n[0] == 0 ? "Not in Memoria's catalog"
                    : n[1] == 0 ? "Everything is installed already"
                    : "To download: " + (bytes > 0 ? human(bytes) + " " : "") + "(" + n[1] + " of " + n[0] + (n[0] == 1 ? " mod)" : " mods)");
            if (!st.tested.isEmpty()) line += "   ·   " + st.tested;
            card.addView(text(line, 13, ACCENT));
            ViewGroup b = buttons();
            Button use = small("Use this setup", v -> useSetupDialog(st));
            use.setTag("focus:setup:" + st.id);
            b.addView(use);
            card.addView(b);
            theme(card);
            list.addView(card);
        }
    }

    private void useSetupDialog(Setups.Setup st) {
        List<ModCatalog.Mod> missing = new java.util.ArrayList<>();
        long bytes = 0;
        for (Setups.Item it : st.mods) {
            ModCatalog.Mod cm = ModCatalog.byFolder(this, it.catalogId);
            if (cm != null && !have(cm.folder)) { missing.add(cm); bytes += sizeBytes(cm.sizeText()); }
        }
        String name = st.name;
        for (int k = 2; ModProfiles.taken(this, name, null); k++) name = st.name + " " + k;
        final String profile = name;
        String msg = st.description + "\n\n"
                + (st.mods.isEmpty() ? "" : missing.isEmpty() ? "Everything it needs is installed already.\n\n"
                : "It downloads " + missing.size() + (missing.size() == 1 ? " mod" : " mods") + (bytes > 0 ? " (" + human(bytes) + ")" : "")
                  + ". Each one takes its place when it finishes.\n\n")
                + "It becomes a new profile, “" + profile + "”. Your other profiles stay as they are; switch back on the Mods page.";
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(st.name)
                .setMessage(msg)
                .setPositiveButton("Use it", (d, w) -> useSetup(st, profile, missing))
                .setNegativeButton("Cancel", null)
                .show());
    }

    private void useSetup(Setups.Setup st, String profile, List<ModCatalog.Mod> missing) {
        List<ModProfiles.Entry> es = new java.util.ArrayList<>();
        java.util.Map<String, java.util.Set<String>> ch = ModCatalog.allChoices(this);
        for (Setups.Item it : st.mods) {
            ModCatalog.Mod cm = ModCatalog.byFolder(this, it.catalogId);
            if (cm == null) continue;
            ModProfiles.Entry e = new ModProfiles.Entry();
            e.folder = cm.folder;
            e.name = cm.name;
            e.enabled = true;
            e.waiting = !have(cm.folder);
            // the mod's own options (none yet when it isn't installed), then the setup's
            java.util.Set<String> own = ch.get(ModCatalog.keyOf(cm.folder));
            e.options = own != null ? new java.util.LinkedHashSet<>(own) : null;
            if (!it.options.isEmpty()) {
                if (e.options == null) e.options = new java.util.LinkedHashSet<>();
                for (java.util.Map.Entry<String, Integer> o : it.options.entrySet()) {
                    if (o.getValue() != 0) e.options.add(o.getKey()); else e.options.remove(o.getKey());
                }
            }
            es.add(e);
        }
        try { ModProfiles.useSetup(this, profile, es); }
        catch (Exception e) { message("Could not use the setup", e.getMessage()); return; }
        if (!missing.isEmpty()) queueMods(missing);
        if (st.id.startsWith("community:")) { String cid = st.id.substring(10); new Thread(() -> community.used(cid)).start(); }
        show("mods");
        status.setText("Profile: " + profile);
    }

    // ------------------------------------------------------------------ community setups (as FF7Recomp 2.0)
    private boolean communityLoading;

    private void loadCommunity() {
        if (communityLoading) return;
        communityLoading = true;
        community.serverUrl = setups.communityUrl;
        final boolean newest = communityNewest;
        new Thread(() -> {
            community.load(newest);
            runOnUiThread(() -> {
                communityLoading = false;
                if ("catalog".equals(page) && catCommunity) refresh();
            });
        }).start();
    }

    /** Get mods > Community: what players shared, most used and liked first; this device's own. */
    private void fillCommunity(LinearLayout list) {
        community.serverUrl = setups.communityUrl;
        TextView intro = text("Setups other players shared. Each was checked before it was published, and they use mods from "
                + "Memoria's catalog only. Share your own from the Mods page (Share...).", 14, DIM);
        intro.setPadding(0, 0, 0, dp(6));
        list.addView(intro);
        if (!community.available()) { list.addView(text("Community setups open soon.", 16, DIM)); return; }
        ViewGroup sort = buttons();
        sort.addView(small(communityNewest ? "Popular" : "● Popular", v -> { communityNewest = false; community.loaded = false; refresh(); }));
        sort.addView(small(communityNewest ? "● New" : "New", v -> { communityNewest = true; community.loaded = false; refresh(); }));
        sort.addView(small("⟳", v -> { community.loaded = false; refresh(); }));
        theme(sort);
        list.addView(sort);
        if (!community.loaded) { list.addView(text("Loading...", 16, DIM)); loadCommunity(); return; }
        if (community.error != null) { list.addView(text("Couldn't load the community setups: " + community.error, 14, 0xFFFFC060)); return; }
        if (!community.mine.isEmpty()) {
            TextView h = text("Shared from this device", 15, ACCENT);
            h.setPadding(0, dp(8), 0, dp(2));
            list.addView(h);
            for (Community.Shared s : community.mine) {
                String st = "approved".equals(s.status) ? "Published  ·  used by " + s.uses + "  ·  👍 " + s.votes
                        : "pending".equals(s.status) ? "Waiting for review" : "Not published";
                LinearLayout info = column();
                info.addView(text(s.name, 15, TEXT));
                info.addView(text(st, 13, DIM));
                ViewGroup bs = buttons();
                bs.addView(small("Withdraw", v -> ask("Withdraw “" + s.name + "”?", "It is deleted from the server, with its uses and votes.", "Withdraw",
                        () -> new Thread(() -> {
                            String err = community.withdraw(s);
                            runOnUiThread(() -> { if (err != null) message("Not withdrawn", err); community.loaded = false; refresh(); });
                        }).start())));
                info.addView(bs);
                theme(info);
                list.addView(info);
            }
        }
        if (community.list.isEmpty()) list.addView(text("Nothing published yet. Be the first: Mods > Share....", 16, DIM));
        for (Community.Shared s : community.list) {
            list.addView(divider());
            LinearLayout card = column();
            card.setPadding(0, dp(8), 0, dp(8));
            TextView t = text(s.name, 18, TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t);
            if (!s.description.isEmpty()) card.addView(text(s.description, 14, TEXT));
            StringBuilder mods = new StringBuilder();
            int[] n = new int[2];
            long bytes = setupMods(s.mods, mods, n);
            if (mods.length() > 0) {
                TextView ml = text(mods.toString(), 13, DIM);
                ml.setPadding(dp(8), dp(4), 0, dp(4));
                card.addView(ml);
            }
            card.addView(text("Used by " + s.uses + "  ·  👍 " + s.votes + "   ·   "
                    + (n[1] == 0 ? "everything installed" : "to download: " + (bytes > 0 ? human(bytes) : n[1] + (n[1] == 1 ? " mod" : " mods"))), 13, ACCENT));
            ViewGroup b = buttons();
            b.addView(small("Use this setup", v -> useSetupDialog(s.asSetup())));
            b.addView(small(s.voted ? "👍 Liked" : "👍 Like", v -> new Thread(() -> {
                String err = community.vote(s, !s.voted);
                runOnUiThread(() -> { if (err != null) message("Not counted", err); refresh(); });
            }).start()));
            card.addView(b);
            theme(card);
            list.addView(card);
        }
    }

    /** Mods page > Share...: this profile's catalog mods that are on, in order with their options,
     *  to the community server (published after review). */
    private void shareProfileDialog() {
        community.serverUrl = setups.communityUrl;
        if (!community.available()) { message("Not open yet", "Community setups open soon: sharing works once the server is up."); return; }
        List<java.util.Map.Entry<String, java.util.Map<String, Integer>>> mods = new java.util.ArrayList<>();
        List<String> left = new java.util.ArrayList<>();
        for (String folder : ModCatalog.enabled(this)) {
            if (!have(folder)) continue;
            ModCatalog.Mod cm = ModCatalog.byFolder(this, folder);
            if (cm == null) { left.add(folder); continue; }
            java.util.Map<String, Integer> opts = new java.util.LinkedHashMap<>();
            for (String o : ModCatalog.chosen(this, folder)) opts.put(o, 1);
            mods.add(new java.util.AbstractMap.SimpleEntry<>(cm.folder, opts));
        }
        if (mods.isEmpty()) { message("Nothing to share", "This profile has no catalog mods switched on. Only mods from Memoria's catalog can be shared."); return; }
        LinearLayout f = column();
        android.widget.EditText name = nameBox(ModProfiles.active(this), f);
        android.widget.EditText about = new android.widget.EditText(this);
        about.setHint("What it's for (optional)");
        about.setMinLines(2);
        about.setMaxLines(4);
        f.addView(about);
        String msg = "Shares this profile's " + mods.size() + (mods.size() == 1 ? " mod" : " mods") + " in their order, with their options. "
                + "A person checks it before it is published under Get mods > Community.\n\n"
                + "FF9Recomp sends the mod list, the name and description, and a random ID made for this app; nothing else."
                + (left.isEmpty() ? "" : "\n\nLeft out (not from the catalog): " + android.text.TextUtils.join(", ", left));
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Share “" + ModProfiles.active(this) + "”")
                .setMessage(msg)
                .setView(f)
                .setPositiveButton("Share", (d, w) -> {
                    String n = name.getText().toString().trim(), a = about.getText().toString().trim();
                    status.setText("Sharing...");
                    new Thread(() -> {
                        String err = community.share(n, a, mods, Updater.installedVersion(this));
                        community.loaded = false;
                        runOnUiThread(() -> message(err != null ? "Not shared" : "Sent for review",
                                err != null ? err : "Once it's published it appears under Get mods > Community, where you can follow it."));
                    }).start();
                })
                .setNegativeButton("Cancel", null)
                .show());
    }

    /** The catalog from Memoria's GitHub: on demand (loud), or quietly when it is a day old. */
    private void refreshCatalog(boolean loud) {
        if (loud) status.setText("Getting Memoria's catalog...");
        new Thread(() -> {
            String m = null;
            try { ModCatalog.refresh(this); } catch (Exception e) { m = "Could not get the catalog: " + e.getMessage(); }
            setups.refresh();   // the ready-made setups, with the catalog
            String mm = m;
            runOnUiThread(() -> {
                if (page.equals("catalog") || page.equals("mods")) refresh();
                updateStatus();
                if (mm != null && loud) message("Mod catalog", mm);
                else if (loud && page.equals("mods")) {
                    int n = ModCatalog.updates(this).size();
                    status.setText(n == 0 ? "No mod updates found." : n == 1 ? "1 mod has an update." : n + " mods have updates.");
                } else if (loud) status.setText("The catalog is up to date: " + ModCatalog.mods(this).size() + " mods.");
            });
        }, "catalog").start();
    }

    // ------------------------------------------------------------------ save states

    private View statesPage() {
        LinearLayout col = column();
        TextView h = heading("Save states");
        col.addView(h);
        col.addView(note("In game, Select+R1 keeps the place the party is in. \"Play from here\" starts the game there (at the start of that place); Y or Delete removes a slot."));
        for (int i = 1; i <= SaveStates.SLOTS; i++) {
            int slot = i;
            String d = SaveStates.describe(this, slot);
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            Button b = listRow(withNote("Slot " + slot, d == null ? "empty" : d), v -> resume(slot));
            b.setTag(slot);
            r.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (d != null) {
                Button play = small("Play from here", v -> resume(slot));
                play.setTag("focus:play:" + slot);
                r.addView(play);
                Button del = small("Delete", v -> deleteState(slot));
                del.setTag("focus:del:" + slot);
                r.addView(del);
            }
            col.addView(r);
        }
        return col;
    }

    /** Import saves and Export saves, on the Saves page and under Game files. */
    private ViewGroup saveFileButtons() {
        ViewGroup sv = buttons();
        sv.addView(button("Import saves", v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK_SAVE)));
        sv.addView(button("Export saves", v -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, "FF9Recomp-saves-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(new java.util.Date()) + ".zip"), EXPORT_SAVES)));
        return sv;
    }

    private SaveFiles saveFiles() { return new SaveFiles(Reports.savesDir(this), new File(install.files, "save-trash")); }

    /** The slot whose saves are listed (its number as the game shows it), or 0. */
    private int openSlot;

    /** The game's own saves (GitHub #90, as FF7Recomp's Save files): what each slot holds; move, delete, import, export. */
    private void saveFilesSection(LinearLayout col) {
        col.addView(heading("Save files"));
        col.addView(note("The saves you make in the game, in the slots its Load screen shows. Press a slot to see the saves in it. "
                + "Move puts a slot or a save somewhere else; if something is there already, the two change places."));
        ViewGroup io = saveFileButtons();
        SaveFiles sf = saveFiles();
        java.util.List<SaveFiles.Place> gone = sf.deleted();
        if (!gone.isEmpty()) {
            Button un = button("Undo the last delete", v -> changeSaves(() -> {
                sf.undelete();
                return gone.size() == 1 ? gone.get(0) + " is back." : gone.size() + " saves are back in Slot " + gone.get(0).slotNumber() + ".";
            }));
            un.setTag("focus:undelete");
            io.addView(un);
        }
        col.addView(io);
        java.util.Map<Integer, java.util.List<SaveFiles.Info>> slots = new java.util.TreeMap<>();
        try {
            for (SaveFiles.Info n : sf.list()) slots.computeIfAbsent(n.at.slotNumber(), k -> new java.util.ArrayList<>()).add(n);
        } catch (Exception e) {
            col.addView(text("The saves cannot be read: " + e.getMessage(), 15, TEXT));
            return;
        }
        if (slots.isEmpty()) col.addView(text("No saves yet. Save at a Moogle or on the world map, or import saves.", 15, TEXT));
        for (java.util.Map.Entry<Integer, java.util.List<SaveFiles.Info>> e : slots.entrySet()) {
            int number = e.getKey();
            java.util.List<SaveFiles.Info> in = e.getValue();
            SaveFiles.Info newest = in.get(0);
            for (SaveFiles.Info n : in) if (n.savedAt > newest.savedAt) newest = n;
            boolean open = openSlot == number;
            SaveFiles.Place at = in.get(0).at;
            col.addView(saveRow("Slot " + number, in.size() + (in.size() == 1 ? " save" : " saves") + (open ? "" : "  ·  " + describe(newest)), 0, "slot" + number,
                    v -> { openSlot = open ? 0 : number; refresh(); },
                    v -> moveSlot(at, slots),
                    v -> ask("Delete Slot " + number + "?", in.size() == 1 ? "Its save: " + describe(in.get(0)) + deleteNote() : "All " + in.size() + " saves in it." + deleteNote(), "Delete", () -> {
                        java.util.List<SaveFiles.Place> l = new java.util.ArrayList<>();
                        for (SaveFiles.Info n : in) l.add(n.at);
                        deleteSaves(l, "Slot " + number);
                    })));
            if (open) for (SaveFiles.Info n : in)
                col.addView(saveRow("File " + (n.at.save + 1), describe(n), dp(24), "save" + number + "_" + n.at.save, null,
                        v -> moveSave(n, slots),
                        v -> ask("Delete " + n.at + "?", describe(n) + deleteNote(), "Delete", () -> deleteSaves(java.util.Collections.singletonList(n.at), n.at.toString()))));
        }
    }

    private LinearLayout saveRow(String name, String about, int indent, String tag, View.OnClickListener open, View.OnClickListener move, View.OnClickListener delete) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(indent, 0, 0, 0);
        Button b = listRow(withNote(name, about), open != null ? open : move);
        b.setTag("focus:" + tag);
        r.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button m = small("Move", move);
        m.setTag("focus:move:" + tag);
        r.addView(m);
        Button d = small("Delete", delete);
        d.setTag("focus:delete:" + tag);
        r.addView(d);
        return r;
    }

    private static String describe(SaveFiles.Info n) {
        if (n.damaged) return "cannot be read";
        StringBuilder s = new StringBuilder(n.location.isEmpty() ? "?" : n.location);
        if (!n.party.isEmpty()) s.append("  ·  ").append(n.party.get(0)).append(" Lv ").append(n.level);
        s.append("  ·  ").append(n.playTime());
        if (n.savedAt > 0) {
            boolean recent = Math.abs(System.currentTimeMillis() - n.savedAt) < 180L * 86400000;
            s.append("  ·  ").append(new java.text.SimpleDateFormat(recent ? "d MMM HH:mm" : "d MMM yyyy", java.util.Locale.US).format(new java.util.Date(n.savedAt)).replace(' ', '\u00A0'));   // on one line
        }
        return s.toString();
    }

    private String deleteNote() { return "\n\n\"Undo the last delete\" on this page brings it back, until you delete something else."; }

    private interface SaveChange { String run() throws Exception; }

    /** Runs a change to the save files, never while the game has them open. */
    private void changeSaves(SaveChange c) {
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first (Select+Start)."); return; }
        if (busy) { status.setText("Wait for the launcher to finish first."); return; }
        String m;
        try { m = c.run(); } catch (Exception e) { m = "Nothing done: " + e.getMessage(); }
        refresh();
        status.setText(m);
    }

    private void deleteSaves(java.util.List<SaveFiles.Place> l, String name) {
        changeSaves(() -> { saveFiles().delete(l); return name + " deleted."; });
    }

    /** "Move Slot N to": every slot of the pages there are. */
    private void moveSlot(SaveFiles.Place from, java.util.Map<Integer, java.util.List<SaveFiles.Info>> slots) {
        pickSlot("Move Slot " + from.slotNumber() + " to", from.slotNumber(), slots, to -> changeSaves(() -> {
            boolean swap = slots.containsKey(to.slotNumber());
            saveFiles().moveSlot(from, to);
            if (openSlot == from.slotNumber()) openSlot = to.slotNumber();
            return swap ? "Slot " + from.slotNumber() + " and Slot " + to.slotNumber() + " changed places." : "Moved to Slot " + to.slotNumber() + ".";
        }));
    }

    /** A save to another slot, then to a file in it. */
    private void moveSave(SaveFiles.Info n, java.util.Map<Integer, java.util.List<SaveFiles.Info>> slots) {
        pickSlot("Move " + n.at + " to", 0, slots, to -> {
            java.util.Map<Integer, SaveFiles.Info> used = new java.util.HashMap<>();
            java.util.List<SaveFiles.Info> in = slots.get(to.slotNumber());
            if (in != null) for (SaveFiles.Info x : in) used.put(x.at.save, x);
            java.util.List<String> names = new java.util.ArrayList<>();
            java.util.List<SaveFiles.Place> places = new java.util.ArrayList<>();
            for (int i = 0; i < SaveFiles.SAVES; i++) {
                if (to.slotNumber() == n.at.slotNumber() && i == n.at.save) continue;
                SaveFiles.Info x = used.get(i);
                names.add("File " + (i + 1) + (x == null ? "  (empty)" : "  (change places with " + (x.damaged ? "it" : x.location) + ")"));
                places.add(new SaveFiles.Place(to.page, to.slot, i));
            }
            styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Move it to which file of Slot " + to.slotNumber() + "?")
                    .setItems(names.toArray(new String[0]), (d, w) -> changeSaves(() -> {
                        SaveFiles.Place p = places.get(w);
                        saveFiles().move(n.at, p);
                        openSlot = p.slotNumber();
                        return used.containsKey(p.save) ? n.at + " and " + p + " changed places." : "Moved to " + p + ".";
                    })).setNegativeButton("Cancel", null).show());
        });
    }

    private void pickSlot(String title, int not, java.util.Map<Integer, java.util.List<SaveFiles.Info>> slots, java.util.function.Consumer<SaveFiles.Place> then) {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<SaveFiles.Place> places = new java.util.ArrayList<>();
        for (int page : saveFiles().pages())
            for (int s = 0; s < SaveFiles.SLOTS; s++) {
                SaveFiles.Place p = new SaveFiles.Place(page, s, 0);
                if (p.slotNumber() == not) continue;
                java.util.List<SaveFiles.Info> in = slots.get(p.slotNumber());
                names.add("Slot " + p.slotNumber() + (in == null ? "  (empty)" : "  (" + in.size() + (in.size() == 1 ? " save" : " saves") + (not > 0 ? ", changes places" : "") + ")"));
                places.add(p);
            }
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
                .setItems(names.toArray(new String[0]), (d, w) -> then.accept(places.get(w))).setNegativeButton("Cancel", null).show());
    }

    private void deleteState(int slot) {
        if (!SaveStates.used(this, slot)) return;
        ask("Delete slot " + slot + "?", SaveStates.describe(this, slot) + "\n\nThis can't be undone.", "Delete", () -> {
            SaveStates.delete(this, slot);
            refresh();
        });
    }

    private void resume(int slot) {
        if (!SaveStates.used(this, slot)) return;
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first (Select+Start)."); return; }
        try {
            SaveStates.restore(this, slot);
        } catch (Exception e) {
            status.setText("Could not resume: " + e.getMessage());
            return;
        }
        play(true);
    }

    // ------------------------------------------------------------------ achievements

    private View achievementsPage() {
        LinearLayout col = column();
        raSection(col);
        col.addView(heading("Steam achievements"));
        List<String> got = Achievements.unlocked(this);
        col.addView(text(got.size() + " unlocked on this device", 16, ACCENT));
        SteamLink st = new SteamLink(this);
        col.addView(note(st.signedIn()
                ? "Signed in to Steam as " + st.account() + ". " + (st.waiting() > 0 ? st.waiting() + " waiting to be sent." : "All sent.")
                : "Sign in to send them to your Steam account: scan a QR code with the Steam app. You never type your Steam password here."));
        ViewGroup actions = buttons();
        if (!st.signedIn()) actions.addView(button("Sign in to Steam", v -> steamSignIn()));
        else {
            actions.addView(button("Send to Steam now", v -> steamSync()));
            actions.addView(button("Sign out", v -> ask("Sign out of Steam?", "Achievements earned while signed out wait here and go to Steam when you sign in again.", "Sign out",
                    () -> { st.signOut(); refresh(); focusContent(); })));
        }
        col.addView(actions);
        // the whole list from Steam's schema (signed in), else the ones earned here
        List<String[]> all = steamAchievements(st);
        if (!all.isEmpty()) {
            int have = 0;
            for (String[] a : all) if (a[1].equals("1") || got.contains(a[0])) have++;
            col.addView(text(have + " of " + all.size() + " on your Steam account", 15, ACCENT));
            for (String[] a : all) {
                boolean on = a[1].equals("1") || got.contains(a[0]);
                col.addView(text((on ? "★  " : "☆  ") + a[2], 15, on ? TEXT : DIM));
            }
        } else {
            Map<String, String> names = Achievements.names(this);
            for (String id : got) col.addView(text("★  " + Achievements.pretty(id, names), 15, TEXT));
        }
        if (all.isEmpty() && got.isEmpty()) col.addView(text("None yet: they unlock as you play.", 15, DIM));
        raList(col);
        return col;
    }

    // ---- RetroAchievements, Casual mode (RetroAchievementsLink; as FF7Recomp 2.0.33)

    private void raSection(LinearLayout col) {
        RetroAchievementsLink ra = new RetroAchievementsLink(this);
        col.addView(heading("RetroAchievements"));
        ViewGroup actions = buttons();
        if (!ra.signedIn()) {
            col.addView(note("Sign in with your RetroAchievements account to earn its Final Fantasy IX set here. RetroAchievements allows ports like this one in Casual mode only, "
                    + "so unlocks count as Casual, never Hardcore. Your password goes to RetroAchievements once and is not kept on this device."));
            actions.addView(button("Sign in to RetroAchievements", v -> raSignIn()));
        } else {
            int w = ra.waiting();
            col.addView(text("Signed in as " + ra.user() + " (Casual)" + (w > 0 ? ", " + w + " waiting to be sent" : ""), 16, ACCENT));
            if (ra.signInExpired()) {
                col.addView(note("RetroAchievements no longer accepts this sign-in (it expired, or the password changed). You can keep playing: your unlocks wait here until you sign in again."));
                actions.addView(button("Sign in again", v -> raSignIn()));
            }
            col.addView(note("RetroAchievements' own set, made for the PlayStation game. It is updated each time you press Play; the list is below."));
            actions.addView(button("Update now", v -> raUpdate(null)));
            actions.addView(button("Sign out", v -> ask("Sign out of RetroAchievements?", "Its achievements stop unlocking until you sign in again. Unlocks not sent yet are kept for this account.", "Sign out",
                    () -> { ra.signOut(); refresh(); focusContent(); })));
        }
        col.addView(actions);
    }

    private void raList(LinearLayout col) {
        RetroAchievementsLink ra = new RetroAchievementsLink(this);
        List<RetroAchievementsLink.Ach> set = ra.signedIn() ? ra.set() : new java.util.ArrayList<>();
        if (set.isEmpty()) return;
        int have = 0, points = 0, all = 0, here = 0;
        for (RetroAchievementsLink.Ach a : set) { all += a.points; if (a.unlockedAt != 0) { have++; points += a.points; } if (a.runsHere) here++; }
        TextView h = heading("RetroAchievements: Final Fantasy IX");
        h.setPadding(0, dp(18), 0, dp(4));
        col.addView(h);
        col.addView(text(have + " of " + set.size() + " unlocked, " + points + " of " + all + " points. " + here + " can unlock in this port.", 15, ACCENT));
        for (RetroAchievementsLink.Ach a : set) {
            boolean on = a.unlockedAt != 0;
            col.addView(text((on ? "★  " : "☆  ") + a.title + "  (" + a.points + ")", 15, on ? TEXT : DIM));
            TextView d = text(a.description + (!on && !a.runsHere ? "  (not in this port yet)" : ""), 12, DIM);
            d.setPadding(dp(22), 0, 0, dp(6));
            col.addView(d);
        }
    }

    /** Gets the set and your unlocks; hello: said first (after a sign-in). */
    private void raUpdate(String hello) {
        busy = true;
        status.setText("Talking to RetroAchievements...");
        new Thread(() -> {
            String m;
            try { m = new RetroAchievementsLink(this).prepare() + " achievements can unlock in this port."; }
            catch (Exception e) { m = "RetroAchievements: " + e.getMessage(); }
            String mm = hello == null ? m : hello + " " + m;
            runOnUiThread(() -> { busy = false; refresh(); focusContent(); status.setText(mm); });
        }).start();
    }

    /** The player's own username and password; the password only goes to RetroAchievements. */
    private void raSignIn() {
        LinearLayout f = column();
        f.setPadding(dp(24), dp(8), dp(24), dp(8));
        android.widget.EditText user = new android.widget.EditText(this), pass = new android.widget.EditText(this);
        user.setHint("RetroAchievements username");
        user.setSingleLine(true);
        user.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        pass.setHint("Password");
        pass.setSingleLine(true);
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        f.addView(user);
        f.addView(pass);
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("RetroAchievements (Casual)").setView(f)
                .setPositiveButton("Sign in", (d, w) -> {
                    String u = user.getText().toString(), p = pass.getText().toString();
                    if (u.trim().isEmpty() || p.isEmpty() || busy) return;
                    busy = true;
                    status.setText("Signing in to RetroAchievements...");
                    new Thread(() -> {
                        try {
                            String name = new RetroAchievementsLink(this).signIn(u, p);
                            runOnUiThread(() -> raUpdate("Signed in as " + name + "."));
                        } catch (Exception e) {
                            runOnUiThread(() -> { busy = false; status.setText("RetroAchievements: " + e.getMessage()); });
                        }
                    }).start();
                })
                .setNegativeButton("Cancel", null).show());
    }

    /** {api name, "0"/"1", display name} from Steam's state (files/steam/state.txt), when signed in. */
    private List<String[]> steamAchievements(SteamLink st) {
        List<String[]> out = new java.util.ArrayList<>();
        if (!st.signedIn() || !st.state.isFile()) return out;
        try {
            for (String l : java.nio.file.Files.readAllLines(st.state.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                String[] f = l.split(" ", 4);
                if (f.length >= 4 && f[0].equals("ach")) out.add(new String[] { f[1], f[2], f[3] });
            }
        } catch (Exception ignored) { }
        return out;
    }

    private void steamSync() {
        busy = true;
        status.setText("Talking to Steam...");
        new Thread(() -> {
            String m;
            try {
                List<String> got = new SteamLink(this).sync();
                m = got.isEmpty() ? "Steam is up to date." : "Sent to Steam: " + String.join(", ", got);
            } catch (Exception e) {
                m = "Steam: " + SteamLink.message(e);
            }
            String mm = m;
            runOnUiThread(() -> { busy = false; refresh(); focusContent(); status.setText(mm); });
        }).start();
    }

    private void steamSignIn() {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(4));
        box.addView(text("On your phone: open the Steam app, tap the Steam Guard shield, then \"Scan a QR code\", and approve the sign-in.", 15, TEXT));
        box.addView(text("Steam app on this device? Press Use password.", 13, DIM));
        android.widget.ImageView qr = new android.widget.ImageView(this);
        qr.setBackgroundColor(Color.WHITE);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int size = Math.max(dp(150), Math.min(dp(260), Math.min(dm.widthPixels, dm.heightPixels) - dp(220)));
        box.addView(qr, new LinearLayout.LayoutParams(size, size));
        TextView st = text("Connecting to Steam...", 13, DIM);
        box.addView(st);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        final java.util.concurrent.Future<?>[] cancel = new java.util.concurrent.Future<?>[1];
        final boolean[] open = { true };
        AlertDialog dlg = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sign in to Steam").setView(sv)
                .setNegativeButton("Cancel", (d, w) -> { if (cancel[0] != null) cancel[0].cancel(true); })
                .setNeutralButton("Use password", (d, w) -> { if (cancel[0] != null) cancel[0].cancel(true); steamSignInPassword(); })
                .show());
        // #102: only Cancel (or Back) stops the sign-in. A touch beside the dialog no longer closes it, and if the
        // launcher goes away meanwhile (the Steam app opened over it), the sign-in still completes and is kept.
        dlg.setCanceledOnTouchOutside(false);
        dlg.setOnCancelListener(d -> { if (cancel[0] != null) cancel[0].cancel(true); });
        dlg.setOnDismissListener(d -> open[0] = false);
        steamSigningIn++;
        SteamLink link = new SteamLink(this);
        new Thread(() -> link.signInQr(new SteamLink.QrListener() {
            @Override public void qr(String url) {
                android.graphics.Bitmap bm = qrBitmap(url, size);
                runOnUiThread(() -> { qr.setImageBitmap(bm); st.setText("Waiting for the Steam app..."); });
            }
            @Override public void done(String error) {
                runOnUiThread(() -> {
                    steamSignInEnded();
                    if (isDestroyed()) return;
                    if (open[0]) dlg.dismiss();
                    refresh();
                    if (error == null) status.setText("Signed in to Steam as " + link.account() + ".");
                    else if (!error.equals("cancelled")) status.setText("Not signed in: " + error);
                });
            }
        }, cancel), "steam-sign-in").start();
    }

    /**
     * Sign-in with account name and password (#102), for players whose Steam app is on this same
     * device. The password goes to Steam only (JavaSteam encrypts it with Steam's key) and is not
     * kept; Steam Guard is approved in the Steam app or by typing its code.
     */
    private void steamSignInPassword() {
        LinearLayout box = column();
        box.setPadding(dp(24), dp(12), dp(24), dp(4));
        box.addView(text("Sign in with your Steam account name and password. Then approve the sign-in in the Steam app (or type its Steam Guard code). Your password goes only to Steam and is not saved.", 14, TEXT));
        android.widget.EditText acct = new android.widget.EditText(this);
        acct.setSingleLine(true);
        acct.setHint("Steam account name");
        acct.setTextColor(TEXT);
        acct.setHintTextColor(DIM);
        acct.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        String last = new SteamLink(this).account();
        acct.setText(last);
        box.addView(acct);
        android.widget.EditText pass = new android.widget.EditText(this);
        pass.setSingleLine(true);
        pass.setHint("Password");
        pass.setTextColor(TEXT);
        pass.setHintTextColor(DIM);
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pass);
        TextView st = text("", 13, DIM);
        box.addView(st);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        final java.util.concurrent.Future<?>[] cancel = new java.util.concurrent.Future<?>[1];
        final boolean[] open = { true }, running = { false };
        final java.util.List<CompletableFuture<String>> asks = new java.util.ArrayList<>();
        AlertDialog dlg = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Sign in to Steam").setView(sv)
                .setPositiveButton("Sign in", null).setNegativeButton("Cancel", null).show());
        Runnable stop = () -> {
            if (cancel[0] != null) cancel[0].cancel(true);
            synchronized (asks) { for (CompletableFuture<String> f : asks) f.cancel(true); }
        };
        // #102: the player leaves for the Steam app to approve the sign-in: only Cancel (or Back) stops it
        dlg.setCanceledOnTouchOutside(false);
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> { stop.run(); dlg.dismiss(); });
        dlg.setOnCancelListener(d -> stop.run());
        dlg.setOnDismissListener(d -> open[0] = false);
        if (!last.isEmpty()) pass.requestFocus();
        SteamLink link = new SteamLink(this);
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = acct.getText().toString().trim(), pw = pass.getText().toString();
            if (running[0]) return;
            if (a.isEmpty() || pw.isEmpty()) { st.setText("Type your account name and password."); return; }
            running[0] = true;
            steamSigningIn++;
            v.setEnabled(false);
            st.setText("Connecting to Steam...");
            new Thread(() -> link.signInPassword(a, pw, new SteamLink.GuardListener() {
                @Override public void approveInApp() {
                    runOnUiThread(() -> st.setText("Open the Steam app and approve the sign-in (Steam Guard). Then come back here."));
                }
                @Override public CompletableFuture<String> code(String email, boolean retry) {
                    CompletableFuture<String> f = new CompletableFuture<>();
                    synchronized (asks) { asks.add(f); }
                    runOnUiThread(() -> {
                        if (!open[0]) { f.cancel(true); return; }
                        steamGuardCode(email, retry, f);
                    });
                    return f;
                }
                @Override public void done(String error) {
                    runOnUiThread(() -> {
                        steamSignInEnded();
                        if (isDestroyed()) return;
                        if (error == null || error.startsWith("signed in")) {
                            if (open[0]) dlg.dismiss();
                            refresh();
                            status.setText(error == null ? "Signed in to Steam as " + link.account() + "." : "Steam: " + error);
                            return;
                        }
                        refresh();
                        if (error.equals("cancelled") || !open[0]) return;
                        running[0] = false;
                        v.setEnabled(true);
                        st.setText("Not signed in: " + error);
                    });
                }
            }, cancel), "steam-sign-in").start();
        });
    }

    private void steamSignInEnded() {
        if (steamSigningIn > 0) steamSigningIn--;
        if (relayoutWaiting && !busy && !isDestroyed()) relayoutIfTurned();
    }

    /** Asks for a Steam Guard code (the Steam app's, or one sent by email) and completes f with it. */
    private void steamGuardCode(String email, boolean retry, CompletableFuture<String> f) {
        LinearLayout box = column();
        box.setPadding(dp(24), dp(12), dp(24), dp(4));
        String what = email == null
                ? "Type the Steam Guard code shown in the Steam app (Steam Guard shield)."
                : "Type the code Steam sent by email" + (email.isEmpty() ? "" : " to " + email) + ".";
        box.addView(text((retry ? "That code did not work. " : "") + what, 14, TEXT));
        android.widget.EditText code = new android.widget.EditText(this);
        code.setSingleLine(true);
        code.setHint("Code");
        code.setTextColor(TEXT);
        code.setHintTextColor(DIM);
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(code);
        AlertDialog d = styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Steam Guard").setView(box)
                .setPositiveButton("OK", (x, w) -> f.complete(code.getText().toString().trim().toUpperCase(java.util.Locale.ROOT)))
                .setNegativeButton("Cancel", null).show());
        d.setCanceledOnTouchOutside(false);
        d.setOnDismissListener(x -> { if (!f.isDone()) f.cancel(true); });
        code.requestFocus();
    }

    private static android.graphics.Bitmap qrBitmap(String text, int size) {
        try {
            com.google.zxing.common.BitMatrix m = new com.google.zxing.qrcode.QRCodeWriter()
                    .encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++)
                for (int x = 0; x < size; x++) px[y * size + x] = m.get(x, y) ? Color.BLACK : Color.WHITE;
            return android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ game files

    private View gamePage() {
        LinearLayout col = column();
        col.addView(heading("Game files"));
        View job = jobSection();       // before "imported": a paused import over an old copy is not done
        if (job != null) col.addView(job);
        boolean has = install.hasGame(), needsMemoria = has && gameNeedsMemoria;     // checkGame
        String missing = has ? gameMissing : null;
        col.addView(text(!has ? "No game imported yet." : missing != null ? missing
                : "Your FINAL FANTASY IX is imported" + (install.hasMoguri() ? ", with Moguri Mod." : "."), 15, has && missing == null ? ACCENT : TEXT));
        col.addView(note("Pick your FINAL FANTASY IX folder (the Steam copy, with Memoria installed; Moguri Mod if you use it). It is copied into the app once; nothing from the game ships in the app."));
        ViewGroup actions = buttons();
        actions.addView(button(has ? "Import again" : "Import game folder", v -> pickGame()));
        if (needsMemoria) actions.addView(button("Install Memoria", v -> installMemoria()));
        col.addView(actions);
        if (needsMemoria)
            col.addView(note("Install Memoria downloads Memoria " + MemoriaInstall.VERSION + " from its GitHub page (about 90 MB) and installs it into this copy, "
                    + "as its installer does on the PC. Your saves, mods and Memoria settings stay."));

        TextView hd = heading("Download from Steam");
        hd.setPadding(0, dp(14), 0, dp(4));
        col.addView(hd);
        col.addView(note("No PC needed: sign in to Steam with a QR code and the app downloads FINAL FANTASY IX (about 8 GB, every file checked against Steam's), "
                + "then installs Memoria " + MemoriaInstall.VERSION + " from its GitHub page. A stopped download goes on where it was; "
                + (has ? "Repair downloads only the files that are missing or damaged, and keeps your mods, saves and Memoria settings." : "Moguri Mod can be added from Mods afterwards.")));
        ViewGroup dl = buttons();
        dl.addView(button(has ? "Repair from Steam" : "Download from Steam", v -> steamDownload()));
        col.addView(dl);

        col.addView(note("Saves from the PC and Steam Cloud: Saves \u203A PC and Steam Cloud. Where the game and mods are kept: Settings \u203A Storage."));

        TextView h = heading("App");
        h.setPadding(0, dp(14), 0, dp(4));
        col.addView(h);
        Updater.Release up = Updater.available;
        col.addView(note("FF9Recomp " + Reports.version(this) + (up != null ? ". Version " + up.version + " is out: your imported game, mods and saves are kept." : ".")));
        ViewGroup ap = buttons();
        ap.addView(button(up != null ? "Update to " + up.version : "Check for updates", v -> updateOrCheck()));
        col.addView(ap);
        return col;
    }

    /** Settings > Storage: where the game, mods and saves are kept (was under Game files). */
    private void storageSection(LinearLayout col) {
        TextView h = heading("Storage");
        h.setPadding(0, dp(10), 0, dp(4));
        col.addView(h);
        int place = Storage.place(this);
        File custom = Storage.customRoot(this);
        String customProblem = Storage.customProblem(this);
        col.addView(note("The game, mods and saves are "
                + (place == Storage.CUSTOM ? "in " + custom.getAbsolutePath() + (customProblem != null ? " (not usable now: " + customProblem + "; the app's own folder is used until then)" : "")
                   : place == Storage.SD ? "on the SD card" + (Storage.sdMissing(this) ? " (not inserted)" : "") : "in internal storage")
                + ", " + Storage.human(install.files.getUsableSpace()) + " free there. Moving copies everything, then removes the old copy. "
                + "A folder of your own (for example /sdcard/FF9Recomp) is easy to back up or sync, and needs Android's \"All files access\"."));
        ViewGroup st = buttons();
        if (place != Storage.INTERNAL) st.addView(button("Move to internal storage", v -> moveStorage(Storage.INTERNAL, null)));
        if (place != Storage.SD) st.addView(button("Move to the SD card", v -> moveStorage(Storage.SD, null)));
        st.addView(button(place == Storage.CUSTOM ? "Choose another folder" : "Use your own folder", v -> customStorage()));
        col.addView(st);

        // FF7Recomp's GitHub #120: the mods in a folder of their own
        File mc = Storage.modsCustom(this);
        String mp = Storage.modsProblem(this);
        TextView mh = text("Mods folder", 16, TEXT);
        mh.setPadding(0, dp(10), 0, dp(2));
        col.addView(mh);
        col.addView(note(mc == null
                ? "Your mods are kept with the game. You can keep them in a folder of their own instead, for example on the SD card "
                  + "while the game stays in internal storage. A folder you choose needs Android's \"All files access\"; the SD card's doesn't."
                : "Your mods, mod downloads and profiles are in " + mc.getAbsolutePath()
                  + (mp != null ? " (not usable now: " + mp + "; the game starts without them until then)."
                     : ", " + Storage.human(mc.getUsableSpace()) + " free there.")));
        ViewGroup ms = buttons();
        File sdm = Storage.sdMods(this);
        if (sdm != null && !sdm.equals(mc) && Storage.modsRefusal(this, sdm) == null)
            ms.addView(button("Move the mods to the SD card", v -> moveMods(sdm)));
        ms.addView(button(mc == null ? "Choose a mods folder" : "Choose another mods folder", v -> modsFolder()));
        if (mc != null) ms.addView(button("Move the mods back", v -> moveMods(null)));
        col.addView(ms);
    }

    // ------------------------------------------------------------------ temporary files (GitHub #109)

    /** What can be deleted at any time: the engine's cache folder, the app's own cache (downloaded updates, report
     *  zips, guide files) and Get mods' pictures. Mods are not in there: FF9's are installed unpacked. */
    private File[] tempDirs() {
        return new File[] { new File(install.game, "cache"), getCacheDir(), new File(ModCatalog.dir(this), "previews") };
    }

    private static long tempSize(File[] dirs) {
        long n = 0;
        for (File d : dirs) if (d.isDirectory()) n += Storage.size(d);
        return n;
    }

    private static void tempClear(File[] dirs) {
        for (File d : dirs) {
            File[] l = d.listFiles();
            if (l != null) for (File f : l) Storage.deleteTree(f);
        }
    }

    /** Game files > Storage > Temporary files. */
    private void tempFilesSection(LinearLayout col) {
        TextView th = text("Temporary files", 16, TEXT);
        th.setPadding(0, dp(10), 0, dp(2));
        col.addView(th);
        col.addView(note("Files the game and the launcher make for themselves: downloaded app updates, report zips, the pictures in Get mods and the game's cache. "
                + "Deleting them is safe. Your game, mods and saves aren't touched, and what is needed is made again."));
        TextView size = text("Size: counting...", 14, TEXT);
        col.addView(size);
        File[] dirs = tempDirs();
        Runnable count = () -> new Thread(() -> {
            long n = tempSize(dirs);
            runOnUiThread(() -> size.setText("Size: " + Storage.human(n)));
        }, "temp-size").start();
        count.run();
        ViewGroup b = buttons();
        b.addView(button("Clear the temporary files", v -> {
            if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first."); return; }
            if (Updater.busy) { status.setText("Wait for the update first."); return; }
            size.setText("Size: clearing...");
            new Thread(() -> { tempClear(dirs); runOnUiThread(count); }, "temp-clear").start();
        }));
        col.addView(b);
        android.content.SharedPreferences p = Settings.prefs(this);
        CheckBox close = new CheckBox(this);
        close.setText(withNote("Clear them when the game closes", "each time you leave the game"));
        close.setChecked(p.getBoolean("temp_clear_close", false));
        close.setOnCheckedChangeListener((x, on) -> p.edit().putBoolean("temp_clear_close", on).apply());
        col.addView(close);
        CheckBox update = new CheckBox(this);
        update.setText(withNote("Clear them after an app update", "the downloaded update goes too"));
        update.setChecked(p.getBoolean("temp_clear_update", true));
        update.setOnCheckedChangeListener((x, on) -> p.edit().putBoolean("temp_clear_update", on).apply());
        col.addView(update);
    }

    private final Runnable tempLater = this::tempAuto;

    /** In front: clears the temporary files after a game or an app update, when that is on. The marks are saved, so
     *  a launcher started again meanwhile still does it. A game still on its way out is looked at again. */
    private void tempAuto() {
        android.content.SharedPreferences p = Settings.prefs(this);
        long now;
        try { now = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode(); } catch (Exception e) { return; }
        boolean updated = p.getLong("temp_version", 0) != now, played = p.getBoolean("temp_played", false);
        if (!updated && !played || content == null || install == null) return;
        content.removeCallbacks(tempLater);
        if (busy || Updater.busy || JobService.busy() || TestControl.gamePid(this) > 0) { content.postDelayed(tempLater, 2000); return; }
        p.edit().putLong("temp_version", now).putBoolean("temp_played", false).apply();
        if (!(updated && p.getBoolean("temp_clear_update", true)) && !(played && p.getBoolean("temp_clear_close", false))) return;
        File[] dirs = tempDirs();
        new Thread(() -> {
            long n = tempSize(dirs);
            if (TestControl.gamePid(this) > 0) return;     // started again meanwhile
            tempClear(dirs);
            android.util.Log.i("FF9Recomp", "temporary files cleared after " + (updated ? "an update" : "the game") + ": " + Storage.human(n));
        }, "temp-clear").start();
    }

    /** Game files > Saves: Steam Cloud saves. Enables syncing with Steam Cloud via the game's Cloud menu on the title screen. */
    private void cloudSavesSection(LinearLayout col) {
        SteamLink st = new SteamLink(this);
        android.content.SharedPreferences p = Settings.prefs(this);
        boolean on = st.signedIn() && Settings.cloudSaves(this);
        CheckBox cb = new CheckBox(this);
        cb.setText(withNote("Sync with Steam Cloud", st.signedIn() ? "signed in as " + st.account() : "needs the Steam sign-in"));
        cb.setChecked(on);
        cb.setOnCheckedChangeListener((x, want) -> {
            if (want && !new SteamLink(this).signedIn()) {
                x.setChecked(false);
                status.setText("Sign in to Steam first, then turn Steam Cloud saves on.");
                steamSignIn();
                return;
            }
            p.edit().putBoolean(Settings.CLOUD_SAVES, want).apply();
            if (want) syncCloud(null);
            else refresh();
        });
        col.addView(cb);
        col.addView(note("Turns on the Cloud Data menu on the game's title screen, to upload and download your saves with Steam Cloud. "
        + "The launcher also syncs with Steam before you play and after you leave the game."));
        if (on) {
            CheckBox now = new CheckBox(this);       // GitHub issue 21
            now.setText(withNote("Upload to Steam right away", "Upload on the title screen sends your save at once, while the game runs"));
            now.setChecked(Settings.cloudUploadNow(this));
            now.setOnCheckedChangeListener((x, want) -> p.edit().putBoolean(Settings.CLOUD_UPLOAD_NOW, want).apply());
            col.addView(now);
            String last = p.getString(Settings.CLOUD_LAST, null);
            col.addView(text(last != null ? "Last sync " + last : "Not synced yet.", 13, DIM));
            ViewGroup row = buttons();
            row.addView(button("Sync now", v -> syncCloud(null)));
            col.addView(row);
        }
    }

    /** Set when Play synced with Steam Cloud. Tells onResume to sync again once the game has closed. */
    private boolean cloudAfterGame;

    /** True when the device has a network that Android has confirmed reaches the internet. */
    private boolean online() {
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkCapabilities c = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return c != null && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** True when Steam Cloud saves are turned on and the player is signed in to Steam. */
    private boolean cloudSaves() { return Settings.cloudSaves(this) && new SteamLink(this).signedIn(); }

    /** Syncs the Cloud menu's file with Steam Cloud on a thread. Sets the launcher to busy while syncing. */
    private void syncCloud(Runnable then) {
        if (busy) return;
        // When offline cloud sync can cause the client to hang while the request times out, if offline we instead skip and show a status message.
        if (!online()) {
            String when = new java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(new java.util.Date());
            Settings.prefs(this).edit().putString(Settings.CLOUD_LAST, when + ": not synced (offline)").apply();
            refresh();
            status.setText("Steam Cloud not synced: you're offline.");
            if (then != null) then.run();
            return;
        }
        busy = true;
        // Only grey out Play here, as steamSync does. Rebuilding the page now (refresh) would remove the
        // focused button, and the focus would land on a menu item, which opens its page.
        playButton.setEnabled(false);
        status.setText("Syncing your Cloud save with Steam...");
        new Thread(() -> {
            String m;
            android.content.SharedPreferences p = Settings.prefs(this);
            String when = new java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(new java.util.Date());
            try {
                SteamFiles.CloudResult r = new SteamFiles(new SteamLink(this)).syncCloud(SteamFiles.cloudDir(this));
                m = "Steam Cloud: " + r;
                p.edit().putString(Settings.CLOUD_LAST, when + ": " + r).apply();
            } catch (Exception e) {
                android.util.Log.w("FF9SteamFiles", "cloud sync", e);
                m = "Steam Cloud not synced: " + SteamLink.message(e);
                p.edit().putString(Settings.CLOUD_LAST, when + ": not synced (" + SteamLink.message(e) + ")").apply();
            }
            String mm = m;
            runOnUiThread(() -> {
                busy = false;
                refresh();
                status.setText(mm);
                if (then != null) then.run();
            });
        }, "cloud-sync").start();
    }

    private void steamDownload() {
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first."); return; }
        if (!new SteamLink(this).signedIn()) { status.setText("Sign in to Steam first, then press Download again."); steamSignIn(); return; }
        startJob(JobService.STEAM, null);
    }

    // ------------------------------------------------------------------ long jobs (JobService)

    /** The running job with Pause, or the stopped one with Continue; null when there is none. */
    private View jobSection() {
        String run = JobService.running, pend = JobService.pending(this);
        if (run == null && pend == null) return null;
        LinearLayout box = column();
        box.setPadding(0, dp(4), 0, dp(10));
        TextView t = text(JobService.title(run != null ? run : pend), 17, ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(t);
        ViewGroup b = buttons();
        if (run != null) {
            TextView st = text(JobService.status, 14, TEXT);
            box.addView(st);
            android.widget.ProgressBar pb = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
            pb.setIndeterminate(JobService.percent < 0);
            box.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
            box.addView(note("It goes on with the launcher in the background or the screen off; the notification shows how far it is. "
                    + "Some steps stay at one place for minutes (checking the files already here, installing Memoria). "
                    + "If Android still stops it, set FF9Recomp's battery use to Unrestricted in Android's app settings, then Continue."));
            Button p = button("Pause", v -> { JobService.pause(); status.setText("Pausing..."); });
            p.setTag("focus:job");
            b.addView(p);
            jobGen++;
            int gen = jobGen;
            content.postDelayed(() -> jobTick(gen, st, pb), 500);
        } else {
            box.addView(text((JobService.paused ? "Paused." : "Stopped before it finished (paused, or Android closed the app).")
                    + " Continue goes on where it stopped; nothing done so far is lost.", 14, TEXT));
            Button c = button("Continue", v -> continueJob());
            c.setTag("focus:job");
            b.addView(c);
            String what = pend.equals(JobService.STEAM) ? "download" : pend.equals(JobService.IMPORT) ? "import" : "move";
            b.addView(button("Discard", v -> ask("Discard the " + what,
                    what.equals("move") ? "The copy made so far is removed; your files stay where they are."
                            : "What it already copied stays on the device, and starting it again skips those files.",
                    "Discard", () -> { JobService.forget(this); refresh(); })));
        }
        box.addView(b);
        return box;
    }

    private int jobGen;

    /** The running job's progress on the Game files page, until it ends (then the page shows how). */
    private void jobTick(int gen, TextView st, android.widget.ProgressBar pb) {
        if (gen != jobGen || isFinishing()) return;
        if (JobService.busy()) {
            st.setText(JobService.status);
            pb.setIndeterminate(JobService.percent < 0);
            if (JobService.percent >= 0) pb.setProgress(JobService.percent);
            if (page.equals("game")) content.postDelayed(() -> jobTick(gen, st, pb), 500);
            return;
        }
        install = new GameInstall(this);
        if (page.equals("game")) refresh();
        status.setText(JobService.status);
        if (JobService.pending(this) == null && page.equals("game")) message("Game files", JobService.status);
    }

    private void installMemoria() {
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first."); return; }
        startJob(JobService.MEMORIA, null);
    }

    private void startJob(String kind, String arg) {
        askNotifications();
        if (!JobService.start(this, kind, arg)) { status.setText(JobService.title(JobService.running) + " is already running."); return; }
        show("game");
        focusContent();
    }

    private void continueJob() {
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first."); return; }
        askNotifications();
        JobService.resume(this);
        refresh();
        focusContent();
    }

    /** Android 13+: the progress notification needs the player's yes (asked once). */
    private void askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, 3);
    }

    private void pickGame() {
        if (JobService.busy()) { status.setText(JobService.title(JobService.running) + " is running: pause it first."); return; }
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_GAME);
    }

    /** Nothing is using the files now (a job, the game), else says so and returns false. */
    private boolean canMoveStorage() {
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first."); return false; }
        if (JobService.busy()) { status.setText(JobService.title(JobService.running) + " is running: pause it first."); return false; }
        return true;
    }

    /** Game files > Storage: move everything to internal storage, the SD card or a folder of the player's (JobService). */
    private void moveStorage(int place, File custom) {
        if (place == Storage.SD && Storage.sdRoot(this) == null) { status.setText("No SD card is inserted."); return; }
        if (!canMoveStorage()) return;
        if (place != Storage.INTERNAL) {   // the card or folder must give back what is written before anything moves (as FF7Recomp 2.0.22)
            File dir = place == Storage.CUSTOM ? custom : Storage.sdRoot(this);
            busy = true;
            status.setText("Checking " + (place == Storage.SD ? "the SD card" : "the folder") + ": writing 4 MB and reading it back...");
            new Thread(() -> {
                String problem = Storage.writeTest(dir);
                Storage.noteWriteTest(this, dir, problem);
                runOnUiThread(() -> {
                    busy = false;
                    if (problem != null) {
                        status.setText("Nothing was moved.");
                        message("Can't move your files there", "A 4 MB test file couldn't be written and read back in " + dir + ": " + problem
                                + ". Nothing was moved, and your files stay where they are. "
                                + (place == Storage.SD ? "The card may be full, failing, write-protected or formatted in a way Android can't fully use: try another card, or format it in Android's Settings > Storage." : "Pick another folder."));
                        return;
                    }
                    startMove(place, custom);
                });
            }).start();
            return;
        }
        startMove(place, custom);
    }

    private void startMove(int place, File custom) {
        startJob(place == Storage.CUSTOM ? JobService.TO_CUSTOM : place == Storage.SD ? JobService.TO_SD : JobService.TO_INTERNAL,
                place == Storage.CUSTOM ? custom.getAbsolutePath() : null);
    }

    /** Use your own folder sent the player to grant All files access: pick the folder when they are back. */
    private boolean wantStorageFolder;
    /** What the All files access detour was for: PICK_STORAGE (your own folder) or PICK_MODS_FOLDER. */
    private int accessFor = PICK_STORAGE;

    /** Game files > Storage > Mods folder (FF7Recomp's GitHub #120): All files access first, then the folder. */
    private void modsFolder() {
        if (!canMoveStorage()) return;
        accessFor = PICK_MODS_FOLDER;
        if (Storage.allFilesAccess(this)) { pickFolder(PICK_MODS_FOLDER); return; }
        askAllFilesAccess("To keep your mods in a folder you choose");
    }

    /** The folder picked for the mods. */
    private void pickedModsFolder(Uri tree) {
        File to = Storage.treeToPath(tree);
        String why = Storage.modsRefusal(this, to);
        if (why == null && to.isDirectory() && !Storage.emptyEnough(to))
            why = to.getAbsolutePath() + " already has other files in it. Pick an empty folder, or create a new one in the folder picker.";
        if (why != null) { message("Not moved", why); return; }
        moveMods(to);
    }

    /** Move the mods to `to` (null: back with the game) in JobService, after the write test for a folder. */
    private void moveMods(File to) {
        if (!canMoveStorage()) return;
        String where = to != null ? to.getAbsolutePath() : "the game's folder";
        ask("Move your mods", "Move your mods, mod downloads and profiles (" + Storage.human(Storage.modsSize(this)) + ") to " + where
                + "? Moving copies them, then removes the old copy.", "Move", () -> {
            if (to == null) { startJob(JobService.MODS, null); return; }
            busy = true;
            status.setText("Checking the folder: writing 4 MB and reading it back...");
            new Thread(() -> {
                to.mkdirs();
                String problem = Storage.writeTest(to);
                Storage.noteWriteTest(this, to, problem);
                runOnUiThread(() -> {
                    busy = false;
                    if (problem != null) {
                        status.setText("Nothing was moved.");
                        message("Can't move your mods there", "A 4 MB test file couldn't be written and read back in " + to + ": " + problem
                                + ". Nothing was moved, and your mods stay where they are. Pick another folder.");
                        return;
                    }
                    startJob(JobService.MODS, to.getAbsolutePath());
                });
            }).start();
        });
    }

    /** Game files > Storage > Use your own folder (FF7Recomp's GitHub #61): All files access first, then the folder. */
    private void customStorage() {
        if (!canMoveStorage()) return;
        accessFor = PICK_STORAGE;
        if (Storage.allFilesAccess(this)) { pickStorageFolder(); return; }
        askAllFilesAccess("To keep your game, mods and saves in a folder you choose");
    }

    private void askAllFilesAccess(String why) {
        ask("All files access", why + ", FF9Recomp needs Android's \"All files access\" "
                + "(without it, apps can only use their own Android/data folder). Turn it on for FF9Recomp on the next screen, "
                + "then go back and pick the folder.", "Continue", () -> {
            wantStorageFolder = true;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                }
            } else {
                requestPermissions(new String[] { android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        android.Manifest.permission.READ_EXTERNAL_STORAGE }, 10);
            }
        });
    }

    private void pickStorageFolder() { pickFolder(PICK_STORAGE); }

    private void pickFolder(int req) {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), req);
    }

    /** Back with All files access: a custom folder that only lacked it is usable again (use it), else pick the folder. */
    private void storageAccessBack() {
        wantStorageFolder = false;
        if (!Storage.allFilesAccess(this)) return;
        if (accessFor == PICK_MODS_FOLDER) {
            if (Storage.modsCustom(this) != null && Storage.modsProblem(this) == null) {
                install = new GameInstall(this);
                ModCatalog.forgetPaths();
                refresh();
                message("Your mods folder", "FF9Recomp uses your mods in " + Storage.modsCustom(this).getAbsolutePath() + " again.");
            } else pickFolder(PICK_MODS_FOLDER);
            return;
        }
        if (Storage.place(this) == Storage.CUSTOM && Storage.customProblem(this) == null) {
            install = new GameInstall(this);
            refresh();
            message("Your folder", "FF9Recomp uses " + install.files.getAbsolutePath() + " again.");
        } else pickStorageFolder();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == 10 && wantStorageFolder) storageAccessBack();
    }

    /** The folder picked for Game files > Storage > Use your own folder. */
    private void pickedStorageFolder(Uri tree) {
        File to = Storage.treeToPath(tree);
        String why = Storage.customRefusal(this, to);
        if (why != null) { message("Not moved", why); return; }
        if (to.isDirectory() && !Storage.emptyEnough(to)) {
            if (!Storage.looksLikeOurs(to)) {
                message("Not moved", to.getAbsolutePath() + " already has other files in it. Pick an empty folder, "
                        + "or create a new one in the folder picker.");
                return;
            }
            ask("Use the files there?", to.getAbsolutePath() + " already has FF9Recomp's files in it (a backup, or a synced copy). "
                    + "Use the files there? Your current files stay where they are (" + install.files.getAbsolutePath()
                    + "); delete them yourself once you no longer need them.", "Use them", () -> {
                if (!canMoveStorage()) return;
                try {
                    Storage.useCustom(this, to);
                    install = new GameInstall(this);
                    refresh();
                    status.setText("FF9Recomp uses " + to.getAbsolutePath() + " now.");
                } catch (java.io.IOException e) { message("Not changed", e.getMessage()); }
            });
            return;
        }
        ask("Move your files", "Move your game, mods and saves (" + Storage.human(Storage.size(install.files) - Storage.size(new File(install.files, "runtime")))
                + ") to " + to.getAbsolutePath() + "?", "Move", () -> moveStorage(Storage.CUSTOM, to));
    }

    private void checkUpdates(boolean loud) {
        Updater.busy = true;
        new Thread(() -> {
            String msg;
            try {
                Updater.Release r = Updater.check(this);
                msg = r != null ? "FF9Recomp " + r.version + " is out." : "FF9Recomp is up to date.";
            } catch (Exception e) {
                msg = "Could not check for updates: " + e.getMessage();
            }
            Updater.busy = false;
            String m = msg;
            runOnUiThread(() -> {
                if (busy) return;
                if (loud) { refresh(); focusContent(); status.setText(m); }
                else if (Updater.available != null) updateStatus();
                if (Updater.available != null) offerUpdate(loud);
            });
        }).start();
    }

    private String updateShown = "";

    /** A newer release: offered once per version (Later, or Skip this version for good). */
    private void offerUpdate(boolean asked) {
        Updater.Release r = Updater.available;
        if (r == null || isFinishing()) return;
        android.content.SharedPreferences pr = Settings.prefs(this);
        if (!asked && (r.version.equals(pr.getString("update_skipped", "")) || r.version.equals(updateShown))) return;
        updateShown = r.version;
        String notes = r.notes == null ? "" : r.notes.replaceAll("(?m)^#+\\s*", "").replaceAll("\\*\\*", "").trim();
        if (notes.length() > 900) notes = notes.substring(0, 900) + "...";
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Update available: " + r.version)
                .setMessage("You have " + Updater.installedVersion(this) + ". Your game files, mods and saves stay.\n\n" + notes)
                .setPositiveButton("Update now", (d, w) -> { show("game"); updateOrCheck(); })
                .setNegativeButton("Later", null)
                .setNeutralButton("Skip this version", (d, w) -> pr.edit().putString("update_skipped", r.version).apply())
                .show());
    }

    private void updateOrCheck() {
        if (Updater.busy) return;
        Updater.Release r = Updater.available;
        if (r == null) { status.setText("Checking..."); checkUpdates(true); return; }
        Updater.busy = true;
        new Thread(() -> {
            try { Updater.install(this, r); }
            catch (Exception e) { Updater.busy = false; Updater.status = "Update failed: " + e.getMessage(); }
        }).start();
        content.post(new Runnable() {
            @Override public void run() {
                status.setText(Updater.status + (Updater.percent >= 0 ? " " + Updater.percent + "%" : ""));
                if (Updater.busy) content.postDelayed(this, 300);
            }
        });
    }

    // ------------------------------------------------------------------ report a problem

    private boolean reportState, reportBusy;
    private String reportDone;

    private View reportPage() {
        LinearLayout col = column();
        col.addView(heading("Report a problem"));
        col.addView(note("One zip with what it takes to look into a problem: the game's logs, how it last closed, your device, "
                + "screen and settings, the game's install and your mod list. Not your game files, mods or Steam sign-in. "
                + "Nothing is sent anywhere until you share it."));
        String exit = Reports.lastGameExit(this);
        if (exit != null) col.addView(text("The game last closed: " + exit, 15, TEXT));
        List<File> saves = Reports.saves(this);
        CheckBox sv = new CheckBox(this);
        sv.setText(withNote(saves.isEmpty() ? "Your saves (none yet)" : "Your saves (" + saves.size() + (saves.size() == 1 ? " file)" : " files)"),
                "useful when a save does not load"));
        sv.setEnabled(!saves.isEmpty());
        sv.setChecked(withSaves && !saves.isEmpty());
        sv.setOnCheckedChangeListener((x, on) -> withSaves = on);
        col.addView(sv);
        File st = Reports.latestState(this);
        CheckBox stb = new CheckBox(this);
        stb.setText(withNote(st == null ? "Your newest save state (none yet)"
                : "Your newest save state (" + new java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.US).format(new java.util.Date(st.lastModified()))
                  + ", " + Math.max(1, st.length() >> 10) + " KB)", "lets the problem be replayed where it happens"));
        stb.setEnabled(st != null);
        stb.setChecked(reportState && st != null);
        stb.setOnCheckedChangeListener((x, on) -> reportState = on);
        col.addView(stb);
        col.addView(note("A zip attached on GitHub is public: untick the saves, or share the zip privately, if you'd rather."));
        ViewGroup actions = buttons();
        Button save = button(reportBusy ? "Packing..." : "Save to Downloads", v -> makeReport(false));
        Button share = button("Share...", v -> makeReport(true));
        save.setEnabled(!reportBusy);
        share.setEnabled(!reportBusy);
        actions.addView(save);
        actions.addView(share);
        col.addView(actions);
        if (reportDone != null) col.addView(text(reportDone, 15, ACCENT));
        Uri issue = Reports.issueUrl(this);
        if (issue != null) {
            col.addView(note("Then open an issue on GitHub (the device lines are filled in) and drag the zip from Downloads into the comment box."));
            ViewGroup ir = buttons();
            ir.addView(button("Open a GitHub issue", v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, issue)); }
                catch (Exception e) { status.setText("No browser to open " + Reports.ISSUES); }
            }));
            col.addView(ir);
        } else {
            col.addView(note("Then send the zip to the developer however you talk to them (Share... opens the apps that can send it)."));
        }
        return col;
    }

    /** Builds the zip off the UI thread, saves it to Downloads, then shares it (share: true). */
    private void makeReport(boolean share) {
        if (reportBusy) return;
        reportBusy = true;
        reportDone = null;
        busy = true;
        refresh();
        status.setText("Making the report...");
        final boolean saves = withSaves, state = reportState;
        new Thread(() -> {
            String done;
            Uri uri = null;
            File zip = null;
            try {
                zip = Reports.build(this, saves, state);
                uri = Reports.toDownloads(this, zip);
                done = "Saved to Downloads: " + zip.getName() + " (" + String.format(java.util.Locale.US, "%.1f MB", zip.length() / 1048576.0) + ")";
            } catch (Exception e) {
                done = "Could not make the report: " + e.getMessage();
            }
            final String msg = done;
            final Uri u = uri;
            final String name = zip == null ? "" : zip.getName();
            runOnUiThread(() -> {
                reportBusy = false;
                busy = false;
                reportDone = msg;
                status.setText(msg);
                refresh();
                if (share && u != null) {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip")
                            .putExtra(Intent.EXTRA_STREAM, u)
                            .putExtra(Intent.EXTRA_SUBJECT, "FF9Recomp problem report")
                            .putExtra(Intent.EXTRA_TEXT, "FF9Recomp " + Reports.version(this) + " on " + Reports.device())
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    send.setClipData(android.content.ClipData.newRawUri(name, u));
                    try { startActivity(Intent.createChooser(send, "Send the report")); }
                    catch (Exception e) { status.setText("Nothing on this device can share a file."); }
                }
            });
        }).start();
    }

    // ------------------------------------------------------------------ import

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_SAVE && res == RESULT_OK && data != null) {
            java.util.List<Uri> uris = new java.util.ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            importSaves(uris);
            return;
        }
        if (req == EXPORT_SAVES && res == RESULT_OK && data != null) { exportSaves(data.getData()); return; }
        if (req == PICK_LOSSLESS) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            Uri u = data.getData();
            new Thread(() -> {
                String err;
                try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
                    err = in == null ? "the file cannot be read" : FrameGen.install(in, install.files);
                } catch (Exception e) { err = String.valueOf(e.getMessage()); }
                losslessAdded(err);
            }).start();
            return;
        }
        if (req == PICK_FONT) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            Uri u = data.getData();
            String name = displayName(u);
            new Thread(() -> {
                String err;
                try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
                    err = in == null ? "the file cannot be read" : FontList.add(in, name, new File(install.files, "fonts"));
                } catch (Exception e) { err = String.valueOf(e.getMessage()); }
                String done = err;
                runOnUiThread(() -> {
                    if (done == null && !isFinishing()) show("memoria");
                    status.setText(done != null ? "Font not added: " + done
                            : name + " added. Choose it in Font above; characters it lacks come from the device's fonts.");
                });
            }).start();
            return;
        }
        if (req == PICK_SHORTCUT_IMAGE) {
            String prof = shortcutProfile;
            shortcutProfile = null;
            if (res != RESULT_OK || data == null || data.getData() == null || prof == null) return;
            android.graphics.Bitmap bm = shortcutImage(data.getData());
            if (bm == null) message("Could not read the image", "Pick a PNG or JPEG image."); else pinShortcut(prof, bm);
            return;
        }
        if (req == PICK_STORAGE) { if (res == RESULT_OK && data != null) pickedStorageFolder(data.getData()); return; }
        if (req == PICK_MODS_FOLDER) { if (res == RESULT_OK && data != null) pickedModsFolder(data.getData()); return; }
        if (req != PICK_GAME || res != RESULT_OK || data == null) return;
        Uri tree = data.getData();
        // kept, so an import that was paused (or stopped by Android) can read the folder again later
        try { getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
        catch (Exception e) { android.util.Log.w("FF9Launcher", "folder permission not kept: " + e); }
        startJob(JobService.IMPORT, tree.toString());
    }

    /** Saves as the game keeps them in persistent/Steam/EncryptedSavedData (the PC's files as they
     *  are): SavedData_ww.dat, Memoria's SavedData_ww_Memoria_*.dat, and ExtraSave_N/ (Memoria's
     *  pages). Several files, or zips of them, at once. The current ones go into backup-<time>/ first. */
    private void importSaves(java.util.List<Uri> uris) {
        if (TestControl.gamePid(this) > 0) { status.setText("Leave the game first (Select+Start)."); return; }
        try {
            java.util.Map<String, byte[]> files = new java.util.LinkedHashMap<>();
            for (Uri u : uris) {
                String name = displayName(u);
                try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
                    if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                        java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(in);
                        for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                            String p = savePath(e.getName());
                            if (!e.isDirectory() && p != null) files.put(p, Reports.readAll(z));
                        }
                    } else {
                        String p = savePath(name);
                        if (p == null) throw new java.io.IOException(name + " is not one of FF9's save files (SavedData_....dat)");
                        files.put(p, Reports.readAll(in));
                    }
                }
            }
            boolean main = false;
            for (String p : files.keySet()) if (p.matches("(ExtraSave_\\d+/)?SavedData_[a-z]{2}\\.dat")) main = true;
            if (!main) throw new java.io.IOException("SavedData_ww.dat is not among them (the file with the saves themselves)");
            File dir = Reports.savesDir(this);
            dir.mkdirs();
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
            File backup = new File(dir, "backup-" + stamp);
            File[] cur = dir.listFiles();
            if (cur != null) for (File f : cur) {
                if (!f.getName().startsWith("SavedData_") && !f.getName().startsWith("ExtraSave_")) continue;
                backup.mkdirs();
                if (!f.renameTo(new File(backup, f.getName()))) throw new java.io.IOException("cannot put " + f.getName() + " aside");
            }
            for (java.util.Map.Entry<String, byte[]> e : files.entrySet()) {
                File out = new File(dir, e.getKey());
                out.getParentFile().mkdirs();
                java.nio.file.Files.write(out.toPath(), e.getValue());
            }
            if (page.equals("states")) refresh();      // the list of saves
            status.setText(files.size() + " save file" + (files.size() == 1 ? "" : "s") + " imported: Load Game on the title screen shows them."
                    + (backup.isDirectory() ? " The earlier ones are kept in the saves folder's " + backup.getName() + "." : ""));
        } catch (Exception e) {
            status.setText("Save import failed: " + e.getMessage());
        }
    }

    /** A save file's place in the saves folder, or null: SavedData_*.dat, at the top or in ExtraSave_N/. */
    private static String savePath(String name) {
        String[] parts = name.replace('\\', '/').split("/");
        String file = parts[parts.length - 1];
        if (!file.startsWith("SavedData_") || !file.endsWith(".dat")) return null;
        if (parts.length >= 2 && parts[parts.length - 2].matches("ExtraSave_\\d+")) return parts[parts.length - 2] + "/" + file;
        return file;
    }

    private String displayName(Uri u) {
        try (android.database.Cursor c = getContentResolver().query(u, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        String p = u.getLastPathSegment();
        return p == null ? "" : p.substring(p.lastIndexOf('/') + 1);
    }

    /** Every save in one zip, laid out as the saves folder (the PC's EncryptedSavedData). */
    private void exportSaves(Uri to) {
        File dir = Reports.savesDir(this);
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(getContentResolver().openOutputStream(to))) {
            int n = 0;
            File[] top = dir.listFiles();
            if (top != null) for (File f : top) {
                if (f.isFile() && savePath(f.getName()) != null) { zipFile(z, f, f.getName()); n++; }
                else if (f.isDirectory() && f.getName().matches("ExtraSave_\\d+")) {
                    File[] in = f.listFiles();
                    if (in != null) for (File g : in) if (g.isFile() && savePath(g.getName()) != null) { zipFile(z, g, f.getName() + "/" + g.getName()); n++; }
                }
            }
            z.finish();
            status.setText(n == 0 ? "No saves to export yet." : n + " save file" + (n == 1 ? "" : "s") + " exported.");
        } catch (Exception e) {
            status.setText("Save export failed: " + e.getMessage());
        }
    }

    private static void zipFile(java.util.zip.ZipOutputStream z, File f, String name) throws java.io.IOException {
        z.putNextEntry(new java.util.zip.ZipEntry(name));
        z.write(java.nio.file.Files.readAllBytes(f.toPath()));
        z.closeEntry();
    }

    // ------------------------------------------------------------------ keys

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        View f = getCurrentFocus();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (down && e.getRepeatCount() == 0 && f != null) {
                // a themed view sounds by itself (clickSound)
                if (!f.isEnabled()) Sfx.play(this, Sfx.BUZZER);
                else if (f.getAccessibilityDelegate() != clickSound) Sfx.play(this, Sfx.CURSOR);
                f.performClick();
            }
            return true;
        }
        if (down && (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK) && e.getRepeatCount() == 0 && inContent(f)) Sfx.play(this, Sfx.CANCEL);
        // right from the commands goes into the page
        // (upright, the commands are a row across the top: down goes into the page, left/right along the row)
        int intoPage = portraitLayout ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_RIGHT;
        if (code == intoPage && f != null && !inContent(f)) { if (down) { flushPage(); Sfx.play(this, Sfx.CURSOR); focusContent(); } return true; }
        if (portraitLayout && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) && f != null && !inContent(f)) {
            java.util.List<View> row = new java.util.ArrayList<>();
            if (settingsSide.getVisibility() == View.VISIBLE) {
                row.add(settingsBack);
                for (int i = 0; i < settingsToc.getChildCount(); i++) row.add(settingsToc.getChildAt(i));
            } else for (int i = 0; i < mainMenu.getChildCount(); i++) row.add(mainMenu.getChildAt(i));
            row.removeIf(v -> v.getVisibility() != View.VISIBLE || !v.isFocusable());
            int at = row.indexOf(f), to = at + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
            if (at >= 0) {
                if (down && to >= 0 && to < row.size()) {
                    View n = row.get(to);
                    n.requestFocus();
                    n.requestRectangleOnScreen(new android.graphics.Rect(-dp(24), 0, n.getWidth() + dp(24), n.getHeight()), false);
                    Sfx.play(this, Sfx.CURSOR);
                }
                return true;
            }
        }
        if (down && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            View before = f;
            boolean r = super.dispatchKeyEvent(e);
            // up/down at the end of a page (a long mod description scrolled to its bottom) stays in the
            // page: the cursor used to jump to a command beside it and open that page (GitHub issue 67)
            if (!r && f != null && inContent(f) && (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN)) {
                View next = android.view.FocusFinder.getInstance().findNextFocus((ViewGroup) getWindow().getDecorView(), f,
                        code == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN);
                if (next == null || !inContent(next)) {
                    // upright, up from the page's top goes back to its own command in the row above
                    if (portraitLayout && code == KeyEvent.KEYCODE_DPAD_UP) {
                        Button n = nav.get(menuOf(page));
                        if (n != null) { n.requestFocus(); Sfx.play(this, Sfx.CURSOR); }
                    }
                    return true;
                }
            }
            if (getCurrentFocus() != before) Sfx.play(this, Sfx.CURSOR);
            return r;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (!down || e.getRepeatCount() > 0) return true;
            if (page.equals("settings") && settingsGroup != null && inContent(f)) { Sfx.play(this, Sfx.CANCEL); closeSettingsGroup(); return true; }
            if (page.equals("mod") && inContent(f)) { show(modBack); return true; }
            if (page.equals("memoria")) { Sfx.play(this, Sfx.CANCEL); show("settings"); return true; }   // Settings > Game rules' own page
            if (inContent(f)) { Button n = nav.get(menuOf(page)); if (n != null) n.requestFocus(); return true; }
            if (code == KeyEvent.KEYCODE_BACK) moveTaskToBack(true);
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_Y && page.equals("states") && f != null && f.getTag() instanceof Integer) {
            if (down && e.getRepeatCount() == 0) deleteState((Integer) f.getTag());
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_R1) {   // the page's tabs (2026-12-19 redesign)
            if (down && e.getRepeatCount() == 0) switchTab(code == KeyEvent.KEYCODE_BUTTON_R1 ? 1 : -1);
            return true;
        }
        if (code == KeyEvent.KEYCODE_BUTTON_START) {      // Start plays, from anywhere in the launcher
            if (!down && ready() && !busy) play();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean inContent(View v) {
        for (View p = v; p != null; p = p.getParent() instanceof View ? (View) p.getParent() : null) if (p == content) return true;
        return false;
    }

    private void focusTagged(Object tag) {
        content.post(() -> { View v = content.findViewWithTag(tag); if (v != null) v.requestFocus(); });
    }

    // ------------------------------------------------------------------ look

    private void hideSystemBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setPadding(0, dp(6), 0, dp(6));
        return l;
    }

    /** A row of buttons that wraps onto the next line when the width runs out (small screens). */
    private ViewGroup buttons() {
        FlowRow f = new FlowRow(this);
        f.setPadding(0, dp(6), 0, dp(6));
        return f;
    }

    private View space(int dpH) { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(dpH))); return v; }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        shadow(t);
        return t;
    }

    private TextView note(String s) {
        TextView t = text(s, 13, DIM);
        t.setPadding(0, dp(2), 0, dp(4));
        return t;
    }

    private TextView heading(String s) {
        TextView t = text(s, smallScreen ? 18 : 21, TEXT);
        t.setTypeface(Typeface.create("serif", Typeface.BOLD));
        t.setPadding(0, 0, 0, dp(4));
        if (tocHeadings != null) tocHeadings.add(t);
        return t;
    }

    /** Where v's top is inside the scroll view's content, or MIN_VALUE when it isn't in it. */
    private static int topIn(View v, ScrollView sv) {
        int y = 0;
        View c = v;
        while (c != null && c != sv) {
            y += c.getTop();
            android.view.ViewParent p = c.getParent();
            if (p == sv) return y;
            c = p instanceof View ? (View) p : null;
        }
        return Integer.MIN_VALUE;
    }

    /** Fills Settings' table of contents from the headings the page was built with. */
    private void buildSettingsToc(ScrollView sv) {
        settingsToc.removeAllViews();
        tocEntries.clear();
        tocCurrent = -1;
        final java.util.List<TextView> heads = tocHeadings == null ? new java.util.ArrayList<>() : tocHeadings;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (final TextView h : heads) {
            String name = h.getText().toString();
            if (!seen.add(name)) continue;   // a heading used twice is listed once
            Button b = new Button(this);
            sounds(b);
            b.setText(name);
            b.setAllCaps(false);
            b.setTextSize(smallScreen ? 13 : 15);
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setTextColor(DIM);
            shadow(b);
            b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            b.setBackground(null);
            b.setPadding(dp(smallScreen ? 10 : 14), 0, dp(4), 0);
            b.setStateListAnimator(null);
            b.setFocusable(true);
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            b.setOnClickListener(v -> {
                int y = topIn(h, sv);
                if (y != Integer.MIN_VALUE) sv.smoothScrollTo(0, Math.max(0, y - dp(4)));
            });
            b.setLayoutParams(new LinearLayout.LayoutParams(portraitLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT, dp(smallScreen ? 26 : 32)));
            b.setTag(h);
            settingsToc.addView(b);
            tocEntries.add(b);
        }
        theme(settingsToc);
        sv.post(() -> markSettingsToc(sv, sv.getScrollY()));
    }

    /** Lights the section whose heading was passed last (the one being read). */
    private void markSettingsToc(ScrollView sv, int scrollY) {
        int cur = 0;
        boolean atEnd = sv.getChildCount() > 0 && scrollY + sv.getHeight() >= sv.getChildAt(0).getHeight() - dp(2);
        for (int i = 0; i < tocEntries.size(); i++) {
            int y = topIn((View) tocEntries.get(i).getTag(), sv);
            if (y != Integer.MIN_VALUE && y <= scrollY + dp(24)) cur = i;
        }
        if (atEnd && scrollY > 0) cur = tocEntries.size() - 1;   // the last short section can't reach the top
        if (tocEntries.isEmpty() || cur == tocCurrent) return;
        tocCurrent = cur;
        for (int i = 0; i < tocEntries.size(); i++) {
            Button b = tocEntries.get(i);
            b.setTextColor(i == cur ? ACCENT : DIM);
            b.setTypeface(i == cur ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        // the left side scrolls along when the list is taller than the screen
        Button c = tocEntries.get(cur);
        if (c.getHeight() > 0) c.requestRectangleOnScreen(new android.graphics.Rect(0, -dp(8), c.getWidth(), c.getHeight() + dp(8)), false);
    }

    /** "Label   note": the note smaller and dimmer, as in FF7Recomp's lists. */
    private CharSequence withNote(String label, String note) {
        if (note == null || note.isEmpty()) return label;
        SpannableStringBuilder b = new SpannableStringBuilder(label).append("   ");
        int at = b.length();
        b.append(note);
        b.setSpan(new ForegroundColorSpan(DIM), at, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setSpan(new RelativeSizeSpan(0.82f), at, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    private void shadow(TextView t) {
        float d = getResources().getDisplayMetrics().density;
        t.setShadowLayer(1.2f * d, 1.2f * d, 1.2f * d, 0xD0000000);
    }

    /** A window: slate gradient, pale outer border, darker inner line. */
    private Drawable window(int top, int bottom, int cornerDp) {
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { top, bottom });
        fill.setCornerRadius(dp(cornerDp));
        fill.setStroke(dp(2), BORDER);
        GradientDrawable inner = new GradientDrawable();
        inner.setColor(0);
        inner.setCornerRadius(Math.max(0, dp(cornerDp) - dp(2)));
        inner.setStroke(Math.max(1, dp(1)), INNER);
        LayerDrawable l = new LayerDrawable(new Drawable[] { fill, inner });
        l.setLayerInset(1, dp(2), dp(2), dp(2), dp(2));
        return l;
    }

    private Drawable hot(int cornerDp) {
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_focused }, window(HOT_TOP, HOT_BOTTOM, cornerDp));
        sl.addState(new int[] {}, new android.graphics.drawable.ColorDrawable(0));
        return sl;
    }

    /** A command in the command window: plain text, the hand cursor points at it. */
    private Button menuItem(String label, String which) {
        Button b = new Button(this);
        sounds(b);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][] { { -android.R.attr.state_enabled }, { android.R.attr.state_selected }, {} }, new int[] { 0xFF7F8296, ACCENT, TEXT }));
        shadow(b);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setBackground(null);
        b.setDefaultFocusHighlightEnabled(false);
        b.setPadding(dp(4), 0, dp(4), 0);
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(new HandCursor(getResources().getDisplayMetrics().density), null, null, null);
        b.setCompoundDrawablePadding(dp(6));
        b.setStateListAnimator(null);
        b.setFocusable(true);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setOnClickListener(v -> { if (which == null || which.equals("home") && page.equals("home")) play(); else show(which); });
        // moving the cursor over a command shows its page (or the tab of it last shown); A goes into it
        if (which != null) b.setOnFocusChangeListener((v, has) -> {
            if (has && !building && !menuOf(page).equals(which)) openSoon(which);
        });
        if (smallScreen) b.setTextSize(which == null ? 16 : 13);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setLayoutParams(new LinearLayout.LayoutParams(portraitLayout ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT,
                dp(which == null ? (smallScreen ? 32 : 38) : (smallScreen ? 26 : 30))));
        if (which != null) nav.put(which, b);
        return b;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        sounds(b);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(smallScreen ? 14 : 16);
        b.setTextColor(new android.content.res.ColorStateList(new int[][] { { -android.R.attr.state_enabled }, {} }, new int[] { 0xFF8088A0, Color.WHITE }));
        shadow(b);
        b.setStateListAnimator(null);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[] { android.R.attr.state_focused }, window(HOT_TOP, HOT_BOTTOM, 6));
        sl.addState(new int[] { android.R.attr.state_pressed }, window(HOT_TOP, HOT_BOTTOM, 6));
        sl.addState(new int[] {}, window(BTN_TOP, BTN_BOTTOM, 6));
        b.setBackground(sl);
        b.setPadding(dp(16), 0, dp(16), 0);
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        lp.setMarginEnd(dp(10));
        b.setLayoutParams(lp);
        return b;
    }

    /** A compact button for rows (▲▼, Install, Remove). */
    private Button small(String label, View.OnClickListener l) {
        Button b = button(label, l);
        b.setTextSize(14);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        lp.setMarginStart(dp(6));
        b.setLayoutParams(lp);
        return b;
    }

    /** A result or a problem, in a window the player has to close (the status line is easy to miss). */
    private void message(String title, String text) {
        Sfx.play(this, title.startsWith("Could not") || title.startsWith("No ") ? Sfx.BUZZER : Sfx.CURSOR);
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setMessage(text == null ? "" : text).setPositiveButton("OK", null).show());
    }

    /** A yes/no question; yes runs then. */
    private void ask(String title, String text, String yes, Runnable then) {
        styled(new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setMessage(text).setPositiveButton(yes, (d, w) -> then.run()).setNegativeButton("Cancel", null).show());
    }

    /** A line in a list (mods, save states, a scale setting): full width, lit under the cursor. */
    private Button listRow(CharSequence label, View.OnClickListener l) {
        Button b = new Button(this);
        sounds(b);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(TEXT);
        shadow(b);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setStateListAnimator(null);
        b.setBackground(hot(6));
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setMinHeight(dp(38));
        b.setMinimumHeight(dp(38));
        if (l != null) b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    /** On every click of a view sounds() passed, by touch or by the controller (GitHub #89, as FF7Recomp):
     *  the game's cursor sound. Android calls a view's accessibility delegate on each performClick,
     *  with accessibility on or off. */
    private final View.AccessibilityDelegate clickSound = new View.AccessibilityDelegate() {
        @Override public void sendAccessibilityEvent(View host, int type) {
            if (type == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED && host.isEnabled()) Sfx.play(LauncherActivity.this, Sfx.CURSOR);
            super.sendAccessibilityEvent(host, type);
        }
    };

    private void sounds(View v) {
        v.setSoundEffectsEnabled(false);   // not Android's own click too
        v.setAccessibilityDelegate(clickSound);
    }

    /** Checkboxes and radio buttons in the window colours; the focused one lit like a button. */
    private void theme(View v) {
        if (v.isClickable() || v instanceof Button) sounds(v);
        if (v instanceof android.widget.AbsListView) {     // a dialog's list makes its rows later; its taps aren't the rows' clicks
            final android.widget.AbsListView list = (android.widget.AbsListView) v;
            list.setSoundEffectsEnabled(false);
            final android.widget.AdapterView.OnItemClickListener was = list.getOnItemClickListener();
            if (was != null) list.setOnItemClickListener((p, row, pos, id) -> { Sfx.play(this, Sfx.CURSOR); was.onItemClick(p, row, pos, id); });
            return;
        }
        if (v instanceof CheckBox || v instanceof RadioButton) {
            CompoundButton c = (CompoundButton) v;
            c.setButtonTintList(new android.content.res.ColorStateList(
                    new int[][] { { android.R.attr.state_checked }, {} }, new int[] { ACCENT, BORDER }));
            c.setTextColor(TEXT);
            c.setTextSize(16);
            shadow(c);
            c.setBackground(hot(6));
            c.setPadding(dp(4), dp(4), dp(8), dp(4));
            c.setFocusable(true);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) theme(g.getChildAt(i));
        }
    }

    /** A dialog in a window like the rest of the launcher, with its sounds (FF7Recomp's ff()). */
    private AlertDialog styled(AlertDialog d) {
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(window(WIN_TOP, WIN_BOTTOM, 10), dp(16)));
            View decor = d.getWindow().getDecorView();
            theme(decor);
            TextView msg = decor.findViewById(android.R.id.message);
            if (msg != null) { msg.setTextColor(TEXT); shadow(msg); }
            if (testW > 0) {   // TestControl SCREEN: the dialog within that screen too
                d.getWindow().setGravity(Gravity.TOP | Gravity.START);
                d.getWindow().setLayout(Math.max(testW, testH), Math.min(testW, testH));
            }
        }
        d.setOnKeyListener((di, code, e) -> {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B) Sfx.play(this, Sfx.CANCEL);
                else if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)
                    Sfx.play(this, Sfx.CURSOR);
            }
            return false;
        });
        for (int which : new int[] { AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL }) {
            Button b = d.getButton(which);
            if (b != null) { b.setTextColor(ACCENT); b.setAllCaps(false); shadow(b); }
        }
        return d;
    }
}
