package com.ff9recomp;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RetroAchievements online, Casual mode only (as FF7Recomp 2.0.33). RetroAchievements lets recomps and
 * decomps use an existing set (Dec 2026) when they use it as it is, never submit Hardcore unlocks
 * and send a User-Agent of their own. So:
 *  - the player signs in to their own RA account (the token is kept, the password never is),
 *  - before each start the launcher downloads RA's Final Fantasy IX (PlayStation) set, as RA
 *    publishes it, by its game id (no disc hash is claimed: this is not the disc),
 *  - every request says "FF9Recomp/<version> ..." and every unlock is sent with h=0.
 * The set reads PS1 RAM. This is the PC game, so the engine fills in the parts that are known
 * (Core/RetroAchievements.cs) and the host evaluates the set against them (src/host/ra.c). An
 * achievement only runs when every address it reads is filled in (MIRRORS) and it follows no
 * pointers, so nothing unlocks from memory nobody filled in; the rest show as "not in this port
 * yet". The game appends unlocks to achievements/ra-pending.txt; GameActivity sends them (sync())
 * while you play, the launcher at the next start.
 */
final class RetroAchievementsLink {
    static final String TAG = "FF9RA";
    static final int GAME_ID = 11247;          // Final Fantasy IX (PlayStation) on retroachievements.org (37815 and 38011 are subsets)
    static final int CONSOLE_PS1 = 12;
    // RA adds a notice "achievement" (101000001, 'Warning: Unknown Emulator', 1=1) for clients it
    // does not list; rcheevos treats ids from here up as such notices
    static final long WARNING_IDS = 101000000L;
    private static final String HOST = "https://retroachievements.org/dorequest.php";
    private static final String RCHEEVOS = "12.5.0";
    // the PS1 RAM the engine fills in (Core/RetroAchievements.cs; the two lists go together): {start, end} pairs
    static final long[][] MIRRORS = mirrors();
    // the pointers it keeps (the four of the party, the first enemy, Moguo): what they lead to is filled in too
    private static final List<Long> POINTERS = java.util.Arrays.asList(0x8B79CL, 0x8B7A0L, 0x8B7A4L, 0x8B7A8L, 0x109260L, 0xCE270L);

    private static long[][] mirrors() {
        List<long[]> m = new ArrayList<>(java.util.Arrays.asList(new long[][] {
                { 0xBD990, 0xBD992 },            // field, world map, battle or ending
                { 0x7AEF0, 0x7B6F0 },            // the event variables
                { 0x8980C, 0x8980D },            // the disc
                { 0x8B25A, 0x8B260 },            // the place, the field, the battle
                { 0x7F87A, 0x7F87C },            // the music's tempo
                { 0x8B79C, 0x8B7B4 },            // the party, gil
                { 0x8B7B8, 0x8B7B9 },            // frogs
                { 0x8B7BE, 0x8B7BF },            // how the battle ended
                { 0x8B9C4, 0x8BA04 },            // key items
                { 0x8B02C, 0x8B030 },            // play time
                { 0x76F74, 0x76F78 },            // the countdown
                { 0x7BBB0, 0x7BBB2 }, { 0x7BBA8, 0x7BBA9 }, { 0x77E8A, 0x77E8B },   // rope jumps, the sword fight
                { 0xAE4B8, 0xAE4B9 }, { 0xAE4C0, 0xAE4C1 },                          // the ending
                { 0x109B30, 0x109B32 },          // which battle
                { 0x108F24, 0x108F2A }, { 0x108FF4, 0x108FFA }, { 0x1090C4, 0x1090CA }, { 0x109194, 0x10919A },   // the party's HP, MP, ATB
                { 0x109264, 0x10926A }, { 0x109334, 0x10933A }, { 0x109404, 0x10940A },                             // the enemies'
                { 0x109279, 0x10927A },          // the first enemy's KO
                { 0x10996C, 0x109974 }, { 0x109888, 0x109889 }, { 0x1FFDCE, 0x1FFDD0 },   // who acts on whom, the damage shown
                { 0x77E78, 0x77E7A },            // Baku's question
                { 0x77E73, 0x77E74 }, { 0x7714C, 0x7714E }, { 0x77F18, 0x77F1C },         // the Fish Man
                { 0x77E96, 0x77E97 }, { 0x77E8F, 0x77E90 },                               // Fossil Roo, the Nero brothers
                { 0x78008, 0x78009 }, { 0x7804C, 0x7804D },                               // Cid and the pie
                { 0x7BB14, 0x7BB15 },            // the Gastro Fork
                { 0x83248, 0x83249 }, { 0x8324A, 0x8324E }, { 0x1F4D6C, 0x1F4D6E },       // Tetra Master, the card menu
                { 0xAE3EC, 0xAE3ED }, { 0x73930, 0x73931 },                               // the blackjack game
        }));
        for (int i = 0; i < 5; i++) {            // whose each card is
            m.add(new long[] { 0x1FFA04 + i * 0x3C, 0x1FFA05 + i * 0x3C });
            m.add(new long[] { 0x1FFB30 + i * 0x3C, 0x1FFB31 + i * 0x3C });
        }
        for (int i = 0; i < 8; i++) {            // each character: magic stones, equipment, AP
            long a = 0x8B28C + i * 0x90;
            m.add(new long[] { a + 0x17, a + 0x18 });
            m.add(new long[] { a + 0x1F, a + 0x20 });
            m.add(new long[] { a + 0x39, a + 0x3E });
            m.add(new long[] { a + 0x58, a + 0x88 });
        }
        return m.toArray(new long[0][]);
    }

