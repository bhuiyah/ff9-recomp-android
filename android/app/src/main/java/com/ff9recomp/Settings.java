package com.ff9recomp;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The launcher's game settings. They live in the launcher's preferences (so a reset or replaced
 * Memoria.ini does not lose them) and are written into the imported game's Memoria.ini each time
 * the game starts; Memoria reads them from there. Only the keys below are touched: comments and
 * every other line of the file stay as they are.
 */
final class Settings {
    /** One setting: its preference key, the launcher's label and note, its choices, and what each writes. */
    static final class Option {
        final String key, label, note;
        final String[] choices;
        final int def;
        Option(String key, String label, String note, int def, String... choices) {
            this.key = key; this.label = label; this.note = note; this.def = def; this.choices = choices;
        }
        boolean isBool() { return choices.length == 0; }
    }

    static final Option[] OPTIONS = {
        new Option("fps", "Frame rate", "Original: fields 30, battles 15, as the game was made. Smooth: Memoria fills in frames.", 1,
                "Original", "Smooth 60", "Smooth 120"),
        new Option("start", "Start", "Continue: straight back to the place you were last (Memoria's autosave), skipping the title.", 0,
                "Title screen", "Continue"),
        new Option("quick_launch", "Quick Launch", "Opening the app starts the game straight away, without the launcher. Once each time the app opens: leaving the game comes back to the launcher.", 0),
        // GitHub #118 (as FF7Recomp's #153): like an app of its own, the game ends at the home screen
        new Option("close_after_game", "Close the app after the game", "When the game was started by Quick Launch or a home shortcut, leaving or quitting it closes the app too, back to the home screen, instead of showing this launcher. Not after a crash.", 0),
        new Option("launcher_rotation", "Launcher rotation", "Follow the device: the launcher turns upright with the phone, its menu across the top.", 0,
                "Landscape", "Follow the device"),
        new Option("resolution", "Resolution", "Lower draws fewer pixels: cooler and longer battery, softer picture. The screen scales it up for free.", 0,
                "Full", "75%", "50%", "25%"),
        new Option("widescreen", "Widescreen", "Fields and battles fill a 16:9 screen.", 1),
        // GitHub issues 4, 32 and 50: no black bars, by stretching (engine Gfx/Pipeline.cs, GameActivity)
        new Option("stretch", "Picture", "Black bars or a stretched picture: some areas are drawn 4:3, phones are wider than 16:9, and some handhelds are squarer than 4:3.", 0,
                "Keep its shape", "Stretch narrow areas", "Stretch everything to the screen"),
        // GitHub issues 2 and 8: the phone held upright (GameActivity.arrange)
        new Option("portrait", "Portrait (phones)", "Hold the phone upright: the game on top, the party panels and touch controls under it.", 0),
        // FF7Recomp's 1.1.35/1.1.36 (GameActivity.arrangeSide): one wide screen, the game and the panels beside each other
        new Option("side", "Side by side (wide screens)", "The game and the second screen's panels (party, map, items, Save/Load, speed) beside each other on one screen. Held upright it is like Portrait.", 0),
        new Option("side_left", "Side by side: panels on the left", "The panels at the game's left instead of its right. In the game, the button at the top of the panels hides them; the tab at the screen's edge brings them back.", 0),
        // as FF7Recomp's GitHub #87 (PanelButton)
        new Option("panel_button", "Button for the panels (one screen)", "A small button over the game, when it fills the screen, opens the second screen's panels (party, map, items, Save/Load, speed). "
                + "Their arrow, or a tap on the game beside them, closes them. Drag the button to move it. A controller button can do it too (Controls > Shortcuts).", 0),
        // GitHub #94, as FF7Recomp's #73 and #106 (GameActivity)
        new Option("rotation_lock", "Lock rotation", "Keeps the game the way it is set here when the phone is turned or lies flat. Portrait is for Portrait and Side by side.", 0,
                "Off", "Landscape", "Portrait"),
        new Option("pip", "Picture-in-picture", "When you switch to another app, the game goes on in a small window on top instead of going to the background, where Android may close it when memory runs low. Tap the window to bring the game back.", 0),
        new Option("skip_intros", "Skip logos", "Straight to the title screen.", 1),
        new Option("speed", "Speed-up booster", "How fast the game runs while the High Speed booster is on.", 1,
                "2x", "3x", "4x", "5x"),
        // as FF8Recomp 0.2.12 (its GitHub #18): 1.5x for "fast but playable"
        new Option("speed_steps", "Speed button", "What the Speed button (the panels', the touch BOOST row's, Select + R2) does. On / off uses the speed-up booster's speed above.", 0,
                "On / off", "1.5×, 2×, 3×", "1.5× on / off"),
        // GitHub #82: for players who don't want the cheats in the way
        new Option("speed_only", "Speed only (no cheats)", "No battles, Battle assist and 9999 damage aren't offered: the second screen's buttons and its Extras tab keep only Speed, and the touch pad's BOOST becomes a Speed button.", 0),
        new Option("bplus_revive", "Battle+ revives", "While Battle+ (the Battle Assistance booster) is on, a party member who falls gets up again with full HP and MP. Battles the story wants you to lose can't be lost that way: turn Battle+ off there.", 0),
        // GitHub #109 (engine Core/BattleCamera.cs)
        new Option("battle_camera", "Battle camera", "In battle the right stick turns the camera, L2 with the right stick up or down zooms, and R3 puts the game's own view back. While a spell or an attack's effect plays, the game's view returns by itself.", 1),
        new Option("boosters", "Boosters", "The game's own boosters: High Speed, Battle Assistance, No Encounters and more (in-game menu).", 1),
        new Option("turbo_dialog", "Fast dialog", "Holding confirm speeds text along.", 1),
        new Option("swap_confirm", "Swap confirm and cancel", "B confirms and A cancels (Japanese layout).", 0),
        new Option("analog_run", "Analog walk and run", "Walk or run by how far the stick is pushed.", 1),
        new Option("bottom_screen", "Second screen panels", "On two-screen devices: party HP/MP, ATB, enemies and gil on the second screen. Off leaves it to other apps.", 1),
        new Option("second_style", "Second screen look", "Panels: everything at once, with tabs and a command deck. DS view: as if FF9 had come out on the DS, one big thing at a time drawn with the game's own art: the area on FF9's parchment chart, the battle's command window, the help moogle for everything else. The DS view is the usual one since 1.0.55 (the user, as for FF7Recomp); on one screen the panels stay.", 1,
                "Panels", "DS view"),
        new Option("ds_view_below", "DS view on one screen too", "In the Portrait layout, the area under the game shows the DS view instead of the panels. Side by side keeps the panels, except held upright.", 0),
        new Option("bottom_buttons", "Second screen buttons", "The command deck under the panels, also where they are on the only screen: Menu, Save, Load, Speed, Battles, Battle+.", 1),
        new Option("panel_dim", "Dim the panels in cutscenes", "The second screen darkens while a scene plays and you have no control, and brightens when you have it again.", 1),
        new Option("battle_ui", "Battle menu", "Second screen only: in battle the second screen shows the game's battle menu with big buttons (the enemies, whose turn it is, the commands, spells, items and targets; a tap works it like the buttons do) and the game's own battle windows are hidden on the main screen while it shows. Both screens: the game's windows stay too. Main screen only: the game's own menu, as before.", 0,
                "Second screen only", "Both screens", "Main screen only"),
        new Option("battle_full", "Always the full view", "Battles open on the second screen with everything around the commands (the enemies, the tabs and the touch pad), as More shows it, instead of the commands alone. Close still shrinks it for that battle.", 0),
        new Option("missables", "Missable warnings", "On the panels' Auto tab: what can only be done in the stretch of the story you're in, before you move on for good. Only where you are now, so nothing ahead is spoiled.", 1),
        // GitHub #123: for players who don't use a guide
        new Option("guide_button", "Guide button", "The book on the second screen (panels and DS view) that opens a guide: Pixel Guide, or the guide page set here. Off takes it away everywhere.", 1),
        new Option("swap_screens", "Swap screens", "The game on the second screen and the panels on the main one (for devices whose main screen is the small one).", 0),
        new Option("touch_controls", "Touch controls", "Auto: on screen only when no controller is connected.", 0,
                "Auto", "Always", "Never"),
        // as FF7Recomp's GitHub #147
        new Option("touch_dpad", "D-pad style", "What the on-screen D-pad looks like. All of them press diagonals too.", 0,
                TouchControls.PAD_STYLES),
        new Option("panel_key", "Open the panels with", "On one screen, this controller button opens and closes the panels over the game, or hides and shows Side by side's. The game doesn't get it then.", 0,
                "Off", "Start", "L3", "R3"),
        // as FF7Recomp's GitHub #98
        new Option("touch_haptic", "Vibrate when pressed", "The on-screen buttons and the panels' buttons. System follows Android's touch vibration setting, which many phones have off.", 0,
                "System", "Always", "Off"),
        // GitHub #88, as FF7Recomp's #99 (Haptics)
        new Option("touch_haptic_strength", "Vibration strength", "How hard a press vibrates.", 1,
                "Light", "Medium", "Firm", "Strong"),
        new Option("touch_autohide", "Hide the touch controls after", "With no touch for that long they fade out (for movies or a clean screenshot); touch the screen to bring them back.", 0,
                "Never", "3 seconds", "5 seconds", "10 seconds"),
        new Option("rumble", "Rumble", "The game's vibration on the controller, or on the device.", 1, "Off", "Light", "Strong"),
        // GitHub #74: drawn on the GPU (engine Gfx/Crt.cs), with FF7Recomp's styles and switches (crt_style, crt_curvature, crt_vignette)
        new Option("crt_filter", "CRT filter", "An old TV's look over the game (scanlines on its 240 lines), and lines over the panels.", 0),
        // GitHub #94, as FF7Recomp's #132 (engine Gfx/Crt.cs)
        new Option("sharpen", "Sharpen", "Makes small details crisper, with hardly any work for the device; it helps most with Resolution below Full. The CRT filter's TV, Sharp monitor and Soft TV styles and RetroArch shaders don't use it.", 0,
                "Off", "10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "100%"),
        // GitHub #113 (engine Gfx/Crt.cs)
        new Option("saturation", "Colour saturation", "How strong the game's colours are: over 100% for a more vivid picture, for screens that look pale; under it for a softer one. It costs the device very little. The panels keep their own colours.", 2,
                "50%", "75%", "100%", "110%", "120%", "130%", "140%", "150%", "160%", "170%", "180%", "190%", "200%"),
        // GitHub #92: OnGUI mods are laid out for a PC screen (engine Gfx/Imgui.cs, Zoom)
        new Option("mod_overlay", "Mod overlay size", "Mods that draw their own windows and buttons over the game (a multiplayer mod's): larger ones are easier to tap on a phone.", 0,
                "100%", "125%", "150%", "175%", "200%", "250%"),
        new Option("show_fps", "Show FPS", "Frames per second in the top corner.", 0),
        new Option("menu_sounds", "Menu sounds", "The launcher's cursor sounds, FF9's own from your game files.", 1),
        new Option("music_volume", "Music volume", null, 4, "0%", "25%", "50%", "75%", "100%"),
        new Option("sound_volume", "Sound volume", null, 4, "0%", "25%", "50%", "75%", "100%"),
        // GitHub issue 23: voice mods' lines louder than the music (engine Native/Compat.InstallVoiceBoost)
        new Option("voice_boost", "Voice acting boost", "Voice mods (KupoMail): their lines louder, over the music. Lowering Music volume helps too.", 0,
                "Off", "125%", "150%", "200%", "300%"),
    };

    static final List<String> INTS = new ArrayList<>(), BOOLS = new ArrayList<>();
    static {
        for (Option o : OPTIONS) (o.isBool() ? BOOLS : INTS).add(o.key);
    }

    private Settings() {}

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("launcher", Context.MODE_PRIVATE); }

