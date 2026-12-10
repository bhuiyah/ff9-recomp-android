package com.ff9recomp;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.util.List;

/**
 * The game's pictures on the panels (portraits, item icons, the window, the world map), which the engine saves once from
 * the running game (Core/Companion.cs) into files/worldmap. They were kept for good, so a mod's portraits or icons
 * turned on later never came to the panels (GitHub #94): when the mods that are on change, or one is updated, the
 * saved ones go before the game starts and come back from the game as it is now.
 */
final class PanelPictures {
    private PanelPictures() {}

    static void refresh(GameInstall gi) {
        try {
            File dir = new File(gi.files, "worldmap"), mark = new File(dir, "mods.txt");
            StringBuilder now = new StringBuilder("1\n");
            for (String m : Settings.activeFolders(Settings.iniLines(new File(gi.game, "Memoria.ini")))) {
                File f = new File(gi.mods, m);
                now.append(m).append(' ').append(f.lastModified()).append('\n');
            }
            String was = mark.isFile() ? new String(java.nio.file.Files.readAllBytes(mark.toPath()), java.nio.charset.StandardCharsets.UTF_8) : "";
            if (was.contentEquals(now)) return;
            File[] old = dir.listFiles((d, n) -> n.endsWith(".png") && (n.startsWith("ui_") || n.startsWith("world_map_")));
            if (old != null) for (File f : old) f.delete();
            dir.mkdirs();
            Reports.writeText(mark, now.toString());
        } catch (Exception e) {
            android.util.Log.w("FF9Recomp", "panel pictures: " + e);
        }
    }

    /** A saved picture, at most 2048 pixels across (a mod's world map can be far larger). */
    static Bitmap load(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 2048) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }
}