    private final Context ctx;
    private final File account, owner, expired, dir;

    RetroAchievementsLink(Context c) {
        ctx = c;
        account = new File(c.getFilesDir(), "retroachievements.txt");   // app-private storage
        owner = new File(account.getPath() + ".last");                  // whose the waiting unlocks are, also after a sign-out
        expired = new File(account.getPath() + ".expired");
        dir = dir(c);
    }

    static File dir(Context c) { return new File(new GameInstall(c).files, "achievements"); }

    // ------------------------------------------------------------------ account
    String user() { String[] a = readAccount(); return a == null ? null : a[0]; }
    boolean signedIn() { return readAccount() != null; }

    /** RetroAchievements no longer takes the kept sign-in: unlocks wait here until the player signs in again. */
    boolean signInExpired() { return expired.isFile(); }

    private String[] readAccount() {
        try {
            String[] t = new String(Files.readAllBytes(account.toPath()), StandardCharsets.UTF_8).trim().split("\t");
            return t.length == 2 && !t[0].isEmpty() && !t[1].isEmpty() ? t : null;
        } catch (Exception e) { return null; }
    }

    /** Sign in with the player's own username and password; only the token is stored. */
    String signIn(String user, String password) throws Exception {
        JSONObject r = post("login2", "u", user.trim(), "p", password);
        if (!r.optBoolean("Success")) throw new Exception(error(r, "RetroAchievements did not accept the sign-in."));
        String name = r.optString("User", user.trim()), token = r.optString("Token");
        if (token.isEmpty()) throw new Exception("RetroAchievements sent no token.");
        switchOwner(name);
        Files.write(account.toPath(), (name + "\t" + token).getBytes(StandardCharsets.UTF_8));
        expired.delete();
        return name;
    }

    /** The unlocks waiting here were earned by the account that was signed in. Another one signing in must not
     *  get them: they are put aside (ra-waiting-NAME.txt) and come back when their own account signs in. */
    private synchronized void switchOwner(String name) throws Exception {
        dir.mkdirs();
        String was = owner.isFile() ? new String(Files.readAllBytes(owner.toPath()), StandardCharsets.UTF_8).trim() : "";
        if (!was.isEmpty() && !was.equalsIgnoreCase(name)) {
            for (String f : new String[] { "ra-sending.txt", "ra-pending.txt" }) {
                File w = new File(dir, f);
                append(waitingFile(was), lines(w));
                w.delete();
            }
            new File(dir, "ra-unlocks.txt").delete();              // the other account's; prepare() gets this one's
            File mine = waitingFile(name);
            append(new File(dir, "ra-pending.txt"), lines(mine));
            mine.delete();
        }
        write(owner, name);
    }

