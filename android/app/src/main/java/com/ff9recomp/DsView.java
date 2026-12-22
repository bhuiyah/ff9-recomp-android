package com.ff9recomp;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.DiscretePathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The second screen as a DS version of FF9 might have had it (Settings > Screens > Second screen
 * look: DS view), beside the panels of CompanionView, whose data, touch commands and D-pad steering
 * it uses. One big thing at a time, drawn with the game's own art, saved from the player's copy
 * (Core/Companion.cs DsArt; none ships with the app):
 *  - walking: the area as land on the world map's parchment, its ways out, what can be missed here
 *    in red ink under the place's name, the small world map's dagger for the player, and the party;
 *  - battle: whose turn it is (glowing in Trance), the command window, and what each enemy is weak to
 *    and still has to steal; the HP stays on the main screen (BattleHud);
 *  - the world map: the painting, close up or whole;
 *  - the help moogle opens everything else, the moogles' book the guide.
 * Not the same thing on both screens: with the game's menu open the party leaves this one.
 *
 * Drawn on 1240 x 1080 (the AYN Thor's lower screen), scaled to fit.
 */
final class DsView {
    static final int W = 1240, H = 1080;
    private static final int CREAM = 0xFFF0EEE4, GREY = 0xFFB0B4BA, TEAL = 0xFF96D6D6, GOLD = 0xFFF6D66E, INK = 0xFF3A1E0E, HALO = 0xFFECCE96,
            RED_INK = 0xFF861A0C, PINK = 0xFFFF78BE, DARK = 0xFF101012, OFF = 0x80C0C8DC, KO = 0xFFF07060;
    /** CompanionView.H_DS: a page, 100 + a member, 200 the world map's zoom. */
    private static final int HOME = 0, ABIL = 1, ITEMS = 2, KEYS = 3, WORLD = 4, MISS = 5, RECORDS = 6, MORE = 7, MEMBER = 100, ZOOM = 200;
    private static final int BOTTOM = 830;       // the party's strip starts here

    private final CompanionView v;
    private Canvas c;
    private float k, ox, oy;
    private JSONObject s;
    private int page = HOME, who;
    private boolean battleBefore;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), ink = new Paint(Paint.ANTI_ALIAS_FLAG),
            pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final HashMap<String, Shader> tiles = new HashMap<>();
    private final HashMap<String, Bitmap> trimmed = new HashMap<>();

    DsView(CompanionView view) {
        v = view;
        line.setStyle(Paint.Style.STROKE);
    }

    /** Wide enough for this view. */
    static boolean fits(int w, int h) { return h > 0 && w >= h * 0.95f; }

    // ------------------------------------------------------------------ the pieces

    private Bitmap art(String name) { return v.image("ui_" + name); }

    private void put(Bitmap b, float x, float y, float w, float h) { if (b != null) c.drawBitmap(b, null, new RectF(x, y, x + w, y + h), pic); }

    /** A picture h tall at x, y; returns its width. */
    private float tall(Bitmap b, float x, float y, float h) {
        if (b == null) return h;
        float w = h * b.getWidth() / b.getHeight();
        put(b, x, y, w, h);
        return w;
    }

    private float wide(String t, float size) { ink.setTypeface(v.typeface()); ink.setTextSize(size); return ink.measureText(t); }

    private void text(String t, float x, float y, float size, int colour, Paint.Align a) {
        ink.setTypeface(v.typeface()); ink.setTextSize(size); ink.setTextAlign(a); ink.setColor(colour); ink.setStyle(Paint.Style.FILL);
        ink.setShadowLayer(1.5f, 3, 3, DARK);
        c.drawText(t, x, y, ink);
        ink.clearShadowLayer();
    }
    private void left(String t, float x, float y, float size, int colour) { text(t, x, y, size, colour, Paint.Align.LEFT); }
    private void right(String t, float x, float y, float size, int colour) { text(t, x, y, size, colour, Paint.Align.RIGHT); }
    private void centre(String t, float x, float y, float size, int colour) { text(t, x, y, size, colour, Paint.Align.CENTER); }

    /** Ink with a rim, for words on a map. */
    private void inked(String t, float x, float y, float size, int colour, int rim, Paint.Align a) {
        ink.setTypeface(v.typeface()); ink.setTextSize(size); ink.setTextAlign(a);
        ink.setStyle(Paint.Style.STROKE); ink.setStrokeJoin(Paint.Join.ROUND); ink.setStrokeWidth(size * 0.24f); ink.setColor(rim);
        c.drawText(t, x, y, ink);
        ink.setStyle(Paint.Style.FILL); ink.setColor(colour);
        c.drawText(t, x, y, ink);
    }

    private String cut(String t, float max, float size) {
        if (wide(t, size) <= max) return t;
        while (t.length() > 1 && wide(t + "…", size) > max) t = t.substring(0, t.length() - 1);
        return t.trim() + "…";
    }
    /** A size at which it fits, not under 26; then it is to be cut. */
    private float fit(String t, float max, float size) { float w = wide(t, size); return w <= max ? size : Math.max(26, size * max / w); }

    /** The game's nine-piece frame: corners `border` of the picture wide, drawn as if the whole picture were `size` across. */
    private void nine(Bitmap b, float x, float y, float w, float h, float border, float size) {
        if (b == null) return;
        int bw = b.getWidth(), bh = b.getHeight(), bx = Math.round(bw * border), by = Math.round(bh * border);
        float d = size * border;
        int[] sx = { 0, bx, bw - bx, bw }, sy = { 0, by, bh - by, bh };
        float[] dx = { x, x + d, x + w - d, x + w }, dy = { y, y + d, y + h - d, y + h };
        Rect a = new Rect();
        RectF r = new RectF();
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            if (i == 1 && j == 1) continue;
            a.set(sx[i], sy[j], sx[i + 1], sy[j + 1]);
            r.set(dx[i], dy[j], dx[i + 1], dy[j + 1]);
            c.drawBitmap(b, a, r, pic);
        }
    }

    /** fill painted with one of the game's textures, or with a plain colour until it is there. */
    private void texture(String name, int plain) {
        Shader t = tiles.get(name);
        if (t == null) {
            Bitmap b = art(name);
            if (b != null) { t = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT); tiles.put(name, t); }
        }
        fill.setColor(t == null ? plain : 0xFFFFFFFF);
        fill.setShader(t);
    }
    private void plain(int colour) { fill.setShader(null); fill.setColor(colour); }

    /** The game's window, grey stone or the battle's blue, in its silver frame; small: a button's. */
    private void window(float x, float y, float w, float h, boolean blue, boolean small) {
        float p = small ? 7 : 10, r = small ? 11 : 16;
        texture(blue ? "Blue_dialog_bg" : "Gray_dialog_bg", blue ? 0xFF24387C : 0xFF4C5050);
        c.drawRoundRect(x + p, y + p, x + w - p, y + h - p, r, r, fill);
        fill.setShader(null);
        nine(art(blue ? "Blue_dialog_frame_info" : "Gray_dialog_frame_info"), x, y, w, h, 40 / 109f, small ? 54 : 74);
    }

    private void glowIf(boolean hot, float x, float y, float w, float h) {
        if (!hot) return;
        plain(0x40FFFFFF);
        c.drawRoundRect(x + 8, y + 8, x + w - 8, y + h - 8, 12, 12, fill);
    }

    private void hand(float tipX, float y, float h) {
        Bitmap b = art("General_cursor_hand_choice");
        if (b == null) return;
        float w = h * b.getWidth() / b.getHeight();
        put(b, tipX - w + (float) Math.sin(SystemClock.uptimeMillis() / 160.0) * 4, y - h / 2, w, h);
    }

    private RectF px(float x, float y, float w, float h) { return new RectF(ox + x * k, oy + y * k, ox + (x + w) * k, oy + (y + h) * k); }
    private void hit(float x, float y, float w, float h, int kind, int arg) { v.hit(px(x, y, w, h), kind, arg); }
    private boolean hot(int kind, int arg) { return v.hot(kind, arg); }

    private void button(float x, float y, float w, float h, String t, String icon, boolean blue, boolean on, int kind, int arg) {
        window(x, y, w, h, blue, true);
        glowIf(hot(kind, arg), x, y, w, h);
        float tx = icon == null ? x + 24 : x + 108, size = fit(t, x + w - 24 - tx, icon == null ? 38 : 42);
        if (icon != null) {
            Bitmap b = art(icon);
            if (b != null) { float q = Math.min(60f / b.getHeight(), 66f / b.getWidth()); put(b, x + 60 - b.getWidth() * q / 2, y + (h - b.getHeight() * q) / 2, b.getWidth() * q, b.getHeight() * q); }
            left(t, tx, y + h / 2 + size * 0.36f, size, on ? GOLD : CREAM);
        } else centre(t, x + w / 2, y + h / 2 + size * 0.36f, size, on ? GOLD : CREAM);
        hit(x, y, w, h, kind, arg);
    }

    /** The help moogle (More, or back) and the moogles' book (the guide), top right on every part. */
    private void corner(float y) {
        Bitmap m = art("Icon_help_mog_hand_1"), b = art("General_mbook_01");
        int to = page != HOME ? HOME : MORE;
        float mh = 150, mw = m == null ? 110 : mh * m.getWidth() / m.getHeight(), mx = W - 30 - mw;
        put(m, mx, y + (hot(CompanionView.H_DS, to) ? 5 : 0), mw, mh);
        inked(PanelText.t(to == HOME ? "Back" : "More"), mx + mw / 2, y + mh + 30, 34, CREAM, INK, Paint.Align.CENTER);
        hit(mx - 14, 0, W - mx + 14, y + mh + 44, CompanionView.H_DS, to);
        if (!v.guideOn) return;       // Settings > Second screen > Guide button
        float bw = 142, bh = b == null ? 106 : bw * b.getHeight() / b.getWidth(), bx = mx - bw - 22;
        put(b, bx, y + mh - bh - 2 + (hot(CompanionView.H_BOOK, 0) ? 5 : 0), bw, bh);
        inked(PanelText.t("Guide"), bx + bw / 2, y + mh + 30, 34, CREAM, INK, Paint.Align.CENTER);
        if (v.guideMissing()) {       // not installed: a touch offers it
            plain(GuideInstaller.busy ? 0xFFE0B020 : 0xFF40B060);
            c.drawCircle(bx + bw - 8, y + mh - 14, 13, fill);
        }
        hit(bx - 12, 0, bw + 12, y + mh + 44, CompanionView.H_BOOK, 0);
    }

    private void face(JSONObject m, float x, float y, float h, boolean out) {
        Bitmap b = m == null ? null : v.image(m.optString("face"));
        float w = h * 0.695f;
        plain(0xFF0E0E10); c.drawRect(x - 5, y - 5, x + w + 9, y + h + 9, fill);
        plain(0xFFCED0D4); c.drawRect(x - 5, y - 5, x + w + 5, y + h + 5, fill);
        plain(0xFF46484E); c.drawRect(x - 2, y - 2, x + w + 2, y + h + 2, fill);
        if (b != null) {      // the picture's own rim stays outside
            int i = Math.max(1, Math.round(b.getWidth() * 0.024f));
            c.drawBitmap(b, new Rect(i, i, b.getWidth() - i, b.getHeight() - i), new RectF(x, y, x + w, y + h), pic);
        } else {
            String n = m == null ? "" : CompanionView.clean(m.optString("name"));
            centre(n.isEmpty() ? "?" : n.substring(0, 1), x + w / 2, y + h * 0.62f, h * 0.4f, CREAM);
        }
        if (out) { plain(0xA0101014); c.drawRect(x, y, x + w, y + h, fill); }
    }

    /** The party along the bottom: the back row stands a step behind, as in the game's own menu. */
    private void party(int sel) {
        JSONArray p = s.optJSONArray("party");
        int n = p == null ? 0 : Math.min(4, p.length());
        float top = BOTTOM + 8;
        window(8, top, W - 16, H - top - 6, false, false);
        if (n == 0) return;
        boolean two = n <= 2;
        float cw = (W - 60) / (float) (two ? n : n);      // one or two: each in the middle of its half (or of the whole)
        float ns = 34;                  // one size for all the names
        for (int i = 0; i < n; i++) if (p.optJSONObject(i) != null) ns = Math.min(ns, fit(CompanionView.clean(p.optJSONObject(i).optString("name")), two ? 410 : cw - 164 * 0.695f - 42, 34));
        for (int i = 0; i < n; i++) {
            JSONObject m = p.optJSONObject(i);
            if (m == null) continue;
            float cx = 34 + i * cw, h = two ? 178 : 164, up = m.optInt("row", 1) == 0 ? 24 : 0;
            float x = two ? cx + (cw - 12 - (24 + h * 0.695f + 410)) / 2 : cx;
            if (i == sel) {
                texture("Blue_dialog_bg", 0xFF24387C);
                c.drawRoundRect(cx - 12, top + 14, cx + cw - 16, H - 20, 10, 10, fill);
                fill.setShader(null);
            }
            glowIf(hot(CompanionView.H_DS, MEMBER + i), cx - 18, top + 6, cw + 6, H - top - 18);
            long hp = m.optLong("hp"), mhp = Math.max(1, m.optLong("mhp"));
            face(m, x + 4, top + 30 - up, h, hp <= 0);
            float tx = x + 4 + h * 0.695f + 20, rx = two ? tx + 215 : cx + cw - 24, end = two ? tx + 410 : cx + cw - 16;
            String name = CompanionView.clean(m.optString("name")), hpt = String.valueOf(hp);
            left(cut(name, end - tx, ns), tx, top + 62, ns, CREAM);
            left(PanelText.t("HP"), tx, top + 110, 28, TEAL);
            right(hpt, rx, top + 158, fit(hpt, rx - tx, two ? 46 : 42), hp <= 0 ? KO : hp * 4 < mhp ? GOLD : CREAM);
            if (two) { left(PanelText.t("MP"), tx + 255, top + 110, 28, TEAL); right(String.valueOf(m.optLong("mp")), Math.min(tx + 400, end - 4), top + 158, 46, CREAM); }
            plain(0xFF141618); c.drawRoundRect(tx, top + 174, rx, top + 189, 7, 7, fill);
            plain(hp * 4 < mhp ? 0xFFE2B23C : 0xFF5CC6A8);
            if (hp > 0) c.drawRoundRect(tx + 2, top + 176, tx + 2 + (rx - tx - 4) * Math.min(1, hp / (float) mhp), top + 187, 5, 5, fill);
            hit(cx - 12, top, cw, H - top, CompanionView.H_DS, MEMBER + i);
        }
    }

    // ------------------------------------------------------------------ drawing

    void draw(Canvas canvas, int vw, int vh, JSONObject state) {
        c = canvas;
        s = state;
        k = Math.min(vw / (float) W, vh / (float) H);
        ox = (vw - W * k) / 2;
        oy = (vh - H * k) / 2;
        boolean battle = "battle".equals(s.optString("mode"));
        if (battle != battleBefore) { battleBefore = battle; lastTurn = null; go(HOME); }
        v.panelBox.setEmpty();
        c.save();
        c.translate(ox, oy);
        c.scale(k, k);
        c.clipRect(0, 0, W, H);
        switch (page) {
            case ABIL: abilities(); break;
            case ITEMS: list("Items", s.optJSONArray("items"), true); break;
            case KEYS: list("Key items", s.optJSONArray("keys"), false); break;
            case WORLD: world(); break;
            case MISS: if (battle) stone(); else home(); told(); break;
            case RECORDS: records(); break;
            case MORE: more(); break;
            default: if (battle) battle(); else home();
        }
        c.restore();
        v.drawFlashAndDim(c, px(0, 0, W, page == HOME && !battle ? BOTTOM : H), vw, vh, k);
    }

    private void home() { if ("world".equals(s.optString("mode"))) world(); else walking(); }

    private void go(int p) { page = p; v.scroll = 0; v.foeOpen = -1; v.invalidate(); }

    void touch(int arg) {
        if (arg >= ZOOM) v.toggleWorld();
        else if (arg >= MEMBER) { who = arg - MEMBER; go(ABIL); }
        else go(arg);
    }

    private void stone() {
        texture("General_menu_bg", 0xFF2A3038);
        c.drawRect(0, 0, W, H, fill);
        fill.setShader(null);
    }

    // ------------------------------------------------------------------ the chart

    /** The painting's blank paper inside its burnt edge (its places in a picture of 1273 x 1080). */
    private static void paper(Canvas o, Bitmap m, float w, float h, float scale) {
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        if (m == null) { o.drawColor(0xFFB08040); return; }
        float mw = m.getWidth(), mh = m.getHeight(), fx = mw / 1273f, fy = mh / 1080f, q = 62;
        Bitmap blank = Bitmap.createBitmap(m, Math.round(64 * fx), Math.round(64 * fy), Math.round(172 * fx), Math.round(204 * fy));
        BitmapShader t = new BitmapShader(blank, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR);
        Matrix a = new Matrix();
        a.setScale(scale / fx, scale / fy);
        t.setLocalMatrix(a);
        p.setShader(t);
        o.drawRect(0, 0, w, h, p);
        p.setShader(null);
        float e = q * scale;
        float[] sx = { 0, q * fx, mw - q * fx, mw }, sy = { 0, q * fy, mh - q * fy, mh }, dx = { 0, e, w - e, w }, dy = { 0, e, h - e, h };
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            if (i == 1 && j == 1) continue;
            o.drawBitmap(m, new Rect(Math.round(sx[i]), Math.round(sy[j]), Math.round(sx[i + 1]), Math.round(sy[j + 1])), new RectF(dx[i], dy[j], dx[i + 1], dy[j + 1]), p);
        }
        Paint g = new Paint();
        g.setShader(new RadialGradient(w / 2, h / 2, Math.max(w, h) * 0.72f, new int[] { 0, 0, 0x78201004 }, new float[] { 0, 0.45f, 1 }, Shader.TileMode.CLAMP));
        o.drawRect(0, 0, w, h, g);
    }

    /** One area's chart, painted once, off the main thread: its land, and its ways out with their names. */
    private static final class Plan {
        String key, floor;
        Bitmap picture;
        float sc, x0, z0;
        String around = "";                                  // where the ways out lead
        boolean[] near;                                      // 8 x 8 cells on the land or beside it
        final List<float[]> exits = new ArrayList<>();       // x, y, pointing (radians)
        final List<Object[]> names = new ArrayList<>();      // text, x, baseline
    }
    private static final ExecutorService PAINTER = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "ds-chart"); t.setDaemon(true); return t; });
    private Plan plan;
    private String painting = "";

    private void chart() {
        final Bitmap map = v.image("world_map_full_all");
        final int miss = missLines().size();   // the warning's lines: the chart starts under them
        final JSONObject geo = v.area;
        final String place = CompanionView.clean(s.optString("loc")), floorKey = geo == null ? "none" : v.areaKey,
                key = floorKey + "|" + (map != null) + "|" + miss + "|" + k + v.typefaceReady() + place + "|" + v.meGroup;
        if ((plan == null || !plan.key.equals(key)) && !key.equals(painting)) {
            painting = key;
            // levels: yours is the land; the others lie faint under it (the frame stays the whole place's)
            final boolean levels = v.meGroup >= 0 && v.meGroup < v.groupFloor.size();
            final Path all = new Path(v.areaFloor), floor = levels ? new Path(v.groupFloor.get(v.meGroup)) : all, others = new Path();
            if (levels) for (int g = 0; g < v.groupFloor.size(); g++) if (g != v.meGroup) others.addPath(v.groupFloor.get(g));
            final int[] ways = new int[v.shapeGroup.length];
            for (int i = 0; i < ways.length; i++) ways[i] = v.way(v.shapeGroup[i]);
            final float titleW = wide(place, 50), scale = k;
            final android.graphics.Typeface face = v.typeface();
            PAINTER.execute(() -> {
                try {
                    final Plan q = paint(map, all, floor, others, ways, geo, place, titleW, miss, scale, face);
                    q.key = key;
                    q.floor = floorKey;
                    v.post(() -> { if (key.equals(painting)) { plan = q; v.invalidate(); } });
                } catch (RuntimeException | OutOfMemoryError e) { android.util.Log.w("FF9Companion", "ds chart", e); }
            });
        }
        if (plan != null) c.drawBitmap(plan.picture, null, new RectF(0, 0, W, H), pic);
        else { plain(0xFF17100A); c.drawRect(0, 0, W, H, fill); }
    }

    private static Plan paint(Bitmap map, Path all, Path floor, Path others, int[] ways, JSONObject geo, String place, float titleW, int miss, float cs, android.graphics.Typeface face) {
        Plan q = new Plan();
        int pw = Math.round(W * cs), ph = Math.round(H * cs);
        q.picture = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        Canvas o = new Canvas(q.picture);
        paper(o, map, pw, ph, cs);
        RectF b = new RectF();
        all.computeBounds(b, true);
        if (geo == null || b.width() <= 0) return q;
        float x0 = 130, x1 = W - 130, y0 = miss == 0 ? 190 : 250 + 42 * Math.max(0, miss - 2), y1 = BOTTOM - 62;
        q.sc = Math.min(0.4f, Math.min((x1 - x0) / b.width(), (y1 - y0) / Math.max(1, b.height())));   // a closet isn't blown up to a hall
        q.x0 = (x0 + x1) / 2 - b.centerX() * q.sc;
        q.z0 = (y0 + y1) / 2 - b.centerY() * q.sc;
        Path land = new Path();
        Matrix m = new Matrix();
        m.setScale(q.sc * cs, q.sc * cs);
        m.postTranslate(q.x0 * cs, q.z0 * cs);
        floor.transform(m, land);
        if (!others.isEmpty()) {     // the other levels: faint shapes, as if seen through the paper
            Path o2 = new Path();
            others.transform(m, o2);
            Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
            f.setStyle(Paint.Style.FILL_AND_STROKE); f.setStrokeJoin(Paint.Join.ROUND);
            f.setColor(0x34502A0C); f.setStrokeWidth(10 * cs);
            o.drawPath(o2, f);
            f.setColor(0x30E8C08A); f.setStrokeWidth(2 * cs);
            o.drawPath(o2, f);
        }
        // the shallow water round it, ragged as on the painting; its shadow; the coast; the land, lighter inland
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.FILL_AND_STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(0xA0808A52); p.setStrokeWidth(46 * cs);
        p.setPathEffect(new DiscretePathEffect(11 * cs, 7 * cs));
        p.setMaskFilter(new BlurMaskFilter(2.5f * cs, BlurMaskFilter.Blur.NORMAL));
        o.drawPath(land, p);
        p.setPathEffect(null);
        p.setColor(0xC03C220A); p.setStrokeWidth(10 * cs);
        p.setMaskFilter(new BlurMaskFilter(8 * cs, BlurMaskFilter.Blur.NORMAL));
        o.save(); o.translate(5 * cs, 8 * cs); o.drawPath(land, p); o.restore();
        p.setMaskFilter(null);
        p.setColor(0xFF4A280E); p.setStrokeWidth(12 * cs);
        o.drawPath(land, p);
        Bitmap mask = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888);
        Canvas mc = new Canvas(mask);
        p.setColor(0xFFA86A34); p.setStrokeWidth(4 * cs);
        mc.drawPath(land, p);
        Paint blur = new Paint();
        blur.setMaskFilter(new BlurMaskFilter(16 * cs, BlurMaskFilter.Blur.NORMAL));
        int[] off = new int[2];
        Bitmap soft = mask.extractAlpha(blur, off);
        Paint light = new Paint();
        light.setColor(0xFFDAB078);
        light.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
        mc.drawBitmap(soft, off[0], off[1], light);
        light.setAlpha(170);
        mc.drawBitmap(soft, off[0], off[1], light);
        soft.recycle();
        o.drawBitmap(mask, 0, 0, null);
        // the ways out: a mark on the floor nearest the gate's middle, its name on whichever side covers least
        int gw = W / 8, gh = H / 8;
        Bitmap small = Bitmap.createScaledBitmap(mask, gw, gh, true);
        mask.recycle();
        boolean[] solid = new boolean[gw * gh];
        int[] dots = new int[gw * gh];
        small.getPixels(dots, 0, gw, 0, 0, gw, gh);
        small.recycle();
        for (int i = 0; i < dots.length; i++) solid[i] = (dots[i] >>> 24) > 128;
        List<String> said = new ArrayList<>();
        JSONArray sh = geo.optJSONArray("s");
        for (int i = 0; sh != null && i < sh.length(); i++) {
            JSONArray e = sh.optJSONArray(i);
            if (e == null || e.optInt(0) != 4) continue;
            int way = i < ways.length ? ways[i] : 0;
            float x = q.x0 + (e.optInt(2) + e.optInt(4) / 2f) * q.sc, y = q.z0 - (e.optInt(3) + e.optInt(5) / 2f) * q.sc, best = Float.MAX_VALUE;
            int bx = -1, by = -1;
            for (int yy = 0; yy < gh; yy++) for (int xx = 0; xx < gw; xx++) if (solid[yy * gw + xx]) {
                float dx = xx * 8 + 4 - x, dy = yy * 8 + 4 - y, d = dx * dx + dy * dy;
                if (d < best) { best = d; bx = xx; by = yy; }
            }
            if (bx < 0 && way == 0) continue;
            if (best > 200 && way == 0) { x = bx * 8 + 4; y = by * 8 + 4; }      // on another level: where it is
            q.exits.add(new float[] { x, y, (float) Math.atan2(y - (y0 + y1) / 2, x - (x0 + x1) / 2), way });
            said.add(e.length() > 6 ? whole(e.optString(e.length() - 1), place) : "");
        }
        q.around = String.join(" ", said);
        q.near = new boolean[gw * gh];
        for (int yy = 0; yy < gh; yy++) for (int xx = 0; xx < gw; xx++) if (solid[yy * gw + xx])
            for (int b1 = Math.max(0, yy - 2); b1 <= Math.min(gh - 1, yy + 2); b1++) for (int a1 = Math.max(0, xx - 2); a1 <= Math.min(gw - 1, xx + 2); a1++) q.near[b1 * gw + a1] = true;
        Paint t = new Paint();
        t.setTypeface(face);
        t.setTextSize(34);
        List<RectF> used = new ArrayList<>();
        used.add(new RectF(80, 60, 92 + titleW, 150));
        if (miss > 0) used.add(new RectF(80, 140, 900, 194 + 42 * Math.max(1, miss)));
        used.add(new RectF(930, 30, W, 250));
        for (float[] e : q.exits) used.add(new RectF(e[0] - 24, e[1] - 24, e[0] + 24, e[1] + 24));
        for (int i = 0; i < q.exits.size(); i++) {
            String n = said.get(i);
            if (n.isEmpty()) continue;
            float x = q.exits.get(i)[0], y = q.exits.get(i)[1], w = t.measureText(n), least = Float.MAX_VALUE;
            RectF at = null;
            float[][] tries = { { x + 32, y - 22 }, { x - 32 - w, y - 22 }, { x - w / 2, y - 70 }, { x - w / 2, y + 28 },
                    { x + 26, y - 56 }, { x - 26 - w, y - 56 }, { x + 26, y + 14 }, { x - 26 - w, y + 14 } };
            for (int j = 0; j < tries.length; j++) {
                RectF r = new RectF(tries[j][0] - 6, tries[j][1], tries[j][0] + w + 6, tries[j][1] + 44);
                float cost = j * 2;
                if (r.left < 66 || r.right > W - 66 || r.bottom > BOTTOM - 4 || r.top < 54) cost += 1e6f;
                for (RectF a : used) {
                    float iw = Math.min(a.right, r.right) - Math.max(a.left, r.left), ih = Math.min(a.bottom, r.bottom) - Math.max(a.top, r.top);
                    if (iw > 0 && ih > 0) cost += iw * ih * 3;
                }
                for (int yy = Math.max(0, (int) r.top / 8); yy <= Math.min(gh - 1, (int) r.bottom / 8); yy++)
                    for (int xx = Math.max(0, (int) r.left / 8); xx <= Math.min(gw - 1, (int) r.right / 8); xx++) if (solid[yy * gw + xx]) cost += 4;
                if (cost < least) { least = cost; at = r; }
            }
            used.add(at);
            q.names.add(new Object[] { n, at.left + 6, at.top + 35 });
        }
        return q;
    }

    /** Some names are cut short in the game's own list ("By the Stee" beside Alexandria/Steeple): the word is completed from this place's name. */
    private static String whole(String n, String place) {
        String last = n.substring(n.lastIndexOf(' ') + 1);
        if (last.length() >= 4) for (String w : place.split("[ /]")) if (w.length() > last.length() && w.startsWith(last)) return n + w.substring(last.length());
        return n;
    }

    private Missables.Stretch missables() {
        return v.missOn && !"battle".equals(s.optString("mode")) ? Missables.at(s.optInt("sc")) : null;
    }

    /** The place's name in ink, and under it what can't be had later: two things at most, or one and how many more.
     *  The first follows "Don't miss:"; what doesn't fit goes on to the next line from the left, and the second
     *  thing starts a line of its own (three lines at most) instead of being cut short. */
    private void heading(float x, float y) {
        String loc = CompanionView.clean(s.optString("loc"));
        if (loc.isEmpty() && "world".equals(s.optString("mode"))) loc = PanelText.t("World map");
        if (plan != null && plan.floor.equals(v.areaKey)) loc = whole(loc, plan.around);
        inked(cut(loc, 820, 50), x, y, 50, INK, HALO, Paint.Align.LEFT);
        List<String> l = missLines();
        if (l.isEmpty()) return;
        float tx = x + 54, yy = y + 62, in = wide(PanelText.t("Don't miss:") + " ", missSize);
        tall(art("Icon_icon_new_exclamation"), x + 2, yy - 38, 48);
        inked(PanelText.t("Don't miss:"), tx, yy, missSize, RED_INK, HALO, Paint.Align.LEFT);
        for (int i = 0; i < l.size(); i++) inked(l.get(i), i == 0 ? tx + in : tx, yy + 42 * i, missSize, RED_INK, HALO, Paint.Align.LEFT);
        hit(x - 20, y - 60, 900, 104 + 42 * l.size(), CompanionView.H_DS, MISS);
    }

    /** The warning's lines under the place's name, left of the guide's book (none when nothing can be missed): the
     *  first line is what follows "Don't miss:". A little smaller when that keeps each thing on its own line. */
    private float missSize = 34;
    private List<String> missLines() {
        Missables.Stretch m = missables();
        String[] b = m == null ? new String[0] : Missables.brief(m);
        List<String> out = new ArrayList<>();
        if (b.length == 0) return out;
        String label = PanelText.t("Don't miss:") + " ", second = b.length == 1 ? null : b.length == 2 ? b[1] : PanelText.andMore(b.length - 1);
        float max = (v.guideOn ? 925 : 1070) - (86 + 54);
        float size = Math.max(30, Math.min(fit(label + b[0], max, 34), second == null ? 34 : fit(second, max, 34)));
        missSize = size;
        float first = max - wide(label, size);
        List<String> one = wrap(b[0], max, size);
        // the first line is shorter (the label is before it): wrap its words again with that room
        if (wide(one.get(0), size) > first) {
            String[] w = b[0].split(" ");
            StringBuilder head = new StringBuilder();
            int i = 0;
            for (; i < w.length; i++) {
                String t = head.length() == 0 ? w[i] : head + " " + w[i];
                if (head.length() > 0 && wide(t, size) > first) break;
                head.setLength(0); head.append(t);
            }
            one = new ArrayList<>();
            one.add(head.toString());
            if (i < w.length) one.addAll(wrap(String.join(" ", java.util.Arrays.copyOfRange(w, i, w.length)), max, size));
        }
        out.addAll(one);
        if (second != null) out.addAll(wrap(second, max, size));
        while (out.size() > 3) out.remove(3);
        for (int i = 0; i < out.size(); i++) out.set(i, cut(out.get(i), i == 0 ? first : max, size));   // a single word too long for the line
        return out;
    }

    // ------------------------------------------------------------------ walking

    private float playerX, playerZ, playerDeg;
    private int playerOf = -1;
    private long stepped;

    private void walking() {
        chart();
        if (plan != null && plan.sc > 0 && v.area != null && plan.floor.equals(v.areaKey)) marks(plan);
        heading(86, 122);
        corner(44);
        String ui = s.optString("ui");
        if (ui.isEmpty() || "FieldHUD".equals(ui) || "WorldHUD".equals(ui)) party(-1);   // the game's menu has the party above: not twice
        v.postInvalidateDelayed(33);
    }

    /** Where the story goes on: a yellow marker over the place, bobbing, inked like the chart's other marks (as FF7Recomp's). */
    private void waits(float x, float y) {
        float up = 8 + 6 * (float) Math.sin(SystemClock.uptimeMillis() / 1200.0 * 2 * Math.PI);
        for (int pass = 0; pass < 2; pass++) {
            float w = pass == 0 ? 25 : 19, t = y - up - (pass == 0 ? 44 : 39), b = y - up - (pass == 0 ? 0 : 7);
            shape.reset();
            shape.moveTo(x - w, t); shape.lineTo(x + w, t); shape.lineTo(x, b); shape.close();
            plain(pass == 0 ? INK : 0xFFFFE04A);
            c.drawPath(shape, fill);
        }
    }

    private void chest(float x, float y, boolean open) {
        float a = 25;
        plain(INK); c.drawRoundRect(x - a - 4, y - a * .8f - 4, x + a + 4, y + a * .8f + 4, 8, 8, fill);
        plain(open ? 0xFFC89A60 : 0xFFB05C28); c.drawRoundRect(x - a, y - a * .8f, x + a, y - 2, 7, 7, fill);
        plain(open ? 0xFFB8864E : 0xFF92461E); c.drawRect(x - a, y + 2, x + a, y + a * .8f, fill);
        if (open) return;
        plain(INK); c.drawRect(x - 8, y - 12, x + 8, y + 12, fill);
        plain(0xFFF4CE60); c.drawRect(x - 6, y - 10, x + 6, y + 10, fill);
    }

    private final Path shape = new Path();

    private void diamond(float x, float y, float r, int colour) {
        for (int pass = 0; pass < 2; pass++) {
            float q = pass == 0 ? r + 5 : r;
            shape.reset();
            shape.moveTo(x, y - q); shape.lineTo(x + q * .72f, y); shape.lineTo(x, y + q); shape.lineTo(x - q * .72f, y); shape.close();
            plain(pass == 0 ? INK : colour);
            c.drawPath(shape, fill);
        }
    }

    /** A small yellow arrowhead: up a level, or down. */
    private void step(float x, float y, boolean up) {
        float h = up ? -11 : 11;
        shape.reset(); shape.moveTo(x, y + h); shape.lineTo(x + 12, y - h); shape.lineTo(x - 12, y - h); shape.close();
        plain(0xFFFFE85A); c.drawPath(shape, fill);
        line.setStrokeWidth(3); line.setColor(INK); c.drawPath(shape, line);
    }

    private void marks(Plan p) {
        for (float[] e : p.exits) for (int pass = 0; pass < 2; pass++) {
            if (e[3] != 0 && pass == 0) { c.saveLayerAlpha(null, 130); }
            float r = pass == 0 ? 31 : 21;
            shape.reset();
            for (int j = 0; j < 3; j++) {
                double a = e[2] + (j == 0 ? 0 : j == 1 ? 2.4 : -2.4);
                float x = e[0] + r * (float) Math.cos(a), y = e[1] + r * (float) Math.sin(a);
                if (j == 0) shape.moveTo(x, y); else shape.lineTo(x, y);
            }
            shape.close();
            plain(pass == 0 ? INK : 0xFFCE341E);
            c.drawPath(shape, fill);
            if (e[3] != 0 && pass == 1) { c.restore(); step(e[0] + 30, e[1] - 26, e[3] > 0); }
        }
        for (Object[] n : p.names) inked((String) n[0], (Float) n[1], (Float) n[2], 34, INK, HALO, Paint.Align.LEFT);
        JSONArray sh = v.area.optJSONArray("s");
        List<float[]> moogles = new ArrayList<>();
        for (int i = 0; sh != null && i < sh.length(); i++) {
            JSONArray e = sh.optJSONArray(i);
            int kind = e == null ? 0 : e.optInt(0);
            if (kind < 5 || kind > 8 && kind != 13) continue;       // 9 (what else has a ! or ?) stays with the panels: too many small marks
            float x = p.x0 + e.optInt(2) * p.sc, y = p.z0 - e.optInt(3) * p.sc;
            boolean away = i < v.shapeGroup.length && v.way(v.shapeGroup[i]) != 0;       // on another level: faint
            if (away) c.saveLayerAlpha(null, 100);
            if (kind == 7) {
                moogles.add(new float[] { e.optInt(2), e.optInt(3) });
                Bitmap b = art("Icon_help_mog_dialog");
                if (b != null) tall(b, x - 30f * b.getWidth() / b.getHeight(), y - 38, 60);
            } else if (kind == 13) waits(x, y);
            else if (kind == 6) chest(x, y, e.optInt(4) == 1);
            else diamond(x, y, kind == 8 ? 13 : 16, kind == 8 ? 0xFFF4CE60 : 0xFFFFF4C4);
            if (away) c.restore();
        }
        JSONObject live = s.optJSONObject("map");
        JSONArray o = live == null ? null : live.optJSONArray("a");
        for (int i = 0; o != null && i < o.length(); i++) {
            JSONArray e = o.optJSONArray(i);
            if (e == null) continue;
            boolean moogle = false;
            for (float[] m : moogles) moogle |= Math.abs(m[0] - e.optInt(0)) + Math.abs(m[1] - e.optInt(1)) < 60;
            if (moogle) continue;
            float x = p.x0 + e.optInt(0) * p.sc, y = p.z0 - e.optInt(1) * p.sc;
            int cell = (int) (y / 8) * (W / 8) + (int) (x / 8);
            if (x < 0 || y < 0 || x >= W || y >= H || p.near == null || !p.near[cell]) continue;      // kept off the floor by the game until their scene
            plain(INK); c.drawCircle(x, y, 10, fill);
            plain(0xFFFAECCE); c.drawCircle(x, y, 6, fill);
        }
        JSONArray a = live == null ? null : live.optJSONArray("p");
        if (a == null || a.length() < 3) return;
        long now = SystemClock.uptimeMillis();
        float f = Math.min(1, (now - stepped) / 100f), tx = a.optInt(0), tz = a.optInt(1), td = a.optInt(2);
        stepped = now;
        if (playerOf != v.areaId) { playerOf = v.areaId; playerX = tx; playerZ = tz; playerDeg = td; }
        playerX += (tx - playerX) * f;
        playerZ += (tz - playerZ) * f;
        playerDeg = (playerDeg + (((td - playerDeg + 540) % 360) - 180) * f + 360) % 360;
        dagger(p.x0 + playerX * p.sc, p.z0 - playerZ * p.sc, playerDeg - 90, 96);
    }

    /** The pointer of the game's small world map, its blade the way the player faces (0: to the right, clockwise). */
    private void dagger(float x, float y, float deg, float length) {
        Bitmap b = trimmed("General_world_map_mini_pointer_character");
        for (int pass = 0; pass < 2; pass++) {
            c.save();
            c.translate(pass == 0 ? x + 4 : x, pass == 0 ? y + 6 : y);
            c.rotate(deg);
            if (b == null) {
                shape.reset(); shape.moveTo(30, 0); shape.lineTo(-18, -18); shape.lineTo(-9, 0); shape.lineTo(-18, 18); shape.close();
                plain(pass == 0 ? INK : 0xFFCE341E);
                c.drawPath(shape, fill);
            } else {
                if (pass == 0) { pic.setColorFilter(new PorterDuffColorFilter(0xFF180A02, PorterDuff.Mode.SRC_IN)); pic.setAlpha(150); }
                float h = length * b.getHeight() / b.getWidth();
                put(b, -length / 2, -h / 2, length, h);
                pic.setColorFilter(null);
                pic.setAlpha(255);
            }
            c.restore();
        }
    }

    private Bitmap trimmed(String name) {
        Bitmap t = trimmed.get(name);
        if (t != null) return t;
        Bitmap b = art(name);
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight(), x0 = w, x1 = 0, y0 = h, y1 = 0;
        int[] p = new int[w * h];
        b.getPixels(p, 0, w, 0, 0, w, h);
        for (int i = 0; i < p.length; i++) if ((p[i] >>> 24) > 40) { x0 = Math.min(x0, i % w); x1 = Math.max(x1, i % w); y0 = Math.min(y0, i / w); y1 = Math.max(y1, i / w); }
        t = x1 > x0 && y1 > y0 ? Bitmap.createBitmap(b, x0, y0, x1 - x0 + 1, y1 - y0 + 1) : b;
        trimmed.put(name, t);
        return t;
    }

    // ------------------------------------------------------------------ the world

    private float zoom = -1, atX = -1, atY = -1;

    private void world() {
        boolean live = s.has("wx");
        Bitmap map = v.image(s.optString("wmap", "world_map_full_all"));
        plain(0xFF000000);
        c.drawRect(0, 0, W, H, fill);
        if (map == null) { centre(PanelText.t("The map isn't here yet, kupo."), W / 2f, H / 2f, 38, CREAM); corner(14); return; }
        boolean close = live && v.worldClose;
        float to = close ? 2.3f : Math.min(W / 1273f, H / 1080f);
        if (zoom < 0) zoom = to;
        boolean moving = Math.abs(zoom - to) > 0.004f;
        zoom = moving ? zoom + (to - zoom) * 0.22f : to;
        float tx = live ? (float) s.optDouble("wx") * 1273 : 636, ty = live ? (1 - (float) s.optDouble("wy")) * 1080 : 540;
        if (atX < 0 || Math.abs(tx - atX) > 300) { atX = tx; atY = ty; }
        else {
            moving |= Math.abs(tx - atX) + Math.abs(ty - atY) > 0.4f;
            atX += (tx - atX) * 0.25f;
            atY += (ty - atY) * 0.25f;
        }
        float mw = 1273 * zoom, mh = 1080 * zoom;
        float x = mw > W ? Math.min(0, Math.max(W - mw, W / 2f - atX * zoom)) : (W - mw) / 2, y = mh > H ? Math.min(0, Math.max(H - mh, H / 2f - atY * zoom)) : (H - mh) / 2;
        put(map, x, y, mw, mh);
        places(x, y, close);
        if (live) {
            float px = x + atX * zoom, py = y + atY * zoom;
            vehicle("chx", "chy", "Chocobo", 0xFFF6D630, x, y, px, py);
            vehicle("asx", "asy", PanelText.t("Airship"), 0xFF3CD6DC, x, y, px, py);
            dagger(px, py, (float) s.optDouble("wrot") + 90, close ? 124 : 100);
        }
        heading(44, 92);
        corner(14);
        if (live) {
            button(18, H - 122, 420, 104, PanelText.t(close ? "Whole world" : "Close up"), "Icon_virtual_map", false, false, CompanionView.H_DS, ZOOM);
            v.postInvalidateDelayed(moving ? 16 : 50);
        }
    }

    /** The towns and other places (WorldPlaces): a mark each, the names of those the game has shown where they fit, and the place the story leads to. */
    private void places(float x, float y, boolean close) {
        java.util.List<WorldPlaces.Place> ps = WorldPlaces.of(s), seen = new java.util.ArrayList<>();
        if (ps.isEmpty()) return;
        float r = close ? 13 : 9, size = close ? 32 : 26;
        for (WorldPlaces.Place p : ps) {
            p.sx = x + p.fx * 1273 * zoom; p.sy = y + p.fy * 1080 * zoom;
            if (p.sx > -40 && p.sx < W + 40 && p.sy > -40 && p.sy < H + 40) seen.add(p);
        }
        for (WorldPlaces.Place p : seen) {
            float q = p.kind == WorldPlaces.TOWN ? r : p.kind == WorldPlaces.PLACE ? r * 0.85f : r * 0.65f;
            if (!p.found) c.saveLayerAlpha(null, 150);
            plain(INK);
            if (p.kind == WorldPlaces.TOWN) { c.drawRect(p.sx - q - 3, p.sy - q - 3, p.sx + q + 3, p.sy + q + 3, fill); plain(p.found ? 0xFFC8341E : 0xFFE8C08A); c.drawRect(p.sx - q, p.sy - q, p.sx + q, p.sy + q, fill); }
            else if (p.kind == WorldPlaces.PLACE) diamond(p.sx, p.sy, q, p.found ? 0xFFF4E4B8 : 0xFFE8C08A);
            else { c.drawCircle(p.sx, p.sy, q + 3, fill); plain(p.found ? 0xFF5A8A3A : 0xFFE8C08A); c.drawCircle(p.sx, p.sy, q, fill); }
            if (!p.found) c.restore();
        }
        float[] widths = new float[seen.size()];
        for (int i = 0; i < seen.size(); i++) {
            WorldPlaces.Place p = seen.get(i);
            widths[i] = p.found && !p.name.isEmpty() && (close || p.kind == WorldPlaces.TOWN) ? wide(p.name, size) : 0;   // the whole world: towns alone
        }
        java.util.List<RectF> busy = new java.util.ArrayList<>();
        busy.add(new RectF(30, 30, 930, missables() != null ? 210 : 140)); busy.add(new RectF(930, 0, W, 230)); busy.add(new RectF(0, H - 140, 470, H));
        if (s.has("wx")) {      // the party's dagger, and the chocobo and airship with their names
            float px = x + atX * zoom, py = y + atY * zoom;
            busy.add(new RectF(px - 60, py - 50, px + 60, py + 50));
            for (String[] k : new String[][] { { "chx", "chy" }, { "asx", "asy" } }) if (s.has(k[0])) {
                float a = x + (float) s.optDouble(k[0]) * 1273 * zoom, b2 = y + (1 - (float) s.optDouble(k[1])) * 1080 * zoom;
                if (Math.hypot(a - px, b2 - py) < 46) { a = px + 46; b2 = py + 36; }
                busy.add(new RectF(a - 20, b2 - 30, a + 40 + wide(k[0].startsWith("c") ? "Chocobo" : PanelText.t("Airship"), 34), b2 + 20));
            }
        }
        float[][] at = WorldPlaces.names(seen, widths, size, r + 3, new RectF(12, 12, W - 12, H - 12), busy);
        for (int i = 0; i < seen.size(); i++) if (at[i] != null)
            inked(seen.get(i).name, at[i][0], at[i][1], size, INK, HALO, at[i][2] == 0 ? Paint.Align.LEFT : at[i][2] == 1 ? Paint.Align.RIGHT : Paint.Align.CENTER);
        // where the story goes next: a yellow marker over it, or an arrow at the edge pointing there
        int next = WorldPlaces.next(s.optInt("sc"));
        for (WorldPlaces.Place p : ps) {
            if (p.index != next) continue;
            float bob = (float) Math.sin(SystemClock.uptimeMillis() / 220.0) * 5;
            float m = 60, ex = Math.max(m, Math.min(W - m, p.sx)), ey = Math.max(m + 150, Math.min(H - m - 120, p.sy));
            if (ex == p.sx && ey == p.sy) {
                shape.reset(); shape.moveTo(p.sx, p.sy - r - 8 + bob); shape.lineTo(p.sx - 16, p.sy - r - 34 + bob); shape.lineTo(p.sx + 16, p.sy - r - 34 + bob); shape.close();
            } else {      // off this view: an arrow at its edge
                double a = Math.atan2(p.sy - ey, p.sx - ex);
                float tx = ex + (float) Math.cos(a) * (22 + bob), ty = ey + (float) Math.sin(a) * (22 + bob);
                shape.reset(); shape.moveTo(tx, ty);
                shape.lineTo(tx - (float) Math.cos(a - 0.5) * 36, ty - (float) Math.sin(a - 0.5) * 36);
                shape.lineTo(tx - (float) Math.cos(a + 0.5) * 36, ty - (float) Math.sin(a + 0.5) * 36); shape.close();
            }
            plain(0xFFFFE85A); c.drawPath(shape, fill);
            line.setStrokeWidth(4); line.setColor(INK); c.drawPath(shape, line);
            v.postInvalidateDelayed(40);
        }
    }

    private void vehicle(String kx, String ky, String name, int colour, float x, float y, float px, float py) {
        if (!s.has(kx)) return;
        float a = x + (float) s.optDouble(kx) * 1273 * zoom, b = y + (1 - (float) s.optDouble(ky)) * 1080 * zoom;
        if (a < -20 || a > W + 20 || b < -20 || b > H + 20) return;
        if (Math.hypot(a - px, b - py) < 46) { a = px + 46; b = py + 36; }       // beside the party, not under the dagger
        plain(INK); c.drawCircle(a, b, 17, fill);
        plain(colour); c.drawCircle(a, b, 12, fill);
        boolean flip = a + 40 + wide(name, 34) > W - 20;
        inked(name, flip ? a - 26 : a + 26, b + 12, 34, INK, HALO, flip ? Paint.Align.RIGHT : Paint.Align.LEFT);
    }

    // ------------------------------------------------------------------ battle

    private static final int CX = 356, CY = 212, CW = 874, CH = 602, BACK = CompanionView.BM_BACK * 10000;
    private JSONObject lastTurn;       // the last one to have had a turn stays, dimmed, between turns

    private void battle() {
        stone();
        JSONObject bm = v.bmOn ? s.optJSONObject("bm") : null;
        if (bm == null) { foesOnly(); return; }
        v.battleMenuDrawn();
        String g = bm.optString("g");
        boolean turn = !g.isEmpty() && bm.optInt("who", -1) >= 0;
        if (turn && "cmd".equals(g)) lastTurn = bm;
        JSONObject shown = turn ? bm : lastTurn, me = shown == null ? null : v.member(shown.optInt("who", -1), -1);
        boolean trance = turn && bm.optInt("trance") == 1;
        // the one whose turn it is
        window(10, 14, 330, 800, false, false);
        if (me != null) {
            float fw = 356 * 0.695f, fx = 175 - fw / 2;
            if (trance) for (int i = 5; i > 0; i--) { plain(0x24000000 | (pulse() & 0xFFFFFF)); c.drawRoundRect(fx - 5 - i * 5, 43 - i * 5, fx + fw + 5 + i * 5, 409 + i * 5, 20, 20, fill); }
            face(me, fx, 48, 356, !turn);
            if (trance) { plain(0x38000000 | (pulse() & 0xFFFFFF)); c.drawRect(fx, 48, fx + fw, 404, fill); }
            left(PanelText.t("MP"), 42, 490, 38, TEAL);
            right(String.valueOf(me.optLong("mp")), 308, 492, 56, turn ? CREAM : GREY);
            int gauge = me.optInt("trance", -1);
            if (gauge >= 0) {
                left("Trance", 42, 572, 38, trance || gauge >= 255 ? PINK : TEAL);
                put(art("General_battle_bar_bg"), 34, 594, 282, 44);
                Bitmap b = art("General_battle_bar_trance");
                float f = trance && gauge <= 0 ? 1 : Math.min(1, gauge / 255f);
                if (b != null && f > 0) c.drawBitmap(b, new Rect(0, 0, Math.max(1, Math.round(b.getWidth() * f)), b.getHeight()), new RectF(47, 605, 47 + 254 * f, 626), pic);
            }
        }
        window(28, 686, 294, 110, true, true);
        glowIf(hot(CompanionView.H_BM, BACK), 28, 686, 294, 110);
        centre(PanelText.t("Back"), 175, 756, 42, turn ? CREAM : OFF);
        if (turn) hit(28, 686, 294, 110, CompanionView.H_BM, BACK);
        window(356, 14, 540, 170, false, false);
        if (me != null) {
            String n = CompanionView.clean(me.optString("name"));
            float max = 460 - (trance ? wide("Trance", 42) + 30 : 0), size = fit(n, max, 60);
            left(cut(n, max, size), 400, 118, size, turn ? CREAM : GREY);
            if (trance) right("Trance", 858, 114, 42, pulse());
        }
        corner(14);
        // the window: the commands, the list or the targets the game is at
        int before = v.beginNav(g, bm);
        window(CX, CY, CW, CH, true, false);
        String cap = PanelText.t("COMMAND");
        if (turn && !"cmd".equals(g)) {
            String t = CompanionView.clean(bm.optString("title"));
            if ("tgt".equals(g) && !bm.optString("spell").isEmpty()) t = CompanionView.clean(bm.optString("spell"));
            if (!t.isEmpty()) cap = t;
        }
        if (turn && ("abil".equals(g) || "item".equals(g))) things(bm, "abil".equals(g));
        else if (turn && "tgt".equals(g)) targets(bm);
        else if (turn) commands(bm);
        else {
            String w = PanelText.t("Waiting");
            left(w + "...".substring(0, (int) (SystemClock.uptimeMillis() / 400 % 4)), CX + CW / 2f - wide(w, 52) / 2, CY + CH / 2f + 18, 52, CREAM);
        }
        inked(cut(cap, 560, 36), CX + 52, CY + 24, 36, CREAM, 0xFF14141E, Paint.Align.LEFT);
        v.endNav(before);
        foes();
        if (v.foeOpen >= 0) foe();
        v.postInvalidateDelayed(33);
    }

    private static int pulse() {
        float a = 0.5f + 0.5f * (float) Math.sin(SystemClock.uptimeMillis() / 260.0);
        return 0xFFFF0000 | Math.round(96 + 64 * a) << 8 | Math.round(170 + 50 * a);
    }

    private void lit(float x, float y, float w, float h) {
        Bitmap b = art("Blue_dialog_hilight");
        if (b != null) c.drawBitmap(b, new Rect(b.getWidth() / 2, 0, b.getWidth() / 2 + 1, b.getHeight()), new RectF(x, y, x + w, y + h), pic);
        else { plain(0x806A90D8); c.drawRect(x, y, x + w, y + h, fill); }
    }

    private void touched(int code, float x, float y, float w, float h) {
        if (!hot(CompanionView.H_BM, code)) return;
        plain(0x40FFFFFF);
        c.drawRect(x + 4, y + 4, x + w - 2, y + h - 2, fill);
    }

    private void groove(float x0, float y0, float x1, float y1) {
        float dx = x0 == x1 ? 3 : 0, dy = 3 - dx;
        line.setStrokeWidth(3);
        line.setColor(0xFF788CDC); c.drawLine(x0, y0, x1, y1, line);
        line.setColor(0xFF121A46); c.drawLine(x0 + dx, y0 + dy, x1 + dx, y1 + dy, line);
    }

    private void commands(JSONObject bm) {
        JSONArray cmds = bm.optJSONArray("cmds");
        if (cmds == null || cmds.length() == 0) return;
        List<List<JSONObject>> rows = CompanionView.gameGrid(cmds);
        if (rows == null) {
            rows = new ArrayList<>();
            for (int i = 0; i < cmds.length(); i++) { if (i % 2 == 0) rows.add(new ArrayList<>()); rows.get(i / 2).add(cmds.optJSONObject(i)); }
        }
        int rn = rows.size(), cn = 1, cur = bm.optInt("cur", -1);
        for (List<JSONObject> r : rows) cn = Math.max(cn, r.size());
        float x0 = CX + 24, y0 = CY + 28, cw = (CW - 48) / (float) cn, ch = (CH - 54) / (float) rn, hx = 0, hy = 0;
        for (int i = 1; i < cn; i++) groove(x0 + i * cw, y0, x0 + i * cw, y0 + rn * ch);
        for (int i = 1; i < rn; i++) groove(x0, y0 + i * ch, x0 + cn * cw, y0 + i * ch);
        for (int r = 0; r < rn; r++) for (int i = 0; i < rows.get(r).size(); i++) {
            JSONObject o = rows.get(r).get(i);
            if (o == null || "None".equals(o.optString("id"))) continue;
            float x = x0 + i * cw, y = y0 + r * ch;
            int code = CompanionView.BM_CMD * 10000 + o.optInt("m");
            boolean can = o.optInt("on") == 1, here = cur == o.optInt("m");
            if (here) { lit(x + 4, y + 4, cw - 5, ch - 5); v.navAt(px(x, y, cw, ch)); hx = x + 88; hy = y + ch / 2; }
            touched(code, x, y, cw, ch);
            String t = CompanionView.clean(o.optString("n"));
            float size = fit(t, cw - 150, 64);
            t = cut(t, cw - 150, size);
            float tw = wide(t, size), mid = Math.max(x + cw / 2, x + 136 + tw / 2);                // in the middle of its cell, unless the hand needs the room
            centre(t, mid, y + ch / 2 + size * .35f, size, !can ? OFF : o.optInt("tr") == 1 ? pulse() : CREAM);
            if (here) hx = mid - tw / 2 - 6;                                                       // the hand just before the word
            if (can) hit(x, y, cw, ch, CompanionView.H_BM, code);
        }
        if (hx > 0) hand(hx, hy, 70);
    }

    /** The spells or items: as many to a row as the game's window has, so the D-pad moves as it looks. */
    private void things(JSONObject bm, boolean abil) {
        JSONArray l = bm.optJSONArray("list");
        int cur = bm.optInt("cur", -1);
        float x0 = CX + 22, y0 = CY + 44, w = CW - 48, h = CH - 66;
        if (l == null || l.length() == 0) { centre(PanelText.t(abil ? "Nothing to use" : "No items"), CX + CW / 2f, CY + CH / 2f + 14, 42, GREY); return; }
        int cols = Math.max(1, Math.min(2, bm.optInt("cols", 2))), base = (abil ? CompanionView.BM_ABIL : CompanionView.BM_ITEM) * 10000, rows = (l.length() + cols - 1) / cols;
        v.navList(cols, l.length(), cur, base);
        float rh = h / 6, cw = w / cols, hx = 0, hy = 0;
        float sc = v.listScroll(px(x0, y0, w, h), rows * rh * k, cur < 0 ? -1 : (cur / cols) * rh * k, rh * k) / k;
        c.save();
        c.clipRect(x0 - 8, y0, x0 + w + 4, y0 + h);
        for (int i = 0; i < l.length(); i++) {
            JSONObject o = l.optJSONObject(i);
            float x = x0 + (i % cols) * cw, y = y0 + (i / cols) * rh - sc;
            if (o == null || y + rh < y0 || y > y0 + h) continue;
            if (i == cur) { lit(x + 3, y + 3, cw - 6, rh - 6); hx = x + 50; hy = y + rh / 2; }
            String n = CompanionView.clean(o.optString("n"));
            if (n.isEmpty()) continue;
            boolean on = o.optInt("on") == 1;
            touched(base + i, x, y, cw, rh);
            float tx = x + 56;
            Bitmap ic = abil ? null : v.image(o.optString("icon"));
            if (ic != null) { tall(ic, tx + 25 - 25f * ic.getWidth() / ic.getHeight(), y + 20, 50); tx += 56; }
            String r = !abil ? String.valueOf(o.optInt("c")) : o.optInt("mp") > 0 ? String.valueOf(o.optInt("mp")) : "";
            float rw = r.isEmpty() ? 0 : wide(r, 34) + 14, max = x + cw - 14 - rw - tx, size = fit(n, max, cols == 1 ? 42 : abil ? 36 : 33);
            left(cut(n, max, size), tx, y + rh / 2 + size * .35f, size, on ? CREAM : OFF);
            if (!r.isEmpty()) right(r, x + cw - 14, y + rh / 2 + 12, 34, !on ? OFF : abil ? TEAL : CREAM);
            float top = Math.max(y, y0), room = Math.min(y + rh, y0 + h) - top;
            if (on && room > 20) hit(x, top, cw, room, CompanionView.H_BM, base + i);
        }
        c.restore();
        if (hx > 0 && hy > y0 && hy < y0 + h) hand(hx, hy, 58);
        bar(CX + CW - 26, y0, h, rows * rh, sc);
    }

    private void bar(float x, float y, float h, float content, float sc) {
        if (content <= h + 1) return;
        float th = Math.max(50, h * h / content), ty = y + (h - th) * Math.min(1, sc / (content - h));
        plain(0x60101014); c.drawRoundRect(x, y, x + 8, y + h, 4, 4, fill);
        plain(0xFFD2D4D8); c.drawRoundRect(x, ty, x + 8, ty + th, 4, 4, fill);
    }

    /** The targets as the game's own window has them: the enemies on the left, the party on the right. */
    private void targets(JSONObject bm) {
        JSONArray en = bm.optJSONArray("en"), pl = bm.optJSONArray("pl"), el = bm.optJSONArray("el");
        int cur = bm.optInt("cur", -1), ct = bm.optInt("ct", bm.optInt("all") == 1 ? 3 : 0);
        float x0 = CX + 24, y0 = CY + 46, h = CH - 70, cw = (CW - 48) / 2f;
        if (bm.optInt("many") == 1) {
            button(x0 + 4, CY + CH - 122, CW - 56, 102, PanelText.t(cur < 1000 || ct == 1 ? "All enemies" : "All allies"), null, false, ct != 0, CompanionView.H_BM, CompanionView.BM_ALL * 10000);
            h -= 108;
        }
        Map<Integer, String> labels = BattleHud.enemyLabels(s.optJSONArray("enemies"));
        List<float[]> hands = new ArrayList<>();
        groove(x0 + cw, y0, x0 + cw, y0 + h);
        for (int side = 0; side < 2; side++) {
            JSONArray a = side == 0 ? en : pl;
            int n = a == null ? 0 : a.length();
            float rh = h / Math.max(4, n);
            for (int i = 0; i < n; i++) {
                JSONObject t = a.optJSONObject(i);
                int idx = t.optInt("i"), code = (side == 0 ? CompanionView.BM_ENEMY : CompanionView.BM_PLAYER) * 10000 + idx;
                float x = x0 + side * cw, y = y0 + i * rh, mid = y + rh / 2;
                boolean on = t.optInt("on") == 1, here = ct == 3 || ct == side + 1 || ct == 0 && cur >= 0 && cur == idx + side * 1000;
                JSONObject unit = side == 0 ? v.enemyAt(t.optInt("bi")) : v.member(t.optInt("bi"), -1);
                if (here) { lit(x + 5, y + 3, cw - 6, rh - 5); v.navAt(px(x, y, cw, rh)); hands.add(new float[] { x + 54, mid }); }
                touched(code, x, y, cw, rh);
                String nm = side == 0 ? labels.get(t.optInt("bi", -1)) : null;
                if (nm == null) nm = CompanionView.clean(t.optString("n"));
                long hp = unit == null ? 0 : unit.optLong("hp"), mhp = unit == null ? 1 : Math.max(1, unit.optLong("mhp"));
                String hpt = side == 1 && unit != null ? String.valueOf(hp) : "", chip = side == 0 ? CompanionView.elementOn(unit, el) : null;
                float tx = x + 64, rw = hpt.isEmpty() ? 0 : wide(hpt, 38) + 16, max = x + cw - 14 - rw - tx, size = fit(nm, max, 42);
                boolean two = chip != null && rh > 96;
                left(cut(nm, max, size), tx, mid + size * .35f - (two ? 18 : 0), size, on ? CREAM : OFF);
                if (two) left(PanelText.t(chip), tx, mid + 42, 32, chip.startsWith("Weak") ? GOLD : TEAL);
                if (!hpt.isEmpty()) right(hpt, x + cw - 14, mid + 13, 38, hp <= 0 ? KO : hp * 4 < mhp ? GOLD : CREAM);
                if (on) hit(x, y, cw, rh, CompanionView.H_BM, code);
            }
        }
        for (float[] q : hands) hand(q[0], q[1], 58);
    }

    /** What Scan and a good memory would tell: each enemy's weakness and what is still to steal; a touch tells the rest. */
    private void foes() {
        JSONArray all = s.optJSONArray("enemies");
        List<Integer> in = new ArrayList<>();
        for (int i = 0; all != null && i < all.length(); i++) if (all.optJSONObject(i) != null && all.optJSONObject(i).optLong("hp") > 0) in.add(i);
        int n = Math.min(4, in.size());
        float y = 826, h = H - y - 8;
        if (n == 0) { window(10, y, W - 20, h, false, false); return; }
        Map<Integer, String> labels = BattleHud.enemyLabels(all);
        float w = (W - 20 - (n - 1) * 8f) / n;
        for (int i = 0; i < n; i++) {
            JSONObject e = all.optJSONObject(in.get(i));
            float x = 10 + i * (w + 8), tx = x + 34, max = n == 1 ? 370 : w - 60;
            window(x, y, w, h, false, false);
            glowIf(hot(CompanionView.H_FOE, in.get(i)), x, y, w, h);
            hit(x, y, w, h, CompanionView.H_FOE, in.get(i));
            String nm = labels.get(e.optInt("bi", -1));
            if (nm == null) nm = CompanionView.clean(e.optString("name"));
            JSONArray weak = e.optJSONArray("weak"), steal = e.optJSONArray("steal"), icons = e.optJSONArray("stealI");
            StringBuilder wk = new StringBuilder();
            for (int j = 0; weak != null && j < weak.length(); j++) wk.append(j > 0 ? "  " : "").append(PanelText.t(weak.optString(j)));
            String weakT = wk.length() == 0 ? "-" : wk.toString(), none = PanelText.t("nothing left");
            int m = steal == null ? 0 : Math.min(4, steal.length());
            if (n == 1) {
                float ns = fit(nm, max, 46), ws = fit(weakT, max, 42);
                left(cut(nm, max, ns), tx, y + 68, ns, CREAM);
                left(PanelText.t("Weak to"), tx, y + 136, 32, TEAL);
                left(cut(weakT, max, ws), tx, y + 198, ws, CREAM);
                line.setStrokeWidth(2); line.setColor(0xFF96989E);
                c.drawLine(x + 424, y + 30, x + 424, y + h - 30, line);
                left(PanelText.t("Still to steal"), x + 460, y + 60, 32, TEAL);
                if (m == 0) left(none, x + 460, y + 128, 42, GREY);
                for (int j = 0; j < m; j++) {
                    float sx = x + 460 + (j % 2) * 385, sy = y + 128 + (j / 2) * 78;
                    Bitmap ic = icons == null ? null : v.image(icons.optString(j));
                    if (ic != null) tall(ic, sx, sy - 46, 60);
                    String t = CompanionView.clean(steal.optString(j));
                    float ts = fit(t, 290, 42);
                    left(cut(t, 296, ts), sx + 76, sy, ts, CREAM);
                }
                continue;
            }
            float ns = fit(nm, max, n == 2 ? 42 : 34), ws = fit(weakT, max, n == 2 ? 36 : 30), sx = tx;
            left(cut(nm, max, ns), tx, y + 60, ns, CREAM);
            left(cut(PanelText.t("Weak to"), max, 28), tx, y + 100, 28, TEAL);
            left(cut(weakT, max, ws), tx, y + 140, ws, CREAM);
            if (m == 0) { left(cut(none, max, 28), tx, y + 204, 28, GREY); continue; }
            for (int j = 0; j < (n == 2 ? 1 : m); j++) {
                Bitmap ic = icons == null ? null : v.image(icons.optString(j));
                if (ic != null && sx + 50 < x + w - 20) sx += tall(ic, sx, y + 162, 54) + 12;
            }
            if (n == 2) {
                String t = CompanionView.clean(steal.optString(0)) + (m > 1 ? "  +" + (m - 1) : "");
                float ts = fit(t, x + w - 28 - sx, 34);
                left(cut(t, x + w - 28 - sx, ts), sx, y + 202, ts, CREAM);
            }
        }
    }

    /** One enemy, whole; a touch anywhere closes it. */
    private void foe() {
        JSONArray all = s.optJSONArray("enemies");
        JSONObject e = all == null ? null : all.optJSONObject(v.foeOpen);
        if (e == null) { v.foeOpen = -1; return; }
        stone();
        hit(0, 0, W, H, CompanionView.H_FOE_CLOSE, 0);
        window(8, 14, W - 16, 150, false, false);
        String nm = BattleHud.enemyLabels(all).get(e.optInt("bi", -1));
        left(cut(nm == null ? CompanionView.clean(e.optString("name")) : nm, 780, 56), 54, 110, 56, CREAM);
        right(PanelText.lv(e.optInt("lv")), W - 54, 108, 44, TEAL);
        window(8, 172, W - 16, H - 182, false, false);
        String[][] r = {
            { "HP", String.format(Locale.US, "%,d / %,d", e.optLong("hp"), e.optLong("mhp")) }, { "MP", String.format(Locale.US, "%,d / %,d", e.optLong("mp"), e.optLong("mmp")) },
            { "Weak to", joined(e.optJSONArray("weak"), "-") }, { "Halves", joined(e.optJSONArray("half"), "-") }, { "Immune", joined(e.optJSONArray("immune"), "-") }, { "Absorbs", joined(e.optJSONArray("absorb"), "-") },
            { "Left to steal", joined(e.optJSONArray("steal"), PanelText.t("nothing left")) }, { "Drops", joined(e.optJSONArray("drop"), "-") },
            { "EXP · Gil", String.format(Locale.US, "%,d · %,d", e.optLong("exp"), e.optLong("gilw")) } };
        float y = 188, rh = 74;
        for (int i = 0; i < r.length; i++, y += rh) {
            left(PanelText.t(r[i][0]), 48, y + 51, 36, TEAL);
            float ts = fit(r[i][1], 820, 40);
            right(cut(r[i][1], 820, ts), W - 48, y + 51, ts, i == 6 ? GOLD : CREAM);
            rule(y + rh - 1);
        }
        left(PanelText.t("Status immunities"), 48, y + 48, 36, TEAL);
        List<String> l = wrap(joined(e.optJSONArray("resist"), PanelText.t("none")), W - 110, 34);
        for (int i = 0; i < Math.min(3, l.size()); i++) left(i == 2 && l.size() > 3 ? cut(l.get(i) + "……", W - 120, 34) : l.get(i), 48, y + 98 + i * 42, 34, CREAM);
    }

    private static String joined(JSONArray a, String none) {
        if (a == null || a.length() == 0) return none;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length(); i++) b.append(i > 0 ? ", " : "").append(PanelText.t(CompanionView.clean(a.optString(i))));
        return b.toString();
    }

    /** Settings > Battle menu: Main screen only. The game has its own windows there: here what they don't tell. */
    private void foesOnly() {
        title("Enemies");
        JSONArray all = s.optJSONArray("enemies");
        if (all != null && all.length() > 0) v.drawFoes(c, new RectF(44, 240, W - 44, H - 40));
    }

    // ------------------------------------------------------------------ the pages

    /** A page's name, the corner, and the large window under them. */
    private void title(String t) {
        window(8, 14, 900, 170, false, false);
        left(PanelText.t(t), 54, 118, 56, CREAM);
        corner(14);
        window(8, 222, W - 16, H - 232, false, false);
    }

    private void rule(float y) { line.setStrokeWidth(2); line.setColor(0xFF787A80); c.drawLine(36, y, W - 36, y, line); }

    private void abilities() {
        stone();
        corner(14);
        JSONArray p = s.optJSONArray("party");
        int n = p == null ? 0 : p.length();
        if (n == 0) return;
        who = Math.max(0, Math.min(who, n - 1));
        JSONObject m = p.optJSONObject(who);
        if (m == null) return;
        window(8, 14, 900, 196, false, false);
        left(cut(PanelText.equipment(CompanionView.clean(m.optString("name"))), 820, 42), 44, 78, 42, CREAM);
        JSONArray gi = m.optJSONArray("gearI"), l = m.optJSONArray("learn");
        float x = 44;
        for (int i = 0; gi != null && i < gi.length(); i++) { Bitmap b = v.image(gi.optString(i)); if (b != null) x += tall(b, x, 106, 72) + 30; }
        List<JSONObject> a = new ArrayList<>();
        int todo = 0;
        for (int i = 0; l != null && i < l.length(); i++) {
            JSONObject o = l.optJSONObject(i);
            if (o == null) continue;
            a.add(o);
            if (o.optInt("done") != 1) todo++;
        }
        a.sort((q, r) -> q.optInt("done") != r.optInt("done") ? q.optInt("done") - r.optInt("done")      // what is nearly learnt first
                : Float.compare(r.optInt("ap") / (float) Math.max(1, r.optInt("max")), q.optInt("ap") / (float) Math.max(1, q.optInt("max"))));
        right(PanelText.learning(todo), 872, 168, 36, TEAL);
        float y0 = 238, h = 576, rh = 96;
        window(8, 222, W - 16, 608, false, false);
        float sc = v.listScroll(px(20, y0, W - 40, h), a.size() * rh * k, -1, 0) / k;
        c.save();
        c.clipRect(20, y0, W - 20, y0 + h);
        for (int i = 0; i < a.size(); i++) {
            JSONObject o = a.get(i);
            float y = y0 + i * rh - sc;
            if (y + rh < y0 || y > y0 + h) continue;
            tall(art(o.optInt("sa") == 1 ? "Icon_skill_stone_on" : "Icon_ability_stone"), 40, y + 18, 60);
            String t = CompanionView.clean(o.optString("n"));
            float ts = fit(t, 420, 44);
            left(cut(t, 424, ts), 124, y + 62, ts, CREAM);
            Bitmap by = gi == null ? null : v.image(gi.optString(o.optInt("by", -1)));
            if (by != null) tall(by, 566, y + 18, 60);
            int ap = o.optInt("ap"), max = Math.max(1, o.optInt("max"));
            boolean done = o.optInt("done") == 1;
            float f = done ? 1 : Math.min(1, ap / (float) max);
            put(art("General_ap_bar_bg"), 646, y + 24, 290, 50);
            if (f > 0) put(art(done ? "General_ap_bar_complete" : "General_ap_bar_progress"), 660, y + 36, 262 * f, 26);
            put(art("General_ap_bar_frame"), 646, y + 24, 290, 50);
            Bitmap st = done ? art("General_ap_bar_complete_star") : null;
            if (st != null) tall(st, 791 - 23f * st.getWidth() / st.getHeight(), y + 24, 46);
            right(ap + "/" + max, W - 44, y + 62, 40, CREAM);
            rule(y + rh - 1);
        }
        c.restore();
        if (a.isEmpty()) centre(PanelText.t("The equipment teaches nothing new"), W / 2f, 520, 42, GREY);
        bar(W - 32, y0, h, a.size() * rh, sc);
        party(who);
    }

    private void list(String title, JSONArray l, boolean items) {
        stone();
        title(title);
        float y0 = 238, h = H - 260, rh = h / 10;
        int cols = items ? 2 : 1, n = l == null ? 0 : l.length(), rows = (n + cols - 1) / cols;
        if (n == 0) { centre(PanelText.t(items ? "No items" : "No key items"), W / 2f, 620, 44, GREY); return; }
        float sc = v.listScroll(px(20, y0, W - 40, h), rows * rh * k, -1, 0) / k, cw = (W - 84) / (float) cols;
        c.save();
        c.clipRect(20, y0, W - 20, y0 + h);
        for (int i = 0; i < n; i++) {
            JSONObject o = l.optJSONObject(i);
            float x = 40 + (i % cols) * cw, y = y0 + (i / cols) * rh - sc, tx = x;
            if (o == null || y + rh < y0 || y > y0 + h) continue;
            boolean used = o.optInt("used") == 1;
            if (items) { Bitmap b = v.image(o.optString("icon")); if (b != null) tall(b, x, y + 11, 60); tx += 78; }
            String num = items ? String.valueOf(o.optInt("c")) : used ? PanelText.t("used") : "", t = CompanionView.clean(o.optString("n"));
            float rw = num.isEmpty() ? 0 : wide(num, 38) + 18, rx = x + cw - (cols == 2 && i % 2 == 0 ? 34 : 8), ts = fit(t, rx - rw - tx, 40);
            left(cut(t, rx - rw - tx, ts), tx, y + 56, ts, used ? GREY : CREAM);
            if (!num.isEmpty()) right(num, rx, y + 56, 38, items ? CREAM : GREY);
            if (i % cols == 0) rule(y + rh - 1);
        }
        c.restore();
        bar(W - 32, y0, h, rows * rh, sc);
    }

    /** The warning touched: the moogle tells the whole of it. */
    private void told() {
        plain(0x98080604);
        c.drawRect(0, 0, W, H, fill);
        hit(0, 0, W, H, CompanionView.H_DS, HOME);
        Missables.Stretch m = v.missOn ? Missables.at(s.optInt("sc")) : null;
        List<String> out = new ArrayList<>();
        String[] t = m == null ? new String[] { PanelText.t("Nothing can be missed right now, kupo.") } : Missables.things(m);
        for (int i = 0; i < t.length; i++) { if (i > 0) out.add(""); out.addAll(wrap(t[i], 800, 36)); }
        float lh = 50, gap = 24, body = 0, head = m == null ? 40 : 100;
        for (String q : out) body += q.isEmpty() ? gap : lh;
        float h = Math.max(290, Math.min(H - 120, body + head + 50)), y = (H - h) / 2;
        window(50, y, W - 100, h, false, false);
        tall(art("Icon_help_mog_hand_2"), 84, y + Math.min(h / 2 - 110, 60), 220);
        if (m != null) { String q = Missables.heading(m); float ts = fit(q, 820, 40); left(cut(q, 826, ts), 320, y + 76, ts, GOLD); }
        float y1 = y + head, room = h - head - 36, sc = v.listScroll(px(50, y1, W - 100, room), body * k, -1, 0) / k, ty = y1 + 38 - sc;
        c.save();
        c.clipRect(310, y1, W - 84, y1 + room);
        for (String q : out) { if (!q.isEmpty()) left(q, 320, ty, 36, CREAM); ty += q.isEmpty() ? gap : lh; }
        c.restore();
        bar(W - 80, y1, room, body, sc);
    }

    private List<String> wrap(String t, float max, float size) {
        List<String> out = new ArrayList<>();
        StringBuilder a = new StringBuilder();
        for (String q : t.split(" ")) {
            if (a.length() > 0 && wide(a + " " + q, size) > max) { out.add(a.toString()); a.setLength(0); }
            if (a.length() > 0) a.append(' ');
            a.append(q);
        }
        if (a.length() > 0) out.add(a.toString());
        return out;
    }

    private static String clock(long t) { return String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60); }

    private void records() {
        stone();
        title("Records");
        JSONObject q = s.optJSONObject("counters");
        if (q == null) q = new JSONObject();
        long t = s.optLong("time"), over = 12 * 3600 - t;
        String[][] r = {
            { "Time", clock(t) }, { "Gil", String.format(Locale.US, "%,d", s.optLong("gil")) },
            { "Excalibur II (12 h)", over > 0 ? PanelText.left(clock(over)) : PanelText.t("time is up") },
            { "Successful steals", q.has("steals") ? q.optString("steals") : "-" }, { "Treasure hunter points", q.has("treasure") ? q.optString("treasure") : "-" },
            { "Chocographs", q.has("chocographs") ? q.optInt("chocographs") + " / 24" : "-" }, { "Frogs caught", q.has("frogs") ? q.optString("frogs") : "-" },
            { "Dragons slain", q.has("dragons") ? q.optString("dragons") : "-" },
            { "Cards (won / lost / draw)", q.has("cardW") ? q.optInt("cardW") + " / " + q.optInt("cardL") + " / " + q.optInt("cardD") : "-" } };
        float rh = (H - 264) / (float) r.length;
        for (int i = 0; i < r.length; i++) {
            float y = 238 + i * rh;
            left(PanelText.t(r[i][0]), 48, y + rh / 2 + 15, 40, TEAL);
            right(r[i][1], W - 48, y + rh / 2 + 16, 44, i == 2 ? GOLD : CREAM);
            if (i < r.length - 1) rule(y + rh);
        }
    }

    /** The moogle's window: the other pages, and the app's own tools under them. */
    private void more() {
        stone();
        window(10, 14, W - 20, H - 24, false, false);
        tall(art("Icon_help_mog_dialog"), 64, 36, 220);
        inked(PanelText.t("Back"), 160, 290, 34, CREAM, INK, Paint.Align.CENTER);
        hit(10, 14, 300, 296, CompanionView.H_DS, HOME);
        plain(0xFF1E222A);
        c.drawRect(324, 74, 1172, 212, fill);
        nine(art("Gray_dialog_frame_chat"), 310, 60, 880, 170, 30 / 81f, 74);
        String a = PanelText.t("What are you looking for, kupo?"), b = PanelText.t("Touch the book for the guide.");
        left(a, 362, v.guideOn ? 134 : 160, fit(a, 780, 42), CREAM);
        if (v.guideOn) left(b, 362, 192, fit(b, 780, 34), GREY);
        String[] names = { "Items", "Key items", "Abilities", "World map", "Can be missed", "Records" },
                icons = { "Icon_item22_06", "Icon_item35_03", "Icon_skill_stone_on", "Icon_icon_world_map", "Icon_icon_new_exclamation", "Icon_icon_time" };
        int[] pages = { ITEMS, KEYS, ABIL, WORLD, MISS, RECORDS };
        for (int i = 0; i < names.length; i++)
            button(48 + (i % 2) * 580, 320 + (i / 2) * 104, 564, 96, PanelText.t(names[i]), icons[i], false, false, CompanionView.H_DS, pages[i]);
        // Menu, Guide, Leave: three to the row, two without the guide
        float cw = v.guideOn ? 372 : 564, step = v.guideOn ? 387 : 580, cx = 48;
        button(cx, 632, cw, 96, PanelText.t("Menu"), "Icon_icon_equip_1", false, false, CompanionView.H_CMD, CompanionView.CMD_MENU);
        if (v.guideOn) button(cx += step, 632, cw, 96, PanelText.t("Guide"), "General_mbook_01", false, false, CompanionView.H_BOOK, 0);
        button(cx + step, 632, cw, 96, PanelText.t("Leave"), null, false, false, CompanionView.H_CMD, CompanionView.CMD_LEAVE);
        rule(752);
        String[] tools = { "Save state", "Load state", "Speed", "No battles", "Battle assist", "9999 damage" };
        int[] cmds = { CompanionView.CMD_SAVE, CompanionView.CMD_LOAD, CompanionView.CMD_SPEED, CompanionView.CMD_BATTLES, CompanionView.CMD_BPLUS, CompanionView.CMD_DMG };
        for (int i = 0; i < (v.speedOnly ? 3 : 6); i++) {
            boolean on = v.isOn(cmds[i]);
            String t = i == 2 && on ? PanelText.speed(v.speedText()) : PanelText.t(tools[i]);
            button(48 + (i % 3) * 387, 774 + (i / 3) * 138, 372, 124, t, null, true, on, CompanionView.H_CMD, cmds[i]);
        }
    }
}
