package ch.plum.ac2recomp;

import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * Guest memory, from the outside.
 *
 * <p>The recompiled game lives in one flat 4 GB arena: {@code host = arena + guest_va}. Nothing
 * native has to expose it, because {@code /proc/self/mem} addresses the process' own address
 * space, and Linux permits a task to attach to its own {@code mm} without a ptrace check.
 *
 * <p>The arena base is found from {@code /proc/self/maps}: every mapping start is rounded up to
 * the arena's 2 MB alignment and tested for a PE image at {@code +0x400000} (the exe's preferred
 * image base). MZ plus the PE signature at {@code e_lfanew} is proof, so a wrong candidate dies
 * on the first test instead of corrupting a write.
 *
 * <p>Unmapped guest pages come back as EIO from {@code pread}, which is the readability signal;
 * every accessor here fails closed and reports it.
 */
final class Ac2Memory {
    private static final String TAG = "Ac2Memory";

    /** Preferred image base baked into the supported build. */
    static final int IMAGE_BASE_FALLBACK = 0x400000;
    private static final long ARENA_ALIGN = 2L << 20;
    private static final long ARENA_MIN = 64L << 20;

    static final long FAIL = Long.MIN_VALUE;

    private RandomAccessFile mem;
    private long arena = -1;
    private int imageBase = IMAGE_BASE_FALLBACK;
    private final byte[] scratch = new byte[4];

    /**
     * One accessor at a time. {@link RandomAccessFile} holds the file position, so a seek in the
     * scan thread followed by a read in the freeze thread reads the wrong offset. The scan then
     * filters garbage and binds an address that is not the object it was looking for, which turns
     * a cheat into a write into whatever happens to live there.
     */
    private final Object io = new Object();

    /** True once the arena has been located and verified. Safe to poll. */
    boolean ready() { return mem != null && arena > 0; }

    /** Host address of guest VA 0, or -1. */
    long arena() { return arena; }

    int imageBase() { return imageBase; }

    /**
     * Locate the arena. Cheap enough to call on every retry; the game is still booting for a
     * while after the activity starts and the arena offset never moves once found.
     */
    boolean open() {
        if (ready()) return true;
        if (mem == null) {
            try {
                mem = new RandomAccessFile("/proc/self/mem", "rw");
            } catch (Throwable t) {
                Log.w(TAG, "no /proc/self/mem: " + t);
                return false;
            }
        }
        long found = scanMaps();
        if (found <= 0) return false;
        arena = found;
        imageBase = readImageBase();
        Log.i(TAG, String.format("arena %x imageBase %08x", arena, imageBase));
        return true;
    }

    /**
     * The arena is one huge mapping whose guest 0 is somewhere inside it, so the PE header sits at
     * {@code guestBase + 0x400000} for some 2 MB-aligned guestBase. Rather than trust one guess at
     * where the map starts, every alignment in the window that can hold the image is probed; a
     * wrong candidate dies on the MZ test, and a real one cannot be missed.
     */
    private long scanMaps() {
        List<long[]> maps = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                if (sp <= 0) continue;
                int dash = line.indexOf('-');
                if (dash <= 0 || dash > sp) continue;
                long start, end;
                try {
                    start = Long.parseLong(line.substring(0, dash), 16);
                    end = Long.parseLong(line.substring(dash + 1, sp), 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (end - start >= ARENA_MIN) maps.add(new long[]{start, end});
            }
        } catch (Throwable t) {
            Log.w(TAG, "maps: " + t);
            return -1;
        }
        for (long[] m : maps) {
            // The reservation is split by mprotect, so the visible mapping starts a little after
            // the real arena base: 0x705083a000 is the PROT_NONE remainder of an arena whose guest
            // 0 sits at 0x7050800000. Rounding the map start *down* lands on it; rounding up
            // walks past the only candidate that matters. One alignment step of slack covers a
            // mapping that begins part way through a page run.
            long first = (m[0] & ~(ARENA_ALIGN - 1)) - ARENA_ALIGN;
            if (first < 0) first = 0;
            for (long cand = first; cand < m[1] && cand + 0x2400000 <= m[1] + 0x400000; cand += ARENA_ALIGN) {
                if (verify(cand)) return cand;
            }
        }
        // The image mapping is the anchor: its start is guest 0x400000 for the supported build, so
        // the arena is that address minus the preferred image base. Looking for the image first
        // beats guessing at the arena's alignment, because the arena is a giant PROT_NONE
        // reservation whose committed windows say nothing about where guest 0 really is.
        long img = findImage();
        if (img > 0) return img - IMAGE_BASE_FALLBACK;

        if (maps.isEmpty()) { Log.w(TAG, "no mapping over " + (ARENA_MIN >> 20) + " MB"); return -1; }
        Log.w(TAG, "no arena among " + maps.size() + " candidate mappings");
        // Biggest first is the arena's own reservation far more often than not, so name it.
        maps.sort((a, b) -> Long.compare(b[1] - b[0], a[1] - a[0]));
        for (int i = 0; i < Math.min(3, maps.size()); i++) {
            long[] m = maps.get(i);
            Log.w(TAG, String.format("  map %x..%x  %d MB", m[0], m[1], (m[1] - m[0]) >> 20));
        }
        return -1;
    }

