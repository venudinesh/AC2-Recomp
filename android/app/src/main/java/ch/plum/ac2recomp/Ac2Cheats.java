package ch.plum.ac2recomp;

import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

/**
 * The cheat engine behind the panel.
 *
 * <p>There is no usable static pointer chain here. The published Cheat Engine tables for AC2 were
 * written against a different exe, their anchors do not exist in this build, and the classes that
 * hold health and money are script-owned — reachable only through container tables built at
 * runtime, which no fixed offset can address. So the engine finds the live object once, by
 * watching it change, and then holds an absolute guest address.
 *
 * <p>A value freeze is what makes it stick: every tick the value is put back. AC2 rewrites health
 * on every damage tick, so a one-shot write would be erased in the same frame.
 */
final class Ac2Cheats {
    private static final String TAG = "Ac2Cheats";
    private static final String PREF_ON = "cheat_on_";
    private static final String PREF_ABS = "cheat_abs_";
    private static final String PREF_FIELD = "cheat_field_";

    /** How often the freeze loop runs. 5 Hz beats every write the game does on damage. */
    private static final int TICK_MS = 200;

    /** One cheat: an address found by a scan, plus the value to hold there. */
    static final class Cheat {
        final String id, label, note;
        final int hold;         // value written while the cheat is on
        final int kind;         // KIND_HEALTH / KIND_MONEY, decides how a scan narrows
        int abs;                // guest VA of the value once a scan binds it; 0 = unbound
        int field;              // offset from the scanned object to the value
        boolean on;
        boolean failed;         // the address went stale or was never found
        long live = Ac2Memory.FAIL;
        String status = "";     // what the scan wants next, shown on the row

        // Scan state. The candidate set shrinks across holds; each hold re-reads only the
        // survivors, so the second and later rounds are thousands of reads instead of a sweep.
        int stage;
        int[] cands = EMPTY;
        int[] before = EMPTY;

        Cheat(String id, String label, String note, int hold, int kind) {
            this.id = id; this.label = label; this.note = note;
            this.hold = hold; this.kind = kind;
            this.field = fieldOf();
        }

        /** Where the held value sits inside the object the scan binds. */
        int fieldOf() { return kind == KIND_MONEY ? 0x10 : 0x58; }
    }

    static final int KIND_HEALTH = 0;
    static final int KIND_MONEY = 1;
    static final int KIND_NAV = 2;
    private static final int[] EMPTY = new int[0];

    /**
     * The tracked transform's world position, as three float32s in the image's own data.
     *
     * <p>{@code 0x1E111B4} is a dword slot the engine fills at load; twelve bytes past it sit the
     * live position's x, y and z. Walking one stick-length moved them from
     * {@code -102.37 9.09 1.61} to {@code -98.42 8.96 1.61}, which is a body crossing a floor —
     * enough to tell whether a walk is actually moving, the one thing a screenshot cannot give.
     */
    private static final int RVA_POS = 0x1E111C0;

    private static List<Cheat> presets() {
        List<Cheat> l = new ArrayList<>();
        l.add(new Cheat("god", "GOD MODE", "HEALTH HELD AT MAX", 900, KIND_HEALTH));
        l.add(new Cheat("money", "FLORINS", "HELD AT 999999", 999999, KIND_MONEY));
        l.add(new Cheat("nav", "AUTO-NAV", "SCRIPTED WALK \u00b7 TAP TO STOP", 0, KIND_NAV));
        return l;
    }

    interface Listener { void onCheats(); }

    private final Ac2Memory mem = new Ac2Memory();
    private final List<Cheat> cheats = presets();
    private final SharedPreferences prefs;
    private final Listener listener;

    private volatile boolean running;
    private Thread worker;
    private int traceTick;