    /** Steam Cloud saves on Game files > Saves. Whether syncing is on, and the result of the last sync shown there. */
    static final String CLOUD_SAVES = "cloud_saves", CLOUD_LAST = "cloud_last";
    static boolean cloudSaves(Context c) { return prefs(c).getBoolean(CLOUD_SAVES, false); }
    /** Upload on the title screen's Cloud Data menu goes to Steam at once, while the game runs (GitHub issue 21). */
    static final String CLOUD_UPLOAD_NOW = "cloud_upload_now";
    static boolean cloudUploadNow(Context c) { return prefs(c).getBoolean(CLOUD_UPLOAD_NOW, true); }

    /** Colour saturation in percent (GitHub #113). */
    static int saturation(Context c) {
        Option o = find("saturation");
        return Integer.parseInt(o.choices[get(c, o)].replace("%", ""));
    }

    static int get(Context c, Option o) {
        SharedPreferences p = prefs(c);
        if (o.isBool()) return p.getBoolean(o.key, o.def != 0) ? 1 : 0;
        return Math.max(0, Math.min(o.choices.length - 1, p.getInt(o.key, o.def)));
    }

    static void set(Context c, Option o, int v) {
        if (o.isBool()) prefs(c).edit().putBoolean(o.key, v != 0).apply();
        else prefs(c).edit().putInt(o.key, v).apply();
    }

