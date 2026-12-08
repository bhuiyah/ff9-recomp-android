package com.ff9recomp;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Mod profiles (as FF7Recomp 2.0): named mod lists the player switches between. Memoria.ini is
 * always the profile in use (the Mods page changes it as before); files/profiles/<name>.xml keeps
 * each profile's list, and the one in use is written from Memoria.ini before any switch.
 *
 * A profile line is a mod folder (Memoria's InstallationPath, which is also the catalog's id),
 * on or off, with its chosen options. A ready-made setup can name a mod that isn't installed
 * yet: that line waits (Waiting="true") until its download finishes, then takes its place
 * (placeDownloaded, from ModDownloader.install).
 *
 * profiles/ is not in the game folder: a folder there could be taken for a mod.
 */
final class ModProfiles {
    private static final String TAG = "FF9Recomp";
    static final String DEFAULT = "Default";

    static final class Entry {
        String folder = "", name = "";
        boolean enabled, waiting;
        /** The chosen options (lower-case paths inside the mod); null: the mod's own. */
        Set<String> options;
    }

    private ModProfiles() { }

    static File dir(Context c) { return new File(Storage.modsRoot(c), "profiles"); }

    static String active(Context c) {
        try {
            String n = new String(java.nio.file.Files.readAllBytes(new File(dir(c), "active.txt").toPath()), StandardCharsets.UTF_8).trim();
            if (!n.isEmpty()) return n;
        } catch (Exception ignored) { }
        return DEFAULT;
    }

    private static void setActive(Context c, String name) throws Exception {
        dir(c).mkdirs();
        writeAtomic(new File(dir(c), "active.txt"), name + "\n");
    }

    static File file(Context c, String name) {
        String f = name.replaceAll("[^\\p{L}\\p{N} _.()\\[\\]-]", "_").trim();
        if (f.isEmpty() || f.startsWith(".")) f = "_" + f;
        return new File(dir(c), f + ".xml");
    }