    Ac2Cheats(SharedPreferences prefs, Listener listener) {
        this.prefs = prefs;
        this.listener = listener;
        for (Cheat c : cheats) {
            c.on = prefs.getBoolean(PREF_ON + c.id, false);
            c.field = prefs.getInt(PREF_FIELD + c.id, c.fieldOf());
            c.abs = prefs.getInt(PREF_ABS + c.id, 0);
            // A walk that resumes itself on the next launch would take the pad out of the
            // player's hands before the launcher is even gone. Nav never persists.
            if (c.kind == KIND_NAV) c.on = false;
        }
    }

    List<Cheat> cheats() { return cheats; }

    boolean hasMemory() { return mem.ready(); }

    int imageBase() { return mem.imageBase(); }

    /** Bring the memory reader up. Cheap to call repeatedly while the game is still booting. */
    void attach() { mem.open(); }

    void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::loop, "ac2-cheats");
        worker.setDaemon(true);
        worker.start();
    }

    void stop() {
        running = false;
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
    }

    void setEnabled(Cheat c, boolean on) {
        c.on = on;
        prefs.edit().putBoolean(PREF_ON + c.id, on).apply();
        if (!on) c.failed = false;
    }

    /**
     * Throw away a sweep and start again from a fresh baseline.
     *
     * <p>A baseline is only valid for the moment it was taken. Arm it during a load screen, or
     * before the player is in the fight, and every later hold filters against a value that was
     * never the thing being looked for. Re-arming has to be a gesture, not a restart of the app.
     */
    void reset(Cheat c) {
        c.stage = 0;
        c.cands = EMPTY;
        c.before = EMPTY;
        c.status = "";
        c.failed = c.abs == 0;
        Log.i(TAG, c.id + ": sweep reset");
        listener.onCheats();
    }

    private void loop() {
        while (running) {
            try {
                tick();
            } catch (Throwable t) {
                Log.w(TAG, "tick: " + t);
            }
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void tick() {
        if (!mem.ready() && !mem.open()) return;
        devTick();
        for (Cheat c : cheats) {
            if (c.kind == KIND_NAV) { navTick(c); continue; }
            // A bound address is re-checked against the object shape every tick: when a level load
            // frees the old instance the write would land in recycled memory, so the bind drops
            // itself and the row goes back to asking for a scan.
            if (c.abs != 0 && !objectOk(c, c.abs - c.field)) drop(c);
            if (c.abs == 0) {
                c.live = Ac2Memory.FAIL;
                if (!c.failed) { c.failed = true; Log.i(TAG, c.id + ": no address yet"); }
                continue;
            }
            if (c.failed) {
                c.failed = false;
                Log.i(TAG, c.id + ": holding " + Integer.toHexString(c.abs));
            }
            if (c.on) mem.pokeI32(c.abs, c.kind == KIND_HEALTH ? healthHold(c, c.abs) : c.hold);
            c.live = mem.peekI32(c.abs);
        }
        // The rail only redraws when a value actually moves, so a still panel costs nothing.
        listener.onCheats();
        traceTick++;
        if (traceTick % 10 == 0) trace();
    }

    // ---------------------------------------------------------------- auto-nav

    /** Push the stick forward; the engine reads a held axis, not a tap. */
    private static final int NAV_FWD = -30000;
    /** Right-stick push used to swing the camera while probing for a way round a block. */
    private static final int NAV_TURN = 26000;
    /** How long one forward probe runs before the position is judged. */
    private static final long NAV_PROBE_MS = 1200;
    /** How long the camera swings before the next probe. */
    private static final long NAV_TURN_MS = 800;
    /** Movement under this many world units over a probe means the walk is against a wall. */
    private static final float NAV_STALL = 0.5f;
    /** Blind fallback: walk this long, then swing, when no position is available. */
    private static final long NAV_BLIND_WALK_MS = 5000;
    private static final long NAV_BLIND_TURN_MS = 700;
    /** Stalls before the sweep reverses, so a dead end is escaped instead of leaned on. */
    private static final int NAV_FLIP_AFTER = 4;

    private boolean navHolding;
    private boolean navTurning;
    private int navSpin = 1;
    private int navStalls;
    private long navStamp;
    private float[] navFrom;

    private void navTick(Cheat c) {
        if (!c.on) {
            if (navHolding) releaseStick();
            c.live = 0;
            c.status = "OFF";
            return;
        }
        if (!mem.ready()) { c.status = "WAITING FOR GAME"; return; }
        final float[] p = pos();
        final long now = System.currentTimeMillis();
        if (p == null) { blindTick(c, now); return; }
        c.live = Math.round(p[0]);

        if (navTurning) {
            // A stall means the last heading is blocked: swing the camera and try again. The sweep
            // keeps one direction for a few stalls so a corner is followed round, then reverses, so
            // a dead end is escaped too.
            c.status = "TURNING";
            if (now - navStamp >= NAV_TURN_MS) {
                navTurning = false;
                navFrom = p;
                navStamp = now;
                MainActivity.stick(0, NAV_FWD, 0, 0, 0);
            } else {
                MainActivity.stick(0, 0, 0, navSpin * NAV_TURN, 0);
            }
            navHolding = true;
            return;
        }

        if (navFrom == null) { navFrom = p; navStamp = now; }
        MainActivity.stick(0, NAV_FWD, 0, 0, 0);
        navHolding = true;
        c.status = "WALKING";

        if (now - navStamp < NAV_PROBE_MS) return;
        final float moved = (float) Math.hypot(p[0] - navFrom[0], p[2] - navFrom[2]);
        navFrom = p;
        navStamp = now;
        if (moved >= NAV_STALL) { navStalls = 0; return; }
        navStalls++;
        if (navStalls % NAV_FLIP_AFTER == 0) navSpin = -navSpin;
        navTurning = true;
        Log.i(TAG, String.format("nav: stalled (%.2f) x%d, turning %d", moved, navStalls, navSpin));
    }

    /**
     * Walk with no position to judge, on a fixed clock.
     *
     * <p>The camera pointer is live from the first frame of the corridor, but a probe that fails for
     * any other reason must not leave the row switching itself off with no progress at all. Walking
     * a corridor by clock is crude and still gets there: five seconds of forward covers a corridor
     * length, and the swing gets round whatever the last one ran into.
     */
    private void blindTick(Cheat c, long now) {
        if (navStamp == 0) navStamp = now;
        if (navTurning) {
            c.status = "TURNING";
            if (now - navStamp >= NAV_BLIND_TURN_MS) {
                navTurning = false;
                navStamp = now;
                MainActivity.stick(0, NAV_FWD, 0, 0, 0);
            } else {
                MainActivity.stick(0, 0, 0, navSpin * NAV_TURN, 0);
            }
            navHolding = true;
            return;
        }
        MainActivity.stick(0, NAV_FWD, 0, 0, 0);
        navHolding = true;
        c.status = "WALKING";
        if (now - navStamp < NAV_BLIND_WALK_MS) return;
        navStamp = now;
        navTurning = true;
        navSpin = -navSpin;
    }

    /** Let go of the scripted stick so the player's thumb gets the pad back. */
    private void releaseStick() {
        navHolding = false;
        navTurning = false;
        navFrom = null;
        navStamp = 0;
        MainActivity.stick(0, 0, 0, 0, 0);
    }

    /**
     * The tracked transform's world position, or null while it is not resolvable.
     *
     * <p>Read live every time: the block is rewritten by the engine every frame and rebuilt on a
     * level load. A value cached once would report the previous area's position forever, and a walk
     * driven by a stale position walks into a wall for the rest of its life.
     */
    private float[] pos() {
        if (!mem.ready()) return null;
        final int va = mem.imageBase() + RVA_POS;
        final long x = mem.peekI32(va);
        final long y = mem.peekI32(va + 4);
        final long z = mem.peekI32(va + 8);
        if (x == Ac2Memory.FAIL || y == Ac2Memory.FAIL || z == Ac2Memory.FAIL) return null;
        final float fx = Float.intBitsToFloat((int) x);
        final float fy = Float.intBitsToFloat((int) y);
        final float fz = Float.intBitsToFloat((int) z);
        // A coordinate is finite and inside a level. Anything else means the block is not a
        // position yet -- the corridor is still loading -- so report unresolvable instead of
        // walking on garbage.
        if (!isCoord(fx) || !isCoord(fy) || !isCoord(fz)) return null;
        return new float[]{fx, fy, fz};
    }

    private static boolean isCoord(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v) && Math.abs(v) < 1e6f;
    }

    // ------------------------------------------------------------------ dev pos

    /**
     * Teleport hook, for reaching places a touch-driven walk cannot.
     *
     * <p>The host cannot write this process' memory: {@code /proc/<pid>/mem} is opened read-only
     * under the app's own uid, so every poke has to come from inside. A file the app can read is
     * the whole interface — write {@code "x y z"}, and the position is rewritten once a second for
     * as long as the file is there, which also beats the steering code that would pull the body
     * back to the navmesh it thinks it is standing on. Delete the file to hand control back.
     */
    private static final String DEV_POS = "/data/data/ch.plum.ac2recomp/files/pos.txt";
    private long devNext;

    private void devTick() {
        final long now = System.currentTimeMillis();
        if (now < devNext) return;
        devNext = now + 1000;
        final File f = new File(DEV_POS);
        if (!f.isFile()) return;
        float[] p = null;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            final String line = r.readLine();
            if (line != null) {
                final String[] t = line.trim().split("[\\s,]+");
                if (t.length >= 3) {
                    p = new float[]{Float.parseFloat(t[0]), Float.parseFloat(t[1]),
                            Float.parseFloat(t[2])};
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "dev pos: " + e);
            return;
        }
        if (p == null || !isCoord(p[0]) || !isCoord(p[1]) || !isCoord(p[2])) return;
        final int va = mem.imageBase() + RVA_POS;
        mem.pokeI32(va, Float.floatToRawIntBits(p[0]));
        mem.pokeI32(va + 4, Float.floatToRawIntBits(p[1]));
        mem.pokeI32(va + 8, Float.floatToRawIntBits(p[2]));
        final float[] back = pos();
        Log.i(TAG, String.format("dev pos: set %.2f %.2f %.2f, reads %s",
                p[0], p[1], p[2], back == null ? "none"
                        : String.format("%.2f %.2f %.2f", back[0], back[1], back[2])));
    }


    /**
     * Health above the pool maximum is silently clamped by the damage routine, so the freeze
     * writes the ceiling the object itself reports rather than a constant.
     */
    private int healthHold(Cheat c, int target) {
        final int mx = i32at(target - 0x58 + 0x5C);
        return mx > 0 && mx < c.hold ? mx : c.hold;
    }

    /** One dword of guest memory, or -1 when the read fails. */
    private int i32at(int va) {
        long v = mem.peekI32(va);
        return v == Ac2Memory.FAIL ? -1 : (int) v;
    }

    /**
     * A guest pointer is a dword the arena could hold: inside the 4 GB window and above the null
     * page. The comparison is unsigned — as signed ints every address in the upper half of the
     * arena reads as negative, and {@code p < 0xFFFF0000} then compiles to {@code p < -65536},
     * which rejects the whole heap and makes every bind look stale on the first tick.
     */
    private static boolean guestPointer(int p) {
        final long u = p & 0xFFFFFFFFL;
        return u >= 0x1000 && u < 0xFFFF0000L;
    }

    private static int i32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    /** Print a window of guest memory, eight words a line so logcat keeps it intact. */
    private void blob(String tag, int base, int len) {
        byte[] buf = new byte[len];
        if (mem.read(base, buf, len) != len) {
            Log.i(TAG, "  blob " + Integer.toHexString(base) + " unreadable");
            return;
        }
        for (int i = 0; i < len; i += 32) {
            StringBuilder sb = new StringBuilder(String.format("  %08x:", base + i));
            for (int j = 0; j < 32 && i + j < len; j += 4) {
                sb.append(String.format(" %08x", i32(buf, i + j)));
            }
            Log.i(TAG, sb.toString());
        }
    }

    /** Slow heartbeat: the held address and its value, so a stale bind names itself. */
    private void trace() {
        if (!mem.ready()) return;
        StringBuilder sb = new StringBuilder("trace");
        for (Cheat c : cheats) {
            sb.append(' ').append(c.id).append('[')
                    .append(c.abs == 0 ? "none" : Integer.toHexString(c.abs))
                    .append(" = ").append(hex(c.live)).append(']');
        }
        final float[] p = pos();
        sb.append(String.format(" pos[%s]",
                p == null ? "?" : String.format("%.1f,%.1f,%.1f", p[0], p[1], p[2])));
        Log.i(TAG, sb.toString());
    }

    private static String hex(long v) {
        return v == Ac2Memory.FAIL ? "FAIL" : Long.toHexString(v);
    }

    /** The guest VA of the value, or -1 when nothing is bound. */
    private int resolve(Cheat c) {
        return c.abs;
    }

    /**
     * Log the neighbourhood of a bound value: 64 dwords either side, so a field offset can be read
     * off without a debugger.
     *
     * <p>A hold is a gesture, not a tick: an unbound row sweeps every committed window and can
     * take a second, so it runs on its own thread instead of the one drawing the pad.
     */
    void dump(Cheat c) {
        Thread t = new Thread(() -> {
            if (!mem.ready()) { mem.logMaps(); mem.open(); mem.logMaps(); }
            if (c.abs != 0) dumpNow(c);
            else scan(c);
        }, "ac2-cheat-dump");
        t.setDaemon(true);
        t.start();
    }

    // ---------------------------------------------------------------- value-diff scan

    /**
     * Find the live object behind a cheat by watching it change.
     *
     * <p>No published table survives here: the offsets in them point at a different exe. The shape
     * of the object is what survives, and the game's own accessors give that shape —
     * {@code 0xC24190} reads and writes {@code [+0x58]} against {@code [+0x5C]}, and
     * {@code 0xC24110} tests the byte at {@code [+0x74]}. So the first hold collects every object
     * that could be it, and each later hold keeps only the ones whose value moved the way the
     * player just made it move. Two or three holds always collapses to one address, and that
     * address is written directly afterwards.
     *
     * <p>The candidate set is remembered, so only the sweep costs a second. Every later round is
     * a few thousand reads on a background thread.
     */
    private void scan(Cheat c) {
        if (c.kind == KIND_HEALTH) scanHealth(c);
        else scanMoney(c);
        listener.onCheats();
    }

    private void scanHealth(Cheat c) {
        if (c.stage == 0) {
            c.cands = healthShapes();
            c.before = readField(c.cands, 0x58);
            c.stage = 1;
            c.status = c.cands.length == 0
                    ? "NO HEALTH OBJECT YET"
                    : String.format("%d CANDIDATES \u00b7 TAKE DAMAGE \u00b7 HOLD", c.cands.length);
            Log.i(TAG, "scan god: " + c.cands.length + " candidates, take damage then hold");
            return;
        }
        // Keep only the objects whose current value moved and which still read as a health pool.
        // The move is not required to be downward: a death puts the pool straight back to its
        // maximum, so a drop-only test throws away the real object every time the player is killed
        // while the baseline is armed — which, in a street fight, is exactly what happens.
        final int[] now = readField(c.cands, 0x58);
        int keep = 0;
        for (int i = 0; i < c.cands.length; i++) {
            final int hp = now[i], was = c.before[i];
            if (was < 0 || hp < 0 || hp == was) continue;
            if (!objectOk(c, c.cands[i])) continue;
            c.cands[keep] = c.cands[i];
            c.before[keep] = hp;
            keep++;
        }
        c.cands = java.util.Arrays.copyOf(c.cands, keep);
        c.before = java.util.Arrays.copyOf(c.before, keep);
        Log.i(TAG, "scan god: " + keep + " kept after a drop");
        settle(c);
    }

    private void scanMoney(Cheat c) {
        if (c.stage == 0) {
            c.cands = moneyRows();
            c.before = readField(c.cands, 0x10);
            c.stage = 1;
            c.status = c.cands.length == 0
                    ? "NO WALLET ROWS YET"
                    : String.format("%d ROWS \u00b7 EARN OR SPEND \u00b7 HOLD", c.cands.length);
            Log.i(TAG, "scan money: " + c.cands.length + " rows, earn or spend then hold");
            return;
        }
        final int[] now = readField(c.cands, 0x10);
        int keep = 0;
        for (int i = 0; i < c.cands.length; i++) {
            final int amt = now[i], was = c.before[i];
            if (was < 0 || amt < 0 || amt == was) continue;
            c.cands[keep] = c.cands[i];
            c.before[keep] = amt;
            keep++;
        }
        c.cands = java.util.Arrays.copyOf(c.cands, keep);
        c.before = java.util.Arrays.copyOf(c.before, keep);
        Log.i(TAG, "scan money: " + keep + " kept after a change");
        settle(c);
    }

    /** One survivor is a bind; several want another hold; none means the sweep starts over. */
    private void settle(Cheat c) {
        if (c.cands.length == 1) {
            bindAbs(c, c.cands[0]);
            c.status = "";
            return;
        }
        if (c.cands.length == 0) {
            c.stage = 0;
            c.status = "LOST IT \u00b7 HOLD TO RESCAN";
            return;
        }
        c.stage++;
        c.status = String.format("%d LEFT \u00b7 DO IT AGAIN \u00b7 HOLD", c.cands.length);
    }

    /** Read one field from every candidate; -1 marks a read that failed. */
    private int[] readField(int[] bases, int off) {
        final int[] out = new int[bases.length];
        for (int i = 0; i < bases.length; i++) out[i] = i32at(bases[i] + off);
        return out;
    }

    /** Adopt an absolute address and remember it, so the next launch needs no scan. */
    private void bindAbs(Cheat c, int base) {
        c.abs = base + c.field;
        c.field = c.fieldOf();
        c.failed = false;
        c.stage = 0;
        c.cands = EMPTY;
        c.before = EMPTY;
        prefs.edit().putInt(PREF_ABS + c.id, c.abs).putInt(PREF_FIELD + c.id, c.field).apply();
        Log.i(TAG, String.format("%s: bound abs %08x (object %08x)", c.id, c.abs, base));
        blob(c.id, base - 0x20, 0x100);
    }

    /** Release a bind whose object is gone. */
    private void drop(Cheat c) {
        Log.i(TAG, String.format("%s: bind %08x went stale", c.id, c.abs));
        c.abs = 0;
        c.stage = 0;
        c.cands = EMPTY;
        c.before = EMPTY;
        c.failed = true;
        c.status = "HOLD TO RESCAN";
        prefs.edit().putInt(PREF_ABS + c.id, 0).apply();
    }

    /**
     * Does the object still look like the thing that was bound?
     *
     * <p>Only the cheap half of the shape test: the value must still be in range. A player at zero
     * health is still a live object, so zero is allowed — this is a stale-memory check, not a
     * gameplay check.
     */
    private boolean objectOk(Cheat c, int base) {
        if (!guestPointer(base)) return false;
        if (c.kind == KIND_HEALTH) {
            final int mx = i32at(base + 0x5C);
            final int hp = i32at(base + 0x58);
            return mx >= 1 && mx <= 4000 && hp >= 0 && hp <= 4000;
        }
        final int amt = i32at(base + 0x10);
        return amt >= 0 && amt <= 50000000;
    }

    /**
     * Every object in the guest heap that carries the health signature.
     *
     * <p>The signature is taken from the game's own code, not from a table: {@code 0xC24190}
     * bounds a new value against {@code [+0x58]} and {@code [+0x5C]}, {@code 0xC242F0} clamps a
     * floor into {@code [+0x60]}, and {@code 0xC24110} reads the byte at {@code [+0x74]}. The
     * module's own mapping is skipped — its code is full of small dwords that satisfy any range
     * test, and no instance ever lives there.
     */
    private int[] healthShapes() {
        final int CHUNK = 0x10000, SLACK = 0x200, TAIL = 0xC4, IMAGE_END = 0x2200000;
        int[] out = new int[1 << 14];
        int n = 0;
        final byte[] buf = new byte[CHUNK + SLACK];
        final long t0 = System.currentTimeMillis();
        for (long[] s : mem.guestWindows()) {
            if (s[0] < IMAGE_END) continue;
            for (long va = s[0]; va + 0x1000 < s[1]; va += CHUNK) {
                // Short windows are read at their own length: a fixed-size read would fail on the
                // last partial chunk of every mapping and silently lose its objects.
                final int len = (int) Math.min(buf.length, s[1] - va);
                if (mem.read((int) va, buf, len) != len) continue;
                final int limit = Math.min(CHUNK, (int) (s[1] - va)) - TAIL;
                for (int i = 0; i < limit; i += 4) {
                    final int hp = i32(buf, i + 0x58);
                    if (hp < 1 || hp > 2000) continue;
                    final int mx = i32(buf, i + 0x5C);
                    if (mx < hp || mx > 4000) continue;
                    final int floor = i32(buf, i + 0x60);
                    if (floor < 0 || floor > 4000) continue;
                    final int spare = i32(buf, i + 0x6C);
                    if (spare < 0 || spare > 0x10000) continue;
                    if (i32(buf, i + 0x74) > 1 || i32(buf, i + 0xBC) > 1) continue;
                    if (n == out.length) out = java.util.Arrays.copyOf(out, n * 2);
                    out[n++] = (int) va + i;
                }
            }
        }
        Log.i(TAG, "healthShapes: " + n + " in " + (System.currentTimeMillis() - t0) + " ms");
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * Every wallet row in the guest heap.
     *
     * <p>{@code 0x8FDA40} reads a currency id from {@code [+0x08]} and the count from
     * {@code [+0x10]}, and nothing else in the row is touched, so the padding either side is zero.
     * That is loose enough to catch a few thousand false positives, which is exactly what the
     * follow-up holds are for.
     */
    private int[] moneyRows() {
        final int CHUNK = 0x10000, SLACK = 0x100, TAIL = 0x40, IMAGE_END = 0x2200000;
        int[] out = new int[1 << 15];
        int n = 0;
        final byte[] buf = new byte[CHUNK + SLACK];
        final long t0 = System.currentTimeMillis();
        for (long[] s : mem.guestWindows()) {
            if (s[0] < IMAGE_END) continue;
            for (long va = s[0]; va + 0x1000 < s[1]; va += CHUNK) {
                final int len = (int) Math.min(buf.length, s[1] - va);
                if (mem.read((int) va, buf, len) != len) continue;
                final int limit = Math.min(CHUNK, (int) (s[1] - va)) - TAIL;
                for (int i = 0; i < limit; i += 4) {
                    final int amt = i32(buf, i + 0x10);
                    if (amt < 1 || amt > 20000000) continue;
                    final int id = i32(buf, i + 0x08);
                    if (id < 0 || id > 0x20) continue;
                    if (i32(buf, i + 0x0C) != 0 || i32(buf, i + 0x14) != 0
                            || i32(buf, i + 0x18) != 0) continue;
                    if (n == out.length) out = java.util.Arrays.copyOf(out, n * 2);
                    out[n++] = (int) va + i;
                }
            }
        }
        Log.i(TAG, "moneyRows: " + n + " in " + (System.currentTimeMillis() - t0) + " ms");
        return java.util.Arrays.copyOf(out, n);
    }

    private void dumpNow(Cheat c) {
        int target = resolve(c);
        if (target < 0) { Log.i(TAG, "dump " + c.id + ": unresolved"); return; }
        blob(c.id, target - 0x100, 0x200);
    }
}