    private File waitingFile(String user) {
        return new File(dir, "ra-waiting-" + user.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_") + ".txt");
    }

    void signOut() {
        expired.delete();
        account.delete();
        new File(dir, "ra-set.txt").delete();
    }

    // ------------------------------------------------------------------ before a start
    /** Downloads the set and your unlocks; writes the runnable part for the game
     *  (achievements/ra-set.txt) and all of it for the launcher (ra-all.txt). Returns a summary. */
    String prepare() throws Exception {
        String[] a = readAccount();
        if (a == null) { new File(dir, "ra-set.txt").delete(); return null; }
        dir.mkdirs();
        JSONObject r = post("patch", "u", a[0], "t", a[1], "g", String.valueOf(GAME_ID));
        if (signInRefused(r)) throw expired();
        if (!r.optBoolean("Success", r.has("PatchData"))) throw new Exception(error(r, "Could not get the achievement set."));
        expired.delete();                                          // the sign-in works
        try { sync(); }                                            // anything still waiting
        catch (Exception e) { if (signInExpired()) throw e; Log.w(TAG, "unlocks wait: " + e.getMessage()); }
        JSONObject p = r.getJSONObject("PatchData");
        if (p.optInt("ConsoleID") != CONSOLE_PS1 || !p.optString("Title").trim().equalsIgnoreCase("final fantasy ix"))
            throw new Exception("RetroAchievements game " + GAME_ID + " is \"" + p.optString("Title") + "\", not Final Fantasy IX.");
        JSONArray list = p.optJSONArray("Achievements");
        StringBuilder all = new StringBuilder("1.0\nFinal Fantasy IX (RetroAchievements)\n");
        int core = 0;
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject o = list.getJSONObject(i);
            if (o.optInt("Flags") != 3) continue;                  // core only (5 = unofficial)
            if (o.optLong("ID") >= WARNING_IDS) continue;          // RA's own "Unknown Emulator" notice, not the set
            core++;
            String mem = o.optString("MemAddr");
            String line = o.optLong("ID") + ":" + q(mem) + ":" + q(o.optString("Title")) + ":" + q(o.optString("Description"))
                    + "::::" + q(o.optString("Author")) + ":" + o.optInt("Points") + ":::::" + q(o.optString("BadgeName")) + "\n";
            all.append(line);
        }
        // your unlocks (Casual and Hardcore both count as done here)
        Set<Long> done = new LinkedHashSet<>();
        JSONObject s = post("startsession", "u", a[0], "t", a[1], "g", String.valueOf(GAME_ID), "l", RCHEEVOS);
        if (signInRefused(s)) throw expired();
        if (!s.optBoolean("Success", s.has("Unlocks"))) throw new Exception(error(s, "Could not get your unlocks."));   // the last known ones stay
        for (String k : new String[] { "Unlocks", "HardcoreUnlocks" }) {
            JSONArray u = s.optJSONArray(k);
            for (int i = 0; u != null && i < u.length(); i++) { long id = u.getJSONObject(i).optLong("ID"); if (id < WARNING_IDS) done.add(id); }
        }
        StringBuilder un = new StringBuilder();
        Map<Long, String> local = unlockTimes();
        for (long id : done) un.append(id).append('\t').append(local.getOrDefault(id, "1")).append('\n');
        for (String line : lines(new File(dir, "ra-pending.txt"))) un.append(line).append('\n');   // not sent yet
        write(new File(dir, "ra-unlocks.txt"), un.toString());
        write(new File(dir, "ra-all.txt"), all.toString());
        int active = writeRunnable();
        Log.i(TAG, "set " + GAME_ID + ": " + core + " achievements, " + active + " can unlock in this port, " + done.size() + " already yours");
        return active + " of " + core;
    }

    /** The part of the downloaded set this version can run (achievements/ra-set.txt): also when offline. */
    int writeRunnable() throws Exception {
        StringBuilder run = new StringBuilder();
        int n = 0, active = 0;
        for (String l : lines(new File(dir, "ra-all.txt"))) {
            if (n++ >= 2) { if (!runnable(Ach.fields(l).get(1))) continue; active++; }
            run.append(l).append('\n');
        }
        if (n > 0) write(new File(dir, "ra-set.txt"), run.toString());
        return active;
    }

    /** The set as last downloaded, for the launcher. */
    static final class Ach {
        long id, unlockedAt;         // unix seconds; 0 = locked, 1 = unlocked before this port
        String title = "", description = "";
        int points;
        boolean runsHere;