    /** Every profile's name, the one in use included (it may not be written yet). */
    static List<String> names(Context c) {
        List<String> out = new ArrayList<>();
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.getName().endsWith(".xml")) continue;
            String n = nameIn(f);
            if (n != null && !has(out, n)) out.add(n);
        }
        String a = active(c);
        if (!has(out, a)) out.add(a);
        out.sort(String::compareToIgnoreCase);
        return out;
    }

    static boolean has(List<String> l, String s) {
        for (String x : l) if (x.equalsIgnoreCase(s)) return true;
        return false;
    }

    /** A name taken by a profile already (or by its file name). */
    static boolean taken(Context c, String n, String except) {
        String fn = file(c, n).getName();
        for (String x : names(c)) {
            if (except != null && x.equalsIgnoreCase(except)) continue;
            if (x.equalsIgnoreCase(n) || file(c, x).getName().equalsIgnoreCase(fn)) return true;
        }
        return false;
    }

    private static String nameIn(File f) {
        try {
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
            String n = doc.getDocumentElement().getAttribute("Name");
            return n.isEmpty() ? null : n;
        } catch (Exception e) {
            return null;
        }
    }

    static List<Entry> read(File f) {
        List<Entry> out = new ArrayList<>();
        if (!f.isFile()) return out;
        try {
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
            NodeList list = doc.getElementsByTagName("Mod");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                Entry x = new Entry();
                x.folder = e.getAttribute("Folder");
                x.name = e.getAttribute("Name");
                x.enabled = "true".equalsIgnoreCase(e.getAttribute("Enabled"));
                x.waiting = "true".equalsIgnoreCase(e.getAttribute("Waiting"));
                if (!"false".equalsIgnoreCase(e.getAttribute("Options"))) {
                    x.options = new LinkedHashSet<>();
                    NodeList opts = e.getElementsByTagName("Option");
                    for (int k = 0; k < opts.getLength(); k++) x.options.add(ModCatalog.keyOf(((Element) opts.item(k)).getAttribute("Path")));
                }
                if (!x.folder.isEmpty()) out.add(x);
            }
        } catch (Exception e) {
            Log.w(TAG, "profile " + f.getName() + " unreadable: " + e);
        }
        return out;
    }

    static void write(Context c, String name, List<Entry> entries) throws Exception {
        dir(c).mkdirs();
        StringBuilder w = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<Profile Name=\"" + xml(name) + "\">\n");
        for (Entry e : entries) {
            w.append("  <Mod Folder=\"").append(xml(e.folder)).append('"');
            if (!e.name.isEmpty()) w.append(" Name=\"").append(xml(e.name)).append('"');
            w.append(" Enabled=\"").append(e.enabled).append('"');
            if (e.waiting) w.append(" Waiting=\"true\"");
            if (e.options == null) { w.append(" Options=\"false\"/>\n"); continue; }
            if (e.options.isEmpty()) { w.append("/>\n"); continue; }
            w.append(">\n");
            for (String o : e.options) w.append("    <Option Path=\"").append(xml(o)).append("\"/>\n");
            w.append("  </Mod>\n");
        }
        w.append("</Profile>\n");
        writeAtomic(file(c, name), w.toString());
    }

    private static void writeAtomic(File f, String text) throws Exception {
        File tmp = new File(f.getPath() + ".part");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) { w.write(text); }
        if (!tmp.renameTo(f)) throw new java.io.IOException("cannot replace " + f);
    }

    private static boolean installed(Context c, String folder) { return new File(ModCatalog.modFolders(c), folder).isDirectory(); }

    /** The mod list as Memoria.ini has it now: the mods that are on in their order, then the others, off. */
    static List<Entry> live(Context c) {
        List<Entry> out = new ArrayList<>();
        List<String> folders = ModCatalog.installedFolders(c);
        Map<String, Set<String>> ch = ModCatalog.allChoices(c);
        List<String> done = new ArrayList<>();
        for (String f : ModCatalog.enabled(c)) if (has(folders, f) && !has(done, f)) { out.add(entry(f, true, ch)); done.add(f); }
        for (String f : folders) if (!has(done, f)) { out.add(entry(f, false, ch)); done.add(f); }
        return out;
    }

    private static Entry entry(String folder, boolean on, Map<String, Set<String>> ch) {
        Entry e = new Entry();
        e.folder = folder;
        e.enabled = on;
        Set<String> o = ch.get(ModCatalog.keyOf(folder));
        e.options = new LinkedHashSet<>(o != null ? o : new LinkedHashSet<>());
        return e;
    }

    /** The profile in use as Memoria.ini has it, with the lines it still waits for kept in their
     *  places (after the line that was above them). */
    private static List<Entry> merged(Context c, List<Entry> saved) {
        List<Entry> now = live(c);
        for (Entry w : saved) if (w.waiting) now.removeIf(x -> x.folder.equalsIgnoreCase(w.folder));
        for (int i = 0; i < saved.size(); i++) {
            Entry w = saved.get(i);
            if (!w.waiting) continue;
            int at = 0;
            for (int k = i - 1; k >= 0; k--) {
                int idx = indexOf(now, saved.get(k).folder);
                if (idx >= 0) { at = idx + 1; break; }
            }
            now.add(Math.min(at, now.size()), w);
        }
        return now;
    }

    private static int indexOf(List<Entry> l, String folder) {
        for (int i = 0; i < l.size(); i++) if (l.get(i).folder.equalsIgnoreCase(folder)) return i;
        return -1;
    }

    /** Writes the profile in use from Memoria.ini. */
    static void saveActive(Context c) throws Exception {
        String name = active(c);
        write(c, name, merged(c, read(file(c, name))));
    }

    /** The mods a profile still waits for. */
    static List<Entry> waitingFor(Context c, String name) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : read(file(c, name))) if (e.waiting) out.add(e);
        return out;
    }

    /** Puts Memoria.ini in a profile's order, states and options. Waiting lines whose mod is there
     *  now take their place and are written back as ordinary lines. Mods it doesn't list go off. */
    private static void apply(Context c, String name, List<Entry> entries) throws Exception {
        Map<String, Set<String>> ch = ModCatalog.allChoices(c);
        List<String> on = new ArrayList<>();
        boolean resolved = false;
        for (Entry e : entries) {
            if (!installed(c, e.folder)) continue;
            if (e.waiting) { e.waiting = false; resolved = true; }
            if (e.enabled && !has(on, e.folder)) on.add(e.folder);
            if (e.options != null) ch.put(ModCatalog.keyOf(e.folder), new java.util.HashSet<>(e.options));
        }
        ModCatalog.writeState(c, on, ch);
        if (resolved) write(c, name, entries);
    }

    /** Switches to another profile (the one left keeps its changes); a new name starts with every mod off. */
    static void switchTo(Context c, String name) throws Exception {
        saveActive(c);
        setActive(c, name);
        apply(c, name, read(file(c, name)));
        saveActive(c);
    }

    /** Waiting lines whose mod came while another profile was in use: put them in place. */
    static void resolve(Context c) throws Exception {
        String name = active(c);
        List<Entry> saved = read(file(c, name));
        boolean any = false;
        for (Entry e : saved) if (e.waiting && installed(c, e.folder)) any = true;
        if (!any) return;
        List<Entry> m = merged(c, saved);
        apply(c, name, m);
        write(c, name, m);
    }

    /** A new profile, a copy of the one in use or with every mod off; then it is in use. */
    static void create(Context c, String name, boolean copy) throws Exception {
        saveActive(c);
        List<Entry> es = copy ? read(file(c, active(c))) : live(c);
        if (!copy) for (Entry e : es) e.enabled = false;
        write(c, name, es);
        setActive(c, name);
        apply(c, name, es);
        saveActive(c);
    }

    static void rename(Context c, String from, String to) throws Exception {
        boolean act = from.equalsIgnoreCase(active(c));
        if (act) saveActive(c);
        File old = file(c, from);
        write(c, to, read(old));
        if (!old.equals(file(c, to))) old.delete();
        if (act) setActive(c, to);
    }

    /** Deletes a profile that is not in use. */
    static void delete(Context c, String name) {
        if (name.equalsIgnoreCase(active(c))) return;
        file(c, name).delete();
    }

    /** A profile from a ready-made setup, then in use: its mods first in its order (those not
     *  installed wait for their downloads), every other mod off. */
    static void useSetup(Context c, String name, List<Entry> entries) throws Exception {
        saveActive(c);
        List<Entry> es = new ArrayList<>(entries);
        for (Entry e : live(c)) {
            if (indexOf(entries, e.folder) >= 0) continue;
            e.enabled = false;
            es.add(e);
        }
        write(c, name, es);
        setActive(c, name);
        apply(c, name, es);
    }

    /** A mod the download queue just installed. If the profile in use waits for it, it takes that
     *  place, state and options: true. If another profile waits for it, it stays off here: true.
     *  Else false (the caller turns it on, as before). */
    static boolean placeDownloaded(Context c, String folder) throws Exception {
        String name = active(c);
        List<Entry> saved = read(file(c, name));
        for (Entry e : saved) if (e.waiting && e.folder.equalsIgnoreCase(folder)) {
            List<Entry> m = merged(c, saved);
            apply(c, name, m);
            write(c, name, m);
            return true;
        }
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.getName().endsWith(".xml") || f.equals(file(c, name))) continue;
            for (Entry e : read(f)) if (e.waiting && e.folder.equalsIgnoreCase(folder)) return true;
        }
        return false;
    }

    private static String xml(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String lower(String s) { return s.toLowerCase(Locale.ROOT); }
}
