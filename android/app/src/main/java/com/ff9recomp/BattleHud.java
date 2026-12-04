package com.ff9recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * The battle's HP on the top screen while the touch battle menu is on the second screen and the
 * game's own battle windows are hidden (Settings > Screens > Battle menu: second screen only; as
 * FF7Recomp 2.0.20): the enemies' names and HP bars in the top-left corner, the party's names, HP
 * and ATB in the bottom-right corner, drawn straight over the battle with no windows. Whoever the
 * game's target hand is on is drawn gold with a ▸ (a whole side when the action hits all of it).
 * The state is the companion snapshot (Core/Companion.cs). Never touchable: the game keeps all input.
 */
final class BattleHud extends View {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private JSONObject state = new JSONObject();
    private String last = "";
    private boolean shown, fontTried;
    private long fontChecked;

    private static final int WHITE = 0xFFFFFFFF, GOLD = 0xFFFFD24A, LOW = 0xFFFF9A6A;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            boolean battle = false;
            String s = GameActivity.companionState();
            if (s != null && !s.equals(last)) {
                last = s;
                try { state = new JSONObject(s); } catch (Exception e) { state = new JSONObject(); }
            }
            battle = "battle".equals(state.optString("mode"));
            boolean on = battle && CompanionView.battleMenuActive();
            if (on || shown) invalidate();
            shown = on;
            if (on) loadFont();
            handler.postDelayed(this, battle ? 66 : 400);
        }
    };

    BattleHud(Context c) {
        super(c);
        setFocusable(false);
        setClickable(false);
        setWillNotDraw(false);
        Typeface bold = Typeface.create("sans-serif-medium", Typeface.BOLD);
        text.setTypeface(bold);
        edge.setTypeface(bold);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeJoin(Paint.Join.ROUND);
        edge.setColor(0xFF000000);
    }

    /** The game's own font, once the engine has copied it for the panels (as CompanionView). */
    private void loadFont() {
        if (fontTried || SystemClock.uptimeMillis() - fontChecked < 1000) return;
        fontChecked = SystemClock.uptimeMillis();
        java.io.File f = new java.io.File(new java.io.File(new GameInstall(getContext()).files, "worldmap"), "game_font.ttf");
        if (!f.isFile()) return;
        fontTried = true;
        try {
            Typeface tf = Typeface.createFromFile(f);
            text.setTypeface(tf);
            edge.setTypeface(tf);
        } catch (RuntimeException ignored) { }
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); handler.post(poll); }
    @Override protected void onDetachedFromWindow() { handler.removeCallbacks(poll); super.onDetachedFromWindow(); }

    /** Each enemy's name as the HUD and the target list show it, by battle index: "Goblin A",
     *  "Goblin B" when a name repeats. */
    static Map<Integer, String> enemyLabels(JSONArray en) {
        Map<Integer, String> out = new HashMap<>();
        Map<String, Integer> count = new HashMap<>(), seen = new HashMap<>();
        for (int i = 0; en != null && i < en.length(); i++) {
            JSONObject e = en.optJSONObject(i);
            if (e != null) count.merge(name(e), 1, Integer::sum);
        }
        for (int i = 0; en != null && i < en.length(); i++) {
            JSONObject e = en.optJSONObject(i);
            if (e == null) continue;
            String n = name(e);
            int k = seen.merge(n, 1, Integer::sum) - 1;
            out.put(e.optInt("bi", -1), count.get(n) > 1 ? n + " " + (char) ('A' + Math.min(25, k)) : n);
        }
        return out;
    }

    private static String name(JSONObject e) {
        String n = CompanionView.clean(e.optString("name"));
        return n.isEmpty() ? "Enemy" : n;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!shown) return;
        final float s = getHeight() / 1080f, W = getWidth(), H = getHeight();
        JSONObject bm = state.optJSONObject("bm");
        boolean tgt = bm != null && "tgt".equals(bm.optString("g"));
        int ct = tgt ? bm.optInt("ct") : 0, cur = tgt ? bm.optInt("cur", -1) : -1;
        boolean allFoes = ct == 1 || ct == 3, allParty = ct == 2 || ct == 3;
        int handBi = -1;                       // the unit the game's hand is on
        if (tgt && cur >= 0) {
            JSONArray side = bm.optJSONArray(cur < 1000 ? "en" : "pl");
            int idx = cur % 1000;
            for (int i = 0; side != null && i < side.length(); i++) {
                JSONObject t = side.optJSONObject(i);
                if (t != null && t.optInt("i") == idx) handBi = t.optInt("bi", -1);
            }
        }
        boolean handOnFoe = cur >= 0 && cur < 1000;

        // the enemies, top left: a name and an HP bar each (two columns past three); below where
        // the FPS counter would be, should it be moved there
        JSONArray en = state.optJSONArray("enemies");
        Map<Integer, String> labels = enemyLabels(en);
        int alive = 0;
        for (int i = 0; en != null && i < en.length(); i++) {
            JSONObject e = en.optJSONObject(i);
            if (e != null && e.optLong("hp") > 0) alive++;
        }
        float colW = 330 * s, gapX = 34 * s, rowH = 64 * s, x0 = 28 * s, y0 = 58 * s;
        int k = 0;
        for (int i = 0; en != null && i < en.length(); i++) {
            JSONObject e = en.optJSONObject(i);
            if (e == null || e.optLong("hp") <= 0) continue;
            int col = alive > 3 ? k % 2 : 0, row = alive > 3 ? k / 2 : k;
            float x = x0 + col * (colW + gapX), y = y0 + row * rowH;
            boolean lit = tgt && (allFoes || (handOnFoe && handBi == e.optInt("bi", -2)));
            String nm = labels.get(e.optInt("bi", -1));
            label(c, (lit ? "▸ " : "") + nm, x, y + 30 * s, 32 * s, colW, lit ? GOLD : WHITE, Paint.Align.LEFT);
            double f = (double) e.optLong("hp") / Math.max(1, e.optLong("mhp"));
            bar(c, x, y + 42 * s, colW, 7 * s, f, hpColor(f), s);
            k++;
        }

        // the party, bottom right: name and HP, an HP bar, a thin ATB line
        JSONArray party = state.optJSONArray("party");
        int np = party == null ? 0 : party.length();
        float pw = 340 * s, prow = 76 * s, px = W - 28 * s - pw, py = H - 22 * s - np * prow;
        for (int i = 0; i < np; i++) {
            JSONObject m = party.optJSONObject(i);
            if (m == null) continue;
            float y = py + i * prow;
            long hp = m.optLong("hp"), mhp = Math.max(1, m.optLong("mhp"));
            double f = (double) hp / mhp;
            boolean lit = tgt && (allParty || (!handOnFoe && cur >= 1000 && handBi == m.optInt("bi", -2)));
            label(c, (lit ? "▸ " : "") + CompanionView.clean(m.optString("name")), px, y + 32 * s, 32 * s, pw * 0.62f, lit ? GOLD : WHITE, Paint.Align.LEFT);
            label(c, String.valueOf(hp), px + pw, y + 32 * s, 32 * s, pw * 0.38f, hp == 0 ? 0xFFE06050 : f <= 0.25 ? LOW : WHITE, Paint.Align.RIGHT);
            bar(c, px, y + 44 * s, pw, 7 * s, f, hpColor(f), s);
            double atb = m.optDouble("atb", 0) / Math.max(1, m.optDouble("matb", 1));
            if (hp > 0) bar(c, px, y + 55 * s, pw, 3.5f * s, atb, atb >= 1 ? GOLD : 0xFFF0E070, s);
        }
    }

    private static int hpColor(double f) { return f > 0.5 ? 0xFF7AD07A : f > 0.25 ? 0xFFE0B040 : 0xFFE05050; }

    /** A bar on a faint dark track, so the missing part shows over any background. */
    private void bar(Canvas c, float x, float y, float w, float h, double frac, int color, float s) {
        frac = Math.max(0, Math.min(1, frac));
        fill.setColor(0x8C000000);
        r.set(x - 1.5f * s, y - 1.5f * s, x + w + 1.5f * s, y + h + 1.5f * s);
        c.drawRoundRect(r, h, h, fill);
        if (frac <= 0) return;
        fill.setColor(color);
        r.set(x, y, x + (float) (w * frac), y + h);
        c.drawRoundRect(r, h / 2, h / 2, fill);
    }

    /** White (or gold) text with a dark outline, readable over the battle; shrunk to fit maxW. */
    private void label(Canvas c, String str, float x, float y, float size, float maxW, int color, Paint.Align a) {
        text.setTextSize(size);
        float w = text.measureText(str);
        if (w > maxW) size = Math.max(size * 0.7f, size * maxW / w);
        text.setTextSize(size);
        text.setTextAlign(a);
        text.setColor(color);
        edge.setTextSize(size);
        edge.setTextAlign(a);
        edge.setStrokeWidth(Math.max(3f, size / 7f));
        c.drawText(str, x, y, edge);
        c.drawText(str, x, y, text);
    }
}