    /**
     * Find the mapped PE image by content, not by address.
     *
     * <p>A mapped PE has {@code MZ} at its first byte, a sane {@code e_lfanew}, {@code PE\0\0} there,
     * machine {@code 0x14c} (i386), the PE32 optional-header magic {@code 0x10b}, and a section count
     * between 1 and 96. Random data that starts with {@code MZ} does not clear all five.
     */
    private long findImage() {
        List<long[]> cands = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                int dash = line.indexOf('-');
                if (sp <= 0 || dash <= 0 || dash > sp) continue;
                if (sp + 1 >= line.length() || line.charAt(sp + 1) == '-') continue;
                long start, end;
                try {
                    start = Long.parseLong(line.substring(0, dash), 16);
                    end = Long.parseLong(line.substring(dash + 1, sp), 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (end - start >= 4 << 20) cands.add(new long[]{start, end});
            }
        } catch (Throwable t) {
            Log.w(TAG, "findImage maps: " + t);
            return -1;
        }
        byte[] h = new byte[0x400];
        for (long[] c : cands) {
            if (!readAt(c[0], h, 0, h.length)) continue;
            if (!isPe(h)) continue;
            int lfanew = u32(h, 0x3C);
            long imageSize = (long) u32(h, 0x50);     // SizeOfImage
            Log.i(TAG, String.format("image @ %x size %x mapping %x..%x", c[0],
                    imageSize, c[0], c[1]));
            return c[0];
        }
        return -1;
    }

    private static boolean isPe(byte[] h) {
        if (h[0] != 'M' || h[1] != 'Z') return false;
        int lfanew = u32(h, 0x3C);
        if (lfanew < 0x40 || lfanew > 0x300) return false;
        if (h[lfanew] != 'P' || h[lfanew + 1] != 'E' || h[lfanew + 2] != 0 || h[lfanew + 3] != 0)
            return false;
        if ((h[lfanew + 4] & 0xFF) != 0x4C || (h[lfanew + 5] & 0xFF) != 0x01) return false;  // i386
        int nsect = (h[lfanew + 6] & 0xFF) | ((h[lfanew + 7] & 0xFF) << 8);
        if (nsect < 1 || nsect > 96) return false;
        return (h[lfanew + 24] & 0xFF) == 0x0B && (h[lfanew + 25] & 0xFF) == 0x01;  // PE32
    }

    /** MZ at +image base, PE\\0\\0 at e_lfanew. Any other content means the guess was wrong. */
    private boolean verify(long cand) {
        long peOff = cand + IMAGE_BASE_FALLBACK;
        byte[] h = new byte[4];
        if (!readAt(peOff, h, 0, 2)) return false;
        if (h[0] != 'M' || h[1] != 'Z') return false;
        if (!readAt(peOff + 0x3C, h, 0, 4)) return false;
        int lfanew = u32(h, 0);
        if (lfanew < 0x40 || lfanew > 0x1000) return false;
        if (!readAt(peOff + lfanew, h, 0, 4)) return false;
        return h[0] == 'P' && h[1] == 'E' && h[2] == 0 && h[3] == 0;
    }

