package com.ff9recomp;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * The real names of a zip's files (GitHub issue 66). A zip made on Windows without the UTF-8 flag
 * keeps its names in the DOS code page: "Tradução Português Brasil" has "Opcionais/Novos Ícones
 * Curativos" in CP850, which is not valid UTF-8, so Java's ZipInputStream (UTF-8 by default) threw
 * "MALFORMED" partway through and the mod was never installed. The zip is read with ISO-8859-1
 * (every byte one char, never fails; names flagged UTF-8 are still read as UTF-8) and each name
 * is mapped through {@link #read}: the Info-ZIP Unicode path field (0x7075) if it has one, else the
 * bytes as UTF-8 when they are valid UTF-8 (zips from macOS, Linux, Python), else CP850, as
 * Memoria's own mod manager reads them on a Western Windows.
 * Pure Java (no Android), so it is tested on the PC.
 */
final class ZipNames {
    private ZipNames() { }

    /** Name as ZipInputStream(ISO-8859-1) gives it -> real name, for the names that differ. Empty if the
     *  zip's central directory can't be read (then {@link #fix} still turns valid UTF-8 names right). */
    static Map<String, String> read(File zip) {
        Map<String, String> out = new HashMap<>();
        try (RandomAccessFile f = new RandomAccessFile(zip, "r")) {
            long len = f.length();
            int tail = (int) Math.min(len, 22 + 65535);
            byte[] t = new byte[tail];
            f.seek(len - tail);
            f.readFully(t);
            int e = -1;
            for (int i = tail - 22; i >= 0; i--) if (u32(t, i) == 0x06054b50L) { e = i; break; }
            if (e < 0) return out;
            long count = u16(t, e + 10), size = u32(t, e + 12), off = u32(t, e + 16);
            if (count == 0xFFFF || size == 0xFFFFFFFFL || off == 0xFFFFFFFFL) {   // zip64
                int l = e - 20;
                if (l < 0 || u32(t, l) != 0x07064b50L) return out;
                byte[] z = new byte[56];
                f.seek(u64(t, l + 8));
                f.readFully(z);
                if (u32(z, 0) != 0x06064b50L) return out;
                count = u64(z, 32); size = u64(z, 40); off = u64(z, 48);
            }
            if (size > (64 << 20) || off + size > len) return out;
            byte[] cd = new byte[(int) size];
            f.seek(off);
            f.readFully(cd);
            int p = 0;
            for (long n = 0; n < count && p + 46 <= cd.length && u32(cd, p) == 0x02014b50L; n++) {
                int flags = u16(cd, p + 8), nl = u16(cd, p + 28), xl = u16(cd, p + 30), cl = u16(cd, p + 32);
                if (p + 46 + nl + xl > cd.length) break;
                byte[] raw = new byte[nl];
                System.arraycopy(cd, p + 46, raw, 0, nl);
                if ((flags & 0x800) == 0) {
                    String as = new String(raw, StandardCharsets.ISO_8859_1), real = name(raw, cd, p + 46 + nl, xl);
                    if (!real.equals(as)) out.put(as, real);
                }
                p += 46 + nl + xl + cl;
            }
        } catch (IOException | RuntimeException ignored) { }
        return out;
    }

    /** The real name of an entry ZipInputStream(ISO-8859-1) called {@code got}. */
    static String fix(Map<String, String> names, String got) {
        String m = names.get(got);
        if (m != null) return m;
        for (int i = 0; i < got.length(); i++) if (got.charAt(i) > 0xFF) return got;   // was read as UTF-8 (flagged)
        String u = utf8(got.getBytes(StandardCharsets.ISO_8859_1));
        return u != null ? u : got;
    }

    /** Real name of an unflagged entry: its Unicode path field, else UTF-8 if valid, else CP850. */
    static String name(byte[] raw, byte[] x, int at, int xl) {
        for (int q = at, end = at + xl; q + 4 <= end; ) {
            int id = u16(x, q), dl = u16(x, q + 2);
            if (q + 4 + dl > end) break;
            if (id == 0x7075 && dl >= 5 && x[q + 4] == 1) {
                CRC32 c = new CRC32();
                c.update(raw);
                if (c.getValue() == u32(x, q + 5)) {
                    byte[] b = new byte[dl - 5];
                    System.arraycopy(x, q + 9, b, 0, b.length);
                    String u = utf8(b);
                    if (u != null) return u;
                }
            }
            q += 4 + dl;
        }
        String u = utf8(raw);
        return u != null ? u : cp850(raw);
    }

    /** CP850's top half (Android has no IBM850 charset to count on). */
    private static final String CP850_HIGH =
            "ÇüéâäàåçêëèïîìÄÅ"
            + "ÉæÆôöòûùÿÖÜø£Ø×ƒ"
            + "áíóúñÑªº¿®¬½¼¡«»"
            + "░▒▓│┤ÁÂÀ©╣║╗╝¢¥┐"
            + "└┴┬├─┼ãÃ╚╔╩╦╠═╬¤"
            + "ðÐÊËÈıÍÎÏ┘┌█▄¦Ì▀"
            + "ÓßÔÒõÕµþÞÚÛÙýÝ¯´"
            + "­±‗¾¶§÷¸°¨·¹³²■ ";

    static String cp850(byte[] raw) {
        StringBuilder s = new StringBuilder(raw.length);
        for (byte b : raw) s.append(b >= 0 ? (char) b : CP850_HIGH.charAt((b & 0xFF) - 128));
        return s.toString();
    }

    private static String utf8(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static int u16(byte[] b, int i) { return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8; }
    private static long u32(byte[] b, int i) { return u16(b, i) | (long) u16(b, i + 2) << 16; }
    private static long u64(byte[] b, int i) { return u32(b, i) | u32(b, i + 4) << 32; }
}
