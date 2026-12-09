package com.ff9recomp;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Save states for FF9 (FF7Recomp's idea, a different mechanism): Memoria saves the game each
 * time the party enters a new place (its autosave). Memoria's autosave has two parts: the game's
 * own save in SavedData_ww.dat (an 18 KB block, encrypted on its own, right after the slots'
 * previews) and Memoria's extra data in SavedData_ww_Memoria_Autosave.dat. Memoria ignores the
 * extra data when its save time differs from the block's (GitHub #76: a slot kept only the extra
 * file, so every slot loaded the newest autosave). A slot keeps both parts and the place's name; resuming a slot puts the copy back and starts the game with Memoria's
 * FF9_AUTOLOAD, which loads it from the title screen. So a slot resumes at the start of the place
 * the party was in, not at the exact moment (Mono's memory cannot be snapshotted the way FF7's
 * can). In game: Select+R1 keeps the current place in the next slot.
 */
final class SaveStates {
    static final int SLOTS = 10;
    static final String AUTOSAVE = "SavedData_ww_Memoria_Autosave.dat";
    static final String SAVES = "SavedData_ww.dat";
    /** Memoria's SharedDataBytesStorage.MetaData: 320 + 150 previews of 1024; the autosave block is 18432. */
    static final int BLOCK_AT = 320 + 150 * 1024, BLOCK_SIZE = 18432;

    private SaveStates() {}

    static File dir(Context c) { return new File(new GameInstall(c).files, "savestates"); }
    static File autosave(Context c) { return new File(Reports.savesDir(c), AUTOSAVE); }
    static File data(Context c, int slot) { return new File(dir(c), "slot" + slot + ".dat"); }
    static File base(Context c, int slot) { return new File(dir(c), "slot" + slot + ".base"); }
    static File saves(Context c) { return new File(Reports.savesDir(c), SAVES); }
    private static File info(Context c, int slot) { return new File(dir(c), "slot" + slot + ".txt"); }

    static boolean used(Context c, int slot) { return data(c, slot).isFile(); }

    /** "Prima Vista/Meeting Rm, 14 Nov 18:02", or null for an empty slot. */
    static String describe(Context c, int slot) {
        if (!used(c, slot)) return null;
        String place = "";
        try { place = new String(Files.readAllBytes(info(c, slot).toPath()), StandardCharsets.UTF_8).trim(); } catch (IOException ignored) { }
        String when = new java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.US).format(new java.util.Date(data(c, slot).lastModified()));
        return (place.isEmpty() ? "Saved" : place) + ", " + when;
    }

    /** Copies the current autosave into a slot: the first empty one, else the oldest. Returns the slot. */
    static int keep(Context c, String place) throws IOException { return keep(c, place, 0); }

    /** Copies the current autosave into slot `chosen` (1-10; 0: the first empty one, else the oldest). Returns the slot. */
    static int keep(Context c, String place, int chosen) throws IOException {
        File src = autosave(c);
        if (!src.isFile()) throw new IOException("no autosave yet (Memoria writes one when the party enters a place)");
        int slot = chosen >= 1 && chosen <= SLOTS ? chosen : -1;
        long oldest = Long.MAX_VALUE;
        for (int i = 1; i <= SLOTS && chosen < 1; i++) {
            if (!used(c, i)) { slot = i; break; }
            long t = data(c, i).lastModified();
            if (t < oldest) { oldest = t; slot = i; }
        }
        byte[] block = readBlock(saves(c));
        dir(c).mkdirs();
        writeAtomic(base(c, slot), block);
        copy(src, data(c, slot));
        Files.write(info(c, slot).toPath(), (place == null ? "" : place).getBytes(StandardCharsets.UTF_8));
        return slot;
    }

    /** Puts a slot back as Memoria's autosave (the game then loads it from the title: FF9_AUTOLOAD). */
    static void restore(Context c, int slot) throws IOException {
        File b = base(c, slot);
        if (!b.isFile())   // kept before 1.0.9: only Memoria's part, which Memoria would ignore
            throw new IOException("slot " + slot + " was kept by an older version and holds only part of the save; keep a new one");
        byte[] block = Files.readAllBytes(b.toPath());
        if (block.length != BLOCK_SIZE) throw new IOException("slot " + slot + " is damaged");
        File s = saves(c);
        if (!s.isFile() || s.length() < BLOCK_AT + BLOCK_SIZE) throw new IOException("no game save file to put it in");
        File to = autosave(c);
        to.getParentFile().mkdirs();
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(s, "rw")) {
            f.seek(BLOCK_AT);
            f.write(block);
            f.getFD().sync();
        }
        copy(data(c, slot), to);
    }

    /** The autosave block of SavedData_ww.dat. */
    static byte[] readBlock(File saves) throws IOException {
        if (!saves.isFile() || saves.length() < BLOCK_AT + BLOCK_SIZE) throw new IOException("no game save file yet");
        byte[] b = new byte[BLOCK_SIZE];
        try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(saves, "r")) {
            f.seek(BLOCK_AT);
            f.readFully(b);
        }
        return b;
    }

    private static void writeAtomic(File to, byte[] b) throws IOException {
        File tmp = new File(to.getPath() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) { o.write(b); }
        if (!tmp.renameTo(to)) { to.delete(); if (!tmp.renameTo(to)) throw new IOException("cannot write " + to.getName()); }
    }

    static void delete(Context c, int slot) {
        base(c, slot).delete();
        data(c, slot).delete();
        info(c, slot).delete();
    }

    private static void copy(File from, File to) throws IOException {
        File tmp = new File(to.getPath() + ".tmp");
        try (InputStream in = new FileInputStream(from); OutputStream o = new FileOutputStream(tmp)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        }
        if (!tmp.renameTo(to)) { to.delete(); if (!tmp.renameTo(to)) throw new IOException("cannot write " + to.getName()); }
    }
}