    /** Print every sizeable mapping. Called from a panel dump when the arena has not been found. */
    void logMaps() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                int dash = line.indexOf('-');
                if (sp <= 0 || dash <= 0 || dash > sp) continue;
                long start, end;
                try {
                    start = Long.parseLong(line.substring(0, dash), 16);
                    end = Long.parseLong(line.substring(dash + 1, sp), 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (end - start >= 1 << 20 && sp + 1 < line.length() && line.charAt(sp + 1) != '-')
                    Log.i(TAG, "map " + line);
            }
        } catch (Throwable t) {
            Log.w(TAG, "logMaps: " + t);
        }
    }

    private int readImageBase() {
        if (arena <= 0) return IMAGE_BASE_FALLBACK;
        long peOff = arena + IMAGE_BASE_FALLBACK;
        byte[] h = new byte[4];
        if (!readAt(peOff + 0x3C, h, 0, 4)) return IMAGE_BASE_FALLBACK;
        int lfanew = u32(h, 0);
        if (!readAt(peOff + lfanew + 0x34, h, 0, 4)) return IMAGE_BASE_FALLBACK;
        int ib = u32(h, 0);
        // PE32 always carries an image base; anything outside the 32-bit window is a bad read.
        return ib > 0x10000 ? ib : IMAGE_BASE_FALLBACK;
    }

    /** 32-bit read at a guest VA, or {@link #FAIL}. */
    long peekI32(int va) {
        if (!ready()) return FAIL;
        synchronized (io) {
            if (!readAt(arena + (va & 0xFFFFFFFFL), scratch, 0, 4)) return FAIL;
            return u32(scratch, 0);
        }
    }

    /** 32-bit float read at a guest VA, as raw bits, or {@link #FAIL}. */
    long peekF32Bits(int va) { return peekI32(va); }

    /** Write a 32-bit value. False when the page is not mapped. */
    boolean pokeI32(int va, int value) {
        if (!ready()) return false;
        synchronized (io) {
            scratch[0] = (byte) value;
            scratch[1] = (byte) (value >>> 8);
            scratch[2] = (byte) (value >>> 16);
            scratch[3] = (byte) (value >>> 24);
            return writeAt(arena + (va & 0xFFFFFFFFL), scratch, 0, 4);
        }
    }

    boolean pokeF32(int va, float value) { return pokeI32(va, Float.floatToRawIntBits(value)); }

    /** Bulk read, for dumps. Returns bytes actually read, or -1. */
    int read(int va, byte[] dst, int len) {
        if (!ready() || len <= 0 || len > dst.length) return -1;
        return readAt(arena + (va & 0xFFFFFFFFL), dst, 0, len) ? len : -1;
    }

    /**
     * Committed guest VA windows, from the host mappings.
     *
     * <p>Only the pages the game actually touched appear in {@code /proc/self/maps}; the rest of
     * the 4 GB arena is PROT_NONE reservation. Turning those mappings back into guest ranges means
     * a sweep touches a gigabyte or two of real memory instead of failing four billion times on
     * the hole.
     *
     * @return pairs of {@code {guestStart, guestEnd}}, ascending
     */
    List<long[]> guestWindows() {
        List<long[]> out = new ArrayList<>();
        if (!ready()) return out;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                int dash = line.indexOf('-');
                if (sp <= 0 || dash <= 0 || dash > sp) continue;
                if (sp + 1 < line.length() && line.charAt(sp + 1) == '-' ) continue;   // no read perm
                long start, end;
                try {
                    start = Long.parseLong(line.substring(0, dash), 16);
                    end = Long.parseLong(line.substring(dash + 1, sp), 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                long lo = Math.max(start, arena);
                long hi = Math.min(end, arena + 0x100000000L);
                // A guest read at va needs va+4 inside the mapping, so trim the tail by a word.
                if (hi - lo > 0x1000) out.add(new long[]{lo - arena, hi - arena});
            }
        } catch (Throwable t) {
            Log.w(TAG, "guestWindows: " + t);
        }
        out.sort((a, b) -> Long.compare(a[0], b[0]));
        return out;
    }

    private boolean readAt(long host, byte[] dst, int off, int len) {
        synchronized (io) {
            try {
                mem.seek(host);
                mem.readFully(dst, off, len);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    private boolean writeAt(long host, byte[] src, int off, int len) {
        synchronized (io) {
            try {
                mem.seek(host);
                mem.write(src, off, len);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    private static int u32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    void close() {
        try { if (mem != null) mem.close(); } catch (Throwable ignored) { }
        mem = null;
        arena = -1;
    }
}
