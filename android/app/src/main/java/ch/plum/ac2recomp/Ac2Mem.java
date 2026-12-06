package ch.plum.ac2recomp;

import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Guest memory, from the outside — the whole of it, on this device, with no network anywhere.
 *
 * <p>The recompiled game lives in one flat 4 GB arena: {@code host = arena + guest_va}. Nothing
 * native has to expose it, because {@code /proc/self/mem} addresses the process' own address
 * space, and Linux permits a task to attach to its own {@code mm} without a ptrace check.
 *
 * <p>The arena base is found from {@code /proc/self/maps}: every mapping start is rounded down to
 * the arena's 2 MB alignment and tested for a PE image at {@code +0x400000} (the exe's preferred
 * image base). MZ plus the PE signature at {@code e_lfanew} is proof, so a wrong candidate dies on
 * the first test instead of corrupting a write. If no mapping yields one, the mapped image is
 * found by content and the arena is that address minus the preferred base.
 *
 * <p>One accessor at a time: {@link RandomAccessFile} carries the file position, so a read that
 * seeked from one place and read at another would return the wrong dword — and a cheat would then
 * bind an address it never actually read. The lock guards every accessor, and the engine drives
 * all of them from a single thread, so there is no second writer to reason about.
 */
final class Ac2Mem {
    private static final String TAG = "Ac2Mem";

    /** Preferred image base baked into the supported build. */
    static final int IMAGE_BASE_FALLBACK = 0x400000;
    private static final long ARENA_ALIGN = 2L << 20;
    private static final long ARENA_MIN = 64L << 20;

    static final long FAIL = Long.MIN_VALUE;

    private RandomAccessFile mem;
    private long arena = -1;
    private int imageBase = IMAGE_BASE_FALLBACK;
    private final byte[] scratch = new byte[4];

    private final Object io = new Object();

    /** True once the arena has been located and verified. Safe to poll from any thread. */
    boolean ready() { return mem != null && arena > 0; }

    int imageBase() { return imageBase; }

    /**
     * Locate the arena. Cheap enough to call on every retry; the game is still booting for a
     * while after the activity starts and the arena offset never moves once found.
     */
    boolean open() {
        synchronized (io) {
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
            if (found <= 0) {
                long img = findImage();
                if (img > 0) found = img - IMAGE_BASE_FALLBACK;
            }
            if (found <= 0) return false;
            arena = found;
            imageBase = readImageBase();
            Log.i(TAG, String.format("arena %x imageBase %08x", arena, imageBase));
            return true;
        }
    }

    private long scanMaps() {
        List<long[]> maps = new ArrayList<>();
        if (!readMaps(maps)) return -1;
        for (long[] m : maps) {
            // The reservation is split by mprotect, so the visible mapping can start a little
            // after the real arena base. One alignment step of slack covers that.
            long first = (m[0] & ~(ARENA_ALIGN - 1)) - ARENA_ALIGN;
            if (first < 0) first = 0;
            for (long cand = first; cand < m[1] && cand + 0x2400000 <= m[1] + 0x400000; cand += ARENA_ALIGN) {
                if (verify(cand)) return cand;
            }
        }
        return -1;
    }

    /** Every sizeable readable mapping, as {start, end}, oldest first. */
    private boolean readMaps(List<long[]> out) {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                int dash = line.indexOf('-');
                if (sp <= 0 || dash <= 0 || dash > sp) continue;
                if (sp + 1 >= line.length() || line.charAt(sp + 1) == '-') continue;   // no read perm
                long start, end;
                try {
                    start = Long.parseLong(line.substring(0, dash), 16);
                    end = Long.parseLong(line.substring(dash + 1, sp), 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                if (end - start >= ARENA_MIN) out.add(new long[]{start, end});
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "maps: " + t);
            return false;
        }
    }

    /**
     * Find the mapped PE image by content, not by address: MZ, a sane e_lfanew, PE\0\0, machine
     * i386, PE32 magic, and a section count between 1 and 96. Random data that starts with MZ does
     * not clear all of those.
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
            Log.i(TAG, String.format("image @ %x mapping %x..%x", c[0], c[0], c[1]));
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

    /** MZ at +image base, PE\0\0 at e_lfanew. Any other content means the guess was wrong. */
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

