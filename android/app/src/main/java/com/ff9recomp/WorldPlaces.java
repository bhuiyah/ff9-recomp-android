package com.ff9recomp;

import android.graphics.RectF;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The towns and other places on the world map, for both world map views (DsView, CompanionView), as
 * FF7Recomp 2.0.66/2.0.67's. Core/Companion.cs sends the game's own full map's points ("wpl": index,
 * x and y as fractions of the map picture, found, name: WMUIData.NavigationLocaition and LocationAvailable, the names of
 * FF9TextTool.GetTableText(0)). A place the game hasn't shown yet has its mark and no name. Where the
 * story goes next comes from the field scripts' writes of the ScenarioCounter (docs/NOTES.md, 1.0.64).
 */
final class WorldPlaces {
    static final int TOWN = 0, PLACE = 1, HIDDEN = 2;

    /** Memoria.WorldPlace numbers: towns first in the naming, chocobo spots and marsh huts last. */
    static int kind(int i) {
        switch (i) {
            case 2: case 6: case 14: case 18: case 19: case 25: case 31: case 33: case 34: case 40: case 48: return TOWN;
            case 5: case 20: case 22: case 29: case 30: case 38: case 41: case 46: case 50: case 55: case 56: case 57: case 58: case 59: return HIDDEN;
            default: return PLACE;
        }
    }

    static final class Place {
        int index, kind; float fx, fy; boolean found; String name;
        float sx, sy;      // on the screen
    }


    static List<Place> of(JSONObject s) {
        List<Place> out = new ArrayList<>();
        JSONArray a = s.optJSONArray("wpl");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONArray e = a.optJSONArray(i);
            if (e == null || e.length() < 5) continue;
            Place p = new Place();
            p.index = e.optInt(0);
            p.kind = kind(p.index);
            p.fx = (float) e.optDouble(1);     // the map picture's fractions, y down (Core/Companion.cs DotX, DotY)
            p.fy = (float) e.optDouble(2);
            p.found = e.optInt(3) == 1;
            p.name = CompanionView.clean(e.optString(4));
            out.add(p);
        }
        out.sort((x, y) -> x.kind - y.kind);
        return out;
    }

    // ---- where the story goes next: for a ScenarioCounter below each value, the place whose fields set it
    // (every field script's constant writes of the counter, kept where the area is a place on the map)
    private static final int[] UNTIL = { 1900, 2400, 2540, 2900, 3700, 3740, 3900, 4470, 4600, 4980, 5200, 5598, 5690, 5990, 6130, 6212, 6310, 6890,
            7300, 7750, 8800, 9200, 9250, 9370, 9450, 9600, 9790, 9890, 9950, 10100, 10400, 10595, 11100, 12000 };
    private static final int[] PLACE_OF = { 2, 3, 12, 14, 25, 17, 18, 6, 2, 19, 2, 23, 25, 32, 33, 31, 33, 34,
            2, 6, 2, 25, 28, 25, 31, 28, 42, 28, 48, 25, 2, 45, 31, 54 };

    /** The place (Memoria.WorldPlace) the story leads to now, -1 none. */
    static int next(int sc) {
        if (sc <= 0) return -1;
        for (int i = 0; i < UNTIL.length; i++) if (sc < UNTIL[i]) return PLACE_OF[i];
        return -1;
    }

    /**
     * Where each name goes: the first places choose first, 8 spots round the mark, never over another
     * name or mark, nor over what is in busy. Returns, per place, {x, baseline, align (0 left, 1 right,
     * 2 centre)} or null where none fits.
     */
    static float[][] names(List<Place> ps, float[] widths, float size, float r, RectF room, List<RectF> busy) {
        float[][] at = new float[ps.size()][];
        List<RectF> used = new ArrayList<>(busy);
        for (Place p : ps) used.add(new RectF(p.sx - r, p.sy - r, p.sx + r, p.sy + r));
        for (int i = 0; i < ps.size(); i++) {
            Place p = ps.get(i);
            if (widths[i] <= 0) continue;
            float w = widths[i], h = size * 1.15f, g = r + 6;
            float[][] spots = { { p.sx + g, p.sy + size * 0.36f, 0 }, { p.sx - g, p.sy + size * 0.36f, 1 }, { p.sx, p.sy - g, 2 }, { p.sx, p.sy + g + size * 0.8f, 2 },
                    { p.sx + g * 0.7f, p.sy - g * 0.7f, 0 }, { p.sx - g * 0.7f, p.sy - g * 0.7f, 1 }, { p.sx + g * 0.7f, p.sy + g * 0.7f + size * 0.7f, 0 }, { p.sx - g * 0.7f, p.sy + g * 0.7f + size * 0.7f, 1 } };
            for (float[] sp : spots) {
                float left = sp[2] == 0 ? sp[0] : sp[2] == 1 ? sp[0] - w : sp[0] - w / 2;
                RectF b = new RectF(left - 4, sp[1] - size, left + w + 4, sp[1] - size + h);
                if (!room.contains(b)) continue;
                boolean hit = false;
                for (RectF u : used) if (RectF.intersects(u, b)) { hit = true; break; }
                if (hit) continue;
                used.add(b);
                at[i] = sp;
                break;
            }
        }
        return at;
    }

    private WorldPlaces() { }
}