        /** A line of RA's local-achievements format: fields between ':', some "quoted". */
        static List<String> fields(String l) {
            List<String> f = new ArrayList<>();
            StringBuilder b = new StringBuilder();
            boolean q = false;
            for (int i = 0; i < l.length(); i++) {
                char c = l.charAt(i);
                if (q && c == '\\' && i + 1 < l.length()) b.append(l.charAt(++i));
                else if (c == '"') q = !q;
                else if (c == ':' && !q) { f.add(b.toString()); b.setLength(0); }
                else b.append(c);
            }
            f.add(b.toString());
            while (f.size() < 14) f.add("");
            return f;
        }
    }

    List<Ach> set() {
        List<Ach> out = new ArrayList<>();
        Map<Long, String> got = unlockTimes();
        int n = 0;
        for (String l : lines(new File(dir, "ra-all.txt"))) {
            if (n++ < 2) continue;
            List<String> f = Ach.fields(l);
            Ach a = new Ach();
            try {
                a.id = Long.parseLong(f.get(0));
                a.points = Integer.parseInt(f.get(8));
                if (got.containsKey(a.id)) a.unlockedAt = Long.parseLong(got.get(a.id));
            } catch (NumberFormatException e) { if (a.id == 0) continue; }
            a.title = f.get(2);
            a.description = f.get(3);
            a.runsHere = runnable(f.get(1));
            out.add(a);
        }
        return out;
    }

    /** True when every memory read is filled in (MIRRORS), or goes through one of POINTERS. A read may
     *  carry a d (delta), p (prior), b (BCD) or ~ (inverted) prefix. */
    static boolean runnable(String mem) {
        if (mem.isEmpty()) return false;
        StringBuilder direct = new StringBuilder();
        boolean through = false;                                  // this condition's address is added to a pointer
        for (String c : mem.split("_|(?<![xX])S")) {              // S: between groups (0xS is a bit of a byte)
            if (through) { through = false; continue; }
            Matcher p = Pattern.compile("(?i)I:0x[ HXW]?([0-9a-f]+)(=0xH0+)?").matcher(c);
            if (p.matches()) {
                if (!POINTERS.contains(Long.parseLong(p.group(1), 16))) return false;
                through = true;
            } else if (c.regionMatches(true, 0, "I:", 0, 2)) return false;
            else direct.append(c).append('_');
        }
        mem = direct.toString();
        Matcher m = Pattern.compile("(?<![0-9A-Za-z])[dpb~]?(0x[ HXLUMNOPQRSTKWIJG]?|f[FBHIMX])([0-9a-fA-F]+)", Pattern.CASE_INSENSITIVE).matcher(mem);
        boolean any = false;
        while (m.find()) {
            String k = m.group(1);
            char size = k.length() > 2 && k.charAt(0) == '0' ? Character.toUpperCase(k.charAt(2)) : Character.toLowerCase(k.charAt(0)) == 'f' ? 'X' : ' ';
            int bytes = "HMNOPQRSTLUK".indexOf(size) >= 0 ? 1 : "WJ".indexOf(size) >= 0 ? 3 : "XG".indexOf(size) >= 0 || Character.toLowerCase(k.charAt(0)) == 'f' ? 4 : 2;
            long addr;
            try { addr = Long.parseLong(m.group(2), 16); } catch (NumberFormatException e) { return false; }
            boolean in = addr == 0;                                // "=0xH000000": an old way to write "nothing to compare"
            for (long[] r : MIRRORS) in |= addr >= r[0] && addr + bytes <= r[1];
            if (!in) return false;
            any = true;
        }
        return any;
    }

    // ------------------------------------------------------------------ unlocks
    int waiting() { return lines(new File(dir, "ra-pending.txt")).size() + lines(new File(dir, "ra-sending.txt")).size(); }

    /** RetroAchievements refused the account, not the request: a token that expired or was reset. */
    private static boolean signInRefused(JSONObject r) {
        if (r.optBoolean("Success")) return false;
        return r.optInt("Status", r.optInt("_http")) == 401 || Pattern.compile("credential|token|log ?in", Pattern.CASE_INSENSITIVE)
                .matcher(r.optString("Error") + " " + r.optString("Code")).find();
    }

    private Exception expired() {
        try { write(expired, "1"); } catch (Exception e) { Log.w(TAG, "expired: " + e); }
        return new Exception("sign in again (Achievements page). Your unlocks are kept until then.");
    }