    private int readImageBase() {
        if (arena <= 0) return IMAGE_BASE_FALLBACK;
        long peOff = arena + IMAGE_BASE_FALLBACK;
        byte[] h = new byte[4];
        if (!readAt(peOff + 0x3C, h, 0, 4)) return IMAGE_BASE_FALLBACK;
        int lfanew = u32(h, 0);
        if (!readAt(peOff + lfanew + 0x34, h, 0, 4)) return IMAGE_BASE_FALLBACK;
        int ib = u32(h, 0);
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

    /** Bulk read, for scans and dumps. Returns bytes actually read, or -1. */
    int read(int va, byte[] dst, int len) {
        if (!ready() || len <= 0 || len > dst.length) return -1;
        return readAt(arena + (va & 0xFFFFFFFFL), dst, 0, len) ? len : -1;
    }

    /**
     * Committed guest VA windows, from the host mappings, ascending.
     *
     * <p>Only the pages the game actually touched appear in {@code /proc/self/maps}; the rest of
     * the 4 GB arena is PROT_NONE reservation. Turning those mappings back into guest ranges means
     * a sweep touches a gigabyte or two of real memory instead of failing four billion times on
     * the hole. Each window stops four bytes short of the mapping end so a dword read never
     * straddles the edge.
     *
     * @return pairs of {@code {guestStart, guestEnd}}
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
                if (sp + 1 < line.length() && line.charAt(sp + 1) == '-') continue;   // no read perm
                long start, end;
                try {
                    start = Long.parseLong(line.substring(0, dash), 16);
                    end = Long.parseLong(line.substring(dash + 1, sp), 16);
                } catch (NumberFormatException e) {
                    continue;
                }
                long lo = Math.max(start, arena);
                long hi = Math.min(end, arena + 0x100000000L) - 4;
                if (hi - lo > 0x1000) out.add(new long[]{lo - arena, hi - arena});
            }
        } catch (Throwable t) {
            Log.w(TAG, "guestWindows: " + t);
        }
        out.sort((a, b) -> Long.compare(a[0], b[0]));
        return out;
    }

    /**
     * Every guest dword that equals {@code value}, ascending, capped at {@code maxHits}.
     *
     * <p>This is how a pointer to a found object is recovered: the object itself is located by
     * its shape, but a stable bind wants the static or heap slot that names it, and that slot is
     * found by searching for the address it holds.
     *
     * @return guest addresses of the matching dwords
     */
    int[] findI32(int value, int maxHits) {
        if (!ready() || maxHits <= 0) return new int[0];
        int[] out = new int[Math.min(maxHits, 256)];
        int n = 0;
        final int CHUNK = 0x10000, SLACK = 4;
        byte[] buf = new byte[CHUNK + SLACK];
        for (long[] s : guestWindows()) {
            for (long va = s[0]; va + 0x1000 < s[1]; va += CHUNK) {
                int len = (int) Math.min(buf.length, s[1] - va);
                if (read((int) va, buf, len) != len) continue;
                int limit = Math.min(CHUNK, (int) (s[1] - va));
                for (int i = 0; i + 4 <= limit; i += 4) {
                    if (u32(buf, i) != value) continue;
                    if (n == out.length) {
                        if (n >= maxHits) return Arrays.copyOf(out, n);
                        out = Arrays.copyOf(out, Math.min(maxHits, n * 2));
                    }
                    out[n++] = (int) va + i;
                    if (n >= maxHits) return Arrays.copyOf(out, n);
                }
            }
        }
        return Arrays.copyOf(out, n);
    }

    /**
     * Which of {@code values} are actually referenced: one sweep for every dword that holds one
     * of them, keeping the first site per value.
     *
     * <p>This is the pruning pass. A shape test over a gigabyte of heap returns thousands of
     * coincidences; the object the game cares about is the one something points at.
     *
     * @return value to first referencing guest address
     */
    HashMap<Integer, Integer> findAny(int[] values, int maxHits) {
        HashMap<Integer, Integer> hits = new HashMap<>();
        if (!ready() || values.length == 0) return hits;
        Set<Integer> want = new HashSet<>(values.length * 2);
        for (int v : values) want.add(v);
        final int CHUNK = 0x10000, SLACK = 4;
        byte[] buf = new byte[CHUNK + SLACK];
        for (long[] s : guestWindows()) {
            for (long va = s[0]; va + 0x1000 < s[1]; va += CHUNK) {
                int len = (int) Math.min(buf.length, s[1] - va);
                if (read((int) va, buf, len) != len) continue;
                int limit = Math.min(CHUNK, (int) (s[1] - va));
                for (int i = 0; i + 4 <= limit; i += 4) {
                    int dw = u32(buf, i);
                    if (!want.contains(dw) || hits.containsKey(dw)) continue;
                    hits.put(dw, (int) va + i);
                    if (hits.size() >= maxHits) return hits;
                }
            }
        }
        return hits;
    }

    /**
     * Every guest address holding this exact float triple, ascending, capped at {@code maxHits}.
     *
     * <p>The transform global is a mirror: the actor that owns those numbers usually keeps its
     * own copy, and that copy is inside the object whose health is worth holding.
     *
     * @return guest addresses of the first of the three dwords
     */
    int[] findVec(float x, float y, float z, int maxHits) {
        if (!ready() || maxHits <= 0) return new int[0];
        final int wx = Float.floatToRawIntBits(x), wy = Float.floatToRawIntBits(y),
                wz = Float.floatToRawIntBits(z);
        int[] out = new int[Math.min(maxHits, 64)];
        int n = 0;
        final int CHUNK = 0x10000, SLACK = 12;
        byte[] buf = new byte[CHUNK + SLACK];
        for (long[] s : guestWindows()) {
            for (long va = s[0]; va + 0x1000 < s[1]; va += CHUNK) {
                int len = (int) Math.min(buf.length, s[1] - va);
                if (read((int) va, buf, len) != len) continue;
                int limit = Math.min(CHUNK, (int) (s[1] - va)) - 8;
                for (int i = 0; i + 12 <= limit; i += 4) {
                    if (u32(buf, i) != wx || u32(buf, i + 4) != wy || u32(buf, i + 8) != wz) continue;
                    if (n == out.length) return Arrays.copyOf(out, n);
                    out[n++] = (int) va + i;
                    if (n >= maxHits) return Arrays.copyOf(out, n);
                }
            }
        }
        return Arrays.copyOf(out, n);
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
}
