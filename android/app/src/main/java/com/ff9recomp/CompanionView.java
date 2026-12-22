package com.ff9recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * The second screen (AYN Thor's bottom screen). A header (where, play time, gil, the guide book),
 * a row of tabs, the party on the left (hideable) with the tab's panel beside it, and the command
 * deck: Menu, Save, Load, Speed, Battles, Battle+.
 *
 * Tabs: Auto (enemies in battle, the map on the world map, items in fields), Abilities (what the
 * equipped gear still teaches, with AP), Map (the world map, the party's arrow, the chocobo and the
 * airship), Items, Key items and Extras (the four boosters by touch, the Excalibur II countdown and
 * the counters the game keeps but never shows). In battle the enemy panel shows what Scan would:
 * elements, what is left to steal and the drops.
 *
 * The game sends its state ten times a second (FF9Engine Core/Companion.cs). Blank until a game is
 * under way; cutscenes dim it with a slow ease. FF9's menu-window colours. Portraits, item icons
 * and the world map are saved on the device from the player's own copy; none ship with the app.
 */
public class CompanionView extends View {
    // FF9's menu windows: the game's own window skin (its paper texture and silver frame, cut from
    // the player's copy at runtime); before it arrives, FF9's grey-blue stone with a cream frame.
    // Gold marks what is selected or on, as the game's own cursor does.
    private static final int BG = Color.BLACK, TEXT = 0xFFF2EEE2, LABEL = 0xFFB8BAC6, GOLD = 0xFFF0CF72, OK = 0xFF9EE0A8;
    private static final int WIN_A = 0xFF6A7088, WIN_B = 0xFF454A5E, WIN_C = 0xFF2A2D3A, BORDER = 0xFFDCD6C4, INNER = 0xFF3A3F50,
            ROW = 0x40FFFFFF, TAB_BG = 0xFF30333F, TAB_EDGE = 0xFF8A8FA2, TAB_TEXT = 0xFFE4E0D4,
            GOLD_A = 0xFFE7C66C, GOLD_B = 0xFFB98E2E, GOLD_EDGE = 0xFFF6E2A0, GOLD_INK = 0xFF2B1D02,
            BTN_A = 0xFF5E6478, BTN_B = 0xFF22252F, HOT_A = 0xFF8A8466, HOT_B = 0xFF3E3A2A, TRACK = 0xC0101218;
    private static final int[] HP = { 0xFF4FBF6A, 0xFF9BE38A }, MP = { 0xFF3D8EE0, 0xFF8CC8FF }, ATB = { 0xFFD8B840, 0xFFFFF08A },
            TRANCE = { 0xFFE04F9A, 0xFFFF9CCC }, LEARNT = { 0xFFD8B840, 0xFFFFF08A }, LOW = { 0xFFD87A30, 0xFFF0B060 };
    private static final int[][] CHIP = { { 0xFF5A1C1C, 0xFFFFB3A8, 0xFFD46A5A }, { 0xFF163A4A, 0xFF9FE0FF, 0xFF4AA0C8 },
            { 0xFF2A2A40, 0xFFC8C8E0, 0xFF6A6A90 }, { 0xFF2A3A20, 0xFFC8E0A8, 0xFF7A9A5A } };

    // the deck's commands (Core/Companion.cs; Save and Load go through the app's save states)
    static final int CMD_SPEED = 1, CMD_SAVE = 2, CMD_LOAD = 3, CMD_BATTLES = 4, CMD_BPLUS = 5, CMD_DMG = 6, CMD_MENU = 100, CMD_LEAVE = 101;

    private static final int TAB_AUTO = 0, TAB_ABIL = 1, TAB_MAP = 2, TAB_ITEMS = 3, TAB_KEYS = 4, TAB_EXTRA = 5;
    private static final String[] TAB_NAMES = { "Auto", "Abilities", "Map", "Items", "Key items", "Extras" };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG), bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL), sansBold = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** The game's own text font, which the engine copies from the player's game files when it first
     *  loads it (Text/Fonts.cs ShareWithPanels): the panels write in it once it is there. */
    private boolean gameFont;
    private long fontChecked;

    private void loadGameFont() {
        if (gameFont || SystemClock.uptimeMillis() - fontChecked < 1000) return;
        fontChecked = SystemClock.uptimeMillis();
        java.io.File f = new java.io.File(new java.io.File(new GameInstall(getContext()).files, "worldmap"), "game_font.ttf");   // FF9_WORLDMAP_DIR
        if (!f.isFile()) return;
        try {
            Typeface tf = Typeface.createFromFile(f);
            sans = tf;
            sansBold = tf;      // the game's font is a bold one already
            gameFont = true;
            invalidate();
        } catch (RuntimeException e) {
            gameFont = true;    // unreadable: keep the system font, don't try again
            android.util.Log.w("FF9Companion", "game font", e);
        }
    }
    private JSONObject state = new JSONObject();
    private String last = "";
    private final SharedPreferences prefs;

    /** Anything on the screen that can be touched. */
    private static final class Hit {
        final RectF box = new RectF(); final int kind, arg;
        Hit(RectF r, int kind, int arg) { box.set(r); this.kind = kind; this.arg = arg; }
    }
    static final int H_CMD = 0, H_TAB = 1, H_HIDE = 2, H_BOOK = 3, H_PANELS = 4, H_MISS = 5;
    /** Missable warnings (Missables.java): a gold strip on the Auto tab while the story is in a stretch
     *  with things that can't be done later; a tap opens its list. It opens by itself once per stretch. */
    private boolean missOpen;
    boolean missOn = true;
    private int missShownFor;   // the stretch opened by itself in this session
    private static final int SHOW_MISS = 100;
    private final List<Hit> hits = new ArrayList<>();
    private Hit pressed;

    private static final String[] DECK_ALL = { "Menu", "Save", "Load", "Speed", "Battles", "Battle+" };
    /** Settings > Game > Speed only (GitHub #82): no No battles, Battle assist or 9999 damage anywhere. */
    private static final String[] DECK_SPEED_ONLY = { "Menu", "Save", "Load", "Speed" };
    final boolean speedOnly;
    private final String[] DECK;
    private final int[] DECK_CMD;
    private static final int[] DECK_CMD_ALL = { CMD_MENU, CMD_SAVE, CMD_LOAD, CMD_SPEED, CMD_BATTLES, CMD_BPLUS };
    private boolean deck;
    private int tab;
    private boolean partyHidden;
    /** Side by side (GameActivity.arrangeSide): the header's button that hides the panels (null:
     *  none), at the header's left or right end, the edge next to the game. */
    private Runnable onHide;
    private boolean hideAtLeft;
    void setOnHide(Runnable r, boolean atLeft) { onHide = r; hideAtLeft = atLeft; invalidate(); }

    /** A tall, narrow area (Side by side: the panels beside the game on one screen). The panels then
     *  stack: a two-row header, tabs and deck in two rows, the party above the details. */
    private boolean narrow() { return getWidth() < getHeight() * 0.8f; }
    private String flash;
    private long flashUntil;

    // a list panel scrolls by dragging
    final RectF panelBox = new RectF();
    float scroll;
    private float contentH, downX, downY, downScroll;
    private boolean dragging;
    private int scrolledTab = -1;

    // cutscene dim, as FF7Recomp: a state holds a moment before the lights change, then eases
    private static final float DIM_MAX = 0.85f;
    private static final long DIM_HOLD_IN = 250, DIM_HOLD_OUT = 400, DIM_IN_MS = 1200, DIM_OUT_MS = 700;
    private float dim;
    private boolean dimTarget, seenCine, dimOn = true;
    private long seenSince;
    private android.animation.ValueAnimator dimAnim;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            String s = GameActivity.companionState();
            if (s != null && !s.equals(last)) {
                last = s;
                try { state = new JSONObject(s); } catch (Exception ignored) { }
                PanelText.lang = state.optString("lang", PanelText.lang);   // the panels' words follow the game's language (#80)
                pollAreaMap();
                invalidate();
            }
            updateDim(dimOn && state.optInt("cine") == 1);
            // the whole battle, not only while the menu is drawn: between turns, enemy turns,
            // animations, another tab under More, the guide over this screen. The top screen keeps
            // its HP (BattleHud) and the game's own windows stay off it. Not while these panels
            // are hidden (Side by side, a panels button): the game's windows are needed then.
            if (bmOn && "battle".equals(state.optString("mode")) && state.optJSONObject("bm") != null && isShown()) battleMenuDrawn();
            loadGameFont();
            if (flash != null && SystemClock.uptimeMillis() > flashUntil) { flash = null; invalidate(); }
            if (GuideInstaller.busy || System.currentTimeMillis() < GuideInstaller.statusUntil) invalidate();   // its progress
            handler.postDelayed(this, 100);
        }
    };

    public CompanionView(Context c) {
        super(c);
        line.setStyle(Paint.Style.STROKE);
        setHapticFeedbackEnabled(true);
        prefs = Settings.prefs(c);
        deck = prefs.getBoolean("bottom_buttons", true);
        speedOnly = prefs.getBoolean("speed_only", false);
        DECK = speedOnly ? DECK_SPEED_ONLY : DECK_ALL;
        DECK_CMD = speedOnly ? java.util.Arrays.copyOf(DECK_CMD_ALL, DECK_SPEED_ONLY.length) : DECK_CMD_ALL;
        dimOn = prefs.getBoolean("panel_dim", true);   // Settings > Screens (GitHub issue 16)
        tab = Math.max(0, Math.min(TAB_EXTRA, prefs.getInt("deck_tab", TAB_AUTO)));
        partyHidden = prefs.getBoolean("deck_party_hidden", false);
        worldClose = prefs.getBoolean("world_close", true);
        guideOn = prefs.getBoolean("guide_button", true);   // GitHub #123
        missOn = prefs.getBoolean("missables", true);   // Settings > Screens
        // Settings > Screens > Battle menu: 0 second screen only (the game's windows hidden while this
        // draws it), 1 both screens, 2 main screen only (the enemy panel, as before)
        battleUi = Settings.get(c, Settings.find("battle_ui"));
        bmOn = battleUi != 2;
        if (Settings.get(c, Settings.find("second_style")) == 1) ds = new DsView(this);
        fullView = Settings.get(c, Settings.find("battle_full")) != 0;   // Settings > Screens > Always the full view
    }
    private boolean fullView, inBattle;
    boolean guideOn = true;     // the book (Settings > Second screen > Guide button)

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); handler.post(poll); }
    @Override protected void onDetachedFromWindow() { handler.removeCallbacks(poll); super.onDetachedFromWindow(); }

    private void updateDim(boolean cine) {
        long now = SystemClock.uptimeMillis();
        if (cine != seenCine) { seenCine = cine; seenSince = now; }
        if (cine == dimTarget || now - seenSince < (cine ? DIM_HOLD_IN : DIM_HOLD_OUT)) return;
        dimTarget = cine;
        if (dimAnim != null) dimAnim.cancel();
        dimAnim = android.animation.ValueAnimator.ofFloat(dim, cine ? 1f : 0f);
        dimAnim.setDuration((long) ((cine ? DIM_IN_MS : DIM_OUT_MS) * Math.abs((cine ? 1f : 0f) - dim)));
        dimAnim.setInterpolator(new android.view.animation.PathInterpolator(0.45f, 0f, 0.2f, 1f));
        dimAnim.addUpdateListener(a -> { dim = (float) a.getAnimatedValue(); invalidate(); });
        dimAnim.start();
    }

    /** The game's text tags (like [STRT=67,1] and [ENDN]) out of a name. */
    static String clean(String s) { return s == null ? "" : s.replaceAll("\\[[A-Z]+(=[^\\]]*)?\\]", "").trim(); }

    // ------------------------------------------------------------------ images saved from the player's copy

    private final HashMap<String, Bitmap> images = new HashMap<>();
    private final HashMap<String, Long> missing = new HashMap<>();

    Bitmap image(String name) {
        if (name == null || name.isEmpty()) return null;
        Bitmap b = images.get(name);
        if (b != null) return b;
        Long since = missing.get(name);
        long now = SystemClock.uptimeMillis();
        if (since != null && now - since < 2000) return null;
        File f = new File(new GameInstall(getContext()).files, "worldmap/" + name + ".png");
        b = f.isFile() ? PanelPictures.load(f) : null;
        if (b != null) { images.put(name, b); missing.remove(name); }
        else missing.put(name, now);
        return b;
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas c) {
        if (ds != null && onHide == null && (dsBelow || DsView.fits(getWidth(), getHeight()))) drawDs(c); else drawPanels(c);
        if (slotPick != 0) {
            if (state.optInt("ready") == 1) drawSlotPick(c); else slotPick = 0;
        }
    }

    // ---- the deck's Save and Load pick their slot (GitHub #84): the launcher's ten save state
    // slots, each with its place and time, in a window over the panels; a tap outside closes it.
    private static final int H_SLOT = 10, H_SLOT_CLOSE = 11, H_WMAP = 12;
    private static final float WORLD_ZOOM = 3f;   // the close-up shows about a third of the world's width (the game's map picture is small)
    boolean worldClose;
    private float wZoom = 1f, wCX = -1, wCY = -1;
    private int slotPick;            // 0, or CMD_SAVE / CMD_LOAD while the window is open
    private final String[] slotDesc = new String[SaveStates.SLOTS + 1];

    private void openSlotPick(int cmd) {
        boolean any = false;
        for (int i = 1; i <= SaveStates.SLOTS; i++) { slotDesc[i] = SaveStates.describe(getContext(), i); any |= slotDesc[i] != null; }
        if (cmd == CMD_LOAD && !any) { note("No save states yet (Save keeps one)"); return; }
        slotPick = cmd;
        invalidate();
    }

    private void drawSlotPick(Canvas c) {
        int w = getWidth(), h = getHeight();
        boolean nar = narrow();
        float u = nar ? Math.min(h / 1500f, w / 620f) : Math.min(w, h) / 1080f;
        fill.setShader(null);
        fill.setColor(0xA0000000);
        c.drawRect(0, 0, w, h, fill);
        hits.add(new Hit(new RectF(0, 0, w, h), H_SLOT_CLOSE, 0));
        int cols = nar ? 1 : 2, rows = (SaveStates.SLOTS + cols - 1) / cols;
        float pad = 30 * u, titleH = 84 * u, gap = 10 * u, foot = 28 * u;
        float rowH = Math.min(96 * u, (h - 2 * pad - titleH - foot - (rows - 1) * gap) / rows);
        float bh = titleH + rows * rowH + (rows - 1) * gap + foot;
        RectF r = new RectF(pad, (h - bh) / 2, w - pad, (h + bh) / 2);
        fill.setColor(0xFF1E2028);   // opaque under the window's texture
        c.drawRoundRect(r, 14 * u, 14 * u, fill);
        window(c, r, u);
        text.setTypeface(sansBold);
        String title = slotPick == CMD_SAVE ? "Save to which slot?" : "Load which slot?";
        label(c, title, r.left + 28 * u, r.top + 54 * u, fit(title, r.width() - 120 * u, 36 * u), TEXT, Paint.Align.LEFT);
        text.setTypeface(sans);
        label(c, "✕", r.right - 28 * u, r.top + 54 * u, 32 * u, LABEL, Paint.Align.RIGHT);
        float colW = (r.width() - 56 * u - (cols - 1) * gap) / cols;
        for (int i = 1; i <= SaveStates.SLOTS; i++) {
            int col = (i - 1) / rows, row = (i - 1) % rows;
            float bx = r.left + 28 * u + col * (colW + gap), by = r.top + titleH + row * (rowH + gap);
            RectF b = new RectF(bx, by, bx + colW, by + rowH);
            String d = slotDesc[i];
            boolean usable = slotPick == CMD_SAVE || d != null;
            boolean hot = pressed != null && pressed.kind == H_SLOT && pressed.arg == i;
            button(c, b, false, hot, u);
            text.setTypeface(sansBold);
            float ts = Math.min(30 * u, rowH * 0.4f);
            label(c, String.valueOf(i), b.left + 24 * u, b.centerY() + ts * 0.36f, ts, usable ? GOLD : LABEL, Paint.Align.LEFT);
            text.setTypeface(sans);
            String txt = d == null ? "Empty" : d;
            label(c, ellipsize(txt, b.width() - 100 * u, ts), b.left + 76 * u, b.centerY() + ts * 0.36f, ts, usable ? TEXT : LABEL, Paint.Align.LEFT);
            if (usable) hits.add(new Hit(b, H_SLOT, i));
        }
    }

    // ---- the DS view (DsView), Settings > Screens > Second screen look: it draws; this view feeds it,
    // takes its touches and sends the D-pad through its battle menu as through the panels'.
    private DsView ds;
    static final int H_DS = 20;
    /** On the only screen (GameActivity's portrait layout; FF7Recomp #145): the DS view below the game
     *  with its own setting, centred in whatever room there is; beside or over the game (onHide) the panels stay. */
    private boolean dsBelow;
    void setOneScreen(boolean dsView) { dsBelow = dsView; ds = dsView ? new DsView(this) : null; }

    private void drawDs(Canvas c) {
        c.drawColor(BG);
        hits.clear();
        if (state.optInt("ready") != 1) { panelBox.setEmpty(); return; }
        String gs = GuideInstaller.status;
        if (gs != null && System.currentTimeMillis() < GuideInstaller.statusUntil) { flash = gs; flashUntil = SystemClock.uptimeMillis() + 500; }
        if (SystemClock.uptimeMillis() - guideCheckedAt > 5000) refreshGuide();
        ds.draw(c, getWidth(), getHeight(), state);
    }

    Typeface typeface() { return sansBold; }
    boolean typefaceReady() { return gameFont; }
    boolean guideMissing() { return guideIntent == null && !GameActivity.hasGuide(); }
    void hit(RectF r, int kind, int arg) { hits.add(new Hit(r, kind, arg)); }
    boolean hot(int kind, int arg) { return pressed != null && pressed.kind == kind && pressed.arg == arg; }
    void toggleWorld() {
        worldClose = !worldClose;
        prefs.edit().putBoolean("world_close", worldClose).apply();
        invalidate();
    }

    /** A list of the DS view's in box, content tall: where it is scrolled to. The game's cursor (its row's top, or -1) is kept in view when it moves. */
    float listScroll(RectF box, float content, float at, float row) {
        panelBox.set(box);
        if (at >= 0 && (int) at != bmLastCur) {
            bmLastCur = (int) at;
            if (at < scroll) scroll = at; else if (at + row > scroll + box.height()) scroll = at + row - box.height();
        }
        return scroll = Math.max(0, Math.min(Math.max(0, content - box.height()), scroll));
    }

    int beginNav(String g, JSONObject bm) {
        navBuild = new Nav();
        navBuild.g = g;
        navBuild.all = "tgt".equals(g) && bm.optInt("ct", 0) != 0;
        if (!g.equals(bmLastG)) { scroll = 0; bmLastG = g; bmLastCur = -2; }
        return hits.size();
    }
    void navList(int cols, int count, int cur, int base) { navBuild.cols = cols; navBuild.count = count; navBuild.curIdx = cur; navBuild.base = base; }
    void navAt(RectF r) { if (navBuild != null) navBuild.cur = r; }
    void endNav(int from) {
        for (int i = from; i < hits.size(); i++) {
            Hit h = hits.get(i);
            int grp = h.arg / 10000;
            if (h.kind == H_BM && (grp == BM_CMD || grp == BM_ENEMY || grp == BM_PLAYER)) { navBuild.rects.add(new RectF(h.box)); navBuild.codes.add(h.arg); }
        }
        nav = navBuild;
        navAt = SystemClock.uptimeMillis();
        navBuild = null;
    }

    /** The enemy panel as the panels have it (Battle menu: Main screen only). */
    void drawFoes(Canvas c, RectF in) { drawEnemies(c, in, 1.25f); }

    private void drawPanels(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.drawColor(BG);
        hits.clear();
        final boolean ready = state.optInt("ready") == 1, nar = narrow();
        float u = nar ? Math.min(h / 1500f, w / 620f) : Math.min(w, h) / 1080f, pad = 14 * u, gap = 12 * u;
        if (!ready) {      // blank until a game is under way, but for the button that hides the panels
            panelBox.setEmpty();
            if (onHide != null) hideButton(c, new RectF(pad, pad, w - pad, pad + (nar ? 84 : 96) * u), u);
            return;
        }
        String mode = state.optString("mode");
        boolean battle = "battle".equals(mode), world = "world".equals(mode);
        if (!battle) { foeOpen = -1; bmMore = false; }
        else if (!inBattle && fullView) { bmMore = true; tab = TAB_AUTO; }   // Always the full view: each battle opens as More shows it
        inBattle = battle;
        JSONObject bmNow = battle && bmOn ? state.optJSONObject("bm") : null;
        if (bmNow != null && onHide == null && !bmMore) {
            // the battle on its own (as FF7Recomp 2.0.20): the turn, the commands and More; the HP
            // is on the top screen (BattleHud). Side by side keeps the layout below.
            panelBox.setEmpty();
            RectF all = new RectF(pad, pad, w - pad, h - pad);
            drawBattleMenu(c, all, nar, u, true, true);
            battleMenuDrawn();
            drawFlashAndDim(c, all, w, h, u);
            postInvalidateDelayed(33);   // the cursor's bob and Trance's colours
            return;
        }

        // header: where, play time, gil, the guide book (narrow: where and the book, then time and gil)
        RectF head = new RectF(pad, pad, w - pad, pad + (nar ? 150 : 96) * u);
        window(c, head, u);
        String loc = clean(state.optString("loc"));
        String where = battle ? "Battle" : loc.isEmpty() ? (world ? "World map" : " ") : loc;
        float rowB = nar ? head.top + 84 * u : head.bottom;     // the first row's bottom
        float hl = head.left, hr = head.right;                   // the first row's room
        if (onHide != null) {          // Side by side: hide the panels, at the edge next to the game
            RectF hb = hideButton(c, new RectF(head.left, head.top, head.right, rowB), u);
            if (hideAtLeft) hl = hb.right; else hr = hb.left - 6 * u;
        }
        float right = hr - 24 * u;
        if (guideOn) {   // the book: Pixel Guide on this screen (or the player's own guide page, when set)
            RectF book = new RectF(right - 64 * u, head.top + 20 * u, right, rowB - 20 * u);
            boolean hot = pressed != null && pressed.kind == H_BOOK;
            if (hot) {
                fill.setShader(null);
                fill.setColor(0x55FFFFFF);
                c.drawRoundRect(new RectF(book.left - 8 * u, book.top - 6 * u, book.right + 8 * u, book.bottom + 6 * u), 10 * u, 10 * u, fill);
            }
            drawBook(c, book, hot, u);
            if (SystemClock.uptimeMillis() - guideCheckedAt > 5000) refreshGuide();
            if (guideIntent == null && !GameActivity.hasGuide()) {   // not installed: a download badge
                float br = 13 * u, bx = book.right, by = book.bottom;
                fill.setShader(null);
                fill.setColor(GuideInstaller.busy ? 0xFFE0B020 : 0xFF40B060);
                c.drawCircle(bx, by, br, fill);
                line.setColor(Color.WHITE);
                line.setStrokeWidth(3 * u);
                c.drawLine(bx, by - br * 0.55f, bx, by + br * 0.45f, line);
                c.drawLine(bx - br * 0.45f, by, bx, by + br * 0.45f, line);
                c.drawLine(bx + br * 0.45f, by, bx, by + br * 0.45f, line);
            }
            hits.add(new Hit(new RectF(book.left - 12 * u, head.top, book.right + 16 * u, rowB), H_BOOK, 0));
            right = book.left - 34 * u;
        }
        String gs = GuideInstaller.status;
        if (gs != null && System.currentTimeMillis() < GuideInstaller.statusUntil) { flash = gs; flashUntil = SystemClock.uptimeMillis() + 500; }
        String gil = String.format(Locale.US, "%,d G", state.optLong("gil"));
        long t = state.optLong("time");
        String time = String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60);
        if (nar) {
            text.setTypeface(sansBold);
            label(c, ellipsize(where, right - hl - 60 * u, 38 * u), hl + 22 * u, head.top + 56 * u, 38 * u, TEXT, Paint.Align.LEFT);
            text.setTypeface(sans);
            float y = head.bottom - 24 * u;
            label(c, "Time", head.left + 22 * u, y, 22 * u, LABEL, Paint.Align.LEFT);
            text.setTextSize(22 * u);
            label(c, time, head.left + 22 * u + text.measureText(PanelText.t("Time") + " ") + 6 * u, y, 32 * u, TEXT, Paint.Align.LEFT);
            label(c, gil, head.right - 22 * u, y, 32 * u, GOLD, Paint.Align.RIGHT);
            text.setTextSize(32 * u);
            label(c, "Gil", head.right - 22 * u - text.measureText(gil) - 12 * u, y, 22 * u, LABEL, Paint.Align.RIGHT);
        } else {
            text.setTypeface(sans);
            text.setTextSize(32 * u);
            float gilW = Math.max(text.measureText(gil), 120 * u);
            label(c, "Gil", right - gilW, head.top + 36 * u, 22 * u, LABEL, Paint.Align.LEFT);
            label(c, gil, right - gilW, head.top + 76 * u, 32 * u, GOLD, Paint.Align.LEFT);
            float tx = right - gilW - 40 * u - Math.max(text.measureText(time), 130 * u);
            label(c, "Time", tx, head.top + 36 * u, 22 * u, LABEL, Paint.Align.LEFT);
            label(c, time, tx, head.top + 76 * u, 32 * u, TEXT, Paint.Align.LEFT);
            text.setTypeface(sansBold);
            label(c, ellipsize(where, tx - hl - 60 * u, 38 * u), hl + 22 * u, head.centerY() + 13 * u, 38 * u, TEXT, Paint.Align.LEFT);
        }

        if (bmNow != null && onHide != null) {   // Side by side: the touch battle menu in place of the tabs
            drawBattleMenu(c, new RectF(pad, head.bottom + gap, w - pad, h - pad), nar, u, false, false);
            battleMenuDrawn();
            drawFlashAndDim(c, new RectF(pad, head.bottom + gap, w - pad, h - pad), w, h, u);
            postInvalidateDelayed(33);   // the cursor's bob and Trance's colours
            return;
        }

        // tabs
        // narrow: two rows of three, the party's « at the second row's end
        int tabRows = nar ? 2 : 1, perRow = 6 / tabRows;
        float rowH = 64 * u, tabTop = head.bottom + gap, tabH = tabRows * rowH + (tabRows - 1) * 8 * u, hideW = 70 * u;
        float tw = (w - 2 * pad - hideW - perRow * 8 * u) / perRow;
        float twFirst = nar ? (w - 2 * pad - (perRow - 1) * 8 * u) / perRow : tw;   // narrow: the first row has no «
        for (int i = 0; i < 6; i++) {
            int row = i / perRow, col = i % perRow;
            float cw = row == 0 ? twFirst : tw, ry = tabTop + row * (rowH + 8 * u);
            RectF r = new RectF(pad + col * (cw + 8 * u), ry, pad + col * (cw + 8 * u) + cw, ry + rowH);
            boolean sel = i == tab;
            boolean hot = pressed != null && pressed.kind == H_TAB && pressed.arg == i;
            tabShape(c, r, sel, hot, u);
            text.setTypeface(sel ? sansBold : sans);
            label(c, TAB_NAMES[i], r.centerX(), r.centerY() + 10 * u, fit(TAB_NAMES[i], r.width() - 14 * u, 27 * u), sel ? GOLD_INK : TAB_TEXT, Paint.Align.CENTER);
            hits.add(new Hit(r, H_TAB, i));
        }
        RectF hide = new RectF(w - pad - hideW, tabTop + tabH - rowH, w - pad, tabTop + tabH);
        tabShape(c, hide, false, pressed != null && pressed.kind == H_HIDE, u);
        label(c, nar ? (partyHidden ? "▾" : "▴") : partyHidden ? "»" : "«", hide.centerX(), hide.centerY() + 12 * u, 36 * u, TAB_TEXT, Paint.Align.CENTER);
        hits.add(new Hit(hide, H_HIDE, 0));

        // the deck at the bottom
        int deckRows = nar ? 2 : 1, deckPer = DECK.length / deckRows;
        float deckH = deck ? deckRows * 104 * u + (deckRows - 1) * 10 * u : 0;
        if (deck) {
            float bw = (w - 2 * pad - (deckPer - 1) * 10 * u) / deckPer, top0 = h - pad - deckH;
            for (int i = 0; i < DECK.length; i++) {
                float bx = pad + (i % deckPer) * (bw + 10 * u), by = top0 + (i / deckPer) * (104 * u + 10 * u);
                RectF r = new RectF(bx, by, bx + bw, by + 104 * u);
                int cmd = DECK_CMD[i];
                boolean on = isOn(cmd);
                boolean hot = pressed != null && pressed.kind == H_CMD && pressed.arg == cmd && pressed.box.equals(r);
                button(c, r, on, hot, u);
                String l = DECK[i];
                if (cmd == CMD_SPEED && on) l = PanelText.speed(speedText());
                else if (cmd == CMD_BATTLES && on) l = "No battles";
                text.setTypeface(sansBold);
                deckIcon(c, cmd, r.centerX(), r.top + 36 * u, on ? GOLD : TEXT, u);
                label(c, l, r.centerX(), r.bottom - 22 * u, fit(l, r.width() - 16 * u, 26 * u), on ? GOLD : TEXT, Paint.Align.CENTER);
                hits.add(new Hit(r, H_CMD, cmd));
            }
        }

        // body: the party column and the tab's panel
        float top = tabTop + tabH + gap, bottom = h - pad - deckH - (deck ? gap : 0);
        if (bmNow != null && tab == TAB_AUTO) {   // More: the battle menu with its enemy tiles, Close at its foot
            RectF area = new RectF(pad, top, w - pad, bottom);
            drawBattleMenu(c, area, nar, u, false, true);
            battleMenuDrawn();
            drawFlashAndDim(c, area, w, h, u);
            postInvalidateDelayed(33);
            return;
        }
        RectF panel;
        if (nar) {                     // the party across the top, the details below
            JSONArray members = state.optJSONArray("party");
            int slots = Math.max(1, Math.min(4, members == null ? 0 : members.length()));   // no empty cards
            float partyH = partyHidden ? 0 : Math.min(slots * 170 * u + (slots - 1) * 10 * u, (bottom - top) * 0.5f);
            if (!partyHidden) drawParty(c, new RectF(pad, top, w - pad, top + partyH), battle, slots, u);
            panel = new RectF(pad, top + (partyHidden ? 0 : partyH + gap), w - pad, bottom);
        } else {
            float colW = partyHidden ? 0 : 410 * u;
            if (!partyHidden) drawParty(c, new RectF(pad, top, pad + colW, bottom), battle, 4, u);
            panel = new RectF(pad + (partyHidden ? 0 : colW + gap), top, w - pad, bottom);
        }
        window(c, panel, u);
        panelBox.set(panel);
        int show = tab;
        // in a field the area map (when the field's has been built), else its items
        if (tab == TAB_AUTO) show = battle ? -1 : world || area != null ? TAB_MAP : TAB_ITEMS;
        RectF in = new RectF(panel.left + 20 * u, panel.top + 14 * u, panel.right - 20 * u, panel.bottom - 14 * u);
        Missables.Stretch miss = missOn && !battle ? Missables.at(state.optInt("sc")) : null;
        if (miss != null && prefs.getInt("miss_seen", 0) != miss.from && missShownFor != miss.from) {   // a new stretch: open its list once
            missShownFor = miss.from;
            // FF9_TEST_SC (tests on a player's device): not remembered, so their own stretches still open
            if (state.optInt("sctest") != 1) prefs.edit().putInt("miss_seen", miss.from).apply();
            missOpen = true;
            note("Can be missed here: see Auto");
        }
        if (miss != null && tab == TAB_AUTO) {
            RectF strip = new RectF(in.left, in.top, in.right, in.top + 64 * u);
            drawMissStrip(c, strip, miss, u);
            hits.add(new Hit(strip, H_MISS, 0));
            in.top = strip.bottom + 10 * u;
            if (missOpen) show = SHOW_MISS;
        }
        if (show != scrolledTab) { scrolledTab = show; scroll = 0; }
        c.save();
        c.clipRect(panel.left + 4 * u, panel.top + 4 * u, panel.right - 4 * u, panel.bottom - 4 * u);
        contentH = 0;
        switch (show) {
            case -1: if (battle) drawEnemies(c, in, u); else drawItems(c, in, u); break;
            case TAB_ABIL: drawAbilities(c, in, u); break;
            case TAB_MAP: drawMap(c, in, world, loc, u); break;
            case TAB_ITEMS: drawItems(c, in, u); break;
            case TAB_KEYS: drawKeys(c, in, u); break;
            case TAB_EXTRA: drawExtras(c, in, u); break;
            case SHOW_MISS: drawMissables(c, in, miss, u); break;
        }
        c.restore();
        if (show == TAB_ABIL || show == TAB_ITEMS || show == TAB_KEYS || show == SHOW_MISS || (show == -1 && battle)) {
            float max = Math.max(0, contentH - in.height());
            if (scroll > max) scroll = max;
            if (max > 0) {   // a thin scroll bar
                float trackH = in.height(), th = Math.max(40 * u, trackH * in.height() / contentH), ty = in.top + (trackH - th) * (scroll / max);
                fill.setShader(null);
                fill.setColor(0x60C7CFE3);
                c.drawRoundRect(panel.right - 12 * u, ty, panel.right - 7 * u, ty + th, 3 * u, 3 * u, fill);
            }
        } else scroll = 0;
        drawFlashAndDim(c, panel, w, h, u);
    }

    void drawFlashAndDim(Canvas c, RectF panel, int w, int h, float u) {
        if (flash != null) {
            text.setTypeface(sansBold);
            text.setTextSize(30 * u);
            float fw = text.measureText(flash) + 48 * u;
            RectF fr = new RectF(panel.centerX() - fw / 2, panel.bottom - 84 * u, panel.centerX() + fw / 2, panel.bottom - 24 * u);
            button(c, fr, true, false, u);
            label(c, flash, fr.centerX(), fr.centerY() + 10 * u, 30 * u, GOLD, Paint.Align.CENTER);
        }
        if (dim > 0) {
            fill.setShader(null);
            fill.setColor(Color.argb(Math.round(255 * DIM_MAX * dim), 0, 0, 0));
            c.drawRect(0, 0, w, h, fill);
        }
    }

    // ------------------------------------------------------------------ the touch battle menu
    // (as FF7Recomp): the game's own battle menu, mirrored from Core/Companion.cs "bm" (g: the
    // menu the game shows, cmd / abil / item / tgt, "" while nobody's turn; who: whose turn; cur:
    // where the game's cursor is). A tap sends 10000 * group + index and the game's cursor goes
    // there and OK is pressed, so the buttons and touch can be mixed at any point.
    static final int BM_CMD = 1, BM_ABIL = 2, BM_ITEM = 3, BM_ENEMY = 4, BM_PLAYER = 5, BM_BACK = 6, BM_ALL = 7;
    static final int H_BM = 6, H_FOE = 7, H_FOE_CLOSE = 8;
    boolean bmOn = true;
    private int battleUi;
    int foeOpen = -1;           // an enemy's detail, open from its tile
    private int bmLastCur = -2;
    private String bmLastG = "";
    // the command colours (as FF7Recomp 2.0.20): attack blue, magic green, skills teal, summons purple,
    // items amber, defend red, the rest grey; the bottom row's small buttons navy
    private static final int[][] CMD_COL = { { 0xFF4060D0, 0xFF1A2870 }, { 0xFF3FA05A, 0xFF174F28 }, { 0xFF9A5AD0, 0xFF44206E },
            { 0xFFE0A030, 0xFF7E520C }, { 0xFFC8443C, 0xFF5E1612 }, { 0xFF6E7488, 0xFF30343F }, { 0xFF2E8A9A, 0xFF124650 },
            { 0xFF3A4570, 0xFF1C2240 } };
    private static final int K_SMALL = 7;

    private static int cmdKind(String id) {
        switch (id) {
            case "Attack": return 0;
            case "WhiteMagicGarnet": case "WhiteMagicEiko": case "DoubleWhiteMagic": case "BlackMagic": case "DoubleBlackMagic":
            case "BlueMagic": case "MagicSword": case "HolyWhiteMagic": return 1;
            case "SummonGarnet": case "SummonEiko": case "Phantom": return 2;
            case "Item": return 3;
            case "Defend": return 4;
            case "Change": case "AccessMenu": case "None": case "": return 5;
        }
        return 6;
    }

    /** When the battle menu (with the game's windows off the top screen) was last drawn: the top
     *  screen's BattleHud shows the HP while that is recent. */
    private static volatile long bmDrawnAt;
    static boolean battleMenuActive() { return SystemClock.uptimeMillis() - bmDrawnAt < 700; }
    /** More: the header, tabs, enemy tiles and deck around the battle menu (Close, or Auto again, hides them). */
    private boolean bmMore;
    private static final int H_MORE = 9;

    void battleMenuDrawn() {
        if (battleUi != 0) return;
        GameActivity.battleMenuShown();   // the game hides its own battle windows while these come
        bmDrawnAt = SystemClock.uptimeMillis();
    }

    /** Trance's colours, cycling as the game's own Trance gauge does. */
    private static int tranceColour(float phase) {
        return Color.HSVToColor(new float[] { (SystemClock.uptimeMillis() / 4f + phase * 360f) % 360f, 0.55f, 1f });
    }

    JSONObject member(int bi, long id) {
        JSONArray party = state.optJSONArray("party");
        if (party != null) for (int i = 0; i < party.length(); i++) {
            JSONObject m = party.optJSONObject(i);
            if (m != null && ((bi >= 0 && m.optInt("bi", -1) == bi) || (id >= 0 && m.optLong("id", -2) == id))) return m;
        }
        return null;
    }

    JSONObject enemyAt(int bi) {
        JSONArray en = state.optJSONArray("enemies");
        if (en != null) for (int i = 0; i < en.length(); i++) { JSONObject e = en.optJSONObject(i); if (e != null && e.optInt("bi", -2) == bi) return e; }
        return null;
    }

    /** compact: no enemy tiles (their HP is on the top screen) and the guide's book in the turn
     *  strip; rowed: Back, Change row and More / Close along the bottom (not Side by side). */
    private boolean bmRowed;

    // ---- the D-pad on the touch battle menu (as FF7Recomp 2.0.22). With the game's windows hidden
    // (Battle menu: second screen only) the player reads this menu, so Up/Down/Left/Right move the
    // game's cursor through the entries as drawn here, not as the hidden windows lie: the commands
    // and targets by where their buttons are, the ability and item lists 1 or 2 to a row.
    // GameActivity takes the directions off the game while nav() is set and sends the entry to go to.
    static final class Nav {
        String g = "";
        boolean all;                      // a target cursor on all of a side: directions are the game's
        final List<RectF> rects = new ArrayList<>();
        final List<Integer> codes = new ArrayList<>();
        RectF cur;                        // the entry the game's cursor is on (commands, targets)
        int cols = 1, count, curIdx = -1, base;   // the ability and item lists
    }
    private static volatile Nav nav;
    private static volatile long navAt, navSentAt;
    private static volatile int navSent;
    private Nav navBuild;

    /** The menu's layout as last drawn, while the touch menu is the one shown and the directions are ours. */
    static Nav nav() {
        Nav n = nav;
        if (n == null || !battleMenuActive() || SystemClock.uptimeMillis() - navAt > 500 || n.all) return null;
        return "cmd".equals(n.g) || "abil".equals(n.g) || "item".equals(n.g) || "tgt".equals(n.g) ? n : null;
    }

    /** The entry a direction goes to from the game's cursor (dx/dy -1, 0 or 1), as a battle tap's code; -1: none that way. */
    static int navMove(int dx, int dy) {
        Nav n = nav();
        if (n == null) return -1;
        boolean recent = SystemClock.uptimeMillis() - navSentAt < 300;   // the cursor may not have reached the panels yet
        int to = -1;
        if ("abil".equals(n.g) || "item".equals(n.g)) {
            int cur = recent && navSent / 10000 == n.base / 10000 ? navSent % 10000 : n.curIdx;
            if (cur < 0 || cur >= n.count) to = n.count > 0 ? 0 : -1;
            else if (dy != 0) { int t = cur + dy * n.cols; if (t >= 0 && t < n.count) to = t; }
            else if (n.cols > 1) { int col = cur % n.cols + dx, t = cur + dx; if (col >= 0 && col < n.cols && t < n.count) to = t; }
            return to < 0 ? -1 : n.base + to;
        }
        RectF cur = n.cur;
        if (recent) { int k = n.codes.indexOf(navSent); if (k >= 0) cur = n.rects.get(k); }
        if (cur == null) return n.codes.isEmpty() ? -1 : n.codes.get(0);
        float best = Float.MAX_VALUE;
        for (int i = 0; i < n.rects.size(); i++) {
            RectF r = n.rects.get(i);
            if (r.centerX() == cur.centerX() && r.centerY() == cur.centerY()) continue;
            float ddx = r.centerX() - cur.centerX(), ddy = r.centerY() - cur.centerY(), score;
            if (dy != 0) {                // up or down: the nearest row that way, then the nearest across
                if (dy < 0 ? r.bottom > cur.top + 1 : r.top < cur.bottom - 1) continue;
                score = Math.abs(ddy) * 4 + Math.abs(ddx);
            } else {                      // left or right: in the same row only
                if (r.bottom <= cur.top + 1 || r.top >= cur.bottom - 1) continue;
                if (dx < 0 ? ddx >= 0 : ddx <= 0) continue;
                score = Math.abs(ddx);
            }
            if (score < best) { best = score; to = n.codes.get(i); }
        }
        return to;
    }

    /** A direction's entry was sent: further presses go on from it until the game's cursor shows there. */
    static void navSent(int code) { navSent = code; navSentAt = SystemClock.uptimeMillis(); }

    private void drawBattleMenu(Canvas c, RectF area, boolean nar, float u, boolean compact, boolean rowed) {
        JSONObject bm = state.optJSONObject("bm");
        String g = bm.optString("g");
        int cur = bm.optInt("cur", -1);
        navBuild = new Nav();
        navBuild.g = g;
        navBuild.all = "tgt".equals(g) && bm.optInt("ct", 0) != 0;
        int hitsBefore = hits.size();
        float gap = 12 * u;
        bmRowed = rowed;
        // enemies: one tile each (not compact)
        JSONArray en = state.optJSONArray("enemies");
        int n = en == null || compact ? 0 : en.length();
        int cols = Math.max(1, Math.min(n, nar ? 2 : 4)), rows = n == 0 ? 0 : Math.min(2, (n + cols - 1) / cols);
        float tileH = rows <= 1 ? 150 * u : 112 * u, stripH = rows == 0 ? 0 : rows * tileH + (rows - 1) * 10 * u;
        float tw = (area.width() - (cols - 1) * 10 * u) / cols;
        int targetBi = -1;   // the enemy the game's cursor is on
        int ct = bm.optInt("ct", bm.optInt("all") == 1 && cur >= 0 && cur < 1000 ? 1 : 0);
        boolean allFoes = "tgt".equals(g) && (ct == 1 || ct == 3);
        if ("tgt".equals(g) && cur >= 0 && cur < 1000) {
            JSONArray te = bm.optJSONArray("en");
            if (te != null) for (int i = 0; i < te.length(); i++) if (te.optJSONObject(i).optInt("i") == cur) targetBi = te.optJSONObject(i).optInt("bi");
        }
        for (int i = 0; i < Math.min(n, cols * 2); i++) {
            JSONObject e = en.optJSONObject(i);
            float x = area.left + (i % cols) * (tw + 10 * u), y = area.top + (i / cols) * (tileH + 10 * u);
            RectF r = new RectF(x, y, x + tw, y + tileH);
            boolean aimed = allFoes || (targetBi >= 0 && e.optInt("bi", -2) == targetBi);
            drawFoeTile(c, r, e, aimed, u);
            hits.add(new Hit(r, H_FOE, i));
        }
        // whose turn
        float turnTop = area.top + stripH + (rows > 0 ? gap : 0), turnH = compact ? 150 * u : nar ? 200 * u : 176 * u;
        RectF turn = new RectF(area.left, turnTop, area.right, turnTop + turnH);
        drawTurn(c, turn, bm, nar, compact, u);
        // the menu
        RectF menu = new RectF(area.left, turn.bottom + gap, area.right, area.bottom);
        window(c, menu, u);
        RectF in = new RectF(menu.left + 18 * u, menu.top + 16 * u, menu.right - 18 * u, menu.bottom - 16 * u);
        if (!g.equals(bmLastG)) { scroll = 0; bmLastG = g; bmLastCur = -2; }
        panelBox.setEmpty();
        if (rowed) in.bottom = bottomRow(c, in, bm, g, u) - 14 * u;
        switch (g) {
            case "cmd": drawCommands(c, in, bm, cur, nar, u); break;
            case "abil": case "item": drawBmList(c, in, bm, g, cur, nar, u); break;
            case "tgt": drawTargets(c, in, bm, cur, nar, u); break;
            default:
                text.setTypeface(sansBold);
                text.setTextSize(52 * u);
                float wx = in.centerX() - text.measureText(PanelText.t("Waiting...")) / 2;   // the dots grow without moving the word
                String dots = "...".substring(0, (int) (SystemClock.uptimeMillis() / 400 % 4));
                label(c, PanelText.t("Waiting") + dots, wx, in.centerY() + 18 * u, 52 * u, LABEL, Paint.Align.LEFT);
        }
        for (int i = hitsBefore; i < hits.size(); i++) {
            Hit h = hits.get(i);
            int grp = h.arg / 10000;
            if (h.kind == H_BM && (grp == BM_CMD || grp == BM_ENEMY || grp == BM_PLAYER)) { navBuild.rects.add(new RectF(h.box)); navBuild.codes.add(h.arg); }
        }
        nav = navBuild;
        navAt = SystemClock.uptimeMillis();
        navBuild = null;
        if (foeOpen >= 0 && en != null && foeOpen < n) drawFoeDetail(c, area, en.optJSONObject(foeOpen), u);
    }

    private void drawFoeTile(Canvas c, RectF r, JSONObject e, boolean aimed, float u) {
        window(c, r, u);
        boolean hot = pressed != null && pressed.kind == H_FOE && pressed.box.equals(r);
        if (hot) { fill.setShader(null); fill.setColor(0x30FFFFFF); c.drawRoundRect(r, 12 * u, 12 * u, fill); }
        long hp = e.optLong("hp"), mhp = Math.max(1, e.optLong("mhp"));
        float x = r.left + 18 * u, xr = r.right - 18 * u, big = r.height() >= 140 * u ? 1f : 0.85f;
        text.setTypeface(sansBold);
        label(c, ellipsize(clean(e.optString("name")), (xr - x) * 0.62f, 28 * big * u), x, r.top + 40 * big * u, 28 * big * u, hp > 0 ? TEXT : LABEL, Paint.Align.LEFT);
        text.setTypeface(sans);
        label(c, String.format(Locale.US, "%,d", hp), xr, r.top + 40 * big * u, 24 * big * u, TEXT, Paint.Align.RIGHT);
        bar(c, x, r.top + 54 * big * u, xr - x, 12 * u, hp / (double) mhp, hp * 4 < mhp ? LOW : HP);
        JSONArray weak = e.optJSONArray("weak");
        if (weak != null && weak.length() > 0 && r.height() >= 100 * u) {
            float cx = x;
            for (int i = 0; i < weak.length() && cx < xr - 70 * u; i++) cx = smallChip(c, cx, r.top + 76 * big * u, weak.optString(i), 0, u) + 6 * u;
        }
        if (aimed) cursorBox(c, r, u);
    }

    /** A small element chip (the tiles and target rows); returns its right edge. */
    private float smallChip(Canvas c, float x, float y, String s, int kind, float u) {
        text.setTypeface(sans);
        text.setTextSize(20 * u);
        float cw = text.measureText(s) + 20 * u, chh = 30 * u;
        RectF r = new RectF(x, y, x + cw, y + chh);
        int[] col = CHIP[kind];
        fill.setShader(null);
        fill.setColor(col[0]);
        c.drawRoundRect(r, chh / 2, chh / 2, fill);
        line.setColor(col[2]); line.setStrokeWidth(1.5f * u);
        c.drawRoundRect(r, chh / 2, chh / 2, line);
        label(c, s, r.centerX(), r.centerY() + 7 * u, 20 * u, col[1], Paint.Align.CENTER);
        return r.right;
    }

    /** The game's cursor: a gold outline and a pointer bobbing at the left. */
    private void cursorBox(Canvas c, RectF r, float u) {
        line.setColor(GOLD);
        line.setStrokeWidth(4 * u);
        c.drawRoundRect(new RectF(r.left - 3 * u, r.top - 3 * u, r.right + 3 * u, r.bottom + 3 * u), 14 * u, 14 * u, line);
        float bob = (float) Math.sin(SystemClock.uptimeMillis() / 140.0) * 6 * u;
        float px = r.left + 4 * u + bob, py = r.centerY(), s = Math.min(18 * u, r.height() * 0.3f);
        Path p = new Path();
        p.moveTo(px, py); p.lineTo(px - s * 1.3f, py - s * 0.8f); p.lineTo(px - s * 1.3f, py + s * 0.8f); p.close();
        fill.setShader(null);
        fill.setColor(0xFFFFFFFF);
        c.drawPath(p, fill);
        line.setColor(0xFF201810); line.setStrokeWidth(2 * u);
        c.drawPath(p, line);
    }

    private void portrait(Canvas c, JSONObject m, RectF box, boolean trance, float u) {
        String name = m == null ? "" : clean(m.optString("name"));
        Bitmap fb = m == null ? null : image(m.optString("face"));
        RectF face = new RectF(box);
        if (fb != null && fb.getWidth() > 0 && fb.getHeight() > 0) {
            float ar = fb.getWidth() / (float) fb.getHeight(), fw = box.width(), fh = box.height();
            if (ar >= fw / fh) fh = fw / ar; else fw = fh * ar;
            face.set(box.centerX() - fw / 2, box.centerY() - fh / 2, box.centerX() + fw / 2, box.centerY() + fh / 2);
            c.drawBitmap(fb, null, face, bmpPaint);
        } else {
            fill.setShader(null);
            fill.setColor(FACE_TINT[Math.abs(name.hashCode()) % FACE_TINT.length]);
            c.drawRoundRect(face, 10 * u, 10 * u, fill);
            text.setTypeface(sansBold);
            label(c, name.isEmpty() ? "?" : name.substring(0, 1), face.centerX(), face.centerY() + face.height() * 0.17f, face.height() * 0.48f, TEXT, Paint.Align.CENTER);
        }
        line.setColor(trance ? tranceColour(0) : BORDER);
        line.setStrokeWidth((trance ? 5 : 2) * u);
        c.drawRoundRect(face, 10 * u, 10 * u, line);
    }

    private void drawTurn(Canvas c, RectF r, JSONObject bm, boolean nar, boolean compact, float u) {
        window(c, r, u);
        int who = bm.optInt("who", -1);
        JSONObject me = who >= 0 && !bm.optString("g").isEmpty() ? member(who, -1) : null;
        JSONArray party = state.optJSONArray("party");
        float x = r.left + 18 * u, rr = r.right;
        if (compact && guideOn) {   // the guide's book at the strip's right: one tap in battle
            float bh = r.height() - 48 * u, bw = bh * 0.9f;
            RectF book = new RectF(r.right - 30 * u - bw, r.centerY() - bh / 2, r.right - 30 * u, r.centerY() + bh / 2);
            boolean hot = pressed != null && pressed.kind == H_BOOK;
            if (hot) {
                fill.setShader(null);
                fill.setColor(0x55FFFFFF);
                c.drawRoundRect(new RectF(book.left - 10 * u, book.top - 8 * u, book.right + 10 * u, book.bottom + 8 * u), 10 * u, 10 * u, fill);
            }
            drawBook(c, book, hot, u);
            if (SystemClock.uptimeMillis() - guideCheckedAt > 5000) refreshGuide();
            if (guideIntent == null && !GameActivity.hasGuide()) {   // not installed: a download badge
                fill.setShader(null);
                fill.setColor(GuideInstaller.busy ? 0xFFE0B020 : 0xFF40B060);
                c.drawCircle(book.right, book.bottom, 12 * u, fill);
            }
            hits.add(new Hit(new RectF(book.left - 20 * u, r.top, r.right, r.bottom), H_BOOK, 0));
            rr = book.left - 30 * u;
        }
        if (me != null) {
            boolean trance = bm.optInt("trance") == 1, full = me.optInt("trance", -1) >= 255;
            float fs = r.height() - 36 * u;
            portrait(c, me, new RectF(x, r.top + 18 * u, x + fs, r.bottom - 18 * u), trance || full, u);
            float tx = x + fs + 20 * u, txr = compact ? rr : nar ? r.right - 18 * u : r.left + r.width() * 0.62f;
            text.setTypeface(sansBold);
            String t = PanelText.turn(clean(me.optString("name")));
            label(c, ellipsize(t, txr - tx, 34 * u), tx, r.top + 50 * u, 34 * u, trance ? tranceColour(0) : TEXT, Paint.Align.LEFT);
            float k = 1f, step = (r.height() - 70 * u) / (compact ? 2.2f : 3.2f), y = r.top + 50 * u + step;
            long hp = me.optLong("hp"), mhp = Math.max(1, me.optLong("mhp"));
            if (!compact) {   // compact: the HP is on the top screen
                statBar(c, "HP", tx, y, txr, hp / (double) mhp, hp * 4 < mhp ? LOW : HP, String.valueOf(hp), k, u);
                y += step;
            }
            statBar(c, "MP", tx, y, txr, me.optLong("mp") / (double) Math.max(1, me.optLong("mmp")), MP, String.valueOf(me.optLong("mp")), k, u);
            int tr = me.optInt("trance", -1);
            if (tr >= 0) {
                y += step;
                int[] col = trance || full ? new int[] { tranceColour(0), tranceColour(0.3f) } : TRANCE;
                statBar(c, "TRN", tx, y, txr, trance ? 1 : tr / 255.0, col, trance ? "TRANCE" : full ? "!!" : "", k, u);
            }
            x = nar ? r.right : txr + 24 * u;   // the others beside, wide only
        }
        if (compact) return;   // the others are on the top screen
        // the others (everyone while nobody's turn): small portraits with their ATB
        if (party == null || (nar && me != null)) return;
        int others = 0;
        for (int i = 0; i < party.length(); i++) if (party.optJSONObject(i) != me) others++;
        if (others == 0) return;
        float room = r.right - 18 * u - x, cw = Math.min(me == null ? 300 * u : 160 * u, (room - (others - 1) * 12 * u) / others);
        for (int i = 0, k = 0; i < party.length(); i++) {
            JSONObject m = party.optJSONObject(i);
            if (m == null || m == me) continue;
            float cx = x + k++ * (cw + 12 * u);
            float ps = Math.min(cw * (me == null ? 0.4f : 0.62f), r.height() - 64 * u);
            boolean full = m.optInt("trance", -1) >= 255;
            portrait(c, m, new RectF(cx, r.top + 16 * u, cx + ps, r.top + 16 * u + ps), full, u);
            // their HP too: the game's own HP window is hidden with Battle menu: second screen only
            long ohp = m.optLong("hp"), omhp = Math.max(1, m.optLong("mhp"));
            int hpCol = ohp == 0 ? 0xFFE06050 : ohp * 4 < omhp ? LOW[1] : TEXT;
            text.setTypeface(sans);
            if (me == null) {   // nobody's turn: names and HP beside each
                label(c, ellipsize(clean(m.optString("name")), cw - ps - 14 * u, 24 * u), cx + ps + 12 * u, r.top + 44 * u, 24 * u, TEXT, Paint.Align.LEFT);
                label(c, PanelText.hp(String.valueOf(ohp)), cx + ps + 12 * u, r.top + 78 * u, 22 * u, hpCol, Paint.Align.LEFT);
            } else {            // a turn: the number beside the portrait
                label(c, "HP", cx + ps + 6 * u, r.top + 16 * u + ps * 0.5f - 6 * u, 18 * u, LABEL, Paint.Align.LEFT);
                text.setTypeface(sansBold);
                String hs = String.valueOf(ohp);
                label(c, hs, cx + ps + 6 * u, r.top + 16 * u + ps * 0.5f + 22 * u, fit(hs, cw - ps - 8 * u, 24 * u), hpCol, Paint.Align.LEFT);
            }
            double atb = m.optDouble("atb", 0) / Math.max(1, m.optDouble("matb", 1));
            bar(c, cx, r.bottom - 34 * u, cw, 12 * u, atb, atb >= 1 ? new int[] { GOLD, 0xFFFFF4C0 } : ATB);
        }
    }

    /** A big command button in its colour; a Trance command flashes. */
    private void bigButton(Canvas c, RectF r, String label, int kind, boolean on, boolean trance, boolean hot, boolean atCursor, float size, float u) {
        float rad = 16 * u;
        int[] col = CMD_COL[kind];
        int a = col[0], b = col[1];
        if (trance) { a = tranceColour(0); b = tranceColour(0.25f); }
        fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, a, b, Shader.TileMode.CLAMP));
        fill.setAlpha(on ? 255 : 90);
        c.drawRoundRect(r, rad, rad, fill);
        fill.setShader(null);
        fill.setAlpha(255);
        if (hot) { fill.setColor(0x40FFFFFF); c.drawRoundRect(r, rad, rad, fill); }
        line.setColor(on ? 0xC0FFFFFF : 0x50FFFFFF);
        line.setStrokeWidth(2 * u);
        c.drawRoundRect(new RectF(r.left + 2 * u, r.top + 2 * u, r.right - 2 * u, r.bottom - 2 * u), rad, rad, line);
        text.setTypeface(sansBold);
        label(c, label, r.centerX(), r.centerY() + size * 0.36f, fit(label, r.width() - 40 * u, size), on ? Color.WHITE : 0xA0FFFFFF, Paint.Align.CENTER);
        if (atCursor) { cursorBox(c, r, u); if (navBuild != null) navBuild.cur = new RectF(r); }
    }

    // ---- the commands in fixed cells (as FF7Recomp 2.0.24): each of the game's command slots
    // (BattleCommandMenu: Attack 0, Defend 1, Ability1 2, Ability2 3, Item 4, Change 5) keeps its
    // place from member to member, so Defend doesn't move when one has no second ability. A slot
    // the member doesn't have is a faint outline; commands beyond them (mods', the menu's) get rows
    // sized for the most anyone has had in this battle.
    private static final int[] CELL_SLOTS = { 2, 3, 4, 1 };   // Ability1 | Ability2, Item | Defend
    private static int bmExtraMax;
    private static long bmLastDrawn;

    /** The command in game slot m, or null (none, or "None"). */
    private static JSONObject slot(JSONArray cmds, int m) {
        for (int i = 0; cmds != null && i < cmds.length(); i++) {
            JSONObject o = cmds.optJSONObject(i);
            if (o != null && o.optInt("m", -9) == m) return "None".equals(o.optString("id")) || o.optString("id").isEmpty() && clean(o.optString("n")).isEmpty() ? null : o;
        }
        return null;
    }

    /** Commands outside the fixed slots (not Attack, Defend, the abilities, Item or Change). */
    private static List<JSONObject> extraCommands(JSONArray cmds) {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; cmds != null && i < cmds.length(); i++) {
            JSONObject o = cmds.optJSONObject(i);
            int m = o == null ? -9 : o.optInt("m", -9);
            if (o == null || (m >= 0 && m <= 5) || "None".equals(o.optString("id"))) continue;
            out.add(o);
        }
        return out;
    }

    /** A cell with no command for this member: a faint outline where it would be. */
    private void emptyCell(Canvas c, RectF r, float u) {
        line.setColor(0x38FFFFFF);
        line.setStrokeWidth(2 * u);
        c.drawRoundRect(new RectF(r.left + 2 * u, r.top + 2 * u, r.right - 2 * u, r.bottom - 2 * u), 16 * u, 16 * u, line);
    }

    private void cell(Canvas c, RectF r, JSONObject o, int cur, float size, float u) {
        if (o == null) emptyCell(c, r, u); else cmdButton(c, r, o, cur, size, u);
    }

    private int extraRows(List<JSONObject> extras) {
        long now = SystemClock.uptimeMillis();
        if (now - bmLastDrawn > 3000) bmExtraMax = 0;   // a new battle
        bmLastDrawn = now;
        bmExtraMax = Math.max(bmExtraMax, extras.size());
        return (bmExtraMax + 1) / 2;
    }

    // ---- the game's own grid (as FF7Recomp 2.0.30): each command where the game's command window
    // has it (Core/Companion.cs sends its button's x, y), so the buttons look the way the D-pad moves
    // through them. FF9's window: Attack | Defend, Ability1 | Ability2, Item | Change.

    /** Rows (top first) of columns (left first) of the commands by their place in the game's
     *  window; null in a place the member has no command (or "None"). Null without places. */
    static List<List<JSONObject>> gameGrid(JSONArray cmds) {
        List<Integer> xs = new ArrayList<>(), ys = new ArrayList<>();
        for (int i = 0; i < cmds.length(); i++) {
            JSONObject o = cmds.optJSONObject(i);
            if (o == null || !o.has("x") || !o.has("y")) return null;
            if (!xs.contains(o.optInt("x"))) xs.add(o.optInt("x"));
            if (!ys.contains(o.optInt("y"))) ys.add(o.optInt("y"));
        }
        if (xs.isEmpty()) return null;
        java.util.Collections.sort(xs);
        ys.sort(java.util.Collections.reverseOrder());          // the game's y goes up
        List<List<JSONObject>> rows = new ArrayList<>();
        for (int r = 0; r < ys.size(); r++) {
            List<JSONObject> row = new ArrayList<>();
            for (int k = 0; k < xs.size(); k++) row.add(null);
            rows.add(row);
        }
        for (int i = 0; i < cmds.length(); i++) {
            JSONObject o = cmds.optJSONObject(i);
            boolean none = "None".equals(o.optString("id")) || o.optString("id").isEmpty() && clean(o.optString("n")).isEmpty();
            if (!none) rows.get(ys.indexOf(o.optInt("y"))).set(xs.indexOf(o.optInt("x")), o);
        }
        return rows;
    }

    /** The grid in `in`: rows up to 190 tall (1080-px units), centred. */
    private void drawGameGrid(Canvas c, RectF in, List<List<JSONObject>> rows, int cur, float u) {
        float gap = 14 * u;
        int rn = rows.size(), cn = rows.get(0).size();
        float rowH = Math.max(64 * u, Math.min(190 * u, (in.height() - (rn - 1) * gap) / rn));
        float bw = (in.width() - (cn - 1) * gap) / cn;
        float y = in.top + Math.max(0, (in.height() - rn * rowH - (rn - 1) * gap) / 2);
        float size = Math.min(44 * u, rowH * 0.36f);
        for (int r = 0; r < rn; r++, y += rowH + gap)
            for (int k = 0; k < cn; k++) {
                float x = in.left + k * (bw + gap);
                cell(c, new RectF(x, y, x + bw, y + rowH), rows.get(r).get(k), cur, size, u);
            }
    }

    private void drawCommands(Canvas c, RectF in, JSONObject bm, int cur, boolean nar, float u) {
        JSONArray cmds = bm.optJSONArray("cmds");
        if (cmds == null || cmds.length() == 0) return;
        List<List<JSONObject>> grid = gameGrid(cmds);
        if (grid != null) { drawGameGrid(c, in, grid, cur, u); return; }
        if (bmRowed) { drawCommandsRowed(c, in, cmds, cur, u); return; }
        List<JSONObject> cells = new ArrayList<>();
        for (int m : CELL_SLOTS) cells.add(slot(cmds, m));
        cells.add(slot(cmds, 5));                      // Change: here, as this layout has no bottom row
        List<JSONObject> extras = extraCommands(cmds);
        int extraCells = extraRows(extras) * 2;
        for (int i = 0; i < extraCells; i++) cells.add(i < extras.size() ? extras.get(i) : null);
        float gap = 14 * u, top = in.top;
        RectF ar = new RectF(in.left, top, in.right, top + Math.min(170 * u, in.height() * 0.32f));
        cell(c, ar, slot(cmds, 0), cur, 46 * u, u);
        top = ar.bottom + gap;
        int cols = 2, rows = (cells.size() + cols - 1) / cols;
        float bw = (in.width() - (cols - 1) * gap) / cols, bh = (in.bottom - top - (rows - 1) * gap) / rows;
        for (int i = 0; i < cells.size(); i++) {
            float x = in.left + (i % cols) * (bw + gap), y = top + (i / cols) * (bh + gap);
            cell(c, new RectF(x, y, x + bw, y + bh), cells.get(i), cur, 36 * u, u);
        }
    }

    /** As FF7Recomp 2.0.21 and 2.0.24: Attack a third taller than a row, then Ability1 | Ability2 and
     *  Item | Defend in fixed cells, then any other commands; sizes from the room there is (rows 170
     *  at most, Attack 230, in 1080-px units), the block centred above the bottom row, where Change is. */
    private void drawCommandsRowed(Canvas c, RectF in, JSONArray cmds, int cur, float u) {
        List<JSONObject> cells = new ArrayList<>();
        for (int m : CELL_SLOTS) cells.add(slot(cmds, m));
        List<JSONObject> extras = extraCommands(cmds);
        int extraCells = extraRows(extras) * 2;
        for (int i = 0; i < extraCells; i++) cells.add(i < extras.size() ? extras.get(i) : null);
        float gap = 14 * u;
        int rowsN = cells.size() / 2;
        float room = in.height() - gap * Math.max(0, rowsN - 1) - gap;
        float unit = room / (rowsN + 1.35f);
        float rowH = Math.max(70 * u, Math.min(170 * u, unit));
        float bigH = Math.max(90 * u, Math.min(230 * u, unit * 1.35f));
        float block = bigH + gap + rowsN * rowH + Math.max(0, rowsN - 1) * gap;
        float y = in.top + Math.max(0, (in.height() - block) / 2);
        float inset = in.width() * 0.05f;
        cell(c, new RectF(in.left + inset, y, in.right - inset, y + bigH), slot(cmds, 0), cur, 52 * u, u);
        y += bigH + gap;
        float bw = (in.width() - gap) / 2;
        for (int i = 0; i < cells.size(); i++) {
            float x = in.left + (i % 2) * (bw + gap), ty = y + (i / 2) * (rowH + gap);
            cell(c, new RectF(x, ty, x + bw, ty + rowH), cells.get(i), cur, 38 * u, u);
        }
    }

    /** Back, Change row and More (Close while open) along the menu's foot; returns its top. */
    private float bottomRow(Canvas c, RectF in, JSONObject bm, String g, float u) {
        float h = 84 * u, gap = 14 * u, top = in.bottom - h;
        int cur = bm.optInt("cur", -1);
        JSONObject change = null;
        JSONArray cmds = bm.optJSONArray("cmds");
        for (int i = 0; cmds != null && i < cmds.length(); i++) {
            JSONObject o = cmds.optJSONObject(i);
            if (o != null && "Change".equals(o.optString("id"))) change = o;
        }
        if (cmds != null && gameGrid(cmds) != null) change = null;   // Change has its place in the game's grid
        float sw = (in.width() - (change != null ? 2 : 1) * gap) / (change != null ? 3 : 2);
        RectF bk = new RectF(in.left, top, in.left + sw, in.bottom);
        RectF ch = change != null ? new RectF(bk.right + gap, top, bk.right + gap + sw, in.bottom) : new RectF(bk.right, top, bk.right, in.bottom);
        RectF mo = new RectF(ch.right + gap, top, in.right, in.bottom);
        boolean backOn = !g.isEmpty();
        boolean hot = pressed != null && pressed.kind == H_BM && pressed.arg == BM_BACK * 10000;
        bigButton(c, bk, "‹ Back", K_SMALL, backOn, false, hot, false, 30 * u, u);
        if (backOn) hits.add(new Hit(bk, H_BM, BM_BACK * 10000));
        if (change != null) {
            boolean chOn = "cmd".equals(g) && change.optInt("on") == 1;
            int chCode = BM_CMD * 10000 + change.optInt("m");
            hot = pressed != null && pressed.kind == H_BM && pressed.arg == chCode;
            bigButton(c, ch, "Change row", K_SMALL, chOn, false, hot, "cmd".equals(g) && cur == change.optInt("m"), 30 * u, u);
            if (chOn) hits.add(new Hit(ch, H_BM, chCode));
        }
        hot = pressed != null && pressed.kind == H_MORE;
        bigButton(c, mo, bmMore ? "Close" : "More", K_SMALL, true, false, hot, false, 30 * u, u);
        hits.add(new Hit(mo, H_MORE, 0));
        return top;
    }

    private void cmdButton(Canvas c, RectF r, JSONObject o, int cur, float size, float u) {
        int m = o.optInt("m");
        boolean on = o.optInt("on") == 1;
        int code = BM_CMD * 10000 + m;
        boolean hot = pressed != null && pressed.kind == H_BM && pressed.arg == code;
        String l = clean(o.optString("n"));
        bigButton(c, r, l.isEmpty() ? " " : l, cmdKind(o.optString("id")), on, o.optInt("tr") == 1, hot, cur == m, size, u);
        if (on) hits.add(new Hit(r, H_BM, code));
    }

    /** The title row of a list (the command's name) with Back at its right; returns its bottom. */
    private float bmTitle(Canvas c, RectF in, String title, float u) {
        if (bmRowed) {   // Back is on the bottom row
            text.setTypeface(sansBold);
            label(c, ellipsize(title, in.width() - 8 * u, 36 * u), in.left + 4 * u, in.top + 40 * u, 36 * u, GOLD, Paint.Align.LEFT);
            return in.top + 60 * u;
        }
        RectF back = new RectF(in.right - 180 * u, in.top, in.right, in.top + 70 * u);
        boolean hot = pressed != null && pressed.kind == H_BM && pressed.arg == BM_BACK * 10000;
        bigButton(c, back, "‹ Back", 5, true, false, hot, false, 30 * u, u);
        hits.add(new Hit(back, H_BM, BM_BACK * 10000));
        text.setTypeface(sansBold);
        label(c, ellipsize(title, back.left - in.left - 20 * u, 36 * u), in.left + 4 * u, in.top + 48 * u, 36 * u, GOLD, Paint.Align.LEFT);
        return back.bottom + 14 * u;
    }

    private void drawBmList(Canvas c, RectF in, JSONObject bm, String g, int cur, boolean nar, float u) {
        boolean abil = "abil".equals(g);
        float top = bmTitle(c, in, clean(bm.optString("title")), u);
        JSONArray list = bm.optJSONArray("list");
        RectF box = new RectF(in.left, top, in.right, in.bottom);
        panelBox.set(box);
        if (list == null || list.length() == 0) { empty(c, box, abil ? "Nothing to use" : "No items", u); return; }
        // the game's window's column count (its ability and item windows: 2), so the D-pad moves as the
        // buttons are laid out on both screens (as FF7Recomp 2.0.32); before it is known, 1 narrow, 2 wide
        int cols = Math.max(1, Math.min(4, bm.optInt("cols", nar ? 1 : 2)));
        if (navBuild != null) { navBuild.cols = cols; navBuild.count = list.length(); navBuild.curIdx = cur; navBuild.base = (abil ? BM_ABIL : BM_ITEM) * 10000; }
        float gap = 12 * u, rh = 84 * u, cw = (box.width() - (cols - 1) * gap) / cols;
        int rowsN = (list.length() + cols - 1) / cols;
        contentH = rowsN * (rh + gap) - gap;
        float max = Math.max(0, contentH - box.height());
        if (cur != bmLastCur && cur >= 0) {   // the game's cursor moved: keep it in view
            bmLastCur = cur;
            float cy = (cur / cols) * (rh + gap);
            if (cy < scroll) scroll = cy; else if (cy + rh > scroll + box.height()) scroll = cy + rh - box.height();
        }
        scroll = Math.max(0, Math.min(max, scroll));
        c.save();
        c.clipRect(box.left - 8 * u, box.top - 4 * u, box.right + 8 * u, box.bottom + 4 * u);
        for (int i = 0; i < list.length(); i++) {
            JSONObject o = list.optJSONObject(i);
            float x = box.left + (i % cols) * (cw + gap), y = box.top + (i / cols) * (rh + gap) - scroll;
            if (y + rh < box.top || y > box.bottom) continue;
            RectF r = new RectF(x, y, x + cw, y + rh);
            String n = clean(o.optString("n"));
            boolean on = o.optInt("on") == 1 && !n.isEmpty();
            int code = (abil ? BM_ABIL : BM_ITEM) * 10000 + i;
            boolean hot = pressed != null && pressed.kind == H_BM && pressed.arg == code;
            int[] col = CMD_COL[abil ? 1 : 3];
            fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, col[0], col[1], Shader.TileMode.CLAMP));
            fill.setAlpha(on ? 255 : 70);
            c.drawRoundRect(r, 12 * u, 12 * u, fill);
            fill.setShader(null);
            fill.setAlpha(255);
            if (hot) { fill.setColor(0x40FFFFFF); c.drawRoundRect(r, 12 * u, 12 * u, fill); }
            float tx = r.left + 20 * u;
            Bitmap ic = abil ? null : image(o.optString("icon"));
            if (ic != null) { float is = 40 * u; c.drawBitmap(ic, null, new RectF(tx, r.centerY() - is / 2, tx + is, r.centerY() + is / 2), bmpPaint); tx += is + 12 * u; }
            String right = abil ? (o.optInt("mp") > 0 && !n.isEmpty() ? o.optInt("mp") + " MP" : "") : "×" + o.optInt("c");
            text.setTypeface(sans);
            text.setTextSize(28 * u);
            float rw = text.measureText(right) + 20 * u;
            text.setTypeface(sansBold);
            label(c, ellipsize(n, r.right - tx - rw - 10 * u, 32 * u), tx, r.centerY() + 11 * u, 32 * u, on ? Color.WHITE : 0x90FFFFFF, Paint.Align.LEFT);
            text.setTypeface(sans);
            label(c, right, r.right - 20 * u, r.centerY() + 10 * u, 28 * u, on ? 0xFFF4F0E4 : 0x90FFFFFF, Paint.Align.RIGHT);
            if (on) hits.add(new Hit(r, H_BM, code));
            if (i == cur) cursorBox(c, r, u);
        }
        c.restore();
    }

    /** How a target takes the chosen spell's element: Weak ×2, Half, Immune or Absorbs (null: as usual). */
    static String elementOn(JSONObject foe, JSONArray el) {
        if (foe == null || el == null || el.length() == 0) return null;
        String[] keys = { "absorb", "immune", "half", "weak" }, says = { "Absorbs", "Immune", "Half", "Weak ×2" };
        for (int k = 0; k < keys.length; k++) {
            JSONArray a = foe.optJSONArray(keys[k]);
            if (a == null) continue;
            for (int i = 0; i < a.length(); i++) for (int j = 0; j < el.length(); j++) if (a.optString(i).equals(el.optString(j))) return says[k];
        }
        return null;
    }

    private void drawTargets(Canvas c, RectF in, JSONObject bm, int cur, boolean nar, float u) {
        float top = bmTitle(c, in, clean(bm.optString("spell", bm.optString("title"))), u);
        JSONArray en = bm.optJSONArray("en"), pl = bm.optJSONArray("pl"), el = bm.optJSONArray("el");
        int ct = bm.optInt("ct", bm.optInt("all") == 1 ? 3 : 0);
        boolean allEn = ct == 1 || ct == 3, allPl = ct == 2 || ct == 3;
        java.util.Map<Integer, String> labels = BattleHud.enemyLabels(state.optJSONArray("enemies"));
        int cols = nar ? 1 : 2;
        float gap = 12 * u;
        if (bm.optInt("many") == 1) {   // a spell that can hit a whole side: switch to all and confirm
            boolean foes = cur < 1000 || ct == 1;
            RectF b = new RectF(in.left, top, in.right, top + 76 * u);
            int code = BM_ALL * 10000;
            boolean hot = pressed != null && pressed.kind == H_BM && pressed.arg == code;
            bigButton(c, b, foes ? "All enemies" : "All allies", foes ? 4 : 1, true, false, hot, ct != 0, 32 * u, u);
            hits.add(new Hit(b, H_BM, code));
            top = b.bottom + gap;
        }
        int ne = en == null ? 0 : en.length(), np = pl == null ? 0 : pl.length();
        int rowsE = (ne + cols - 1) / cols, rowsP = (np + cols - 1) / cols, rowsAll = rowsE + rowsP;
        if (rowsAll == 0) return;
        // the side the action is meant for (the game's DefaultAlly: Cure, Potion on the party; attacks on
        // the enemies) gets tall rows and bigger names, the other side small ones, still pickable (as FF7Recomp 2.0.25)
        boolean forAllies = bm.optInt("ally") == 1;
        float head = 40 * u, small = 0.62f;
        float wE = forAllies ? small : 1f, wP = forAllies ? 1f : small;
        float unitH = (in.bottom - top - (rowsE > 0 ? head : 0) - (rowsP > 0 ? head : 0) - rowsAll * gap) / (rowsE * wE + rowsP * wP);
        float bigRh = Math.min(110 * u, unitH), smallRh = Math.max(52 * u, Math.min(64 * u, unitH * small));
        float cw = (in.width() - (cols - 1) * gap) / cols, y = top;
        for (int side = 0; side < 2; side++) {
            JSONArray a = side == 0 ? en : pl;
            int count = side == 0 ? ne : np;
            if (count == 0) continue;
            boolean big = (side == 1) == forAllies;
            float rh = big ? bigRh : smallRh, nameSize = big ? 36 * u : 26 * u;
            text.setTypeface(sans);
            label(c, side == 0 ? "Enemies" : "Party", in.left + 4 * u, y + 28 * u, 24 * u, LABEL, Paint.Align.LEFT);
            y += head;
            for (int i = 0; i < count; i++) {
                JSONObject t = a.optJSONObject(i);
                int idx = t.optInt("i");
                float x = in.left + (i % cols) * (cw + gap), ry = y + (i / cols) * (rh + gap);
                RectF r = new RectF(x, ry, x + cw, ry + rh);
                boolean on = t.optInt("on") == 1;
                int code = (side == 0 ? BM_ENEMY : BM_PLAYER) * 10000 + idx;
                boolean hot = pressed != null && pressed.kind == H_BM && pressed.arg == code;
                int[] col = side == 0 ? new int[] { 0xFFB8423A, 0xFF5E1612 } : new int[] { 0xFF4EAE62, 0xFF1C5E2C };
                fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, col[0], col[1], Shader.TileMode.CLAMP));
                fill.setAlpha(on ? 255 : 70);
                c.drawRoundRect(r, 12 * u, 12 * u, fill);
                fill.setShader(null);
                fill.setAlpha(255);
                if (hot) { fill.setColor(0x40FFFFFF); c.drawRoundRect(r, 12 * u, 12 * u, fill); }
                float tx = r.left + 20 * u;
                JSONObject unit = side == 0 ? enemyAt(t.optInt("bi")) : member(t.optInt("bi"), -1);
                if (side == 1) {
                    float ps = rh - 16 * u;
                    portrait(c, unit, new RectF(tx, r.top + 8 * u, tx + ps, r.bottom - 8 * u), false, u);
                    tx += ps + 14 * u;
                }
                // the HP: a bar for an enemy (as on the top screen), the number for the party
                long uhp = unit == null ? 0 : unit.optLong("hp"), umhp = unit == null ? 1 : Math.max(1, unit.optLong("mhp"));
                String hp = side == 1 && unit != null ? PanelText.hp(String.format(Locale.US, "%,d", uhp)) : "";
                float barW = side == 0 && unit != null ? Math.min(200 * u, r.width() * 0.26f) : 0;
                String chip = side == 0 ? elementOn(unit, el) : null;
                text.setTypeface(sans);
                text.setTextSize(24 * u);
                float hpW = side == 0 ? barW : text.measureText(hp);
                float rw = hpW + 24 * u;
                if (chip != null) { text.setTextSize(20 * u); rw += text.measureText(chip) + 34 * u; }
                text.setTypeface(sansBold);
                String nm = side == 0 ? labels.get(t.optInt("bi", -1)) : null;
                if (nm == null) nm = clean(t.optString("n"));
                label(c, ellipsize(nm, r.right - tx - rw, nameSize), tx, r.centerY() + nameSize / 3, nameSize, on ? Color.WHITE : 0x90FFFFFF, Paint.Align.LEFT);
                text.setTypeface(sans);
                if (side == 0) {
                    if (unit != null) bar(c, r.right - 20 * u - barW, r.centerY() - 6 * u, barW, 12 * u, uhp / (double) umhp, uhp * 4 < umhp ? LOW : HP);
                } else label(c, hp, r.right - 20 * u, r.centerY() + 9 * u, 24 * u, uhp * 4 < umhp ? LOW[1] : 0xFFF4F0E4, Paint.Align.RIGHT);
                if (chip != null) {
                    float hx = r.right - 20 * u - hpW - 14 * u;
                    text.setTextSize(20 * u);
                    float cwid = text.measureText(chip) + 20 * u;
                    int kind = chip.startsWith("Weak") ? 0 : chip.equals("Absorbs") ? 1 : chip.equals("Immune") ? 2 : 3;
                    smallChip(c, hx - cwid, r.centerY() - 15 * u, chip, kind, u);
                }
                if (on) hits.add(new Hit(r, H_BM, code));
                boolean here = side == 0 ? (allEn || (ct == 0 && cur >= 0 && cur < 1000 && cur == idx)) : (allPl || (ct == 0 && cur >= 1000 && cur - 1000 == idx));
                if (here) { cursorBox(c, r, u); if (navBuild != null) navBuild.cur = new RectF(r); }
            }
            y += ((count + cols - 1) / cols) * (rh + gap);
        }
    }

    /** An enemy's whole Scan: a window over the menu; a tap closes it. */
    private void drawFoeDetail(Canvas c, RectF area, JSONObject e, float u) {
        if (e == null) { foeOpen = -1; return; }
        fill.setShader(null);
        fill.setColor(0xA0000000);
        c.drawRect(0, 0, getWidth(), getHeight(), fill);
        RectF r = new RectF(area.left + 20 * u, area.top + 20 * u, area.right - 20 * u, area.bottom - 20 * u);
        fill.setColor(0xFF1E2028);   // opaque under the window's texture
        c.drawRoundRect(r, 14 * u, 14 * u, fill);
        window(c, r, u);
        hits.add(new Hit(new RectF(0, 0, getWidth(), getHeight()), H_FOE_CLOSE, 0));
        RectF in = new RectF(r.left + 28 * u, r.top + 20 * u, r.right - 28 * u, r.bottom - 20 * u);
        float y = in.top;
        text.setTypeface(sansBold);
        label(c, clean(e.optString("name")), in.left, y + 40 * u, 38 * u, TEXT, Paint.Align.LEFT);
        text.setTypeface(sans);
        label(c, PanelText.lv(e.optInt("lv")) + "   ✕", in.right, y + 40 * u, 28 * u, LABEL, Paint.Align.RIGHT);
        y += 60 * u;
        y = textRow(c, in, y, "HP", String.format(Locale.US, "%,d / %,d", e.optLong("hp"), e.optLong("mhp")), TEXT, u);
        y = textRow(c, in, y, "MP", String.format(Locale.US, "%,d / %,d", e.optLong("mp"), e.optLong("mmp")), TEXT, u);
        y = chipRow(c, in, y, "Weak", e.optJSONArray("weak"), 0, u);
        y = chipRow(c, in, y, "Halves", e.optJSONArray("half"), 3, u);
        y = chipRow(c, in, y, "Immune", e.optJSONArray("immune"), 2, u);
        y = chipRow(c, in, y, "Absorbs", e.optJSONArray("absorb"), 1, u);
        {   // the immunities can be many: wrapped under their label
            rowLine(c, in, y + 52 * u, u);
            text.setTypeface(sans);
            label(c, "Status immunities", in.left, y + 34 * u, 28 * u, LABEL, Paint.Align.LEFT);
            List<String> lines = wrap(joinT(e.optJSONArray("resist"), "none"), in.width() * 0.62f, 26 * u);
            for (int i = 0; i < lines.size(); i++) label(c, lines.get(i), in.right, y + 34 * u + i * 34 * u, 26 * u, TEXT, Paint.Align.RIGHT);
            y += 54 * u + Math.max(0, lines.size() - 1) * 34 * u;
        }
        y = textRow(c, in, y, "Left to steal", join(e.optJSONArray("steal"), "nothing left"), GOLD, u);
        y = textRow(c, in, y, "Drops", join(e.optJSONArray("drop"), "-"), TEXT, u);
        textRow(c, in, y, "EXP · Gil", String.format(Locale.US, "%,d · %,d", e.optLong("exp"), e.optLong("gilw")), TEXT, u);
    }

    boolean isOn(int cmd) {
        switch (cmd) {
            case CMD_SPEED: return state.optInt("speed") == 1;
            case CMD_BATTLES: return state.optInt("noenc") == 1;
            case CMD_BPLUS: return state.optInt("bplus") == 1;
            case CMD_DMG: return state.optInt("dmg") == 1;
        }
        return false;
    }

    private int speedFactor() { return Settings.get(getContext(), Settings.find("speed")) + 2; }

    /** The speed the game runs at now ("1.5", "2", ...), from the engine's "speedx". */
    String speedText() {
        String s = state.optString("speedx", "");
        return s.isEmpty() ? String.valueOf(speedFactor()) : s;
    }

    /** What a Speed press leads to, as the engine steps it (Core/Companion.cs StepSpeed). */
    private String nextSpeedNote() {
        int mode = Settings.get(getContext(), Settings.find("speed_steps"));
        if (mode == 0) return isOn(CMD_SPEED) ? PanelText.t("Normal speed") : PanelText.speed(String.valueOf(speedFactor()));
        float cur = 1;
        try { cur = Float.parseFloat(state.optString("speedx", "1")); } catch (NumberFormatException ignored) { }
        float next = mode == 2 ? (cur == 1 ? 1.5f : 1) : cur < 1.5f ? 1.5f : cur < 2 ? 2 : cur < 3 ? 3 : 1;
        return next == 1 ? PanelText.t("Normal speed") : PanelText.speed(next == 1.5f ? "1.5" : String.valueOf((int) next));
    }

    // ---- party column

    private static final int[] FACE_TINT = { 0xFF6A4A2A, 0xFF2A2A5A, 0xFF4A5A6A, 0xFF6A2A3A, 0xFF5A3A6A, 0xFF7A3A1A, 0xFF3A6A5A, 0xFF6A5A2A };

    private void drawParty(Canvas c, RectF col, boolean battle, int slots, float u) {
        JSONArray party = state.optJSONArray("party");
        int n = party == null ? 0 : Math.min(slots, party.length());
        float g = 10 * u, ch = (col.height() - g * (slots - 1)) / slots;
        for (int i = 0; i < slots; i++) {
            RectF r = new RectF(col.left, col.top + i * (ch + g), col.right, col.top + i * (ch + g) + ch);
            window(c, r, u);
            if (i >= n) continue;
            JSONObject m = party.optJSONObject(i);
            if (m == null) continue;
            String name = clean(m.optString("name"));
            float k = Math.min(1f, ch / (180 * u));
            float fs = Math.min(96 * u, ch - 30 * u) * Math.max(0.6f, k);
            Bitmap fb = image(m.optString("face"));
            // the game's portrait at its own proportions (fitted, never stretched)
            float fw = fs, fh = fs;
            if (fb != null && fb.getWidth() > 0 && fb.getHeight() > 0) {
                float ar = fb.getWidth() / (float) fb.getHeight();
                if (ar >= 1) fh = fs / ar; else fw = fs * ar;
            }
            RectF face = new RectF(r.left + 16 * u + (fs - fw) / 2, r.centerY() - fh / 2, r.left + 16 * u + (fs + fw) / 2, r.centerY() + fh / 2);
            if (fb != null) {
                c.drawBitmap(fb, null, face, bmpPaint);
            } else {
                fill.setShader(null);
                fill.setColor(FACE_TINT[Math.abs(name.hashCode()) % FACE_TINT.length]);
                c.drawRoundRect(face, 10 * u, 10 * u, fill);
                text.setTypeface(sansBold);
                label(c, name.isEmpty() ? "?" : name.substring(0, 1), face.centerX(), face.centerY() + fs * 0.17f, fs * 0.48f, TEXT, Paint.Align.CENTER);
            }
            line.setColor(BORDER); line.setStrokeWidth(2 * u);
            c.drawRoundRect(face, 10 * u, 10 * u, line);

            float x = r.left + 16 * u + fs + 14 * u, xr = r.right - 16 * u;
            boolean three = battle;
            float lineH = (ch - 24 * u) / (three ? 4f : 3f);
            float y = r.top + 12 * u + lineH * 0.8f;
            text.setTypeface(sans);
            label(c, ellipsize(name, (xr - x) * 0.7f, 28 * k * u), x, y, 28 * k * u, TEXT, Paint.Align.LEFT);
            label(c, "Lv " + m.optInt("lv"), xr, y, 22 * k * u, LABEL, Paint.Align.RIGHT);
            long hp = m.optLong("hp"), mhp = Math.max(1, m.optLong("mhp"));
            y += lineH;
            statBar(c, "HP", x, y, xr, hp / (double) mhp, hp * 4 < mhp ? LOW : HP, String.valueOf(hp), k, u);
            if (battle) {
                double atb = m.optDouble("atb", 0) / Math.max(1, m.optDouble("matb", 1));
                y += lineH;
                statBar(c, "ATB", x, y, xr, atb, ATB, atb >= 1 ? "READY" : "", k, u);
                int tr = m.optInt("trance", -1);
                if (tr >= 0) { y += lineH; statBar(c, "TRN", x, y, xr, tr / 255.0, TRANCE, tr >= 255 ? "!!" : "", k, u); }
            } else {
                y += lineH;
                statBar(c, "MP", x, y, xr, m.optLong("mp") / (double) Math.max(1, m.optLong("mmp")), MP, String.valueOf(m.optLong("mp")), k, u);
            }
        }
    }

    private void statBar(Canvas c, String name, float x, float y, float xr, double f, int[] col, String value, float k, float u) {
        text.setTypeface(sans);
        label(c, name, x, y, 20 * k * u, LABEL, Paint.Align.LEFT);
        float bx = x + 52 * k * u, bxr = xr - 96 * k * u;
        bar(c, bx, y - 11 * k * u, bxr - bx, 12 * u, f, col);
        label(c, value, xr, y, 22 * k * u, "READY".equals(value) ? GOLD : TEXT, Paint.Align.RIGHT);
    }

    // ---- panels

    private void drawEnemies(Canvas c, RectF in, float u) {
        JSONArray en = state.optJSONArray("enemies");
        List<JSONObject> list = new ArrayList<>();
        if (en != null) for (int i = 0; i < en.length(); i++) { JSONObject e = en.optJSONObject(i); if (e != null && e.optInt("target") == 1) list.add(e); }
        if (list.isEmpty()) { empty(c, in, "No enemies in sight", u); return; }
        boolean full = list.size() == 1;
        float y = in.top - scroll, start = y;
        for (JSONObject e : list) {
            long hp = e.optLong("hp"), mhp = Math.max(1, e.optLong("mhp"));
            text.setTypeface(sansBold);
            String name = clean(e.optString("name"));
            label(c, ellipsize(name, in.width() * 0.5f, 30 * u), in.left, y + 34 * u, 30 * u, hp > 0 ? TEXT : LABEL, Paint.Align.LEFT);
            text.setTextSize(30 * u);
            float nw = Math.min(text.measureText(name), in.width() * 0.5f);
            text.setTypeface(sans);
            if (e.optInt("lv") > 0) label(c, PanelText.lv(e.optInt("lv")), in.left + nw + 14 * u, y + 34 * u, 26 * u, LABEL, Paint.Align.LEFT);
            text.setTypeface(sansBold);
            label(c, String.format(Locale.US, "%,d / %,d", hp, mhp), in.right, y + 34 * u, 28 * u, TEXT, Paint.Align.RIGHT);
            y += 50 * u;
            bar(c, in.left, y, in.width(), 16 * u, hp / (double) mhp, hp * 4 < mhp ? LOW : HP);
            y += 30 * u;
            if (full) {
                y = chipRow(c, in, y, "Weak", e.optJSONArray("weak"), 0, u);
                y = chipRow(c, in, y, "Absorbs", e.optJSONArray("absorb"), 1, u);
                y = chipRow(c, in, y, "Immune", e.optJSONArray("immune"), 2, u);
                y = chipRow(c, in, y, "Halves", e.optJSONArray("half"), 3, u);
                y = textRow(c, in, y, "Left to steal", join(e.optJSONArray("steal"), "nothing left"), GOLD, u);
                y = textRow(c, in, y, "Drops", join(e.optJSONArray("drop"), "-"), TEXT, u);
            } else {
                // compact: one line of chips (weak, absorbs, immune), one of steal, one of drops
                float x = in.left;
                x = chips(c, x, y, in.right, e.optJSONArray("weak"), 0, "Weak", u);
                x = chips(c, x, y, in.right, e.optJSONArray("absorb"), 1, "Absorbs", u);
                x = chips(c, x, y, in.right, e.optJSONArray("immune"), 2, "Immune", u);
                y += (x > in.left ? 70 : 24) * u;   // the next baseline: clear of the 36-high chips
                text.setTypeface(sans);
                text.setTextSize(24 * u);
                float lx = in.left + Math.max(text.measureText(PanelText.t("Steal")), text.measureText(PanelText.t("Drops"))) + 14 * u;
                label(c, "Steal", in.left, y, 24 * u, LABEL, Paint.Align.LEFT);
                label(c, ellipsize(join(e.optJSONArray("steal"), "nothing left"), in.right - lx, 24 * u), lx, y, 24 * u, GOLD, Paint.Align.LEFT);
                y += 36 * u;
                label(c, "Drops", in.left, y, 24 * u, LABEL, Paint.Align.LEFT);
                label(c, ellipsize(join(e.optJSONArray("drop"), "-"), in.right - lx, 24 * u), lx, y, 24 * u, TEXT, Paint.Align.LEFT);
                y += 22 * u;
            }
            y += 18 * u;
            if (e != list.get(list.size() - 1)) {   // a divider between enemies
                line.setColor(BORDER); line.setStrokeWidth(2 * u);
                c.drawLine(in.left, y - 8 * u, in.right, y - 8 * u, line);
            }
            y += 6 * u;
        }
        contentH = y - start;
    }

    private float chipRow(Canvas c, RectF in, float y, String name, JSONArray list, int kind, float u) {
        rowLine(c, in, y + 52 * u, u);
        text.setTypeface(sans);
        label(c, name, in.left, y + 34 * u, 28 * u, LABEL, Paint.Align.LEFT);
        if (list == null || list.length() == 0) { label(c, "-", in.right, y + 34 * u, 28 * u, TEXT, Paint.Align.RIGHT); return y + 54 * u; }
        float x = in.right;
        for (int i = list.length() - 1; i >= 0; i--) x = chip(c, x, y + 8 * u, list.optString(i), kind, true, u) - 8 * u;
        return y + 54 * u;
    }

    private float textRow(Canvas c, RectF in, float y, String name, String value, int color, float u) {
        name = PanelText.t(name);
        rowLine(c, in, y + 52 * u, u);
        text.setTypeface(sans);
        label(c, name, in.left, y + 34 * u, 28 * u, LABEL, Paint.Align.LEFT);
        text.setTextSize(28 * u);
        float lw = text.measureText(name) + 30 * u;
        label(c, ellipsize(value, in.width() - lw, 28 * u), in.right, y + 34 * u, 28 * u, color, Paint.Align.RIGHT);
        return y + 54 * u;
    }

    private float chips(Canvas c, float x, float y, float max, JSONArray list, int kind, String what, float u) {
        if (list == null || list.length() == 0) return x;
        text.setTypeface(sans);
        label(c, what, x, y + 26 * u, 22 * u, LABEL, Paint.Align.LEFT);
        text.setTextSize(22 * u);
        x += text.measureText(what) + 8 * u;
        for (int i = 0; i < list.length() && x < max - 60 * u; i++) x = chip(c, x, y, list.optString(i), kind, false, u) + 6 * u;
        return x + 14 * u;
    }

    /** An element as a coloured chip; anchored at its right edge (alignRight) or its left. Returns the other edge. */
    private float chip(Canvas c, float x, float y, String s, int kind, boolean alignRight, float u) {
        text.setTypeface(sans);
        text.setTextSize(24 * u);
        s = PanelText.t(s);
        float cw = text.measureText(s) + 28 * u, chh = 36 * u;
        RectF r = alignRight ? new RectF(x - cw, y, x, y + chh) : new RectF(x, y, x + cw, y + chh);
        int[] col = CHIP[kind];
        fill.setShader(null);
        fill.setColor(col[0]);
        c.drawRoundRect(r, chh / 2, chh / 2, fill);
        line.setColor(col[2]); line.setStrokeWidth(1.5f * u);
        c.drawRoundRect(r, chh / 2, chh / 2, line);
        label(c, s, r.centerX(), r.centerY() + 8.5f * u, 24 * u, col[1], Paint.Align.CENTER);
        return alignRight ? r.left : r.right;
    }

    private void drawAbilities(Canvas c, RectF in, float u) {
        JSONArray party = state.optJSONArray("party");
        float y = in.top - scroll, start = y;
        boolean any = false;
        if (party != null) for (int i = 0; i < party.length(); i++) {
            JSONObject m = party.optJSONObject(i);
            if (m == null) continue;
            JSONArray learn = m.optJSONArray("learn");
            text.setTypeface(sansBold);
            String name = clean(m.optString("name"));
            label(c, name, in.left, y + 34 * u, 30 * u, TEXT, Paint.Align.LEFT);
            text.setTextSize(30 * u);
            float nw = text.measureText(name) + 20 * u;
            text.setTypeface(sans);
            label(c, ellipsize(m.optString("gear"), in.width() - nw, 22 * u), in.right, y + 32 * u, 22 * u, LABEL, Paint.Align.RIGHT);
            y += 48 * u;
            if (learn == null || learn.length() == 0) {
                label(c, "The equipment teaches nothing new", in.left, y + 26 * u, 24 * u, LABEL, Paint.Align.LEFT);
                y += 44 * u;
            } else for (int j = 0; j < learn.length(); j++) {
                JSONObject a = learn.optJSONObject(j);
                if (a == null) continue;
                any = true;
                int ap = a.optInt("ap"), max = Math.max(1, a.optInt("max"));
                boolean done = a.optInt("done") == 1 || ap >= max;
                label(c, clean(a.optString("n")), in.left, y + 28 * u, 28 * u, TEXT, Paint.Align.LEFT);
                label(c, done ? "learnt" : PanelText.ap(ap, max), in.right, y + 28 * u, 28 * u, done ? OK : TEXT, Paint.Align.RIGHT);
                bar(c, in.left, y + 40 * u, in.width(), 10 * u, done ? 1 : ap / (double) max, done ? LEARNT : MP);
                y += 62 * u;
            }
            y += 10 * u;
        }
        if (!any && party == null) empty(c, in, "Nothing here yet", u);
        contentH = y - start;
    }

    /** The Auto tab's gold strip: how many things can be missed in this stretch; ▾ opens the list. */
    private void drawMissStrip(Canvas c, RectF r, Missables.Stretch m, float u) {
        boolean hot = pressed != null && pressed.kind == H_MISS;
        fill.setShader(new LinearGradient(r.left, 0, r.right, 0, hot ? 0xFF6A4C10 : 0xFF4A3408, 0xFF2A1E05, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 10 * u, 10 * u, fill);
        fill.setShader(null);
        line.setColor(0xFFD6B050); line.setStrokeWidth(2 * u);
        c.drawRoundRect(r, 10 * u, 10 * u, line);
        text.setTypeface(sansBold);
        String t = PanelText.canMiss(Missables.things(m).length);
        label(c, ellipsize(t, r.width() - 90 * u, 27 * u), r.left + 18 * u, r.centerY() + 10 * u, 27 * u, GOLD, Paint.Align.LEFT);
        label(c, missOpen ? "▴" : "▾", r.right - 22 * u, r.centerY() + 11 * u, 32 * u, GOLD, Paint.Align.RIGHT);
    }

    /** The stretch's list: each thing as a wrapped paragraph with a gold bullet. */
    private void drawMissables(Canvas c, RectF in, Missables.Stretch m, float u) {
        if (m == null) return;
        float y = in.top - scroll, size = 26 * u, lh = 36 * u, bullet = 30 * u;
        text.setTypeface(sans);
        label(c, Missables.heading(m), in.left, y + 30 * u, 24 * u, LABEL, Paint.Align.LEFT);
        y += 52 * u;
        for (String s : Missables.things(m)) {
            java.util.List<String> lines = wrap(s, in.width() - bullet, size);
            fill.setShader(null);
            fill.setColor(GOLD);
            c.drawCircle(in.left + 8 * u, y + lh / 2, 5 * u, fill);
            for (String l : lines) {
                label(c, l, in.left + bullet, y + lh / 2 + 9 * u, size, TEXT, Paint.Align.LEFT);
                y += lh;
            }
            y += 12 * u;
        }
        label(c, "Settings > Second screen turns these off.", in.left, y + 26 * u, 22 * u, LABEL, Paint.Align.LEFT);
        y += 40 * u;
        contentH = y + scroll - in.top;
    }

    /** s broken into lines no wider than maxW at the given size. */
    private java.util.List<String> wrap(String s, float maxW, float size) {
        text.setTextSize(size);
        java.util.List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = cur.length() == 0 ? word : cur + " " + word;
            if (cur.length() > 0 && text.measureText(t) > maxW) { out.add(cur.toString()); cur.setLength(0); cur.append(word); }
            else { cur.setLength(0); cur.append(t); }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private void drawItems(Canvas c, RectF in, float u) {
        JSONArray items = state.optJSONArray("items");
        if (items == null || items.length() == 0) { empty(c, in, "No items", u); return; }
        int cols = narrow() ? 1 : 2;
        float colGap = 24 * u, cw = (in.width() - colGap * (cols - 1)) / cols, rh = 52 * u;
        float start = in.top - scroll;
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            float x = in.left + (i % cols) * (cw + colGap), y = start + (i / cols) * rh;
            if (y + rh < in.top - 4 * u || y > in.bottom + 4 * u) continue;
            Bitmap ic = image(it.optString("icon"));
            float is = 36 * u;
            if (ic != null) c.drawBitmap(ic, null, new RectF(x, y + (rh - is) / 2, x + is, y + (rh + is) / 2), bmpPaint);
            text.setTypeface(sans);
            String n = String.valueOf(it.optInt("c"));
            text.setTextSize(26 * u);
            float nw = text.measureText(n) + 16 * u;
            label(c, ellipsize(clean(it.optString("n")), cw - is - 14 * u - nw, 26 * u), x + is + 12 * u, y + rh / 2 + 9 * u, 26 * u, TEXT, Paint.Align.LEFT);
            label(c, n, x + cw, y + rh / 2 + 9 * u, 26 * u, LABEL, Paint.Align.RIGHT);
            if (i % cols == cols - 1 || i == items.length() - 1) rowLine(c, in, y + rh, u);
        }
        contentH = ((items.length() + cols - 1) / cols) * rh;
    }

    private void drawKeys(Canvas c, RectF in, float u) {
        JSONArray keys = state.optJSONArray("keys");
        if (keys == null || keys.length() == 0) { empty(c, in, "No key items", u); return; }
        float rh = 50 * u, start = in.top - scroll;
        for (int i = 0; i < keys.length(); i++) {
            JSONObject k = keys.optJSONObject(i);
            if (k == null) continue;
            float y = start + i * rh;
            if (y + rh < in.top - 4 * u || y > in.bottom + 4 * u) continue;
            boolean used = k.optInt("used") == 1;
            text.setTypeface(sans);
            label(c, ellipsize(clean(k.optString("n")), in.width() - 120 * u, 27 * u), in.left, y + rh / 2 + 9 * u, 27 * u, used ? LABEL : TEXT, Paint.Align.LEFT);
            if (used) label(c, "used", in.right, y + rh / 2 + 9 * u, 24 * u, LABEL, Paint.Align.RIGHT);
            rowLine(c, in, y + rh, u);
        }
        contentH = keys.length() * rh;
    }

    private void drawExtras(Canvas c, RectF in, float u) {
        float y = in.top;
        // Excalibur II: the game's own rule is reaching the last save point in under 12 hours
        long left = 12 * 3600 - state.optLong("time");
        RectF banner = new RectF(in.left, y, in.right, y + 60 * u);
        fill.setShader(new LinearGradient(banner.left, 0, banner.right, 0, 0xFF4A3408, 0xFF2A1E05, Shader.TileMode.CLAMP));
        c.drawRoundRect(banner, 10 * u, 10 * u, fill);
        fill.setShader(null);
        line.setColor(0xFFD6B050); line.setStrokeWidth(2 * u);
        c.drawRoundRect(banner, 10 * u, 10 * u, line);
        text.setTypeface(sans);
        label(c, "Excalibur II (12 h)", banner.left + 18 * u, banner.centerY() + 10 * u, 28 * u, GOLD, Paint.Align.LEFT);
        label(c, left > 0 ? PanelText.left(String.format(Locale.US, "%d:%02d:%02d", left / 3600, left / 60 % 60, left % 60)) : "time is up",
                banner.right - 18 * u, banner.centerY() + 10 * u, 28 * u, GOLD, Paint.Align.RIGHT);
        y = banner.bottom + 14 * u;

        // the four boosters
        String[] names = { "High speed", "No battles", "Battle assist", "9999 damage" };
        int[] cmds = { CMD_SPEED, CMD_BATTLES, CMD_BPLUS, CMD_DMG };
        int nb = speedOnly ? 1 : 4;     // Speed only: just High speed
        int bcols = narrow() || nb == 1 ? 1 : 2;
        float bw = (in.width() - 12 * u * (bcols - 1)) / bcols, bh = 70 * u;
        for (int i = 0; i < nb; i++) {
            float x = in.left + (i % bcols) * (bw + 12 * u), by = y + (i / bcols) * (bh + 12 * u);
            RectF r = new RectF(x, by, x + bw, by + bh);
            boolean on = isOn(cmds[i]);
            boolean hot = pressed != null && pressed.kind == H_CMD && pressed.arg == cmds[i] && pressed.box.equals(r);
            button(c, r, on, hot, u);
            text.setTypeface(sans);
            String l = PanelText.t(names[i]);
            text.setTextSize(27 * u);
            float lw = text.measureText(l), sw = 60 * u;
            float lx = r.centerX() - (lw + sw) / 2;
            label(c, l, lx, r.centerY() + 10 * u, 27 * u, on ? GOLD : TEXT, Paint.Align.LEFT);
            text.setTypeface(sansBold);
            label(c, on ? "ON" : "OFF", lx + lw + 14 * u, r.centerY() + 9 * u, 22 * u, on ? GOLD : TEXT, Paint.Align.LEFT);
            hits.add(new Hit(r, H_CMD, cmds[i]));
        }
        y += ((nb + bcols - 1) / bcols) * (bh + 12 * u);
        {   // leaving the game by touch (GitHub #123): asks first, as Select + Start does
            RectF r = new RectF(in.left, y, in.right, y + bh);
            button(c, r, false, pressed != null && pressed.kind == H_CMD && pressed.arg == CMD_LEAVE, u);
            text.setTypeface(sansBold);
            label(c, "Leave the game", r.centerX(), r.centerY() + 10 * u, 27 * u, TEXT, Paint.Align.CENTER);
            hits.add(new Hit(r, H_CMD, CMD_LEAVE));
            y = r.bottom + 16 * u;
        }

        // the counters
        JSONObject k = state.optJSONObject("counters");
        if (k == null) return;
        String[][] rows = {
            { "Successful steals", k.has("steals") ? String.valueOf(k.optInt("steals")) : "-" },
            { "Frogs caught", k.has("frogs") ? String.valueOf(k.optInt("frogs")) : "-" },
            { "Dragons slain", k.has("dragons") ? String.valueOf(k.optInt("dragons")) : "-" },
            { "Treasure hunter points", k.has("treasure") ? String.valueOf(k.optInt("treasure")) : "-" },
            { "Chocographs", k.has("chocographs") ? k.optInt("chocographs") + " / 24" : "-" },
            { "Cards (won / lost / draw)", k.has("cardW") ? k.optInt("cardW") + " / " + k.optInt("cardL") + " / " + k.optInt("cardD") : "-" },
        };
        float rh = Math.min(52 * u, (in.bottom - y) / rows.length);
        for (int i = 0; i < rows.length; i++) {
            float ry = y + i * rh;
            text.setTypeface(sans);
            float fs = Math.min(28 * u, rh * 0.6f);   // narrow: less room, smaller rows
            label(c, rows[i][0], in.left, ry + rh / 2 + fs * 0.36f, fs, LABEL, Paint.Align.LEFT);
            label(c, rows[i][1], in.right, ry + rh / 2 + fs * 0.36f, fs, TEXT, Paint.Align.RIGHT);
            if (i < rows.length - 1) rowLine(c, in, ry + rh, u);
        }
    }

    /** The world map (when the game has saved one) with the party's arrow, the chocobo and the airship; in a field the place's name over it. */
    private void drawMap(Canvas c, RectF in, boolean world, String loc, float u) {
        if (!world && area != null) { drawAreaMap(c, in, u); return; }
        String name = state.optString("wmap", "world_map_full_all");
        Bitmap map = image(name);
        if (map != null) {
            float scale = Math.min(in.width() / map.getWidth(), in.height() / map.getHeight());
            float mw = map.getWidth() * scale, mh = map.getHeight() * scale;
            RectF dst = new RectF(in.centerX() - mw / 2, in.centerY() - mh / 2, in.centerX() + mw / 2, in.centerY() + mh / 2);
            // the close-up (FF8Recomp 0.4.23): the map zoomed in around the party and following it;
            // a tap on the map switches to the whole world and back, remembered
            boolean close = world && worldClose && state.has("wx");
            float zt = close ? WORLD_ZOOM : 1f;
            if (Math.abs(wZoom - zt) > 0.01f) { wZoom += (zt - wZoom) * 0.2f; postInvalidateDelayed(16); } else wZoom = zt;
            if (world && wZoom > 1.001f && state.has("wx")) {
                float tx = (float) state.optDouble("wx"), ty = 1f - (float) state.optDouble("wy");
                if (wCX < 0 || Math.abs(tx - wCX) > 0.3f) { wCX = tx; wCY = ty; }   // first time, or a jump across the map
                else if (Math.abs(tx - wCX) + Math.abs(ty - wCY) > 0.0005f) { wCX += (tx - wCX) * 0.25f; wCY += (ty - wCY) * 0.25f; postInvalidateDelayed(33); }
                float zw = mw * wZoom, zh = mh * wZoom;
                float l = in.centerX() - zw * wCX, t = in.centerY() - zh * wCY;
                if (zw >= in.width()) l = Math.min(in.left, Math.max(in.right - zw, l)); else l = in.centerX() - zw / 2;
                if (zh >= in.height()) t = Math.min(in.top, Math.max(in.bottom - zh, t)); else t = in.centerY() - zh / 2;
                // eased from the whole-world rect toward the close-up one as the zoom changes
                float k = (wZoom - 1f) / (WORLD_ZOOM - 1f);
                dst = new RectF(dst.left + (l - dst.left) * k, dst.top + (t - dst.top) * k, 0, 0);
                dst.right = dst.left + zw; dst.bottom = dst.top + zh;
            }
            c.save();
            c.clipRect(in);
            bmpPaint.setAlpha(world ? 255 : 110);
            c.drawBitmap(map, null, dst, bmpPaint);
            bmpPaint.setAlpha(255);
            if (world && state.has("wx")) hits.add(new Hit(new RectF(in), H_WMAP, 0));
            if (world) {
                drawPlaces(c, dst, in, close, u);
                if (state.has("chx")) marker(c, dst, state.optDouble("chx"), state.optDouble("chy"), 0xFFF3D27A, "C", u);
                if (state.has("asx")) marker(c, dst, state.optDouble("asx"), state.optDouble("asy"), 0xFFC8D4F0, "A", u);
                if (state.has("wx")) {
                    float px = dst.left + dst.width() * (float) state.optDouble("wx"), py = dst.top + dst.height() * (1f - (float) state.optDouble("wy"));
                    fill.setShader(null);
                    if (wZoom > 1.001f) {   // close up: a facing cone and a pulsing ring, as on the area map
                        c.save();
                        c.translate(px, py);
                        c.rotate((float) state.optDouble("wrot") + 90f);
                        fill.setShader(new android.graphics.RadialGradient(0, 0, 110 * u, 0x66FFE9A0, 0x00FFE9A0, Shader.TileMode.CLAMP));
                        c.drawArc(new RectF(-110 * u, -110 * u, 110 * u, 110 * u), -28, 56, true, fill);
                        fill.setShader(null);
                        c.restore();
                        float ph = (SystemClock.uptimeMillis() % 1400) / 1400f;
                        line.setColor(alpha(0xFFE05050, 0.8f * (1 - ph))); line.setStrokeWidth(3 * u);
                        c.drawCircle(px, py, (22 + 26 * ph) * u, line);
                        postInvalidateDelayed(33);
                    }
                    fill.setColor(0x66E05050);
                    c.drawCircle(px, py, 26 * u, fill);
                    c.save();
                    c.translate(px, py);
                    c.rotate((float) state.optDouble("wrot") + 90f);
                    Path arrow = new Path();
                    arrow.moveTo(20 * u, 0); arrow.lineTo(-12 * u, -12 * u); arrow.lineTo(-6 * u, 0); arrow.lineTo(-12 * u, 12 * u); arrow.close();
                    fill.setColor(0xFFFFFFFF);
                    c.drawPath(arrow, fill);
                    line.setColor(0xFF201810); line.setStrokeWidth(2.5f * u);
                    c.drawPath(arrow, line);
                    c.restore();
                }
                // the legend
                boolean ch = state.has("chx"), as = state.has("asx");
                if (ch || as) {
                    String l = PanelText.map(ch, as);
                    text.setTypeface(sans);
                    text.setTextSize(22 * u);
                    float lw = text.measureText(l) + 24 * u;
                    RectF lr = new RectF(dst.left + 10 * u, dst.bottom - 46 * u, dst.left + 10 * u + lw, dst.bottom - 10 * u);
                    fill.setShader(null);
                    fill.setColor(0xCC0A1230);
                    c.drawRoundRect(lr, 8 * u, 8 * u, fill);
                    label(c, l, lr.left + 12 * u, lr.centerY() + 8 * u, 22 * u, TEXT, Paint.Align.LEFT);
                }
                if (state.has("wx")) {   // what a tap does
                    String l = PanelText.worldToggle(close);
                    text.setTypeface(sans);
                    text.setTextSize(20 * u);
                    float lw = text.measureText(l) + 24 * u;
                    RectF lr = new RectF(in.right - 10 * u - lw, in.top + 10 * u, in.right - 10 * u, in.top + 44 * u);
                    fill.setShader(null);
                    fill.setColor(0xCC0A1230);
                    c.drawRoundRect(lr, 8 * u, 8 * u, fill);
                    label(c, l, lr.centerX(), lr.centerY() + 7 * u, 20 * u, TEXT, Paint.Align.CENTER);
                }
            }
            c.restore();
        }
        if (!world) {
            text.setTypeface(sansBold);
            String l = loc.isEmpty() ? " " : loc;
            label(c, l, in.centerX(), in.centerY() + 16 * u, fit(l, in.width() - 40 * u, 44 * u), TEXT, Paint.Align.CENTER);
        }
    }

    /** The towns and other places (WorldPlaces): marks, the names of those the game has shown where they fit (close up; whole world: towns),
     *  and the place the story leads to: a yellow arrowhead over it, or at the panel's edge pointing there. */
    private void drawPlaces(Canvas c, RectF dst, RectF in, boolean close, float u) {
        List<WorldPlaces.Place> ps = WorldPlaces.of(state), seen = new ArrayList<>();
        if (ps.isEmpty()) return;
        float r = (close ? 9 : 6) * u, size = (close ? 22 : 18) * u;
        for (WorldPlaces.Place p : ps) {
            p.sx = dst.left + p.fx * dst.width(); p.sy = dst.top + p.fy * dst.height();
            if (in.contains(p.sx, p.sy)) seen.add(p);
        }
        fill.setShader(null);
        for (WorldPlaces.Place p : seen) {
            int col = p.kind == WorldPlaces.TOWN ? 0xFFD8503A : p.kind == WorldPlaces.PLACE ? 0xFFF4E4B8 : 0xFF7AB060;
            float q = p.kind == WorldPlaces.TOWN ? r : p.kind == WorldPlaces.PLACE ? r * 0.8f : r * 0.6f;
            fill.setColor(alpha(0xFF201810, p.found ? 1 : 0.5f)); c.drawCircle(p.sx, p.sy, q + 2.5f * u, fill);
            fill.setColor(alpha(col, p.found ? 1 : 0.45f)); c.drawCircle(p.sx, p.sy, q, fill);
        }
        float[] widths = new float[seen.size()];
        text.setTypeface(sansBold);
        text.setTextSize(size);
        for (int i = 0; i < seen.size(); i++) {
            WorldPlaces.Place p = seen.get(i);
            widths[i] = p.found && !p.name.isEmpty() && (close || p.kind == WorldPlaces.TOWN) ? text.measureText(p.name) : 0;
        }
        List<RectF> busy = new ArrayList<>();
        busy.add(new RectF(in.right - 240 * u, in.top, in.right, in.top + 50 * u));          // the zoom hint
        busy.add(new RectF(in.left, in.bottom - 60 * u, in.left + 420 * u, in.bottom));       // the legend
        float[][] at = WorldPlaces.names(seen, widths, size, r + 3 * u, in, busy);
        for (int i = 0; i < seen.size(); i++) if (at[i] != null) {
            Paint.Align al = at[i][2] == 0 ? Paint.Align.LEFT : at[i][2] == 1 ? Paint.Align.RIGHT : Paint.Align.CENTER;
            float w = widths[i], lx = al == Paint.Align.LEFT ? at[i][0] : al == Paint.Align.RIGHT ? at[i][0] - w : at[i][0] - w / 2;
            fill.setColor(0xB00A1230); c.drawRoundRect(lx - 5 * u, at[i][1] - size * 0.9f, lx + w + 5 * u, at[i][1] + size * 0.3f, 5 * u, 5 * u, fill);
            label(c, seen.get(i).name, at[i][0], at[i][1], size, TEXT, al);
        }
        int next = WorldPlaces.next(state.optInt("sc"));
        for (WorldPlaces.Place p : ps) {
            if (p.index != next) continue;
            float bob = (float) Math.sin(SystemClock.uptimeMillis() / 220.0) * 4 * u, m = 30 * u;
            float ex = Math.max(in.left + m, Math.min(in.right - m, p.sx)), ey = Math.max(in.top + m, Math.min(in.bottom - m, p.sy));
            Path a = new Path();
            if (ex == p.sx && ey == p.sy) { a.moveTo(p.sx, p.sy - r - 4 * u + bob); a.lineTo(p.sx - 11 * u, p.sy - r - 22 * u + bob); a.lineTo(p.sx + 11 * u, p.sy - r - 22 * u + bob); }
            else {
                double an = Math.atan2(p.sy - ey, p.sx - ex);
                float tx = ex + (float) Math.cos(an) * (14 * u + bob), ty = ey + (float) Math.sin(an) * (14 * u + bob);
                a.moveTo(tx, ty); a.lineTo(tx - (float) Math.cos(an - 0.5) * 24 * u, ty - (float) Math.sin(an - 0.5) * 24 * u); a.lineTo(tx - (float) Math.cos(an + 0.5) * 24 * u, ty - (float) Math.sin(an + 0.5) * 24 * u);
            }
            a.close();
            fill.setColor(0xFFFFE85A); c.drawPath(a, fill);
            line.setColor(0xFF281C00); line.setStrokeWidth(2 * u); c.drawPath(a, line);
            postInvalidateDelayed(40);
        }
    }

    // ---- the area map (Core/AreaMap.cs): the field's walkable floor, its exits with where they
    // lead, chests, items and moogles, built on the device from the field the party is in; the
    // player's arrow, a trail, and the other people. Key names shared with FF7/FF8 Recomp and PSXRecomp.
    JSONObject area;
    int areaId = -1;
    String areaKey = "";          // the floor and the ways out: the DS view paints its chart again when it changes
    private int areaRev = -1;
    final Path areaFloor = new Path();
    // levels (FF7Recomp 2.0.62's; Core/AreaMap.cs): the floor in pieces no walk joins; pieces at about the
    // same height make a group. The player's group is drawn as always, the others faint under it.
    final List<Path> groupFloor = new ArrayList<>();
    private final List<Path> groupEdge = new ArrayList<>();
    int[] shapeGroup = new int[0];       // each of the geometry's shapes: its group, -1 none
    float[] groupMid = new float[0];
    private int[] levelGroup = new int[0];
    int meGroup = -1;                    // the player's group (-1: one level, or not known)
    /** Whether group g is above (1) or below (-1) the player's, 0 the same or not known. */
    int way(int g) { return meGroup < 0 || g < 0 || g == meGroup || g >= groupMid.length ? 0 : groupMid[g] > groupMid[meGroup] ? 1 : -1; }
    private final Path areaEdge = new Path();
    private float aMinX, aMaxX, aMinZ, aMaxZ, fMinX, fMaxX, fMinZ, fMaxZ, pX, pZ, pDeg, tPX, tPZ, tPDeg;
    private boolean havePlayer, framed;
    private long areaAt;
    private final float[] trail = new float[96];
    private int trailN, trailHead;
    private long lastTrail;

    private void pollAreaMap() {
        JSONObject m = state.optJSONObject("map");
        int rev = m == null ? 0 : m.optInt("rev");
        if (rev <= 0) { if (area != null && !"field".equals(state.optString("mode"))) { area = null; areaRev = -1; } return; }
        JSONArray p = m.optJSONArray("p");
        int lv = m.optInt("lv", -1);
        meGroup = lv >= 0 && lv < levelGroup.length ? levelGroup[lv] : -1;
        if (p != null && p.length() >= 3) { tPX = p.optInt(0); tPZ = p.optInt(1); tPDeg = p.optInt(2); if (!havePlayer) { pX = tPX; pZ = tPZ; pDeg = tPDeg; } havePlayer = true; }
        else havePlayer = false;
        if (rev == areaRev) return;
        String g = GameActivity.companionMap();
        if (g == null) return;
        try {
            JSONObject geo = new JSONObject(g);
            if (geo.optInt("rev") != rev) return;      // the state's newer: fetch again at the next poll
            areaRev = rev;
            int id = geo.optInt("id");
            area = geo;
            buildArea(geo, id != areaId);
            int plv = m.optInt("lv", -1);                         // the levels are known now
            meGroup = plv >= 0 && plv < levelGroup.length ? levelGroup[plv] : -1;
            JSONArray sh = geo.optJSONArray("s");
            int hash = 7;
            for (int i = 0; sh != null && i < sh.length(); i++) { JSONArray e = sh.optJSONArray(i); if (e != null && (e.optInt(0) == 0 || e.optInt(0) == 4)) hash = hash * 31 + e.toString().hashCode(); }
            areaKey = id + ":" + hash;
            if (id != areaId) { areaId = id; areaAt = SystemClock.uptimeMillis(); trailN = 0; if (p != null) { pX = tPX; pZ = tPZ; pDeg = tPDeg; } }
        } catch (Exception e) { android.util.Log.w("FF9Companion", "area map", e); }
    }

    /** The floor as one path (no seams between its triangles) and its outline (edges only one triangle has). */
    private void buildArea(JSONObject geo, boolean newField) {
        areaFloor.reset(); areaEdge.reset();
        areaFloor.setFillType(Path.FillType.WINDING);
        JSONArray s = geo.optJSONArray("s");
        // levels into groups: height ranges that overlap (with 150 units to spare) are one
        JSONArray lvs = geo.optJSONArray("levels"), lvOf = geo.optJSONArray("lv");
        int nl = lvs == null ? 0 : lvs.length();
        int[] grp = new int[nl];
        float[][] rg = new float[nl][2];
        for (int i = 0; i < nl; i++) { JSONArray q = lvs.optJSONArray(i); rg[i][0] = q == null ? 0 : q.optInt(0); rg[i][1] = q == null ? 0 : q.optInt(1); grp[i] = i; }
        for (boolean changed = true; changed; ) {
            changed = false;
            for (int i = 0; i < nl; i++) for (int j = 0; j < nl; j++)
                if (grp[i] != grp[j] && rg[i][0] - 150 <= rg[j][1] && rg[j][0] - 150 <= rg[i][1]) { int a = Math.min(grp[i], grp[j]); grp[i] = grp[j] = a; changed = true; }
        }
        HashMap<Integer, Integer> num = new HashMap<>();
        for (int i = 0; i < nl; i++) { Integer k = num.get(grp[i]); if (k == null) num.put(grp[i], k = num.size()); grp[i] = k; }
        int ng = Math.max(1, num.size());
        levelGroup = grp;
        float[] lo = new float[ng], hi = new float[ng];
        java.util.Arrays.fill(lo, Float.MAX_VALUE); java.util.Arrays.fill(hi, -Float.MAX_VALUE);
        for (int i = 0; i < nl; i++) { lo[grp[i]] = Math.min(lo[grp[i]], rg[i][0]); hi[grp[i]] = Math.max(hi[grp[i]], rg[i][1]); }
        groupMid = new float[nl > 0 ? ng : 0];
        for (int i = 0; i < groupMid.length; i++) groupMid[i] = (lo[i] + hi[i]) / 2;
        groupFloor.clear(); groupEdge.clear();
        for (int i = 0; i < (nl > 1 ? ng : 0); i++) { Path f = new Path(); f.setFillType(Path.FillType.WINDING); groupFloor.add(f); groupEdge.add(new Path()); }
        int ns = s == null ? 0 : s.length();
        shapeGroup = new int[ns];
        for (int i = 0; i < ns; i++) { int l = lvOf == null ? -1 : lvOf.optInt(i, -1); shapeGroup[i] = nl > 1 && l >= 0 && l < nl ? grp[l] : -1; }
        float x0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, z0 = Float.MAX_VALUE, z1 = -Float.MAX_VALUE;
        HashMap<Long, Integer> edges = new HashMap<>();
        for (int i = 0; s != null && i < s.length(); i++) {
            JSONArray e = s.optJSONArray(i);
            if (e == null) continue;
            int kind = e.optInt(0);
            if (kind == 0) {
                int n = 0; int[] v = new int[16];
                for (int j = 2; j + 1 < e.length() && n < 16 && !(e.opt(j) instanceof String); j += 2) { v[n++] = e.optInt(j); v[n++] = e.optInt(j + 1); }
                if (n < 6) continue;
                // the floor is drawn with z up: (x, -z)
                for (Path f : shapeGroup[i] >= 0 && shapeGroup[i] < groupFloor.size() ? new Path[] { areaFloor, groupFloor.get(shapeGroup[i]) } : new Path[] { areaFloor }) {
                    f.moveTo(v[0], -v[1]);
                    for (int k = 2; k < n; k += 2) f.lineTo(v[k], -v[k + 1]);
                    f.close();
                }
                for (int k = 0; k < n; k += 2) {
                    x0 = Math.min(x0, v[k]); x1 = Math.max(x1, v[k]); z0 = Math.min(z0, v[k + 1]); z1 = Math.max(z1, v[k + 1]);
                    int a = k, b = (k + 2) % n;
                    long ka = ((long) v[a] << 16) ^ (v[a + 1] & 0xFFFFL), kb = ((long) v[b] << 16) ^ (v[b + 1] & 0xFFFFL);
                    long key = Math.min(ka, kb) * 31 + Math.max(ka, kb);
                    Integer c = edges.get(key);
                    edges.put(key, c == null ? 1 : c + 1);
                }
            } else if (kind >= 4) {
                float x = e.optInt(2), z = e.optInt(3), w = e.optInt(4), d = e.optInt(5);
                if (kind > 4) w = d = 0;      // a mark's w is its state
                x0 = Math.min(x0, x); x1 = Math.max(x1, x + w); z0 = Math.min(z0, z); z1 = Math.max(z1, z + d);
            }
        }
        // the outline: a second pass for the edges counted once
        for (int i = 0; s != null && i < s.length(); i++) {
            JSONArray e = s.optJSONArray(i);
            if (e == null || e.optInt(0) != 0) continue;
            int n = 0; int[] v = new int[16];
            for (int j = 2; j + 1 < e.length() && n < 16 && !(e.opt(j) instanceof String); j += 2) { v[n++] = e.optInt(j); v[n++] = e.optInt(j + 1); }
            for (int k = 0; n >= 6 && k < n; k += 2) {
                int a = k, b = (k + 2) % n;
                long ka = ((long) v[a] << 16) ^ (v[a + 1] & 0xFFFFL), kb = ((long) v[b] << 16) ^ (v[b + 1] & 0xFFFFL);
                Integer c = edges.get(Math.min(ka, kb) * 31 + Math.max(ka, kb));
                if (c != null && c == 1) {
                    Path ed = shapeGroup[i] >= 0 && shapeGroup[i] < groupEdge.size() ? groupEdge.get(shapeGroup[i]) : areaEdge;
                    ed.moveTo(v[a], -v[a + 1]); ed.lineTo(v[b], -v[b + 1]);
                }
            }
        }
        if (x0 > x1) { x0 = -500; x1 = 500; z0 = -500; z1 = 500; }
        float padX = Math.max(150, (x1 - x0) * 0.06f), padZ = Math.max(150, (z1 - z0) * 0.06f);
        aMinX = x0 - padX; aMaxX = x1 + padX; aMinZ = z0 - padZ; aMaxZ = z1 + padZ;
        if (newField && !framed) { fMinX = aMinX; fMaxX = aMaxX; fMinZ = aMinZ; fMaxZ = aMaxZ; framed = true; }
    }

    private long areaDrawn;

    private void drawAreaMap(Canvas c, RectF in, float u) {
        long now = SystemClock.uptimeMillis();
        float dt = areaDrawn == 0 ? 0.016f : Math.min(0.1f, (now - areaDrawn) / 1000f);
        areaDrawn = now;
        float T = (now % 100000) / 1000f;
        // eases between fields, and towards the player
        float k = Math.min(1, dt * 4);
        fMinX += (aMinX - fMinX) * k; fMaxX += (aMaxX - fMaxX) * k; fMinZ += (aMinZ - fMinZ) * k; fMaxZ += (aMaxZ - fMaxZ) * k;
        float pk = Math.min(1, dt * 10);
        pX += (tPX - pX) * pk; pZ += (tPZ - pZ) * pk;
        float dd = ((tPDeg - pDeg + 540) % 360) - 180; pDeg = (pDeg + dd * pk + 360) % 360;
        RectF v = new RectF(in.left, in.top + 8 * u, in.right, in.bottom - 8 * u);
        float sc = Math.min(v.width() / Math.max(1, fMaxX - fMinX), v.height() / Math.max(1, fMaxZ - fMinZ));
        final float ox = v.centerX() - (fMinX + fMaxX) / 2 * sc, oz = v.centerY() + (fMinZ + fMaxZ) / 2 * sc;
        float fade = Math.min(1, (now - areaAt) / 400f);
        c.save();
        c.clipRect(v);
        // the floor and its outline
        c.save();
        c.translate(ox, oz); c.scale(sc, sc);
        fill.setShader(null);
        line.setStrokeJoin(Paint.Join.ROUND); line.setStrokeCap(Paint.Cap.ROUND);
        if (groupFloor.isEmpty() || meGroup < 0) {
            fill.setColor(alpha(0xFF3A4A78, 0.75f * fade));
            c.drawPath(areaFloor, fill);
            line.setColor(alpha(0xFFB8C8F0, 0.85f * fade));
            line.setStrokeWidth(2.5f * u / sc);
            c.drawPath(areaEdge, line);
            for (Path e : groupEdge) c.drawPath(e, line);
        } else for (int pass = 0; pass < 2; pass++) for (int g = 0; g < groupFloor.size(); g++) {   // the other levels faint, under yours
            boolean mine = g == meGroup;
            if (mine != (pass == 1)) continue;
            fill.setColor(alpha(mine ? 0xFF3A4A78 : 0xFF2A3350, (mine ? 0.75f : 0.45f) * fade));
            c.drawPath(groupFloor.get(g), fill);
            line.setColor(alpha(0xFFB8C8F0, (mine ? 0.85f : 0.3f) * fade));
            line.setStrokeWidth((mine ? 2.5f : 1.6f) * u / sc);
            c.drawPath(groupEdge.get(g), line);
        }
        c.restore();
        JSONArray s = area.optJSONArray("s");
        // exits: amber gates that breathe, with where they lead (labels kept apart)
        float br = 0.6f + 0.4f * (float) Math.sin(T * 2.5);
        text.setTypeface(sansBold);
        List<RectF> placed = new ArrayList<>();
        for (int i = 0; s != null && i < s.length(); i++) {
            JSONArray e = s.optJSONArray(i);
            if (e == null || e.optInt(0) != 4) continue;
            float x = e.optInt(2), z = e.optInt(3), w = e.optInt(4), d = e.optInt(5);
            RectF b = new RectF(ox + x * sc, oz - (z + d) * sc, ox + (x + w) * sc, oz - z * sc);
            if (b.width() < 16 * u) b.inset((b.width() - 16 * u) / 2, 0);
            if (b.height() < 16 * u) b.inset(0, (b.height() - 16 * u) / 2);
            int way = way(i < shapeGroup.length ? shapeGroup[i] : -1);
            float ef = way != 0 ? fade * 0.45f : fade;
            fill.setColor(alpha(0xFFFFB840, (0.18f + 0.22f * br) * ef));
            c.drawRoundRect(b, 6 * u, 6 * u, fill);
            line.setColor(alpha(0xFFFFC45A, (0.6f + 0.4f * br) * ef)); line.setStrokeWidth(3 * u);
            c.drawRoundRect(b, 6 * u, 6 * u, line);
            String lab = e.length() > 6 ? e.optString(e.length() - 1) : "";
            if (!lab.isEmpty()) {
                lab = (way > 0 ? "▲ " : way < 0 ? "▼ " : "→ ") + lab;
                float ts = 24 * u; text.setTextSize(ts);
                float tw = text.measureText(lab);
                float lx = Math.max(v.left + 6 * u, Math.min(v.right - tw - 6 * u, b.centerX() - tw / 2));
                float ly = Math.max(v.top + ts + 6 * u, Math.min(v.bottom - 10 * u, b.centerY() + ts * 0.35f));
                RectF lr = new RectF(lx - 6 * u, ly - ts, lx + tw + 6 * u, ly + 8 * u);
                for (int tries = 0; tries < 8; tries++) {       // below the label it would cover
                    RectF hit = null;
                    for (RectF o : placed) if (RectF.intersects(o, lr)) { hit = o; break; }
                    if (hit == null) break;
                    lr.offset(0, hit.bottom + 4 * u - lr.top);
                }
                placed.add(lr);
                ly = lr.bottom - 8 * u;
                fill.setColor(alpha(0xFF0A1230, 0.8f * fade));
                c.drawRoundRect(lr, 6 * u, 6 * u, fill);
                label(c, lab, lx, ly, ts, alpha(0xFFFFD68C, fade), Paint.Align.LEFT);
            }
        }
        // items, chests, moogles, hidden finds (a gold dot), other things with a ! or ? (a small pale one)
        for (int i = 0; s != null && i < s.length(); i++) {
            JSONArray e = s.optJSONArray(i);
            if (e == null) continue;
            int kind = e.optInt(0);
            if (kind < 5) continue;
            float X = ox + e.optInt(2) * sc, Y = oz - e.optInt(3) * sc;
            String lab = e.length() > 6 ? e.optString(e.length() - 1) : "";
            if (way(i < shapeGroup.length ? shapeGroup[i] : -1) != 0) c.saveLayerAlpha(null, 100); else c.save();   // on another level: faint
            if (kind == 7) {          // a moogle: white with its red pom-pom
                line.setColor(0xFF201810); line.setStrokeWidth(2.5f * u);
                fill.setColor(0xFFF6F2EA); c.drawCircle(X, Y, 15 * u, fill); c.drawCircle(X, Y, 15 * u, line);
                line.setStrokeWidth(2 * u); c.drawLine(X, Y - 15 * u, X, Y - 24 * u, line);
                fill.setColor(0xFFE0405A); c.drawCircle(X, Y - 28 * u, 7 * u, fill);

            } else if (kind == 8) {
                float ph = 0.5f + 0.5f * (float) Math.sin(T * 3 + i);
                fill.setColor(alpha(GOLD, 0.15f + 0.2f * ph)); c.drawCircle(X, Y, (11 + 5 * ph) * u, fill);
                fill.setColor(GOLD); c.drawCircle(X, Y, 7 * u, fill);
                line.setColor(0xFF201810); line.setStrokeWidth(2 * u); c.drawCircle(X, Y, 7 * u, line);
            } else if (kind == 13) {  // where the story goes on: a yellow marker that bobs (as FF7Recomp's)
                float Yb = Y - (12 + 5 * (float) Math.sin(T * 5)) * u;
                Path mk = new Path();
                mk.moveTo(X - 17 * u, Yb - 24 * u); mk.lineTo(X + 17 * u, Yb - 24 * u); mk.lineTo(X, Yb); mk.close();
                fill.setColor(0xFFFFE85A); c.drawPath(mk, fill);
                line.setColor(0xFF141428); line.setStrokeWidth(3 * u); c.drawPath(mk, line);
            } else if (kind == 9) {
                fill.setColor(0xE6E8EEFF); c.drawCircle(X, Y, 5 * u, fill);
                line.setColor(0xFF1A2038); line.setStrokeWidth(2 * u); c.drawCircle(X, Y, 5 * u, line);
            } else if (kind == 6 && e.optInt(4) == 1) {   // an opened chest: its outline
                line.setColor(0x90C89A60); line.setStrokeWidth(2.5f * u);
                c.drawRoundRect(X - 14 * u, Y - 10 * u, X + 14 * u, Y + 10 * u, 4 * u, 4 * u, line);
                c.drawLine(X - 14 * u, Y - 3 * u, X + 14 * u, Y - 3 * u, line);
            } else if (kind == 6) {   // a chest
                RectF b = new RectF(X - 16 * u, Y - 12 * u, X + 16 * u, Y + 12 * u);
                fill.setColor(0xFFB0702C); c.drawRoundRect(b, 4 * u, 4 * u, fill);
                fill.setColor(GOLD); c.drawRect(b.left, b.top + 8 * u, b.right, b.top + 12 * u, fill); c.drawRect(X - 3 * u, b.top + 6 * u, X + 3 * u, b.top + 16 * u, fill);
                line.setColor(0xFF201810); line.setStrokeWidth(2.5f * u); c.drawRoundRect(b, 4 * u, 4 * u, line);
            } else {                  // something lying in the field: a sparkle
                float ph = 0.75f + 0.25f * (float) Math.sin(T * 4 + i);
                Path d = new Path();
                float r = 13 * u * ph;
                d.moveTo(X, Y - r); d.lineTo(X + r * 0.45f, Y - r * 0.45f); d.lineTo(X + r, Y); d.lineTo(X + r * 0.45f, Y + r * 0.45f);
                d.lineTo(X, Y + r); d.lineTo(X - r * 0.45f, Y + r * 0.45f); d.lineTo(X - r, Y); d.lineTo(X - r * 0.45f, Y - r * 0.45f); d.close();
                fill.setColor(0xFFFFF1A8); c.drawPath(d, fill);
            }
            if (!lab.isEmpty()) {
                float ts = 21 * u; text.setTypeface(sans); text.setTextSize(ts);
                float tw = text.measureText(lab);
                float lx = Math.max(v.left + 4 * u, Math.min(v.right - tw - 4 * u, X - tw / 2)), ly = Y + 40 * u;
                fill.setColor(0xB00A1230); c.drawRoundRect(lx - 5 * u, ly - ts, lx + tw + 5 * u, ly + 7 * u, 6 * u, 6 * u, fill);
                label(c, lab, lx, ly, ts, TEXT, Paint.Align.LEFT);
            }
            c.restore();
        }
        // the other people
        JSONObject m = state.optJSONObject("map");
        JSONArray others = m != null ? m.optJSONArray("a") : null;
        for (int i = 0; others != null && i < others.length(); i++) {
            JSONArray e = others.optJSONArray(i);
            if (e == null) continue;
            float X = ox + e.optInt(0) * sc, Y = oz - e.optInt(1) * sc;
            fill.setColor(0xFF9AA6C8); c.drawCircle(X, Y, 8 * u, fill);
            line.setColor(0xFF1A2038); line.setStrokeWidth(2 * u); c.drawCircle(X, Y, 8 * u, line);
        }
        // the player: a trail, a facing cone, a pulsing ring and an arrow
        if (havePlayer) {
            if (now - lastTrail > 250) {
                lastTrail = now;
                int lastAt = (trailHead + trailN - 1) % 48;
                if (trailN == 0 || Math.hypot(trail[2 * lastAt] - pX, trail[2 * lastAt + 1] - pZ) > 60) {
                    int at = (trailHead + trailN) % 48;
                    trail[2 * at] = pX; trail[2 * at + 1] = pZ;
                    if (trailN < 48) trailN++; else trailHead = (trailHead + 1) % 48;
                }
            }
            for (int i = 0; i < trailN; i++) {
                int at = (trailHead + i) % 48;
                fill.setColor(alpha(GOLD, 0.1f + 0.45f * i / Math.max(1, trailN)));
                c.drawCircle(ox + trail[2 * at] * sc, oz - trail[2 * at + 1] * sc, 4 * u, fill);
            }
            float X = ox + pX * sc, Y = oz - pZ * sc;
            double a = Math.toRadians(pDeg);
            float fx = (float) Math.sin(a), fz = (float) Math.cos(a);      // 0 = +z (up), clockwise
            float cone = 110 * u;
            Path path = new Path();
            path.moveTo(X, Y);
            for (int j = -10; j <= 10; j++) {
                double aa = a + Math.toRadians(j * 3.5);
                path.lineTo(X + (float) Math.sin(aa) * cone, Y - (float) Math.cos(aa) * cone);
            }
            path.close();
            fill.setShader(new android.graphics.RadialGradient(X, Y, cone, alpha(GOLD, 0.45f), 0, Shader.TileMode.CLAMP));
            c.drawPath(path, fill);
            fill.setShader(null);
            float ph = (T * 0.9f) % 1f;
            line.setColor(alpha(GOLD, 1 - ph)); line.setStrokeWidth(3 * u);
            c.drawCircle(X, Y, (14 + 38 * ph) * u, line);
            fill.setColor(0xFFFFFFFF); c.drawCircle(X, Y, 13 * u, fill);
            fill.setColor(0xFFE05050); c.drawCircle(X, Y, 9 * u, fill);
            path.reset();
            path.moveTo(X + fx * 24 * u, Y - fz * 24 * u);
            path.lineTo(X - fz * 8 * u + fx * 10 * u, Y - fx * 8 * u - fz * 10 * u);
            path.lineTo(X + fz * 8 * u + fx * 10 * u, Y + fx * 8 * u - fz * 10 * u);
            path.close();
            fill.setColor(0xFFFFFFFF); c.drawPath(path, fill);
        }
        c.restore();
        // the field's name: slides in when the party enters, then settles small in the corner
        String name = area.optString("name");
        if (!name.isEmpty()) {
            float age = (now - areaAt) / 1000f;
            float big = age < 2.2f ? 1 : Math.max(0, 1 - (age - 2.2f) / 0.5f), slide = Math.min(1, age / 0.35f);
            float ts = (26 + 16 * big) * u;
            text.setTypeface(sansBold); text.setTextSize(ts);
            float tw = text.measureText(name);
            float bx = in.right - tw - 30 * u, by = in.top + 4 * u - (1 - slide) * 30 * u;
            fill.setColor(alpha(0xFF0A1230, 0.8f * slide));
            c.drawRoundRect(bx - 14 * u, by, in.right, by + ts + 20 * u, 12 * u, 12 * u, fill);
            label(c, name, bx, by + ts + 4 * u, ts, alpha(TEXT, slide), Paint.Align.LEFT);
        }
        postInvalidateDelayed(33);       // the gates breathe, the ring pulses, the view eases
    }

    private static int alpha(int color, float a) {
        int al = Math.round(((color >>> 24) & 0xFF) * Math.max(0, Math.min(1, a)));
        return (color & 0x00FFFFFF) | al << 24;
    }

    private void marker(Canvas c, RectF dst, double x, double y, int color, String letter, float u) {
        float px = dst.left + dst.width() * (float) x, py = dst.top + dst.height() * (1f - (float) y);
        fill.setShader(null);
        fill.setColor(color);
        c.drawCircle(px, py, 15 * u, fill);
        line.setColor(0xFF201810); line.setStrokeWidth(2.5f * u);
        c.drawCircle(px, py, 15 * u, line);
        text.setTypeface(sansBold);
        label(c, letter, px, py + 7 * u, 20 * u, 0xFF201810, Paint.Align.CENTER);
    }

    private void empty(Canvas c, RectF in, String s, float u) {
        text.setTypeface(sans);
        label(c, s, in.centerX(), in.centerY(), 28 * u, LABEL, Paint.Align.CENTER);
    }

    /** join, each word in the game's language (statuses). */
    private static String joinT(JSONArray a, String none) {
        if (a == null || a.length() == 0) return PanelText.t(none);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) { if (i > 0) b.append(" · "); b.append(PanelText.t(clean(a.optString(i)))); }
        return b.toString();
    }

    private static String join(JSONArray a, String none) {
        if (a == null || a.length() == 0) return none;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) { if (i > 0) b.append(" · "); b.append(clean(a.optString(i))); }
        return b.toString();
    }

    // ---- pieces

    // the game's window skin, when the game has saved it (Core/Companion.cs: skinBg, skinFrame)
    private Bitmap skinBgOf;
    private android.graphics.BitmapShader skinShader;
    private final android.graphics.Rect src = new android.graphics.Rect();


    /** A window as in the game's menus: its paper texture tiled inside its silver frame (nine-slice:
     *  corners as they are, edges stretched). Without the skin: FF9's stone gradient and cream frame. */
    private void window(Canvas c, RectF r, float u) {
        Bitmap bg = image(state.optString("skinBg")), fr = image(state.optString("skinFrame"));
        if (bg == null || fr == null) {
            float rad = 12 * u;
            fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, new int[] { WIN_A, WIN_B, WIN_C }, new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, rad, rad, fill);
            fill.setShader(null);
            line.setColor(BORDER);
            line.setStrokeWidth(3 * u);
            c.drawRoundRect(r, rad, rad, line);
            line.setColor(INNER);
            line.setStrokeWidth(2 * u);
            c.drawRoundRect(new RectF(r.left + 3.5f * u, r.top + 3.5f * u, r.right - 3.5f * u, r.bottom - 3.5f * u), rad - 3 * u, rad - 3 * u, line);
            return;
        }
        if (skinBgOf != bg) {
            skinBgOf = bg;
            skinShader = new android.graphics.BitmapShader(bg, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        }
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(u * 1.4f, u * 1.4f);
        m.postTranslate(r.left, r.top);
        skinShader.setLocalMatrix(m);
        // opaque: a shader is drawn at the paint's alpha, and fill keeps whatever the last draw set
        // (the dim's, a pressed highlight's), so the skin came out black or grey from frame to
        // frame (GitHub #83)
        fill.setColor(Color.WHITE);
        fill.setShader(skinShader);
        float in = 6 * u;
        c.drawRoundRect(r.left + in, r.top + in, r.right - in, r.bottom - in, 8 * u, 8 * u, fill);
        fill.setShader(null);
        int w = fr.getWidth(), h = fr.getHeight(), k = Math.min(w, h) * 2 / 5;
        float d = Math.min(26 * u, Math.min(r.width(), r.height()) / 2f);
        float[] dx = { r.left, r.left + d, r.right - d, r.right }, dy = { r.top, r.top + d, r.bottom - d, r.bottom };
        int[] sx = { 0, k, w - k, w }, sy = { 0, k, h - k, h };
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            if (i == 1 && j == 1) continue;
            src.set(sx[i], sy[j], sx[i + 1], sy[j + 1]);
            c.drawBitmap(fr, src, new RectF(dx[i], dy[j], dx[i + 1], dy[j + 1]), bmpPaint);
        }
    }

    /** The hide button: a small window with a chevron pointing to the panels' outer edge. */
    /** The button that hides the panels, in the header's first row, and its touch area. */
    private RectF hideButton(Canvas c, RectF row, float u) {
        float hs = Math.min(row.height() - 24 * u, 60 * u);
        float hx = hideAtLeft ? row.left + 14 * u : row.right - 14 * u - hs, hy = row.centerY() - hs / 2;
        RectF hb = new RectF(hx, hy, hx + hs, hy + hs);
        drawHideButton(c, hb, pressed != null && pressed.kind == H_PANELS, u);
        hits.add(new Hit(new RectF(hb.left - 10 * u, row.top, hb.right + 10 * u, row.bottom), H_PANELS, 0));
        return hb;
    }

    private void drawHideButton(Canvas c, RectF b, boolean hot, float u) {
        window(c, b, u);
        if (hot) { fill.setShader(null); fill.setColor(0x55FFFFFF); c.drawRoundRect(b, 10 * u, 10 * u, fill); }
        line.setColor(TEXT);
        line.setStrokeWidth(5 * u);
        line.setStrokeCap(Paint.Cap.ROUND);
        float cx = b.centerX(), cy = b.centerY(), dx = b.width() * 0.13f, dy = b.height() * 0.22f;
        // panels at the game's right hide to the right: the chevron points away from the game
        float tip = hideAtLeft ? cx + dx : cx - dx, back = hideAtLeft ? cx - dx : cx + dx;
        c.drawLine(back, cy - dy, tip, cy, line);
        c.drawLine(tip, cy, back, cy + dy, line);
        line.setStrokeCap(Paint.Cap.BUTT);
    }

    private void tabShape(Canvas c, RectF r, boolean sel, boolean hot, float u) {
        float rad = 10 * u;
        if (sel) {
            fill.setShader(new LinearGradient(0, r.top, 0, r.bottom, GOLD_A, GOLD_B, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, rad, rad, fill);
            fill.setShader(null);
            line.setColor(GOLD_EDGE);
            line.setStrokeWidth(2 * u);
            c.drawRoundRect(r, rad, rad, line);
            return;
        }
        window(c, r, u);
        if (hot) { fill.setShader(null); fill.setColor(0x40F0CF72); c.drawRoundRect(r, rad, rad, fill); }
    }

    private void button(Canvas c, RectF r, boolean on, boolean hot, float u) {
        float rad = 12 * u;
        if (on) {   // a soft gold glow around a lit button
            fill.setShader(null);
            fill.setColor(0x40C99A3A);
            c.drawRoundRect(new RectF(r.left - 5 * u, r.top - 5 * u, r.right + 5 * u, r.bottom + 5 * u), rad + 5 * u, rad + 5 * u, fill);
        }
        window(c, r, u);
        fill.setShader(null);
        if (hot) { fill.setColor(0x40F0CF72); c.drawRoundRect(r, rad, rad, fill); }
        if (on) {
            line.setColor(GOLD_EDGE);
            line.setStrokeWidth(3 * u);
            c.drawRoundRect(r, rad, rad, line);
        }
    }

    /** Small drawn icons for the deck (no emoji: they differ between devices). */
    private void deckIcon(Canvas c, int cmd, float x, float y, int color, float u) {
        fill.setShader(null);
        fill.setColor(color);
        line.setColor(color);
        line.setStrokeWidth(3.5f * u);
        line.setStrokeCap(Paint.Cap.ROUND);
        float s = 14 * u;
        Path p = new Path();
        switch (cmd) {
            case CMD_MENU:
                for (int i = -1; i <= 1; i++) c.drawLine(x - s, y + i * s * 0.7f, x + s, y + i * s * 0.7f, line);
                break;
            case CMD_SAVE:
                c.drawRoundRect(x - s, y - s, x + s, y + s, 3 * u, 3 * u, line);
                c.drawRect(x - s * 0.5f, y - s, x + s * 0.5f, y - s * 0.3f, fill);
                c.drawRect(x - s * 0.6f, y + s * 0.2f, x + s * 0.6f, y + s * 0.8f, fill);
                break;
            case CMD_LOAD:
                p.moveTo(x - s, y - s * 0.8f); p.lineTo(x - s * 0.2f, y - s * 0.8f); p.lineTo(x, y - s * 0.4f); p.lineTo(x + s, y - s * 0.4f);
                p.lineTo(x + s, y + s * 0.9f); p.lineTo(x - s, y + s * 0.9f); p.close();
                c.drawPath(p, line);
                break;
            case CMD_SPEED:
                p.moveTo(x - s, y - s * 0.8f); p.lineTo(x, y); p.lineTo(x - s, y + s * 0.8f); p.close();
                p.moveTo(x, y - s * 0.8f); p.lineTo(x + s, y); p.lineTo(x, y + s * 0.8f); p.close();
                c.drawPath(p, fill);
                break;
            case CMD_BATTLES:
                p.moveTo(x, y - s); p.lineTo(x + s * 0.9f, y - s * 0.6f); p.lineTo(x + s * 0.8f, y + s * 0.2f);
                p.quadTo(x + s * 0.5f, y + s * 0.8f, x, y + s); p.quadTo(x - s * 0.5f, y + s * 0.8f, x - s * 0.8f, y + s * 0.2f);
                p.lineTo(x - s * 0.9f, y - s * 0.6f); p.close();
                c.drawPath(p, line);
                break;
            case CMD_BPLUS:
                c.drawLine(x - s, y, x + s, y, line);
                c.drawLine(x, y - s, x, y + s, line);
                break;
        }
        line.setStrokeCap(Paint.Cap.BUTT);
    }

    private void drawBook(Canvas c, RectF b, boolean hot, float u) {
        fill.setShader(null);
        fill.setColor(hot ? GOLD : 0xFFF4F0E4);
        float mid = b.centerX();
        Path left = new Path(), right = new Path();
        left.moveTo(mid, b.top + 6 * u); left.lineTo(b.left, b.top); left.lineTo(b.left, b.bottom - 4 * u); left.lineTo(mid, b.bottom); left.close();
        right.moveTo(mid, b.top + 6 * u); right.lineTo(b.right, b.top); right.lineTo(b.right, b.bottom - 4 * u); right.lineTo(mid, b.bottom); right.close();
        c.drawPath(left, fill);
        c.drawPath(right, fill);
        line.setColor(0xFF9AA0B4);
        line.setStrokeWidth(2.5f * u);
        for (int i = 1; i <= 3; i++) {
            float yy = b.top + b.height() * i / 4.5f;
            c.drawLine(b.left + 8 * u, yy, mid - 6 * u, yy + 3 * u, line);
            c.drawLine(mid + 6 * u, yy + 3 * u, b.right - 8 * u, yy, line);
        }
    }

    private void rowLine(Canvas c, RectF in, float y, float u) {
        line.setColor(ROW);
        line.setStrokeWidth(1.5f * u);
        c.drawLine(in.left, y, in.right, y, line);
    }

    private void bar(Canvas c, float x, float y, float bw, float bh, double f, int[] col) {
        f = Math.max(0, Math.min(1, f));
        fill.setShader(null);
        fill.setColor(TRACK);
        c.drawRoundRect(x, y, x + bw, y + bh, bh / 2, bh / 2, fill);
        if (f > 0) {
            float xe = x + (float) (bw * f);
            fill.setShader(new LinearGradient(x, 0, x + bw, 0, col[0], col[1], Shader.TileMode.CLAMP));
            c.drawRoundRect(x, y, Math.max(xe, x + bh), y + bh, bh / 2, bh / 2, fill);
            fill.setShader(null);
        }
    }

    private void label(Canvas c, String s, float x, float y, float size, int color, Paint.Align a) {
        s = PanelText.t(s);
        text.setTextSize(size);
        text.setColor(color);
        text.setTextAlign(a);
        text.setShadowLayer(size * 0.06f, size * 0.05f, size * 0.05f, 0xC0000000);
        c.drawText(s, x, y, text);
    }

    private float fit(String s, float maxW, float size) {
        s = PanelText.t(s);
        text.setTextSize(size);
        float tw = text.measureText(s);
        return tw <= maxW ? size : size * maxW / tw;
    }

    private String ellipsize(String s, float maxW, float size) {
        s = PanelText.t(s);
        text.setTextSize(size);
        if (text.measureText(s) <= maxW) return s;
        while (s.length() > 1 && text.measureText(s + "…") > maxW) s = s.substring(0, s.length() - 1);
        return s + "…";
    }

    // ------------------------------------------------------------------ touch

    private Hit hitAt(float x, float y) {
        for (int i = hits.size() - 1; i >= 0; i--) if (hits.get(i).box.contains(x, y)) return hits.get(i);
        return null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = x; downY = y; downScroll = scroll; dragging = false;
                pressed = hitAt(x, y);
                if (pressed != null) Haptics.tap(this, HapticFeedbackConstants.VIRTUAL_KEY);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dragging && slotPick == 0 && panelBox.contains(downX, downY) && Math.abs(y - downY) > 14 * getResources().getDisplayMetrics().density) {
                    dragging = true;
                    pressed = null;
                }
                if (dragging) { scroll = Math.max(0, downScroll - (y - downY)); invalidate(); return true; }
                Hit h = hitAt(x, y);
                if (h != pressed) { pressed = h != null && pressed != null && h.box.equals(pressed.box) ? h : null; invalidate(); }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                Hit h = pressed;
                pressed = null;
                invalidate();
                if (!dragging && h != null && h.box.contains(x, y)) run(h);
                dragging = false;
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = null;
                dragging = false;
                invalidate();
                return true;
        }
        return true;
    }

    private void run(Hit h) {
        switch (h.kind) {
            case H_MORE:
                bmMore = !bmMore;
                foeOpen = -1;
                if (bmMore) tab = TAB_AUTO;
                invalidate();
                return;
            case H_TAB:
                if (h.arg == TAB_AUTO && tab == TAB_AUTO && bmMore && "battle".equals(state.optString("mode"))) { bmMore = false; return; }   // Auto again: the battle on its own
                tab = h.arg;
                prefs.edit().putInt("deck_tab", tab).apply();
                return;
            case H_HIDE:
                partyHidden = !partyHidden;
                prefs.edit().putBoolean("deck_party_hidden", partyHidden).apply();
                return;
            case H_DS:
                ds.touch(h.arg);
                return;
            case H_PANELS:
                if (onHide != null) onHide.run();
                return;
            case H_WMAP:
                worldClose = !worldClose;
                prefs.edit().putBoolean("world_close", worldClose).apply();
                invalidate();
                return;
            case H_MISS:
                missOpen = !missOpen;
                invalidate();
                return;
            case H_FOE:
                foeOpen = h.arg;
                invalidate();
                return;
            case H_SLOT: {
                int which = slotPick;
                slotPick = 0;
                invalidate();
                if (which == CMD_SAVE) GameActivity.keepStateFromPanel(this::note, h.arg);
                else if (which == CMD_LOAD) GameActivity.loadFromPanel(this::note, h.arg);
                return;
            }
            case H_SLOT_CLOSE:
                slotPick = 0;
                invalidate();
                return;
            case H_FOE_CLOSE:
                foeOpen = -1;
                invalidate();
                return;
            case H_BM:
                GameActivity.commandFromPanel(h.arg);
                return;
            case H_BOOK:
                if (GameActivity.hasGuide()) { GameActivity.toggleGuideFromPanel(); return; }   // the player's own page
                refreshGuide();          // installed or removed meanwhile
                if (guideIntent != null) openGuide();
                else GuideInstaller.start(getContext(), getDisplay() != null ? getDisplay().getDisplayId() : -1);
                return;
        }
        int cmd = h.arg;
        switch (cmd) {
            case CMD_MENU: GameActivity.tapFromPanel(GameActivity.Y); return;
            case CMD_LEAVE: GameActivity.leaveFromPanel(); return;
            case CMD_SAVE: openSlotPick(CMD_SAVE); return;
            case CMD_LOAD: openSlotPick(CMD_LOAD); return;
            case CMD_SPEED: note(nextSpeedNote()); break;
            case CMD_BATTLES: note(isOn(cmd) ? "Random battles on" : "No random battles"); break;
            case CMD_BPLUS: note(isOn(cmd) ? "Battle assistance off" : "Battle assistance on"); break;
            case CMD_DMG: note(isOn(cmd) ? "9999 damage off" : "9999 damage on"); break;
        }
        GameActivity.commandFromPanel(cmd);
    }

    // Pixel Guide (a game guide app, as in FF7Recomp): the book opens it here on the bottom
    // screen; when it is not installed the book offers to install it (GuideInstaller).
    static final String GUIDE_PACKAGE = "app.nanostack.pixelguide";
    private android.content.Intent guideIntent;    // null: not installed
    private long guideCheckedAt = -100000;

    private void refreshGuide() {
        guideCheckedAt = SystemClock.uptimeMillis();
        try { guideIntent = getContext().getPackageManager().getLaunchIntentForPackage(GUIDE_PACKAGE); }
        catch (RuntimeException e) { guideIntent = null; }
    }

    /** Started straight from here with no activity of ours on this screen: the Thor gives an app
     *  with an activity on the bottom screen that screen's volume (0 out of the box), which would
     *  mute the game. A guide already running comes back to the front where it was left. */
    private void openGuide() {
        try {
            android.content.Intent i = new android.content.Intent(guideIntent);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION);
            android.app.ActivityOptions o = android.app.ActivityOptions.makeBasic();
            if (getDisplay() != null) o.setLaunchDisplayId(getDisplay().getDisplayId());
            getContext().startActivity(i, o.toBundle());
            GameActivity.guideOpened();
        } catch (RuntimeException e) {
            note("Pixel Guide could not open");
        }
    }

    void note(String s) {
        flash = s;
        flashUntil = SystemClock.uptimeMillis() + 1800;
        invalidate();
    }
}