    /** Sends the game's unlocks (ra-pending.txt, "id TAB unix time"), always as Casual (h=0). One is dropped
     *  only when RA has it or refuses that achievement itself; without a connection, with a busy server or an
     *  expired sign-in it waits. */
    synchronized List<String> sync() throws Exception {
        String[] a = readAccount();
        List<String> sent = new ArrayList<>();
        File pending = new File(dir, "ra-pending.txt"), sending = new File(dir, "ra-sending.txt");
        if (a == null || signInExpired()) return sent;
        // taken whole (a rename): the game's next unlock starts a new ra-pending.txt
        if (!sending.isFile() && pending.isFile() && !pending.renameTo(sending)) return sent;
        List<String> left = new ArrayList<>(), todo = lines(sending);
        if (todo.isEmpty()) { sending.delete(); return sent; }
        Exception failed = null;
        for (String line : todo) {
            String id = line.split("\t")[0].trim();
            if (id.isEmpty()) continue;
            if (failed != null) { left.add(line); continue; }
            try {
                JSONObject r = post("awardachievement", "u", a[0], "t", a[1], "a", id, "h", "0",
                        "v", md5(id + a[0] + "0"));
                String err = r.optString("Error");
                Log.i(TAG, "unlock " + id + " (Casual): " + (r.optBoolean("Success") ? "sent" : err));
                if (r.optBoolean("Success") || err.toLowerCase().contains("already")) sent.add(id);
                else if (signInRefused(r)) { failed = expired(); left.add(line); }
                else if (r.optInt("_http") == 429 || r.optInt("_http") >= 500) { failed = new Exception("RetroAchievements is busy: " + err); left.add(line); }
                else { Log.w(TAG, "unlock " + id + " refused: " + err); sent.add(id); }   // refused for good: don't retry forever
            } catch (Exception e) { failed = e; left.add(line); }
        }
        // what could not be sent goes back (appended, as the game does)
        append(pending, left);
        sending.delete();
        if (failed != null && sent.isEmpty()) throw failed;
        return sent;
    }

    private Map<Long, String> unlockTimes() {
        Map<Long, String> m = new HashMap<>();
        for (String line : lines(new File(dir, "ra-unlocks.txt"))) {
            String[] t = line.split("\t");
            try { m.put(Long.parseLong(t[0].trim()), t.length > 1 ? t[1].trim() : "1"); } catch (NumberFormatException ignored) { }
        }
        return m;
    }

    // ------------------------------------------------------------------ http
    static String userAgent(Context c) {
        String v = "0";
        try { v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        return "FF9Recomp/" + v + " (Android " + android.os.Build.VERSION.RELEASE + ") rcheevos/" + RCHEEVOS;
    }

    private JSONObject post(String request, String... kv) throws Exception {
        StringBuilder body = new StringBuilder("r=").append(request);
        for (int i = 0; i + 1 < kv.length; i += 2)
            body.append('&').append(kv[i]).append('=').append(URLEncoder.encode(kv[i + 1], "UTF-8"));
        HttpURLConnection c = (HttpURLConnection) new URL(HOST).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", userAgent(ctx));
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        c.disconnect();
        try { return new JSONObject(text).put("_http", code); }
        catch (Exception e) { throw new Exception("RetroAchievements answered " + code + (text.isEmpty() ? "" : ": " + text.substring(0, Math.min(120, text.length())))); }
    }

    private static String error(JSONObject r, String fallback) {
        String e = r.optString("Error");
        return e.isEmpty() ? fallback : e;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        in.close();
        return b.toByteArray();
    }

    static String md5(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder h = new StringBuilder();
        for (byte x : d) h.append(String.format("%02x", x & 0xFF));
        return h.toString();
    }

    /** A field of RA's local-achievements format: quoted, with \" and \\ escaped. */
    private static String q(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", "") + "\"";
    }

    private static List<String> lines(File f) {
        List<String> out = new ArrayList<>();
        if (!f.isFile()) return out;
        try {
            for (String l : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
                l = l.replace("\r", "");
                if (!l.trim().isEmpty()) out.add(l);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void append(File f, List<String> add) throws Exception {
        if (add.isEmpty()) return;
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) {
            o.write((String.join("\n", add) + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void write(File f, String s) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), s.getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw new Exception("could not write " + f.getName()); }
    }
}