    static String valueText(Context c, Option o) {
        int v = get(c, o);
        return o.isBool() ? (v != 0 ? "On" : "Off") : o.choices[v];
    }

    /** The voice boost in percent (FF9_VOICE_BOOST), 100 = Memoria's own voice volume. */
    static int voiceBoost(Context c) {
        int[] pct = { 100, 125, 150, 200, 300 };
        return pct[get(c, find("voice_boost"))];
    }

    /** The mods' overlay size in percent (FF9_GUI_SCALE). */
    static int modOverlay(Context c) {
        int[] pct = { 100, 125, 150, 175, 200, 250 };
        return pct[get(c, find("mod_overlay"))];
    }

    /** The CRT filter's styles (GitHub #74, as FF7Recomp's #114): crt_style 0-3, Classic the old filter. */
    static final String[][] CRT_STYLES = {
        { "Classic", "Light scanlines and a stripe mask over the sharp picture" },
        { "TV", "Soft beams on 240 lines and a shadow mask" },
        { "Sharp monitor", "A studio monitor: crisp, dark scanlines and an aperture grille" },
        { "Soft TV", "A blurrier home TV: wide beams and a gentle mask" },
    };

    static int crtStyle(SharedPreferences p) { return Math.max(0, Math.min(CRT_STYLES.length - 1, p.getInt("crt_style", 0))); }

