package com.ff9recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * An on-screen pad over the game, for devices with one screen and no controller (GameActivity
 * decides when it shows). It feeds the same XInput-style state as a real pad:
 *
 *   D-pad (8-way, left)          face buttons (right): A = confirm (the game's confirm),
 *   L1 / L2 (top left)            B = cancel, Y = menu, X = the fourth button
 *   R1 / R2 (top right)          SELECT / START (bottom middle)
 *
 * Multi-touch: every finger presses what is under it, and a finger can slide from one button to
 * another (the D-pad follows the finger's angle).
 *
 * Settings > On-screen controls (GitHub #28): a size, an opacity and where each of the groups sits
 * (the D-pad, the face buttons, L2/L1/SELECT, R1/R2/START, the sticks), as a layout string
 * (layout()). In edit mode (TouchLayoutActivity) a finger drags a group instead of pressing buttons.
 *
 * Optional (Settings > On-screen controls > Size and layout, "Right stick, L3 and R3", as
 * FF7Recomp's GitHub #62): an analog right stick above the face buttons (Memoria's world map camera
 * with [AnalogControl] RightStickCamera) and L3 / R3 under SELECT / START (Memoria's [Control]
 * L3BindCheat / R3BindCheat, e.g. high speed mode).
 *
 * BOOST (under START, GitHub #44): opens a row of the four boosters at the top of the screen
 * (High speed, No battles, Battle assist, 9999 damage), the ones the AYN Thor's bottom screen has
 * on its Extras page; a tap turns one on or off (GameActivity.commandFromPanel, engine
 * Core/Companion.cs), and BOOST again closes the row. Not sent to the game as a button.
 *
 * The left stick (LX/LY, so a light push walks and a full one runs): in the D-pad's place
 * (GitHub #44) or above it as a group of its own (as FF7Recomp's GitHub #95). Floating sticks (also
 * #95): a stick's ring jumps to where a finger lands anywhere in its area (drawn in edit mode, each
 * area's size set on its own) and goes home when the finger lifts; buttons inside an area still win.
 *
 * MODS (under SELECT, GitHub #92): only there while a mod draws its own windows over the game (OnGUI).
 * It puts the rest of the pad away, so that the mod's buttons under it can be tapped, and back.
 *
 * Any button can be hidden on its own (Settings > On-screen controls > Buttons shown, as FF7Recomp's
 * GitHub #88): a hidden one is neither drawn nor pressed, and the others stay where they are.
 *
 * As FF7Recomp's GitHub #98: each button, the D-pad and each stick can also be moved and sized on
 * its own (the layout's "I:" part), the editor can snap to a grid, the pad can fade out after a
 * while without a touch (setAutoHide), and presses vibrate as Settings > On-screen controls says
 * (Haptics).
 */
final class TouchControls extends View {
    interface Listener { void pad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry); }

    private static final int UP = 0x0001, DOWN = 0x0002, LEFT = 0x0004, RIGHT = 0x0008;
    private static final int START = 0x0010, SELECT = 0x0020, L1 = 0x0100, R1 = 0x0200;
    private static final int CIRCLE = 0x2000, CROSS = 0x1000, SQUARE = 0x4000, TRIANGLE = 0x8000;
    private static final int L3 = 0x0040, R3 = 0x0080;
    private static final int L2 = 1 << 20, R2 = 1 << 21;    // triggers: sent as analog values
    private static final int BOOST = 1 << 22;                 // the boosters' row (not a pad button)
    private static final int MODS = 1 << 23;                  // puts the pad away (not a pad button)

    private static final class Btn {
        final int bit; final String label; String hint; final boolean round;
        final RectF r = new RectF();
        boolean hidden;   // Buttons shown
        String hotkey;    // Settings > Hotkeys: the hotkey this button does instead (GitHub #82), or null
        Btn(int bit, String label, String hint, boolean round) { this.bit = bit; this.label = label; this.hint = hint; this.round = round; }
    }

    // face buttons laid out as an Android pad: A bottom, B right, X left, Y top
    private final Btn a = new Btn(CROSS, "A", "OK", true), b = new Btn(CIRCLE, "B", "Back", true),   // XInput A confirms, B cancels (GitHub #82)
            x = new Btn(SQUARE, "X", "", true), y = new Btn(TRIANGLE, "Y", "Menu", true),
            l1 = new Btn(L1, "L1", "", false), l2 = new Btn(L2, "L2", "", false),
            r1 = new Btn(R1, "R1", "", false), r2 = new Btn(R2, "R2", "", false),
            select = new Btn(SELECT, "SELECT", "", false), start = new Btn(START, "START", "", false),
            l3 = new Btn(L3, "L3", "", false), r3 = new Btn(R3, "R3", "", false),
            boost = new Btn(BOOST, "BOOST", "", false), mods = new Btn(MODS, "MODS", "", false);
    private final Btn[] base = { a, b, x, y, l1, l2, r1, r2, select, start, boost, mods },
            withExtra = { a, b, x, y, l1, l2, r1, r2, select, start, l3, r3, boost, mods };

    // the boosters' row (BOOST): CompanionView's commands and the state keys that say they are on
    private static final String[] BOOST_NAMES = { "High speed", "No battles", "Battle assist", "9999 damage" };
    private static final int[] BOOST_CMDS = { 1, 4, 5, 6 };
    private static final String[] BOOST_KEYS = { "speed", "noenc", "bplus", "dmg" };
    private final RectF[] boostRects = { new RectF(), new RectF(), new RectF(), new RectF() };
    private boolean boostOpen;
    private final Runnable boostRefresh = new Runnable() {
        @Override public void run() { if (boostOpen) { invalidate(); postDelayed(this, 500); } }
    };
    private Btn[] buttons = base;

    // Buttons shown: what each entry of the list is called in the "touch_hidden" setting (the hidden
    // ones, separated by commas) and on the screen
    static final String[] NAMES = { "DPAD", "A", "B", "X", "Y", "L1", "L2", "R1", "R2", "SELECT", "START", "BOOST", "MODS", "L3", "R3", "STICK" };
    static final String[] TITLES = { "D-pad or left stick", "A (OK)", "B (Back)", "X", "Y (Menu)", "L1", "L2", "R1", "R2", "SELECT", "START",
            "BOOST", "MODS (with a mod that has its own windows)", "L3", "R3", "Right stick" };
    /** How many of them there are without the right stick, L3 and R3. */
    static final int NAMES_BASE = 13;
    private boolean padHidden, stickHidden;

    static java.util.Set<String> hiddenSet(String hidden) {
        java.util.Set<String> s = new java.util.LinkedHashSet<>();
        if (hidden != null) for (String n : hidden.split(",")) if (!n.trim().isEmpty()) s.add(n.trim());
        return s;
    }

    /** What the D-pad looks like ("touch_dpad", as FF7Recomp's GitHub #147); it is pressed the same way in each. */
    static final String[] PAD_STYLES = { "Ring", "Cross", "Four buttons" };
    private int padStyle;
    void setPadStyle(int style) { padStyle = style; invalidate(); }

    /** Hides these buttons ("touch_hidden"). */
    void setHidden(String hidden) {
        java.util.Set<String> s = hiddenSet(hidden);
        padHidden = s.contains("DPAD");
        stickHidden = s.contains("STICK");
        for (Btn btn : withExtra) btn.hidden = s.contains(btn.label);
        if (stickHidden) rStick.release();
        if (padHidden && leftMode == LEFT_IN_PAD) lStick.release();
        if (boost.hidden) { boostOpen = false; removeCallbacks(boostRefresh); }
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
    }

    // ---- MODS (GitHub #92): while a mod has an overlay; away: only this button is left of the pad
    private boolean modsThere, away;

    /** A mod that draws over the game is there (GameActivity asks the engine). */
    void setMods(boolean on) {
        if (on == modsThere) return;
        modsThere = on;
        away = false;
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
    }

    /** Neither drawn nor pressed. */
    private boolean gone(Btn btn) { return btn.hidden || (btn == mods ? !editing && !modsThere : away); }

    /** A touch here is an on-screen button's and not the mod's overlay's. Without MODS on the pad both get it: there
     *  would be no other way to reach what is under a button. */
    boolean keeps(float px, float py) {
        if (gone(mods) || shownMul <= 0f) return false;
        if (buttonAt(px, py) != 0 || inBoosters(px, py)) return true;
        Stick st = stickAt(px, py);
        return st != null && (!floating || st.pointer >= 0);
    }

    // ---- Settings > Hotkeys on the touch pad (GitHub #82): a hotkey given a button (its Android key
    // code) is done by the on-screen button of that name too, and the game doesn't get that button.
    interface HotkeyListener { void hotkey(int which, boolean down); }
    private HotkeyListener hotkeyListener;
    private int[] hotkeyCodes = new int[0];
    private int hotkeyBits, hotkeyHeld;

    /** The Android key code each on-screen button stands for (0: none, as the D-pad, A and B). */
    private static int keyCode(int bit) {
        switch (bit) {
            case L1: return android.view.KeyEvent.KEYCODE_BUTTON_L1;
            case R1: return android.view.KeyEvent.KEYCODE_BUTTON_R1;
            case L2: return android.view.KeyEvent.KEYCODE_BUTTON_L2;
            case R2: return android.view.KeyEvent.KEYCODE_BUTTON_R2;
            case L3: return android.view.KeyEvent.KEYCODE_BUTTON_THUMBL;
            case R3: return android.view.KeyEvent.KEYCODE_BUTTON_THUMBR;
            case SQUARE: return android.view.KeyEvent.KEYCODE_BUTTON_X;
            case TRIANGLE: return android.view.KeyEvent.KEYCODE_BUTTON_Y;
            case SELECT: return android.view.KeyEvent.KEYCODE_BUTTON_SELECT;
            case START: return android.view.KeyEvent.KEYCODE_BUTTON_START;
        }
        return 0;
    }

    /** The hotkeys' key codes (GameActivity.HOTKEYS order, 0 = none) and their short names. */
    void setHotkeys(int[] codes, String[] names, HotkeyListener l) {
        hotkeyListener = l;
        hotkeyCodes = codes.clone();
        hotkeyBits = 0;
        for (Btn btn : withExtra) {
            btn.hotkey = null;
            int code = keyCode(btn.bit);
            for (int i = 0; code != 0 && i < hotkeyCodes.length; i++)
                if (hotkeyCodes[i] == code) { btn.hotkey = names[i]; hotkeyBits |= btn.bit; }
        }
        invalidate();
    }

    private int hotkeyOf(int bit) {
        int code = keyCode(bit);
        for (int i = 0; code != 0 && i < hotkeyCodes.length; i++) if (hotkeyCodes[i] == code) return i;
        return -1;
    }

    /** Swap confirm and cancel (GitHub #82): A and B's OK and Back follow what they do. */
    void setSwap(boolean on) { a.hint = on ? "Back" : "OK"; b.hint = on ? "OK" : "Back"; invalidate(); }

    /** Settings > Game > Speed only (GitHub #82): BOOST is just the Speed button. */
    private boolean speedOnly;
    void setSpeedOnly(boolean on) { speedOnly = on; boostOpen = false; removeCallbacks(boostRefresh); invalidate(); }

    private boolean speedOn() {
        String js = GameActivity.companionState();
        if (js == null) return false;
        try { return new org.json.JSONObject(js).optInt("speed") == 1; } catch (Exception e) { return false; }
    }

    /** A button, a stick or an open booster is there. */
    boolean takes(float px, float py) { return hit(px, py) != 0 || stickAt(px, py) != null || inBoosters(px, py); }

    /** An analog stick: its ring, the finger that holds it and where the knob is (-1..1). Floating:
     *  the ring's centre moves to where the finger lands in its area and comes home when it lifts. */
    private static final class Stick {
        final String label;
        float homeX, homeY, x, y, r;
        int pointer = -1;
        float knobX, knobY;
        float area = 1f;   // the floating area's size, 1 = the default
        Stick(String label) { this.label = label; }
        void release() { pointer = -1; knobX = knobY = 0; x = homeX; y = homeY; }
    }
    /** The left stick: off, in the D-pad's place (GitHub #44), or above the D-pad (as FF7Recomp's #95). */
    static final int LEFT_OFF = 0, LEFT_IN_PAD = 1, LEFT_ABOVE = 2;
    private boolean extra, floating;
    private int leftMode;
    private final Stick rStick = new Stick("R"), lStick = new Stick("L");

    private final Listener listener;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float padX, padY, padR, unit;
    private int state;

    // the groups that move together
    static final int G_PAD = 0, G_FACE = 1, G_LEFT = 2, G_RIGHT = 3, G_STICK = 4, G_LSTICK = 5, GROUPS = 6;
    private float scale = 1f;
    private final float[] groupOff = new float[2 * GROUPS];   // each group's offset, as fractions of the width / height
    private boolean editing;
    private int dragGroup = -1;
    private float dragX, dragY;
    private Runnable onEdited;

    /** Shows the right stick, L3 and R3. */
    void setExtra(boolean on) {
        extra = on;
        buttons = on ? withExtra : base;
        if (!on) rStick.release();
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
    }
    boolean extra() { return extra; }

    /** The left stick: LEFT_OFF, LEFT_IN_PAD or LEFT_ABOVE. */
    void setLeftMode(int mode) {
        leftMode = mode == LEFT_IN_PAD || mode == LEFT_ABOVE ? mode : LEFT_OFF;
        lStick.release();
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
    }
    int leftMode() { return leftMode; }

    /** The launcher's left stick setting: "touch_lstick" 0/1/2, or the older "touch_left_stick" (#44). */
    static int leftMode(android.content.SharedPreferences p) {
        if (p.contains("touch_lstick")) return p.getInt("touch_lstick", LEFT_OFF);
        return p.getBoolean("touch_left_stick", false) ? LEFT_IN_PAD : LEFT_OFF;
    }

    /** Floating sticks, and each stick's area size (1 = the default; 0.5 to 2). */
    void setFloating(boolean on, float leftArea, float rightArea) {
        floating = on;
        lStick.area = Math.max(0.5f, Math.min(4f, leftArea));    // to 400% (as FF7Recomp's #99)
        rStick.area = Math.max(0.5f, Math.min(4f, rightArea));
        lStick.release();
        rStick.release();
        invalidate();
    }
    boolean floating() { return floating; }

    /** "scale;opacity;padX,padY;faceX,faceY;leftX,leftY;rightX,rightY;stickX,stickY;lstickX,lstickY[;I:NAME=dx,dy,size|...]"
     *  (Settings > On-screen controls). */
    void setLayout(String layout) {
        java.util.Arrays.fill(groupOff, 0f);
        items.clear();
        scale = 1f;
        float alpha = 1f;
        if (layout != null && !layout.isEmpty()) {
            try {
                String[] p = layout.split(";");
                scale = Math.max(0.5f, Math.min(2f, Float.parseFloat(p[0])));
                alpha = Math.max(0.15f, Math.min(1f, Float.parseFloat(p[1])));
                for (int g = 0; g < GROUPS && 2 + g < p.length && !p[2 + g].startsWith("I:"); g++) {
                    String[] xy = p[2 + g].split(",");
                    groupOff[2 * g] = Float.parseFloat(xy[0]);
                    groupOff[2 * g + 1] = Float.parseFloat(xy[1]);
                }
                // each button's own move and size: "I:NAME=dx,dy,size|NAME=..."
                for (String part : p) {
                    if (!part.startsWith("I:")) continue;
                    for (String it : part.substring(2).split("\\|")) {
                        int eq = it.indexOf('=');
                        if (eq <= 0) continue;
                        String[] v = it.substring(eq + 1).split(",");
                        if (v.length < 3) continue;
                        items.put(it.substring(0, eq), new float[] { Float.parseFloat(v[0]), Float.parseFloat(v[1]),
                                Math.max(0.5f, Math.min(2f, Float.parseFloat(v[2]))) });
                    }
                }
            } catch (RuntimeException ignored) { }   // a damaged setting: the default layout
        }
        setAlpha(alpha);
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
    }

    String layout() {
        StringBuilder b = new StringBuilder();
        b.append(String.format(java.util.Locale.ROOT, "%.2f;%.2f", scale, getAlpha()));
        for (int g = 0; g < GROUPS; g++) b.append(String.format(java.util.Locale.ROOT, ";%.4f,%.4f", groupOff[2 * g], groupOff[2 * g + 1]));
        StringBuilder it = new StringBuilder();
        for (java.util.Map.Entry<String, float[]> en : items.entrySet()) {
            float[] v = en.getValue();
            if (v[0] == 0 && v[1] == 0 && v[2] == 1f) continue;
            it.append(it.length() > 0 ? "|" : "").append(en.getKey())
              .append(String.format(java.util.Locale.ROOT, "=%.4f,%.4f,%.2f", v[0], v[1], v[2]));
        }
        if (it.length() > 0) b.append(";I:").append(it);
        return b.toString();
    }

    // ---- One by one (as FF7Recomp's GitHub #98): every button, the D-pad and each stick can also be
    // moved and sized on its own, on top of its group's place and the overall size. Kept in the
    // layout string's "I:" part, by the names of Buttons shown (NAMES) plus "LSTICK" for the left
    // stick above the D-pad.
    private final java.util.Map<String, float[]> items = new java.util.LinkedHashMap<>();   // dx, dy (fractions), size
    private boolean single;            // edit mode drags single buttons
    private String selected;           // the one last touched in that mode
    private java.util.function.BiConsumer<String, Float> onSelect;
    private int grid;                  // snap grid: cells across the screen's shorter side, 0 = off

    void setSingle(boolean on, java.util.function.BiConsumer<String, Float> selectListener) {
        single = on;
        onSelect = selectListener;
        if (!on) selected = null;
        invalidate();
    }

    /** The picked button's title, or null. */
    String selectedTitle() {
        if (selected == null) return null;
        if (selected.equals("LSTICK")) return "Left stick";
        if (selected.equals("DPAD") && leftMode == LEFT_IN_PAD) return "Left stick";
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(selected)) return TITLES[i];
        return selected;
    }

    void setSelectedSize(float s) {
        if (selected == null) return;
        float[] v = items.computeIfAbsent(selected, k -> new float[] { 0, 0, 1f });
        v[2] = Math.max(0.5f, Math.min(2f, s));
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
    }

    /** Puts the picked button back in its group's place, at the group's size. */
    void resetSelected() {
        if (selected == null) return;
        items.remove(selected);
        if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); }
        if (onSelect != null) onSelect.accept(selected, 1f);
    }

    void setGrid(int cells) { grid = Math.max(0, cells); invalidate(); }

    private float gridStep() {
        int w = getWidth(), h = getHeight();
        return grid > 0 && w > 0 && h > 0 ? Math.min(w, h) / (float) grid : 0;
    }

    private Btn btnNamed(String name) {
        for (Btn btn : withExtra) if (btn.label.equals(name)) return btn;
        return null;
    }

    private boolean itemShown(String name) {
        if (name.equals("DPAD")) return !padHidden;
        if (name.equals("STICK")) return stick();
        if (name.equals("LSTICK")) return leftMode == LEFT_ABOVE;
        Btn btn = btnNamed(name);
        if (btn == null || gone(btn)) return false;
        for (Btn s : buttons) if (s == btn) return true;
        return false;
    }

    /** Where a single item is on the screen; null when it is not shown. */
    private RectF itemBounds(String name) {
        if (!itemShown(name)) return null;
        if (name.equals("DPAD")) return new RectF(padX - padR, padY - padR, padX + padR, padY + padR);
        if (name.equals("STICK") || name.equals("LSTICK")) {
            Stick st = name.equals("STICK") ? rStick : lStick;
            return new RectF(st.homeX - st.r, st.homeY - st.r, st.homeX + st.r, st.homeY + st.r);
        }
        return new RectF(btnNamed(name).r);
    }

    private void moveItem(String name, float dx, float dy) {
        if (name.equals("DPAD")) { padX += dx; padY += dy; return; }
        if (name.equals("STICK") || name.equals("LSTICK")) {
            Stick st = name.equals("STICK") ? rStick : lStick;
            st.homeX += dx; st.homeY += dy;
            return;
        }
        Btn btn = btnNamed(name);
        if (btn != null) btn.r.offset(dx, dy);
    }

    /**
     * GitHub #88, as FF7Recomp's #99: what one unit of a group's or button's offset is in pixels.
     * Offsets are fractions of the window the layout was made in (Size and layout, full screen).
     * Beside the panels (Side by side) the pad covers only the smaller picture, whose width shrinks
     * more than its height, while the buttons' sizes follow the shorter side: offsets taken from the
     * picture's own width and height pulled a layout made one button at a time apart. They shrink
     * by the buttons' factor instead, so the layout keeps its shape.
     * GitHub #96: the same for the pad under the picture held upright (Portrait). The editor is
     * landscape only, so a layout's offsets are fractions of the screen held sideways; taken from
     * the upright pad's own width (half as wide) they pulled apart what was moved across, e.g. L1
     * put under L2 stood halfway. Now they are fractions of that sideways screen at the buttons' size.
     */
    private float offW = 1, offH = 1;
    private void offsetScale(int w, int h) {
        offW = w; offH = h;
        View content = getRootView() != null ? getRootView().findViewById(android.R.id.content) : null;
        if (content == null) return;
        int rw = content.getWidth(), rh = content.getHeight();
        if (w <= 0 || h <= 0 || rw <= 0 || rh <= 0) return;
        float lw = Math.max(rw, rh), lh = Math.min(rw, rh);   // the screen held sideways, as the editor has it
        if (w == lw && h == lh) return;                       // the whole screen, sideways: as made
        float k = Math.min(w, h) / lh;                        // the buttons follow the shorter side (place())
        offW = lw * k;
        offH = lh * k;
    }

    /** place(): each item's own move and size, after the groups, kept on the screen. */
    private void placeItems(int w, int h) {
        for (java.util.Map.Entry<String, float[]> en : items.entrySet()) {
            String name = en.getKey();
            float[] v = en.getValue();
            if (name.equals("DPAD")) padR *= v[2];
            else if (name.equals("STICK") || name.equals("LSTICK")) (name.equals("STICK") ? rStick : lStick).r *= v[2];
            else {
                Btn btn = btnNamed(name);
                if (btn == null) continue;
                float cx = btn.r.centerX(), cy = btn.r.centerY(), hw = btn.r.width() / 2 * v[2], hh = btn.r.height() / 2 * v[2];
                btn.r.set(cx - hw, cy - hh, cx + hw, cy + hh);
            }
            moveItem(name, v[0] * offW, v[1] * offH);
            RectF r = itemBounds(name);
            if (r == null) continue;
            float dx = r.left < 0 ? -r.left : r.right > w ? w - r.right : 0;
            float dy = r.top < 0 ? -r.top : r.bottom > h ? h - r.bottom : 0;
            if (dx != 0 || dy != 0) {
                moveItem(name, dx, dy);
                if (editing) { v[0] += dx / offW; v[1] += dy / offH; }   // in a game the panels come and go: the layout stays as saved
            }
        }
    }

    /** The item a finger at (px, py) picks in "one by one" mode. */
    private String itemAt(float px, float py) {
        for (String name : new String[] { "LSTICK", "STICK", "DPAD" }) {
            RectF r = itemBounds(name);
            if (r != null && Math.hypot(px - r.centerX(), py - r.centerY()) < r.width() / 2 * 1.1f) return name;
        }
        String best = null;
        float bestD = Float.MAX_VALUE;
        for (Btn btn : buttons) {
            if (gone(btn)) continue;
            RectF r = new RectF(btn.r);
            r.inset(-unit * 0.2f, -unit * 0.2f);
            if (!r.contains(px, py)) continue;
            float d = (float) Math.hypot(px - r.centerX(), py - r.centerY());
            if (d < bestD) { bestD = d; best = btn.label; }
        }
        return best;
    }

    void setScale(float s) { scale = s; if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); } }
    float scale() { return scale; }
    void resetPositions() { java.util.Arrays.fill(groupOff, 0f); items.clear(); if (getWidth() > 0) { place(getWidth(), getHeight()); invalidate(); } }

    /** Edit mode: fingers drag the groups; edited runs after each drag. */
    void setEditing(boolean on, Runnable edited) { editing = on; onEdited = edited; scheduleHide(); invalidate(); }

    TouchControls(Context c, Listener l) {
        super(c);
        listener = l;
        line.setStyle(Paint.Style.STROKE);
        line.setColor(0x80FFFFFF);
        fill.setStyle(Paint.Style.FILL);
        text.setColor(0xB0FFFFFF);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        small.setColor(0x90FFFFFF);
        small.setTextAlign(Paint.Align.CENTER);
        setHapticFeedbackEnabled(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) { place(w, h); }

    private void place(int w, int h) {
        unit = Math.min(w, h) / 8f * scale;
        line.setStrokeWidth(Math.max(2f, unit * 0.04f));
        text.setTextSize(unit * 0.38f);
        small.setTextSize(unit * 0.24f);
        // D-pad, bottom left, close to the corner
        padR = unit * 1.25f;
        padX = unit * 0.3f + padR;
        padY = h - unit * 0.3f - padR;
        // face buttons, bottom right
        float br = unit * 0.5f, off = unit * 0.85f;
        float fx = w - unit * 0.3f - off - br, fy = h - unit * 0.3f - off - br;
        circle(a, fx, fy + off, br);
        circle(b, fx + off, fy, br);
        circle(x, fx - off, fy, br);
        circle(y, fx, fy - off, br);
        // shoulders, top corners, side by side (L2 L1 ... R1 R2)
        float sw = unit * 1.4f, sh = unit * 0.6f, m = unit * 0.25f, g = unit * 0.15f;
        l2.r.set(m, m, m + sw, m + sh);
        l1.r.set(m + sw + g, m, m + 2 * sw + g, m + sh);
        r2.r.set(w - m - sw, m, w - m, m + sh);
        r1.r.set(w - m - 2 * sw - g, m, w - m - sw - g, m + sh);
        // select / start, below the shoulders at the sides
        float pw = unit * 1.4f, ph = unit * 0.5f, py = m + sh + unit * 0.25f;
        select.r.set(m, py, m + pw, py + ph);
        start.r.set(w - m - pw, py, w - m, py + ph);
        // L3 / R3 under SELECT / START, in their groups
        float py3 = py + ph + unit * 0.2f;
        l3.r.set(m, py3, m + pw, py3 + ph);
        r3.r.set(w - m - pw, py3, w - m, py3 + ph);
        // BOOST under START (under R3 with the extras)
        float pyb = (extra ? py3 : py) + ph + unit * 0.2f;
        boost.r.set(w - m - pw, pyb, w - m, pyb + ph);
        mods.r.set(m, pyb, m + pw, pyb + ph);       // and MODS under SELECT (L3)
        boostTop = m;
        boostLow = py;
        // the right stick, above the face buttons
        rStick.r = unit * 0.85f;
        rStick.homeX = fx;
        rStick.homeY = fy - off - br - unit * 0.35f - rStick.r;
        // the left stick above the D-pad (in the D-pad's place it follows the pad, below)
        lStick.r = unit * 0.85f;
        lStick.homeX = padX;
        lStick.homeY = padY - padR - unit * 0.35f - lStick.r;
        // each group moved by its offset, then kept on the screen (a bigger size can push it off)
        offsetScale(w, h);
        for (int gi = 0; gi < GROUPS; gi++) {
            shift(gi, groupOff[2 * gi] * offW, groupOff[2 * gi + 1] * offH);
            RectF r = bounds(gi);
            if (r == null) continue;
            float dx = r.left < 0 ? -r.left : r.right > w ? w - r.right : 0;
            float dy = r.top < 0 ? -r.top : r.bottom > h ? h - r.bottom : 0;
            if (dx != 0 || dy != 0) {
                shift(gi, dx, dy);
                if (editing) {
                    groupOff[2 * gi] += dx / offW;
                    groupOff[2 * gi + 1] += dy / offH;
                }
            }
        }
        placeItems(w, h);
        // MODS doesn't count in its group's bounds, so it is kept on the screen here
        mods.r.offset(mods.r.left < 0 ? -mods.r.left : Math.min(0, w - mods.r.right), mods.r.top < 0 ? -mods.r.top : Math.min(0, h - mods.r.bottom));
        if (leftMode == LEFT_IN_PAD) { lStick.homeX = padX; lStick.homeY = padY; lStick.r = padR; }
        for (Stick st : new Stick[] { lStick, rStick }) if (st.pointer < 0) { st.x = st.homeX; st.y = st.homeY; }
        placeBoosters(w);
    }

    private float boostTop, boostLow;

    /** The boosters: at the top between the shoulders if they fit, else lower down (BoostLayout, GitHub #64). */
    private void placeBoosters(int w) {
        float nameW = 0;
        for (String n : BOOST_NAMES) nameW = Math.max(nameW, small.measureText(n));
        java.util.ArrayList<float[]> shown = new java.util.ArrayList<>();
        for (Btn btn : buttons) if (!gone(btn)) shown.add(new float[] { btn.r.left, btn.r.top, btn.r.right, btn.r.bottom });
        float[][] at = BoostLayout.place(w, unit, nameW, boostTop, boostLow, shown.toArray(new float[0][]));
        for (int i = 0; i < 4; i++) boostRects[i].set(at[i][0], at[i][1], at[i][2], at[i][3]);
    }

    private boolean stick() { return extra && !stickHidden; }
    private boolean shown(Stick st) {
        if (away) return false;
        if (st == rStick) return stick();
        return leftMode == LEFT_ABOVE || (leftMode == LEFT_IN_PAD && !padHidden);
    }

    /** A floating stick's area: around its home, kept on the screen. */
    private RectF area(Stick st) {
        float hw = st.r * 2.2f * st.area, hh = st.r * 1.8f * st.area;
        RectF a = new RectF(st.homeX - hw, st.homeY - hh, st.homeX + hw, st.homeY + hh);
        if (!a.intersect(0, 0, getWidth(), getHeight())) a.setEmpty();
        return a;
    }

    private Btn[] members(int g) {
        switch (g) {
            case G_FACE: return new Btn[] { a, b, x, y };
            case G_LEFT: return extra ? new Btn[] { l2, l1, select, l3, mods } : new Btn[] { l2, l1, select, mods };
            case G_RIGHT: return extra ? new Btn[] { r1, r2, start, r3, boost } : new Btn[] { r1, r2, start, boost };
            default: return new Btn[0];
        }
    }

    private void shift(int g, float dx, float dy) {
        if (g == G_PAD) { padX += dx; padY += dy; return; }
        if (g == G_STICK || g == G_LSTICK) {
            Stick st = g == G_STICK ? rStick : lStick;
            st.homeX += dx; st.homeY += dy;
            return;
        }
        for (Btn btn : members(g)) btn.r.offset(dx, dy);
    }

    /** Where a group's shown buttons are; null when all of them are hidden. */
    private RectF bounds(int g) {
        if (g == G_PAD) return padHidden ? null : new RectF(padX - padR, padY - padR, padX + padR, padY + padR);
        if (g == G_STICK) return !stick() ? null : new RectF(rStick.homeX - rStick.r, rStick.homeY - rStick.r, rStick.homeX + rStick.r, rStick.homeY + rStick.r);
        if (g == G_LSTICK) return leftMode != LEFT_ABOVE ? null : new RectF(lStick.homeX - lStick.r, lStick.homeY - lStick.r, lStick.homeX + lStick.r, lStick.homeY + lStick.r);
        RectF r = null;
        for (Btn btn : members(g)) { if (btn.hidden || btn == mods) continue; if (r == null) r = new RectF(btn.r); else r.union(btn.r); }
        return r;
    }

    private static void circle(Btn btn, float cx, float cy, float r) { btn.r.set(cx - r, cy - r, cx + r, cy + r); }

    @Override
    protected void onDraw(Canvas c) {
        if (!editing && shownMul <= 0f) return;            // hidden after a while
        if (!editing && shownMul < 1f) {
            int save = c.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(255 * shownMul));
            drawPad(c);
            c.restoreToCount(save);
            return;
        }
        drawPad(c);
    }

    private void drawPad(Canvas c) {
        if (editing) {
            // the snap grid
            float step = gridStep();
            if (step > 0) {
                line.setColor(0x26FFFFFF);
                float sw = line.getStrokeWidth();
                line.setStrokeWidth(1f);
                for (float gx = step; gx < getWidth(); gx += step) c.drawLine(gx, 0, gx, getHeight(), line);
                for (float gy = step; gy < getHeight(); gy += step) c.drawLine(0, gy, getWidth(), gy, line);
                line.setStrokeWidth(sw);
                line.setColor(0x80FFFFFF);
            }
            // the button picked in "one by one" mode
            RectF sel = selected != null ? itemBounds(selected) : null;
            if (sel != null) {
                sel.inset(-unit * 0.12f, -unit * 0.12f);
                fill.setColor(0x704FC3F7);
                c.drawRoundRect(sel, unit * 0.2f, unit * 0.2f, fill);
            }
            // floating sticks' areas
            if (floating) for (Stick st : new Stick[] { lStick, rStick }) {
                if (!shown(st)) continue;
                RectF ar = area(st);
                fill.setColor(0x1A4FC3F7);
                c.drawRoundRect(ar, unit * 0.2f, unit * 0.2f, fill);
                line.setColor(0x804FC3F7);
                c.drawRoundRect(ar, unit * 0.2f, unit * 0.2f, line);
                line.setColor(0x80FFFFFF);
            }
            for (int g = 0; g < GROUPS && !single; g++) {
                RectF r = bounds(g);
                if (r == null) continue;
                r.inset(-unit * 0.15f, -unit * 0.15f);
                fill.setColor(g == dragGroup ? 0x60FFD54F : 0x30FFD54F);
                c.drawRoundRect(r, unit * 0.2f, unit * 0.2f, fill);
            }
        }
        // D-pad: four arrows on a ring, a cross or a button each; the pressed directions light up (in the left stick's
        // place mode the stick is drawn instead, below)
        if (!away && !padHidden && leftMode != LEFT_IN_PAD) {
            if (padStyle == 1) drawCross(c);
            else if (padStyle == 2) {
                drawPadButton(c, 0, -1, UP);
                drawPadButton(c, 0, 1, DOWN);
                drawPadButton(c, -1, 0, LEFT);
                drawPadButton(c, 1, 0, RIGHT);
            } else {
                fill.setColor(0x26FFFFFF);
                c.drawCircle(padX, padY, padR, fill);
                c.drawCircle(padX, padY, padR, line);
            }
            drawArrow(c, 0, -1, UP);
            drawArrow(c, 0, 1, DOWN);
            drawArrow(c, -1, 0, LEFT);
            drawArrow(c, 1, 0, RIGHT);
        }
        for (Stick st : new Stick[] { lStick, rStick }) {
            if (!shown(st)) continue;
            // floating (as FF7Recomp's #99): no stick until a finger holds it (the editor still shows it)
            if (floating && !editing && st.pointer < 0) continue;
            // a stick: a ring and a knob that follows the finger
            fill.setColor(0x26FFFFFF);
            c.drawCircle(st.x, st.y, st.r, fill);
            c.drawCircle(st.x, st.y, st.r, line);
            float kr = st.r * 0.45f, kx = st.x + st.knobX * (st.r - kr), ky = st.y + st.knobY * (st.r - kr);
            fill.setColor(st.pointer >= 0 ? 0x90FFFFFF : 0x50FFFFFF);
            c.drawCircle(kx, ky, kr, fill);
            c.drawCircle(kx, ky, kr, line);
            c.drawText(st.label, kx, ky - (text.descent() + text.ascent()) / 2, text);
        }
        if (boostOpen) drawBoosters(c);
        for (Btn btn : buttons) {
            if (gone(btn)) continue;
            boolean on = (state & btn.bit) != 0 || (btn == boost && (speedOnly ? speedOn() : boostOpen)) || (btn == mods && away);
            fill.setColor(on ? 0x90FFFFFF : 0x26FFFFFF);
            float cy = btn.r.centerY() - (text.descent() + text.ascent()) / 2;
            if (btn.round) {
                c.drawOval(btn.r, fill);
                c.drawOval(btn.r, line);
                String hint = btn.hotkey != null ? btn.hotkey : btn.hint;
                if (!hint.isEmpty()) {
                    c.drawText(btn.label, btn.r.centerX(), cy - unit * 0.08f, text);
                    c.drawText(hint, btn.r.centerX(), cy + unit * 0.24f, small);
                } else {
                    c.drawText(btn.label, btn.r.centerX(), cy, text);
                }
            } else {
                float rr = btn.r.height() / 2;
                c.drawRoundRect(btn.r, rr, rr, fill);
                c.drawRoundRect(btn.r, rr, rr, line);
                String name = btn == boost && speedOnly ? "SPEED" : btn.label;
                if (btn.hotkey != null) {   // the hotkey it does, under its name
                    c.drawText(name, btn.r.centerX(), btn.r.centerY() - unit * 0.03f, small);
                    c.drawText(btn.hotkey, btn.r.centerX(), btn.r.centerY() + unit * 0.21f, small);
                } else {
                    Paint p = name.length() > 2 ? small : text;
                    c.drawText(name, btn.r.centerX(), btn.r.centerY() - (p.descent() + p.ascent()) / 2, p);
                }
            }
        }
    }

    /** The boosters' row, each with ON or OFF from the game's state. */
    private void drawBoosters(Canvas c) {
        org.json.JSONObject st = null;
        String js = GameActivity.companionState();
        if (js != null) try { st = new org.json.JSONObject(js); } catch (Exception ignored) { }
        for (int i = 0; i < 4; i++) {
            RectF r = boostRects[i];
            boolean on = st != null && st.optInt(BOOST_KEYS[i]) == 1;
            fill.setColor(on ? 0xB0C89B28 : 0x80000000);
            float rr = r.height() / 2;
            c.drawRoundRect(r, rr, rr, fill);
            c.drawRoundRect(r, rr, rr, line);
            c.drawText(BOOST_NAMES[i], r.centerX(), r.centerY() - unit * 0.04f, small);
            c.drawText(on ? "ON" : "OFF", r.centerX(), r.centerY() + unit * 0.24f, small);
        }
    }

    /** A finger came down at (px, py): BOOST opens or closes the row, a booster in it is turned on or off. */
    private boolean boostTap(float px, float py) {
        if (boostOpen) {
            for (int i = 0; i < 4; i++) {
                RectF r = boostRects[i];
                if (r.contains(px, py)) {
                    GameActivity.commandFromPanel(BOOST_CMDS[i]);
                    Haptics.tap(this, HapticFeedbackConstants.KEYBOARD_TAP);
                    removeCallbacks(boostRefresh);
                    postDelayed(boostRefresh, 150);
                    return true;
                }
            }
        }
        if (hit(px, py) == MODS) {
            away = !away;
            if (away) { boostOpen = false; removeCallbacks(boostRefresh); lStick.release(); rStick.release(); }
            Haptics.tap(this, HapticFeedbackConstants.KEYBOARD_TAP);
            invalidate();
            return true;
        }
        if (hit(px, py) == BOOST && speedOnly) {
            GameActivity.commandFromPanel(1);    // High speed on or off, as the panels' Speed
            Haptics.tap(this, HapticFeedbackConstants.KEYBOARD_TAP);
            postDelayed(this::invalidate, 150);
            postDelayed(this::invalidate, 600);
            return true;
        }
        if (hit(px, py) == BOOST) {
            boostOpen = !boostOpen;
            Haptics.tap(this, HapticFeedbackConstants.KEYBOARD_TAP);
            removeCallbacks(boostRefresh);
            if (boostOpen) post(boostRefresh);
            invalidate();
            return true;
        }
        return false;
    }

    private boolean inBoosters(float px, float py) {
        if (!boostOpen) return false;
        for (RectF r : boostRects) if (r.contains(px, py)) return true;
        return false;
    }

    /** The D-pad as a cross (as FF7Recomp's #147): one outline, a circle in the middle, pressed arms lighter. */
    private void drawCross(Canvas c) {
        float arm = padR * 0.34f, rr = padR * 0.14f;
        android.graphics.Path p = new android.graphics.Path(), q = new android.graphics.Path();
        p.addRoundRect(padX - arm, padY - padR, padX + arm, padY + padR, rr, rr, android.graphics.Path.Direction.CW);
        q.addRoundRect(padX - padR, padY - arm, padX + padR, padY + arm, rr, rr, android.graphics.Path.Direction.CW);
        p.op(q, android.graphics.Path.Op.UNION);
        fill.setColor(0x26FFFFFF);
        c.drawPath(p, fill);
        int save = c.save();
        c.clipPath(p);
        fill.setColor(0x50FFFFFF);
        if ((state & UP) != 0) c.drawRect(padX - arm, padY - padR, padX + arm, padY - arm, fill);
        if ((state & DOWN) != 0) c.drawRect(padX - arm, padY + arm, padX + arm, padY + padR, fill);
        if ((state & LEFT) != 0) c.drawRect(padX - padR, padY - arm, padX - arm, padY + arm, fill);
        if ((state & RIGHT) != 0) c.drawRect(padX + arm, padY - arm, padX + padR, padY + arm, fill);
        c.restoreToCount(save);
        c.drawPath(p, line);
        c.drawCircle(padX, padY, padR * 0.17f, line);
    }

    /** One of the D-pad's four buttons (as FF7Recomp's #147). */
    private void drawPadButton(Canvas c, int dx, int dy, int bit) {
        float cx = padX + dx * padR * 0.66f, cy = padY + dy * padR * 0.66f, s = padR * 0.32f, rr = padR * 0.12f;
        RectF r = new RectF(cx - s, cy - s, cx + s, cy + s);
        fill.setColor((state & bit) != 0 ? 0x60FFFFFF : 0x26FFFFFF);
        c.drawRoundRect(r, rr, rr, fill);
        c.drawRoundRect(r, rr, rr, line);
    }

    private void drawArrow(Canvas c, int dx, int dy, int bit) {
        float at = padR * (padStyle == 0 ? 0.6f : 0.66f);
        float cx = padX + dx * at, cy = padY + dy * at, s = padR * (padStyle == 0 ? 0.22f : 0.17f);
        android.graphics.Path p = new android.graphics.Path();
        // a triangle pointing (dx, dy)
        p.moveTo(cx + dx * s, cy + dy * s);
        p.lineTo(cx - dx * s + dy * s, cy - dy * s + dx * s);
        p.lineTo(cx - dx * s - dy * s, cy - dy * s - dx * s);
        p.close();
        fill.setColor((state & bit) != 0 ? 0xE0FFFFFF : 0x80FFFFFF);
        c.drawPath(p, fill);
    }

    // ---- Hide after a while (as FF7Recomp's GitHub #98): with no finger on the pad for that long it
    // fades out, for a clean view of a movie or a screenshot; any touch brings it back (and still
    // presses what it lands on).
    private long hideMs;
    private float shownMul = 1f;
    private android.animation.ValueAnimator fade;
    private final Runnable fadeOut = () -> {
        if (state != 0 || lStick.pointer >= 0 || rStick.pointer >= 0 || boostOpen) { scheduleHide(); return; }
        animateShown(0f, 600);
    };

    /** Seconds without a touch before the pad fades out; 0 = never. */
    void setAutoHide(int seconds) {
        hideMs = Math.max(0, seconds) * 1000L;
        animateShown(1f, 0);
        scheduleHide();
    }

    private void scheduleHide() {
        removeCallbacks(fadeOut);
        if (hideMs > 0 && !editing) postDelayed(fadeOut, hideMs);
    }

    private void animateShown(float to, long ms) {
        if (fade != null) fade.cancel();
        fade = null;
        if (ms <= 0 || shownMul == to) { shownMul = to; invalidate(); return; }
        fade = android.animation.ValueAnimator.ofFloat(shownMul, to);
        fade.setDuration(ms);
        fade.addUpdateListener(an -> { shownMul = (float) an.getAnimatedValue(); invalidate(); });
        fade.start();
    }

    @Override
    protected void onAttachedToWindow() { super.onAttachedToWindow(); scheduleHide(); }

    @Override
    protected void onDetachedFromWindow() { removeCallbacks(fadeOut); if (fade != null) fade.cancel(); super.onDetachedFromWindow(); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (editing) return drag(e);
        int act = e.getActionMasked();
        if (hideMs > 0) {
            // a touch while hidden: back at once
            if (shownMul < 1f && act == MotionEvent.ACTION_DOWN) animateShown(1f, 0);
            scheduleHide();
        }
        int s = 0;
        int lifted = -1;
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP) lifted = e.getActionIndex();
        float oldLx = lStick.knobX, oldLy = lStick.knobY, oldRx = rStick.knobX, oldRy = rStick.knobY;
        boolean grabbed = false, wasHeld = lStick.pointer >= 0 || rStick.pointer >= 0;
        if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
            int i = e.getActionIndex();
            boostTap(e.getX(i), e.getY(i));
        }
        // a stick: a finger that lands on it (floating: in its area) holds it until it lifts,
        // wherever it slides
        if (act == MotionEvent.ACTION_CANCEL) { lStick.release(); rStick.release(); }
        else {
            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
                int i = e.getActionIndex();
                Stick st = inBoosters(e.getX(i), e.getY(i)) ? null : stickAt(e.getX(i), e.getY(i));
                if (st != null && st.pointer < 0) {
                    st.pointer = e.getPointerId(i);
                    if (floating) { st.x = e.getX(i); st.y = e.getY(i); }
                    grabbed = true;
                }
            }
            for (Stick st : new Stick[] { lStick, rStick }) {
                if (!shown(st)) { if (st.pointer >= 0) st.release(); continue; }
                if (lifted >= 0 && e.getPointerId(lifted) == st.pointer) st.release();
                int si = st.pointer >= 0 ? e.findPointerIndex(st.pointer) : -1;
                if (si >= 0) {
                    float dx = (e.getX(si) - st.x) / (st.r * 0.8f), dy = (e.getY(si) - st.y) / (st.r * 0.8f);
                    float d = (float) Math.hypot(dx, dy);
                    if (d > 1f) { dx /= d; dy /= d; }
                    st.knobX = dx; st.knobY = dy;
                } else if (st.pointer >= 0) st.release();
            }
        }
        if (act != MotionEvent.ACTION_CANCEL) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                int id = e.getPointerId(i);
                if (i == lifted || id == lStick.pointer || id == rStick.pointer) continue;
                if (inBoosters(e.getX(i), e.getY(i))) continue;
                s |= hit(e.getX(i), e.getY(i));
            }
        }
        boolean held = lStick.pointer >= 0 || rStick.pointer >= 0;
        boolean stickMoved = lStick.knobX != oldLx || lStick.knobY != oldLy || rStick.knobX != oldRx || rStick.knobY != oldRy;
        // hotkeys' buttons: the hotkey, not the game (GitHub #82)
        int hk = s & hotkeyBits;
        if (hk != hotkeyHeld && hotkeyListener != null) {
            for (Btn btn : withExtra) {
                if (((hk ^ hotkeyHeld) & btn.bit) == 0) continue;
                int which = hotkeyOf(btn.bit);
                if (which >= 0) hotkeyListener.hotkey(which, (hk & btn.bit) != 0);
            }
        }
        hotkeyHeld = hk;
        int g = s & ~hotkeyBits;
        if (s != state || stickMoved || grabbed || held != wasHeld) {
            if ((s & ~state & ~BOOST & ~MODS) != 0 || grabbed) Haptics.tap(this, HapticFeedbackConstants.KEYBOARD_TAP);
            state = s;
            // XInput: Y points up, the screen's down
            listener.pad(g & 0xFFFF, (g & L2) != 0 ? 255 : 0, (g & R2) != 0 ? 255 : 0,
                         Math.round(lStick.knobX * 32767f), Math.round(-lStick.knobY * 32767f),
                         Math.round(rStick.knobX * 32767f), Math.round(-rStick.knobY * 32767f));
            invalidate();
        }
        return true;
    }

    /** Edit mode: the first finger drags the group (or, one by one, the button) it lands on. */
    private boolean drag(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                dragGroup = -1;
                dragItem = null;
                if (single) {
                    dragItem = itemAt(e.getX(), e.getY());
                    if (dragItem != null) {
                        selected = dragItem;
                        float[] v = items.computeIfAbsent(dragItem, k -> new float[] { 0, 0, 1f });
                        rawX = v[0]; rawY = v[1];
                        if (onSelect != null) onSelect.accept(dragItem, v[2]);
                    }
                } else {
                    for (int g = 0; g < GROUPS; g++) {
                        RectF r = bounds(g);
                        if (r == null) continue;
                        r.inset(-unit * 0.3f, -unit * 0.3f);
                        if (r.contains(e.getX(), e.getY())) { dragGroup = g; break; }
                    }
                    if (dragGroup >= 0) { rawX = groupOff[2 * dragGroup]; rawY = groupOff[2 * dragGroup + 1]; }
                }
                dragX = e.getX(); dragY = e.getY();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragGroup >= 0 || dragItem != null) {
                    int w = getWidth(), h = getHeight();
                    rawX += (e.getX() - dragX) / w;
                    rawY += (e.getY() - dragY) / h;
                    dragX = e.getX(); dragY = e.getY();
                    float[] off = dragItem != null ? items.get(dragItem) : groupOff;
                    int i = dragItem != null ? 0 : 2 * dragGroup;
                    off[i] = rawX; off[i + 1] = rawY;
                    place(w, h);
                    // snap grid: the centre goes to the nearest grid point
                    float step = gridStep();
                    RectF r = step > 0 ? (dragItem != null ? itemBounds(dragItem) : bounds(dragGroup)) : null;
                    if (r != null) {
                        off[i] += (Math.round(r.centerX() / step) * step - r.centerX()) / w;
                        off[i + 1] += (Math.round(r.centerY() / step) * step - r.centerY()) / h;
                        place(w, h);
                    }
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if ((dragGroup >= 0 || dragItem != null) && onEdited != null) onEdited.run();
                dragGroup = -1;
                dragItem = null;
                invalidate();
                return true;
        }
        return true;
    }

    private String dragItem;
    private float rawX, rawY;

    /** The stick a finger landing at (px, py) takes, if any: on its ring, or (floating) anywhere
     *  in its area that is not a button. */
    private Stick stickAt(float px, float py) {
        for (Stick st : new Stick[] { lStick, rStick }) {
            float grab = st == lStick && leftMode == LEFT_IN_PAD ? 1.35f : 1.2f;
            if (shown(st) && Math.hypot(px - st.homeX, py - st.homeY) < st.r * grab) return st;
        }
        if (!floating || buttonAt(px, py) != 0) return null;
        for (Stick st : new Stick[] { lStick, rStick })
            if (shown(st) && area(st).contains(px, py)) return st;
        return null;
    }

    /** What a finger at (px, py) presses. */
    private int hit(float px, float py) {
        if (stickAt(px, py) != null) return 0;
        return buttonAt(px, py);
    }

    private int buttonAt(float px, float py) {
        float dx = px - padX, dy = py - padY;
        float d = (float) Math.hypot(dx, dy);
        if (!away && !padHidden && leftMode != LEFT_IN_PAD && d < padR * 1.35f) {
            if (d < padR * 0.2f) return 0;                       // dead centre
            double ang = Math.toDegrees(Math.atan2(dy, dx));     // 0 = right, 90 = down
            int bits = 0;
            if (ang > -67.5 && ang < 67.5) bits |= RIGHT;
            if (ang > 22.5 && ang < 157.5) bits |= DOWN;
            if (ang > 112.5 || ang < -112.5) bits |= LEFT;
            if (ang > -157.5 && ang < -22.5) bits |= UP;
            return bits;
        }
        Btn best = null;
        float bestD = Float.MAX_VALUE;
        for (Btn btn : buttons) {
            if (gone(btn)) continue;
            RectF r = btn.r;
            float grow = btn.round ? unit * 0.25f : unit * 0.15f;  // a little forgiveness around each
            if (px < r.left - grow || px > r.right + grow || py < r.top - grow || py > r.bottom + grow) continue;
            float dd = (float) Math.hypot(px - r.centerX(), py - r.centerY());
            if (dd < bestD) { bestD = dd; best = btn; }
        }
        return best != null ? best.bit : 0;
    }
}
