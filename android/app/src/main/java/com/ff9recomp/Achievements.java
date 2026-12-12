package com.ff9recomp;

import android.content.Context;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Achievements the game unlocks on this device: the host's Steam wrapper stand-in writes each
 * one's Steam API name to files/achievements.txt (src/host/win32.c, FF9_ACHIEVEMENTS). The launcher
 * lists them; SteamLink sends them to the player's Steam account when they have signed in.
 */
final class Achievements {
    private Achievements() {}

    static File file(Context c) { return new File(new GameInstall(c).files, "achievements.txt"); }

    static List<String> unlocked(Context c) {
        List<String> out = new ArrayList<>();
        try {
            for (String l : Files.readAllLines(file(c).toPath(), StandardCharsets.UTF_8)) {
                l = l.trim();
                if (!l.isEmpty() && !out.contains(l)) out.add(l);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** The game's own names for its ids, "id name" lines the engine writes from the game's gpgsID
     *  table (src/engine/Core/AchievementNames.cs, GitHub #99). */
    static File namesFile(Context c) { return new File(new GameInstall(c).files, "achievement-names.txt"); }

    static Map<String, String> names(Context c) {
        Map<String, String> out = new HashMap<>();
        try {
            for (String l : Files.readAllLines(namesFile(c).toPath(), StandardCharsets.UTF_8)) {
                int sp = l.indexOf(' ');
                if (sp > 0) out.put(l.substring(0, sp), l.substring(sp + 1).trim());
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** An id made readable (no game text is shipped): the game's name for it, "achievement_over_the_moon"
     *  -> "Over the moon"; else, for the game's opaque ids ("CgkIgrPmjcATEAIQKA"), "Achievement 40",
     *  the number the id carries; else "FF9_ACH_THE_PLAN" -> "The plan". */
    static String pretty(String id, Map<String, String> names) {
        String n = names == null ? null : names.get(id);
        if (n != null && !n.isEmpty()) return words(n);
        int num = number(id);
        if (num >= 0) return "Achievement " + num;
        return words(id);
    }

    static String pretty(String id) { return pretty(id, null); }

    private static String words(String id) {
        String s = id.replaceFirst("(?i)^(ff9_)?(ach(ievement)?_)?", "").replace('_', ' ').trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return id;
        Matcher m = Pattern.compile("(?<= )(i{1,3}|iv|vi{0,3}|ix|x)$").matcher(s);
        if (m.find()) s = s.substring(0, m.start()) + m.group(1).toUpperCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** The achievement number in a Google Play style id (base64 of a small protobuf whose last field,
     *  tag 0x10, is the number), or -1. */
    static int number(String id) {
        if (!id.startsWith("CgkI")) return -1;
        try {
            byte[] b = Base64.getUrlDecoder().decode(id.replace('+', '-').replace('/', '_').replace("=", ""));
            int n = b.length;
            if (n >= 2 && (b[n - 2] & 0xFF) == 0x10 && (b[n - 1] & 0x80) == 0) return b[n - 1];
            if (n >= 3 && (b[n - 3] & 0xFF) == 0x10 && (b[n - 2] & 0x80) != 0 && (b[n - 1] & 0x80) == 0)
                return (b[n - 2] & 0x7F) | (b[n - 1] << 7);
        } catch (IllegalArgumentException ignored) { }
        return -1;
    }

    static String steamNote(Context c) {
        SteamLink s = new SteamLink(c);
        if (!s.active()) return "not signed in (Sign in to Steam, below)";
        int w = s.waiting();
        return "signed in as " + s.accountName() + (w > 0 ? ", " + w + " waiting to be sent" : ", all sent");
    }
}