    /** CRT curvature switch; until it is set, what the style has in FF7Recomp (TV and Soft TV curved). */
    static boolean crtCurvature(SharedPreferences p) {
        if (p.contains("crt_curvature")) return p.getBoolean("crt_curvature", false);
        int s = crtStyle(p);
        return s == 1 || s == 3;
    }

    /** CRT vignette switch; until it is set, what the style has in FF7Recomp (Classic's soft vignette, as the old filter). */
    static boolean crtVignette(SharedPreferences p) {
        if (p.contains("crt_vignette")) return p.getBoolean("crt_vignette", false);
        return crtStyle(p) == 0;
    }

    /** FF9_CRT for the engine (Gfx/Crt.cs): "style:curvature:vignette", style 0 off, 1 Classic ... 4 Soft TV. */
    static String crtEnv(SharedPreferences p) {
        if (!p.getBoolean("crt_filter", false)) return "0:0:0";
        return (1 + crtStyle(p)) + ":" + (crtCurvature(p) ? 1 : 0) + ":" + (crtVignette(p) ? 1 : 0);
    }

    static Option find(String key) {
        for (Option o : OPTIONS) if (o.key.equals(key)) return o;
        return null;
    }

    /** Writes the settings into game/Memoria.ini (before the game starts). */
    static void apply(Context c, File game) throws IOException {
        File ini = new File(game, "Memoria.ini");
        if (!ini.isFile()) return;
        List<String> lines = iniLines(ini);
        int fps = get(c, find("fps"));
        // Original: the game's own rates (fields 30, battles 15, world 20); Smooth: Memoria draws
        // in-between frames at 60 or 120. Not -1 ("the display's rate"): 120 on the Thor, hot.
        put(lines, "Graphics", "BattleFPS", fps == 0 ? "15" : fps == 1 ? "60" : "120");
        put(lines, "Graphics", "FieldFPS", fps == 0 ? "30" : fps == 1 ? "60" : "120");
        put(lines, "Graphics", "WorldFPS", fps == 0 ? "20" : fps == 1 ? "60" : "120");
        put(lines, "Graphics", "WidescreenSupport", on(c, "widescreen"));
        put(lines, "Graphics", "SkipIntros", get(c, find("skip_intros")) != 0 ? "3" : "0");
        put(lines, "Cheats", "Enabled", on(c, "boosters"));
        put(lines, "Cheats", "SpeedFactor", String.valueOf(get(c, find("speed")) + 2));
        put(lines, "Control", "TurboDialog", on(c, "turbo_dialog"));
        put(lines, "Control", "SwapConfirmCancel", on(c, "swap_confirm"));
        put(lines, "AnalogControl", "Enabled", on(c, "analog_run"));
        put(lines, "Audio", "MusicVolume", String.valueOf(get(c, find("music_volume")) * 25));
        put(lines, "Audio", "SoundVolume", String.valueOf(get(c, find("sound_volume")) * 25));
        // SoLoud, the only sound system on Android. A Memoria.ini without a Backend line (GitHub
        // issue 20) left Memoria on the PC's SdLib: SoundLib.Awake failed, and the title screen's
        // setup with it, so its menu never took input.
        put(lines, "Audio", "Backend", "2");
        // TextFadeDuration 0 (Memoria settings' "Text appearing: At once" before 1.0.6): Memoria
        // shows a text's icons while their step < progress + fade, so with 0 an icon that ends
        // a text, as the A in the world map's "Enter with", never showed (GitHub issue 71).
        // 1 ms looks the same and shows it.
        String fade = MemoriaSettings.get(lines, "Interface", "TextFadeDuration");
        if (fade != null && fade.trim().equals("0")) put(lines, "Interface", "TextFadeDuration", "1");
        GameInstall gi = new GameInstall(c);
        tileSize(c, lines, gi.mods, game);   // the mods: the game folder, or Game files > Storage > Mods folder
        writeIni(ini, lines);
    }

