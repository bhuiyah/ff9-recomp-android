package com.ff9recomp;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The game's own saves, as its Save and Load screens show them (GitHub #90): what is in each slot,
 * moving a slot or a single save to another place (the two swap when that place is in use), and
 * deleting them.
 *
 * SavedData_ww.dat (Memoria's SharedDataBytesStorage) is a header of 320 bytes, 150 previews of
 * 1024, the autosave's block of 18432 and 150 more of those: 10 slots of 15 saves. Each part is
 * encrypted on its own with one key, so a save moves by copying its preview and its block. Memoria
 * keeps its extra data beside it in SavedData_ww_Memoria_SLOT_SAVE.dat, and its further pages of
 * ten slots in ExtraSave_1 to ExtraSave_9, each with such a file.
 *
 * A deleted save is kept in a trash folder until the next delete, so it can be brought back.
 * No Android classes here, so that it can be run on the PC.
 */
final class SaveFiles {
    static final int SLOTS = 10, SAVES = 15, PAGES = 10;
    private static final int PREVIEWS = 320, PREVIEW = 1024, BLOCKS = PREVIEWS + SLOTS * SAVES * PREVIEW, BLOCK = 18432;
    static final int SIZE = BLOCKS + (1 + SLOTS * SAVES) * BLOCK;
    private static final int HEADER_CIPHER = 304, PREVIEW_PLAIN = 965, PREVIEW_CIPHER = 976;

    /** One save's place: the page (0 is the game's own ten slots), the slot (0-9) and the save in it (0-14). */
    static final class Place {
        final int page, slot, save;
        Place(int page, int slot, int save) { this.page = page; this.slot = slot; this.save = save; }
        /** The slot's number as the game shows it. */
        int slotNumber() { return page * SLOTS + slot + 1; }
        @Override public String toString() { return "Slot " + slotNumber() + ", file " + (save + 1); }
    }

    /** What the Load screen says about a save. */
    static final class Info {
        Place at;
        boolean damaged;
        String location = "";
        final List<String> party = new ArrayList<>();
        int level;                   // of the first one in the party
        long seconds, gil;
        long savedAt;                // ms

        String playTime() { return String.format(Locale.US, "%d:%02d", seconds / 3600, seconds / 60 % 60); }
    }

    private final File dir, trash;

    SaveFiles(File savesDir, File trash) { dir = savesDir; this.trash = trash; }

    // ---- files

    /** The page's save file; null when there is none. Page 0 names it, as in Memoria: SavedData_??.dat, the newest of several. */
    File file(int page) {
        File best = null;
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs)
            if (f.isFile() && f.getName().matches("SavedData_[a-zA-Z]{2}\\.dat") && (best == null || f.lastModified() > best.lastModified())) best = f;
        if (best == null) return null;
        if (page > 0) best = new File(new File(dir, "ExtraSave_" + page), best.getName());
        return best.isFile() && best.length() == SIZE ? best : null;
    }

    private static File extra(File saves, int slot, int save) {
        String n = saves.getName();
        return new File(saves.getParentFile(), n.substring(0, n.length() - 4) + "_Memoria_" + slot + "_" + save + ".dat");
    }

    private static int previewAt(int slot, int save) { return PREVIEWS + (slot * SAVES + save) * PREVIEW; }
    private static int blockAt(int slot, int save) { return BLOCKS + (1 + slot * SAVES + save) * BLOCK; }

    /** Every save there is, in the game's order. */
    List<Info> list() throws IOException {
        List<Info> all = new ArrayList<>();
        for (int p = 0; p < PAGES; p++) {
            File f = file(p);
            if (f == null) continue;
            byte[] b = Files.readAllBytes(f.toPath());
            for (int s = 0; s < SLOTS; s++)
                for (int i = 0; i < SAVES; i++) {
                    Info n = info(b, s, i);
                    if (n == null) continue;
                    n.at = new Place(p, s, i);
                    all.add(n);
                }
        }
        return all;
    }

    /** The pages there are files for. */
    List<Integer> pages() {
        List<Integer> l = new ArrayList<>();
        for (int p = 0; p < PAGES; p++) if (file(p) != null) l.add(p);
        return l;
    }

    private static Info info(byte[] b, int slot, int save) {
        Info n = new Info();
        byte[] p;
        try { p = crypt(Cipher.DECRYPT_MODE, b, previewAt(slot, save), PREVIEW_CIPHER); }
        catch (IOException e) { n.damaged = true; return n; }
        if (p.length < PREVIEW_PLAIN) { n.damaged = true; return n; }
        String magic = new String(p, 0, 4, StandardCharsets.US_ASCII);
        if (magic.equals("NONE")) return null;
        if (!magic.equals("PREV")) { n.damaged = true; return n; }
        if (p[4] == 0) return null;
        ByteBuffer d = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
        n.gil = d.getLong(5);
        n.seconds = Math.max(0, d.getLong(13));
        n.location = string(p, 29);
        for (int c = 0, at = 157; c < 4; c++, at += 136) {
            if (d.getInt(at) == -1) continue;
            if (n.party.isEmpty()) n.level = d.getInt(at + 4);
            n.party.add(string(p, at + 8));
        }
        double t = d.getDouble(157 + 4 * 136);
        n.savedAt = t > 0 && t < 1e11 ? (long) (t * 1000) : 0;
        return n;
    }

    private static String string(byte[] b, int at) {
        int n = 0;
        while (n < 128 && b[at + n] != 0) n++;
        return new String(b, at, n, StandardCharsets.UTF_8).trim();
    }

    // ---- moving and deleting

    /** Moves a save to another place; one that is there already comes back to this one's place. */
    void move(Place from, Place to) throws IOException {
        List<Place[]> l = new ArrayList<>();
        l.add(new Place[] { from, to });
        swap(l);
    }

    /** Moves a whole slot (the Place's save does not matter); the saves already there come back to this one. */
    void moveSlot(Place from, Place to) throws IOException {
        List<Place[]> l = new ArrayList<>();
        for (int i = 0; i < SAVES; i++) l.add(new Place[] { new Place(from.page, from.slot, i), new Place(to.page, to.slot, i) });
        swap(l);
    }

    private void swap(List<Place[]> pairs) throws IOException {
        int pa = pairs.get(0)[0].page, pb = pairs.get(0)[1].page;
        File fa = need(pa), fb = pa == pb ? fa : need(pb);
        byte[] a = Files.readAllBytes(fa.toPath()), b = pa == pb ? a : Files.readAllBytes(fb.toPath());
        int[] la = latest(a), lb = latest(b);
        List<File> names = new ArrayList<>();
        List<byte[]> extras = new ArrayList<>();
        for (Place[] m : pairs) {
            Place f = m[0], t = m[1];
            if (pa == pb && f.slot == t.slot && f.save == t.save) return;
            exchange(a, previewAt(f.slot, f.save), b, previewAt(t.slot, t.save), PREVIEW);
            exchange(a, blockAt(f.slot, f.save), b, blockAt(t.slot, t.save), BLOCK);
            File xf = extra(fa, f.slot, f.save), xt = extra(fb, t.slot, t.save);
            names.add(xt); extras.add(read(xf));
            names.add(xf); extras.add(read(xt));
            // the save the Load screen opens on goes along
            if (pa == pb) {
                if (la[0] == f.slot && la[1] == f.save) lb = new int[] { t.slot, t.save };
                else if (la[0] == t.slot && la[1] == t.save) lb = new int[] { f.slot, f.save };
            }
        }
        if (pa == pb) setLatest(a, lb[0], lb[1], -1);
        else { pickLatest(a); pickLatest(b); }
        write(fa, a);
        if (pa != pb) write(fb, b);
        for (int i = 0; i < names.size(); i++) put(names.get(i), extras.get(i));
    }

    /** Deletes saves of one page. They go into the trash, in place of what was there. */
    void delete(List<Place> which) throws IOException {
        if (which.isEmpty()) return;
        File f = need(which.get(0).page);
        byte[] b = Files.readAllBytes(f.toPath());
        clear(trash);
        if (!trash.isDirectory() && !trash.mkdirs()) throw new IOException("cannot make " + trash.getName());
        List<File> gone = new ArrayList<>();
        for (Place p : which) {
            if (p.page != which.get(0).page) throw new IOException("saves of two pages");
            byte[] keep = new byte[PREVIEW + BLOCK];
            System.arraycopy(b, previewAt(p.slot, p.save), keep, 0, PREVIEW);
            System.arraycopy(b, blockAt(p.slot, p.save), keep, PREVIEW, BLOCK);
            String name = p.page + "_" + p.slot + "_" + p.save;
            File x = extra(f, p.slot, p.save);
            if (x.isFile()) { Files.write(new File(trash, name + ".extra").toPath(), read(x)); gone.add(x); }
            Files.write(new File(trash, name + ".save").toPath(), keep);
            fill(b, previewAt(p.slot, p.save), PREVIEW, empty(PREVIEW_PLAIN));
            fill(b, blockAt(p.slot, p.save), BLOCK, empty(dataSize(b) + 4));
        }
        pickLatest(b);
        write(f, b);
        for (File x : gone) x.delete();
    }

    /** The places of the saves deleted last, or none. */
    List<Place> deleted() {
        List<Place> l = new ArrayList<>();
        File[] fs = trash.listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.getName().matches("\\d_\\d_\\d{1,2}\\.save") || f.length() != PREVIEW + BLOCK) continue;
            String[] n = f.getName().substring(0, f.getName().length() - 5).split("_");
            l.add(new Place(Integer.parseInt(n[0]), Integer.parseInt(n[1]), Integer.parseInt(n[2])));
        }
        l.sort((x, y) -> x.slot != y.slot ? x.slot - y.slot : x.save - y.save);
        return l;
    }

    /** Puts the saves deleted last back where they were; refuses when one of those places is in use again. */
    void undelete() throws IOException {
        List<Place> l = deleted();
        if (l.isEmpty()) return;
        File f = need(l.get(0).page);
        byte[] b = Files.readAllBytes(f.toPath());
        for (Place p : l) if (info(b, p.slot, p.save) != null) throw new IOException(p + " is in use again: move that save first");
        for (Place p : l) {
            byte[] keep = Files.readAllBytes(new File(trash, p.page + "_" + p.slot + "_" + p.save + ".save").toPath());
            System.arraycopy(keep, 0, b, previewAt(p.slot, p.save), PREVIEW);
            System.arraycopy(keep, PREVIEW, b, blockAt(p.slot, p.save), BLOCK);
        }
        pickLatest(b);
        write(f, b);
        for (Place p : l) put(extra(f, p.slot, p.save), read(new File(trash, p.page + "_" + p.slot + "_" + p.save + ".extra")));
        clear(trash);
    }

    private File need(int page) throws IOException {
        File f = file(page);
        if (f == null) throw new IOException("no save file to change");
        return f;
    }

    private static void exchange(byte[] a, int i, byte[] b, int j, int n) {
        byte[] t = java.util.Arrays.copyOfRange(a, i, i + n);
        System.arraycopy(b, j, a, i, n);
        System.arraycopy(t, 0, b, j, n);
    }

    private static void fill(byte[] b, int at, int room, byte[] plain) throws IOException {
        byte[] c = crypt(Cipher.ENCRYPT_MODE, plain, 0, plain.length);
        if (c.length > room) throw new IOException("the save file is not as expected");
        java.util.Arrays.fill(b, at, at + room, (byte) 0);
        System.arraycopy(c, 0, b, at, c.length);
    }

    /** What the game writes where there is no save. */
    private static byte[] empty(int size) {
        byte[] e = new byte[size];
        e[0] = 'N'; e[1] = 'O'; e[2] = 'N'; e[3] = 'E';
        return e;
    }

    // ---- the header: "SAVE", version, data size (8), the latest slot (12), save (16) and time (20)

    private static ByteBuffer header(byte[] b) throws IOException {
        byte[] h = crypt(Cipher.DECRYPT_MODE, b, 0, HEADER_CIPHER);
        if (h.length < 28 || h[0] != 'S' || h[1] != 'A' || h[2] != 'V' || h[3] != 'E') throw new IOException("the save file is damaged");
        return ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int dataSize(byte[] b) throws IOException {
        int n = header(b).getInt(8);
        if (n < 1024 || n + 4 + 16 > BLOCK) throw new IOException("the save file is not as expected");
        return n;
    }

    private static int[] latest(byte[] b) throws IOException {
        ByteBuffer h = header(b);
        return new int[] { h.getInt(12), h.getInt(16) };
    }

    private static void setLatest(byte[] b, int slot, int save, double time) throws IOException {
        ByteBuffer h = header(b);
        h.putInt(12, slot);
        h.putInt(16, save);
        if (time >= 0) h.putDouble(20, time);
        byte[] c = crypt(Cipher.ENCRYPT_MODE, h.array(), 0, h.array().length);
        System.arraycopy(c, 0, b, 0, c.length);
    }

    /** The header's latest save, when its place is empty now: the newest one there is. (-1, -1 is the autosave: left alone.) */
    private static void pickLatest(byte[] b) throws IOException {
        int[] l = latest(b);
        if (l[0] < 0 || l[1] < 0) return;
        if (l[0] < SLOTS && l[1] < SAVES && info(b, l[0], l[1]) != null) return;
        int slot = -1, save = -1;
        long at = -1;
        for (int s = 0; s < SLOTS; s++) for (int i = 0; i < SAVES; i++) {
            Info n = info(b, s, i);
            if (n != null && !n.damaged && n.savedAt > at) { at = n.savedAt; slot = s; save = i; }
        }
        setLatest(b, slot, save, -1);
    }

    // ---- bytes

    private static byte[] read(File f) throws IOException { return f.isFile() ? Files.readAllBytes(f.toPath()) : null; }

    private static void put(File f, byte[] b) throws IOException {
        if (b != null) write(f, b);
        else if (f.exists() && !f.delete()) throw new IOException("cannot remove " + f.getName());
    }

    /** All of it or nothing: a full disk or a closed app never leaves half a save file. */
    private static void write(File to, byte[] b) throws IOException {
        File tmp = new File(to.getPath() + ".tmp");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(tmp)) {
            o.write(b);
            o.getFD().sync();
        }
        Files.move(tmp.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static void clear(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) f.delete();
    }

    private static byte[] key;

    /** The game's AESCryptography: its password is SecureString.ToString(), which is the class's name. */
    private static synchronized byte[] crypt(int mode, byte[] b, int at, int n) throws IOException {
        try {
            if (key == null)
                key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(new PBEKeySpec(
                        "System.Security.SecureString".toCharArray(), new byte[] { 3, 3, 1, 4, 7, 0, 9, 7 }, 1000, 48 * 8)).getEncoded();
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(mode, new SecretKeySpec(key, 0, 32, "AES"), new IvParameterSpec(key, 32, 16));
            return c.doFinal(b, at, n);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException("the save file is damaged", e);
        }
    }
}
