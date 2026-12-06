package ch.plum.ac2recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Vulkan drivers the player supplied, installed from a driver pack.
 *
 * <p>Driver packs ship as a zip - a Turnip or Adreno build is a Vulkan ICD shared object plus
 * whatever sidecars that build expects next to it (ICD json, vendor blobs, a licence). So the
 * whole archive is unpacked and kept, and only the library to open is picked out of it; a driver
 * that wants a file beside itself still finds it.
 *
 * <p>One directory per driver: {@code files/drivers/<slug>/...}. The loader is told the directory
 * that actually holds the ICD and its file name - {@code vk_driver.cpp} hands exactly those two
 * strings to libadrenotools, which builds the ICD pointer itself. A bare {@code .so} still works
 * and lands in the same shape.
 */
final class Ac2Drivers {
    /** Pref holding the slug of the driver the player selected. */
    static final String PREF = "driver_custom";
    private static final String TAG = "Ac2Drivers";
    private static final long MAX_DRIVER_BYTES = 512L << 20;

    /**
     * Files a pack may carry that are never the ICD: the adrenotools hooks, and the GL/EGL blobs
     * a vendor pack ships beside its Vulkan driver. {@code libvulkan.so} is deliberately not on
     * this list - some repacks name their ICD exactly that, and a wrong pick fails at load into
     * the system fallback, which is recoverable; refusing the pack is not.
     */
    private static final String[] NOT_THE_DRIVER = {
            "libhook", "libadrenotools", "libglesv2", "libegl", "libglesv1"
    };

    /** e_machine of AArch64, the only ABI this app runs on. */
    private static final int EM_AARCH64 = 0xB7;

    private final File root;

    Ac2Drivers(File filesDir) { root = new File(filesDir, "drivers"); }

    /** One installed driver: the name shown, the directory holding the ICD, and the ICD file name. */
    static final class Entry {
        final String id, name, lib;
        final File dir;

        Entry(String id, String name, File dir, String lib) {
            this.id = id; this.name = name; this.dir = dir; this.lib = lib;
        }
    }

    private File root() {
        if (!root.exists() && !root.mkdirs()) Log.w(TAG, "cannot create " + root);
        return root;
    }