    /**
     * Moguri's HD field backgrounds are cut in 64-pixel tiles, the game's own in 32 ([Graphics]
     * TileSize). Moguri 9 (MoguriMain) says so in its own Memoria.ini, which Memoria reads over the
     * main one; the older installer's MoguriFiles doesn't, and with TileSize = 32 every field
     * background came out as scrambled and black squares (GitHub issue 28). So: an active Moguri
     * backgrounds folder that doesn't set it gets 64, and the game's 32 comes back once it is off.
     */
    static void tileSize(Context c, List<String> lines, File mods, File game) {
        boolean moguri = false;
        for (String f : activeFolders(lines)) {
            if (setsTileSize(new File(mods, f))) return;     // that mod decides
            String n = f.toLowerCase(java.util.Locale.ROOT);
            if (n.startsWith("moguri") && !n.contains("video") && !n.contains("soundtrack") && !n.contains("music")) { moguri = true; break; }
        }
        SharedPreferences p = prefs(c);
        if (moguri) {
            put(lines, "Graphics", "TileSize", "64");
            p.edit().putBoolean("tile_size_64", true).apply();
        } else if (p.getBoolean("tile_size_64", false) || (tileIs64(lines) && (moguriInstalled(mods) || moguriInstalled(game)))) {
            // Moguri off (All off, a profile without it): the game's own backgrounds need 32 again.
            // The import also wrote 64 for an installed Moguri, without the flag above (scrambled
            // fields with every mod off, found testing the "original game" setup)
            put(lines, "Graphics", "TileSize", "32");
            p.edit().remove("tile_size_64").apply();
        }
    }

    /** [Mod] FolderNames: the active mod folders, highest priority first. */
    static List<String> activeFolders(List<String> lines) {
        List<String> r = new ArrayList<>();
        java.util.regex.Pattern key = java.util.regex.Pattern.compile("^\\s*FolderNames\\s*=(.*)$");
        java.util.regex.Pattern quoted = java.util.regex.Pattern.compile("\"([^\"]*)\"");
        for (String l : lines) {
            java.util.regex.Matcher m = key.matcher(l);
            if (!m.matches()) continue;
            java.util.regex.Matcher q = quoted.matcher(m.group(1));
            while (q.find()) if (!q.group(1).trim().isEmpty()) r.add(q.group(1).trim());
            break;
        }
        return r;
    }

    private static boolean tileIs64(List<String> lines) {
        for (String l : lines) if (l.trim().matches("(?i)TileSize\\s*=\\s*64")) return true;
        return false;
    }

    /** A Moguri backgrounds folder is in this folder (on or off). */
    private static boolean moguriInstalled(File game) {
        String[] names = game.list();
        if (names != null) for (String f : names) {
            String n = f.toLowerCase(java.util.Locale.ROOT);
            if (n.startsWith("moguri") && !n.contains("video") && !n.contains("soundtrack") && !n.contains("music") && new File(game, f).isDirectory()) return true;
        }
        return false;
    }

    private static boolean setsTileSize(File modFolder) {
        File ini = new File(modFolder, "Memoria.ini");
        if (!ini.isFile()) return false;
        try {
            for (String l : iniLines(ini))
                if (l.trim().matches("(?i)TileSize\\s*=\\s*\\d+")) return true;
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    static void writeIni(File ini, List<String> lines) throws IOException {
        writeIni(ini, iniBytes(String.join("\n", lines) + "\n"));
    }

    /**
     * Memoria.ini's text. Memoria (on .NET 8) reads and writes it as UTF-8, so that is what it is
     * read as here. One this launcher wrote before 0.1.59 holds Latin-1 for accented mod folder
     * names ("Tradução Português Brasil"), which is not valid UTF-8: that is read as Latin-1 and
     * written back as UTF-8. Memoria read those Latin-1 names as "Tradu??o", never found the
     * folder, and the translation stayed off (GitHub issue 66).
     */
    static String iniText(byte[] b) {
        String s;
        try {
            s = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            s = new String(b, StandardCharsets.ISO_8859_1);
        }
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    static String iniText(File ini) throws IOException { return iniText(Files.readAllBytes(ini.toPath())); }

    /** Memoria.ini's lines (see iniText). */
    static List<String> iniLines(File ini) throws IOException {
        List<String> r = new ArrayList<>(java.util.Arrays.asList(iniText(ini).split("\r?\n", -1)));
        if (!r.isEmpty() && r.get(r.size() - 1).isEmpty()) r.remove(r.size() - 1);   // as readAllLines
        return r;
    }

    /** Text for Memoria.ini, as UTF-8 (what Memoria reads). */
    static byte[] iniBytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }

    /** Writes Memoria.ini. One saved by a file manager or a PC (GitHub issue 9) can belong to
     *  another app and be read-only to this one: then a new file takes its place (the folder is
     *  this app's, so it can remove the old one). */
    static void writeIni(File ini, byte[] b) throws IOException {
        try {
            Files.write(ini.toPath(), b);
            return;
        } catch (IOException e) {
            File tmp = new File(ini.getPath() + ".new");
            Files.write(tmp.toPath(), b);
            if (ini.exists() && !ini.delete()) { tmp.delete(); throw new IOException("cannot replace " + ini.getName() + ": " + e.getMessage()); }
            if (!tmp.renameTo(ini)) throw new IOException("cannot write " + ini.getName());
            android.util.Log.i("FF9Recomp", "replaced " + ini.getName() + " (" + e + ")");
        }
    }

    private static String on(Context c, String key) { return get(c, find(key)) != 0 ? "1" : "0"; }

    /** Sets "Key = value" in [section] (the first such line), adding it at the section's end if absent. */
    static void put(List<String> lines, String section, String key, String value) {
        int start = -1, end = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.startsWith("[") && t.endsWith("]")) {
                if (start >= 0) { end = i; break; }
                if (t.substring(1, t.length() - 1).trim().equalsIgnoreCase(section)) start = i;
            }
        }
        if (start < 0) {
            lines.add("");
            lines.add("[" + section + "]");
            lines.add(key + " = " + value);
            return;
        }
        for (int i = start + 1; i < end; i++) {
            String t = lines.get(i).trim();
            if (t.startsWith(";") || t.startsWith("#")) continue;
            int eq = t.indexOf('=');
            if (eq > 0 && t.substring(0, eq).trim().equalsIgnoreCase(key)) {
                lines.set(i, key + " = " + value);
                return;
            }
        }
        int at = end;
        while (at > start + 1 && lines.get(at - 1).trim().isEmpty()) at--;
        lines.add(at, key + " = " + value);
    }
}