    List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        File[] kids = root().listFiles();
        if (kids == null) return out;
        Arrays.sort(kids, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File d : kids) {
            if (!d.isDirectory()) continue;
            File lib = pickLib(d);
            if (lib != null) out.add(new Entry(d.getName(), packName(d), lib.getParentFile(), lib.getName()));
        }
        return out;
    }

    Entry find(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Entry e : list()) if (e.id.equals(id)) return e;
        return null;
    }

    Entry selected(SharedPreferences p) { return find(p.getString(PREF, "")); }

    /**
     * Unpacks a picked driver into its own directory - a pack zip in full, or a single .so.
     * Returns the driver id, or null when the archive carries no library that could be an ICD.
     */
    String importUri(Context ctx, Uri uri) {
        String name = displayName(ctx, uri);
        String slug = slugOf(name);
        if (slug.isEmpty()) slug = "driver";
        File dir = new File(root(), slug);
        deleteTree(dir);
        if (!dir.mkdirs()) {
            Log.w(TAG, "cannot create " + dir);
            return null;
        }
        try {
            // the name the archive came under, so the settings row reads like the file the
            // player picked instead of its slug
            try (FileOutputStream nf = new FileOutputStream(new File(dir, NAME_FILE))) {
                nf.write(stripExt(name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                if (!unpack(ctx, uri, dir)) { deleteTree(dir); return null; }
            } else {
                // a bare .so keeps its own name: prefixing it produced libvulkan_libvulkan_*.so
                String libName = name.toLowerCase(Locale.ROOT).endsWith(".so")
                        ? name.replace('/', '_').replace('\\', '_')
                        : "libvulkan_" + slug + ".so";
                File out = new File(dir, libName);
                try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                     FileOutputStream fo = new FileOutputStream(out)) {
                    if (in == null || copy(in, fo) <= 0) { deleteTree(dir); return null; }
                }
            }
            File lib = pickLib(dir);
            if (lib == null) {
                Log.w(TAG, "no Vulkan library in " + name);
                deleteTree(dir);
                return null;
            }
            Log.i(TAG, "installed " + slug + " -> " + lib.getAbsolutePath());
            return slug;
        } catch (Exception e) {
            Log.e(TAG, "import failed", e);
            deleteTree(dir);
            return null;
        }
    }

    boolean remove(String id) { return id != null && deleteTree(new File(root(), id)); }

    // ---------------------------------------------------------------- picking the ICD

    /** The name the player's archive carried, kept beside the unpacked driver. */
    private static final String NAME_FILE = ".packname";

    private static String packName(File dir) {
        File f = new File(dir, NAME_FILE);
        if (f.isFile()) {
            try {
                byte[] b = new byte[(int) Math.min(f.length(), 256)];
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    int n = 0, k;
                    while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
                    String s = new String(b, 0, n, java.nio.charset.StandardCharsets.UTF_8).trim();
                    if (!s.isEmpty()) return s;
                }
            } catch (Exception ignored) {
                // fall through to the slug
            }
        }
        // no stored name (an install from before it was kept): show the slug as words
        return dir.getName().replace('_', ' ');
    }

    /** Display name without the extension a pack is shipped under. */
    private static String stripExt(String name) {
        String s = name;
        String low = s.toLowerCase(Locale.ROOT);
        if (low.endsWith(".zip")) s = s.substring(0, s.length() - 4);
        else if (low.endsWith(".so")) s = s.substring(0, s.length() - 3);
        return s.trim();
    }

    private static File pickLib(File dir) {
        List<File> so = new ArrayList<>();
        collect(dir, so, 0);
        File best = null;
        long bestScore = Long.MIN_VALUE;
        for (File f : so) {
            String base = f.getName().toLowerCase(Locale.ROOT);
            boolean banned = false;
            for (String bad : NOT_THE_DRIVER) {
                if (base.equals(bad + ".so") || base.startsWith(bad)) { banned = true; break; }
            }
            if (banned) continue;
            if (!isArm64(f)) {
                Log.w(TAG, "skipping " + f.getName() + ": not an arm64 ELF");
                continue;
            }
            long score = f.length();
            if (base.contains("vulkan")) score += 1L << 40;
            if (base.contains("freedreno") || base.contains("turnip") || base.contains("adreno")) {
                score += 1L << 41;
            }
            if (score > bestScore) { bestScore = score; best = f; }
        }
        return best;
    }

    /**
     * A driver pack is sometimes a mixed bag (arm64 plus x86_64 builds of the same driver). The
     * app only ever loads arm64, so anything else is not a candidate: installing an x86_64 ICD
     * would look successful and then fail at boot.
     */
    private static boolean isArm64(File f) {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            if (raf.length() < 20) return false;
            byte[] h = new byte[20];
            raf.readFully(h);
            if (h[0] != 0x7F || h[1] != 'E' || h[2] != 'L' || h[3] != 'F') return false;
            int machine = (h[18] & 0xFF) | ((h[19] & 0xFF) << 8);
            return machine == EM_AARCH64;
        } catch (Exception e) {
            return false;
        }
    }

    private static void collect(File dir, List<File> out, int depth) {
        if (depth > 6) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (f.isDirectory()) collect(f, out, depth + 1);
            else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".so")) out.add(f);
        }
    }

    // ---------------------------------------------------------------- naming

    private static String displayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME },
                null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (Exception ignored) {
            // fall through to the path tail
        }
        String p = uri.getLastPathSegment();
        return p != null ? p : "driver";
    }

    private static String slugOf(String name) {
        String s = name.toLowerCase(Locale.ROOT);
        if (s.endsWith(".so")) s = s.substring(0, s.length() - 3);
        if (s.endsWith(".zip")) s = s.substring(0, s.length() - 4);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < 40; i++) {
            char ch = s.charAt(i);
            b.append((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') ? ch : '_');
        }
        return b.toString().replaceAll("_+", "_").replaceAll("^_|_$", "");
    }

    // ---------------------------------------------------------------- zip

    /**
     * Unpacks the whole pack, keeping its directory shape. Entries that try to climb out of the
     * driver directory are refused rather than sanitised: a pack has no reason to name ../.
     */
    private static boolean unpack(Context ctx, Uri uri, File dir) throws IOException {
        long total = 0;
        try (InputStream raw = ctx.getContentResolver().openInputStream(uri)) {
            if (raw == null) return false;
            ZipInputStream zin = new ZipInputStream(raw);
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = zin.getNextEntry()) != null) {
                String n = e.getName().replace('\\', '/');
                if (n.isEmpty() || n.startsWith("/") || n.contains("..")) continue;
                File out = new File(dir, n);
                if (e.isDirectory()) { out.mkdirs(); continue; }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) continue;
                try (FileOutputStream fo = new FileOutputStream(out)) {
                    int k;
                    while ((k = zin.read(buf)) > 0) {
                        fo.write(buf, 0, k);
                        total += k;
                        if (total > MAX_DRIVER_BYTES) throw new IOException("pack too large");
                    }
                }
            }
        }
        return total > 0;
    }

    private static long copy(InputStream in, FileOutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            total += n;
            if (total > MAX_DRIVER_BYTES) throw new IOException("driver too large");
        }
        return total;
    }

    private static boolean deleteTree(File f) {
        if (f == null || !f.exists()) return false;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        return f.delete();
    }
}
