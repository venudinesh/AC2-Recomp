package ch.plum.ac2recomp;

import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * The cheat engine, entirely local: no tables downloaded, no addresses phoned home, no network of
 * any kind. Presets are static offsets of the Steam/Uplay build the port lifts, resolved against
 * the running process with {@link Ac2Mem} and kept in {@code SharedPreferences} on the device.
 *
 * <p>The engine has no RTTI, so an object is identified by the vtable pointer in its first word.
 * The player is the {@code BhvAssassin} whose entity is placed in a world, sits away from the
 * origin and lists it among its components - several other {@code BhvAssassin}s exist as templates
 * and prefabs. From there the walk is fixed:
 *
 * <pre>
 *   BhvAssassin +0x08  Entity            +0x40 float x, y, z
 *                             +0x6C World*
 *                             +0x74 components array
 *               +0x10  CharacterAI       +0x30 services array, one is CSrvPlayerHealth
 *               +0x18  Human             +0x20 inventory array, type 1 is florins
 *   CSrvPlayerHealth   +0x58 int health, +0x5C int maximum, +0x64 units per bar
 *   container          +0x08 uint type,   +0x10 int value
 * </pre>
 *
 * <p>Everything memory-side runs on the one {@code ac2-cheat} thread. The panel only flips flags
 * and reads the volatile snapshot fields below.
 */
final class Ac2Cheats {
    private static final String TAG = "Ac2Cheats";
    private static final String PREF_ON = "cheat2_on_";
    private static final String PREF_SPOT = "cheat2_spot";

    /** How often the freeze loop runs. 10 Hz is faster than the game's damage tick. */
    private static final int TICK_MS = 100;

    /** Re-walk cadence once the player is known, and the slower one while nothing is found. */
    private static final int RESOLVE_MS = 1000;
    private static final int RESOLVE_RETRY_MS = 3000;

    /* Vtables, from the class descriptors of the supported build. */
    private static final int VT_BHV_ASSASSIN = 0x01E07898;
    private static final int VT_PLAYER_HEALTH = 0x01E0C1A8;

    /* Object layout. */
    private static final int BHV_ENTITY = 0x08, BHV_AI = 0x10, BHV_HUMAN = 0x18;
    private static final int AI_SERVICES = 0x30;
    private static final int HEALTH_HP = 0x58, HEALTH_MAX = 0x5C, HEALTH_UNIT = 0x64;
    private static final int ENT_WORLD = 0x6C, ENT_POS = 0x40, ENT_COMPONENTS = 0x74;
    private static final int INV_TYPE = 0x08, INV_VALUE = 0x10;
    private static final int FLORIN_TYPE = 1;

    /** Engine array: data pointer, then a packed word whose high bits hold the count. */
    private static final int ARR_STRIDE = 4, ARR_MAX = 0x200;

    static final int ACT_TOGGLE = 0, ACT_MARK = 1, ACT_GO = 2;
    static final int KIND_HEALTH = 0, KIND_MONEY = 1;

    static final class Cheat {
        final String id, label, note;
        final int action, hold, kind;

        volatile boolean on, failed;
        volatile long live = Ac2Mem.FAIL;
        volatile String status = "";
        volatile int abs;              // guest address of the value being held, 0 when unresolved

        Cheat(String id, String label, String note, int action, int kind, int hold) {
            this.id = id; this.label = label; this.note = note;
            this.action = action; this.kind = kind; this.hold = hold;
        }
    }

    interface Listener { void onCheats(); }

    private final Ac2Mem mem = new Ac2Mem();
    private final SharedPreferences prefs;
    private final Listener listener;
    private final List<Cheat> cheats = new ArrayList<>();

    private volatile boolean running;
    private Thread worker;

    /* Player snapshot, resolved on the worker. */
    private int player;      // BhvAssassin*
    private int entity, ai, human, health, florins;

    /* Spot: saved locally, never leaves the device. */
    private volatile float[] spot;
    private volatile boolean markRequested, goRequested;
    private long goUntil;

    private long nextResolve;  // uptime millis of the next heap walk
    private volatile boolean probeRequested;
    private int loggedPlayer;   // last player address printed, so the walk stays quiet

    Ac2Cheats(SharedPreferences prefs, Listener listener) {
        this.prefs = prefs;
        this.listener = listener;

        cheats.add(new Cheat("god", "GOD MODE", "HEALTH HELD AT THE POOL MAXIMUM",
                ACT_TOGGLE, KIND_HEALTH, 900));
        cheats.add(new Cheat("money", "FLORINS", "HELD AT 999999",
                ACT_TOGGLE, KIND_MONEY, 999999));
        cheats.add(new Cheat("mark", "MARK SPOT", "TAP TO REMEMBER THIS POSITION",
                ACT_MARK, -1, 0));
        cheats.add(new Cheat("go", "GO TO SPOT", "TAP TO STAND THERE AGAIN",
                ACT_GO, -1, 0));

        String s = prefs.getString(PREF_SPOT, "");
        if (!s.isEmpty()) {
            String[] t = s.trim().split("[\\s,]+");
            if (t.length >= 3) {
                try {
                    spot = new float[]{Float.parseFloat(t[0]), Float.parseFloat(t[1]),
                            Float.parseFloat(t[2])};
                } catch (NumberFormatException ignored) { }
            }
        }

        for (Cheat c : cheats) {
            if (c.action == ACT_TOGGLE) c.on = prefs.getBoolean(PREF_ON + c.id, false);
        }
    }

    List<Cheat> cheats() { return cheats; }

    boolean hasMemory() { return mem.ready(); }

    int imageBase() { return mem.imageBase(); }

    boolean hasSpot() { return spot != null; }

    /** True while any value is actually being held — the pad's chip tints on this. */
    boolean active() {
        for (Cheat c : cheats) if (c.action == ACT_TOGGLE && c.on) return true;
        return false;
    }

    /** Bring the reader up on a later retry; harmless while the game is still booting. */
    void attach() { mem.open(); }

    void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::loop, "ac2-cheat");
        worker.setDaemon(true);
        worker.start();
    }

    void stop() {
        running = false;
        Thread t = worker;
        worker = null;
        if (t != null) t.interrupt();
    }

    /** A tap on a row, from the UI thread. */
    void tap(Cheat c) {
        if (c.action == ACT_MARK) { markRequested = true; return; }
        if (c.action == ACT_GO) {
            if (spot == null) { c.status = "MARK A SPOT FIRST"; return; }
            goRequested = true;
            return;
        }
        // No readiness gate here: the walk belongs to the worker thread, and reading its fields
        // from the UI thread is a race. Arming a row is only a flag; the worker binds it.
        c.on = !c.on;
        c.failed = false;
        c.status = "";
        prefs.edit().putBoolean(PREF_ON + c.id, c.on).apply();
    }

    /** Hold on a row: print what it is holding. */
    void dump(Cheat c) {
        if (c.action == ACT_MARK || c.action == ACT_GO) {
            float[] p = pos();
            if (p == null) { c.status = "NO POSITION YET"; return; }
            Log.i(TAG, String.format("spot %.2f %.2f %.2f", p[0], p[1], p[2]));
            blob("entity", entity, 0x90);
            c.status = "LOGGED";
            return;
        }
        if (!resolved(c)) { c.status = "WAITING FOR GAME"; return; }
        if (c.kind == KIND_HEALTH) {
            Log.i(TAG, String.format("health object %08x hp %d max %d per bar %d",
                    health, i32at(health + HEALTH_HP), i32at(health + HEALTH_MAX),
                    i32at(health + HEALTH_UNIT)));
            probeRequested = true;
            c.status = "WATCHING";
            return;
        }
        Log.i(TAG, String.format("florins object %08x value %d", florins,
                i32at(florins + INV_VALUE)));
        c.status = "LOGGED";
    }

    // ------------------------------------------------------------------ worker

    private boolean resolved(Cheat c) {
        if (!mem.ready()) return false;
        return c.kind == KIND_MONEY ? moneyStill(florins) : health != 0;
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
        if (!mem.open()) { listener.onCheats(); return; }

        // Re-resolve once a second, and immediately after anything looked wrong. The walk is a
        // handful of reads, so the cost is the vtable sweep, which only runs when the player
        // actually moved to a new object (level load, respawn).
        // The walk is a heap sweep, so it does not run every tick. Known player: re-check its
        // vtable once a second and walk again whenever that breaks. Nothing found yet: retry on
        // a slower cadence, because the game spends a while on menus and between levels.
        long now = System.currentTimeMillis();
        if (player == 0) {
            if (now >= nextResolve) { resolve(); nextResolve = now + RESOLVE_RETRY_MS; }
        } else if (now >= nextResolve || !playerStill(player)) {
            resolve();
            nextResolve = now + RESOLVE_MS;
        }

        if (probeRequested) {
            probeRequested = false;
            probe();
        }

        if (markRequested) {
            markRequested = false;
            float[] p = pos();
            Cheat m = byId("mark");
            if (p != null) {
                spot = p;
                String v = String.format(java.util.Locale.US, "%.2f %.2f %.2f", p[0], p[1], p[2]);
                prefs.edit().putString(PREF_SPOT, v).apply();
                if (m != null) m.status = "SPOT SAVED";
                Log.i(TAG, "spot saved at " + v);
            } else if (m != null) {
                m.status = "NO POSITION YET";
            }
        }
        if (goRequested) {
            goRequested = false;
            goUntil = System.currentTimeMillis() + 1500;
        }
        if (goUntil != 0) {
            Cheat g = byId("go");
            if (System.currentTimeMillis() < goUntil && spot != null) {
                writePos(spot);
                if (g != null) g.status = "MOVING";
            } else {
                goUntil = 0;
                if (g != null) g.status = spot == null ? "" : "THERE";
            }
        }

        for (Cheat c : cheats) {
            if (c.action != ACT_TOGGLE) continue;
            if (c.kind == KIND_HEALTH) tickHealth(c);
            else tickMoney(c);
        }
        listener.onCheats();
    }

    /** How much of each object the probe watches, and for how long. */
    private static final int PROBE_LEN = 0x140;
    private static final int PROBE_MS = 12000;

    /**
     * Watch the player's objects and print every dword that moves.
     *
     * <p>This is how a field gets its name when the layout is not documented for this build: take a
     * hit, and the number that falls with the bar is the one the HUD reads. The freeze loop is not
     * running underneath - the whole worker sits in here - so nothing but the game changes these
     * bytes.
     */
    private void probe() {
        final String[] labels = {"player", "entity", "ai", "human", "health"};
        final int[] bases = {player, entity, ai, human, health};
        final byte[][] was = new byte[bases.length][];
        final byte[][] now = new byte[bases.length][];
        int live = 0;
        for (int i = 0; i < bases.length; i++) {
            if (!guestPointer(bases[i])) continue;
            byte[] a = new byte[PROBE_LEN], b = new byte[PROBE_LEN];
            if (mem.read(bases[i], a, PROBE_LEN) != PROBE_LEN) {
                Log.i(TAG, "probe: " + labels[i] + " unreadable");
                continue;
            }
            was[i] = a;
            now[i] = b;
            live++;
        }
        if (live == 0) { Log.i(TAG, "probe: nothing resolved"); return; }
        Log.i(TAG, String.format("probe: %d blocks, %d ms", live, PROBE_MS));

        long until = System.currentTimeMillis() + PROBE_MS;
        int lines = 0;
        while (running && System.currentTimeMillis() < until) {
            for (int i = 0; i < bases.length; i++) {
                if (was[i] == null) continue;
                if (mem.read(bases[i], now[i], PROBE_LEN) != PROBE_LEN) continue;
                for (int o = 0; o < PROBE_LEN; o += 4) {
                    int a = rd(was[i], o), b = rd(now[i], o);
                    if (a == b) continue;
                    if (lines < 400) {
                        Log.i(TAG, String.format("  %s+%03x %d -> %d", labels[i], o, a, b));
                        lines++;
                    }
                    wr(was[i], o, b);
                }
            }
            try {
                Thread.sleep(60);
            } catch (InterruptedException e) {
                return;
            }
        }
        Log.i(TAG, "probe: done, " + lines + " changes");
    }

    private static int rd(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16)
                | ((b[o + 3] & 0xFF) << 24);
    }

    private static void wr(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }

    private void tickHealth(Cheat c) {
        if (health == 0) {
            c.abs = 0;
            c.live = Ac2Mem.FAIL;
            c.failed = true;
            if (!c.on) c.status = "";
            return;
        }
        final int addr = health + HEALTH_HP;
        c.abs = addr;
        c.failed = false;
        if (c.on) {
            // Hold the pool maximum rather than a huge number: health above the pool is clamped
            // straight back by the damage routine and the bar lies until it catches up.
            final int mx = i32at(health + HEALTH_MAX);
            if (mx > 0) mem.pokeI32(addr, mx);
        }
        c.live = i32at(addr);
    }

    private void tickMoney(Cheat c) {
        if (florins == 0) {
            c.abs = 0;
            c.live = Ac2Mem.FAIL;
            c.failed = true;
            if (!c.on) c.status = "";
            return;
        }
        final int addr = florins + INV_VALUE;
        c.abs = addr;
        c.failed = false;
        if (c.on) mem.pokeI32(addr, c.hold);
        c.live = i32at(addr);
    }

    private Cheat byId(String id) {
        for (Cheat c : cheats) if (c.id.equals(id)) return c;
        return null;
    }

    // ------------------------------------------------------------------ player

    /** Does this address still look like the player object? */
    private boolean playerStill(int obj) {
        if (i32at(obj) != VT_BHV_ASSASSIN) return false;
        int e = i32at(obj + BHV_ENTITY);
        if (!guestPointer(e)) return false;
        return guestPointer(i32at(e + ENT_WORLD));
    }

    /**
     * Find the player. Several {@code BhvAssassin}s exist: the real one is placed in a world,
     * stands away from the origin, lists itself among its entity's components, and carries the
     * most components of any candidate. Templates and prefabs fail one of those.
     */
    private void resolve() {
        player = 0; entity = 0; ai = 0; human = 0; health = 0;
        // florins is kept: the BFS that finds it is far too expensive to repeat every second.
        int[] sites = mem.findI32(VT_BHV_ASSASSIN, 64);
        int best = -1, bestCount = -1;
        for (int site : sites) {
            int e = i32at(site + BHV_ENTITY);
            if (!guestPointer(e)) { Log.i(TAG, String.format(" cand %08x no entity", site)); continue; }
            int world = i32at(e + ENT_WORLD);
            if (!guestPointer(world)) continue;                          // not placed in a world
            float x = f32at(e + ENT_POS);
            float z = f32at(e + ENT_POS + 8);
            if (!isCoord(x) || !isCoord(z) || Math.hypot(x, z) < 1f) continue;   // template at origin
            int[] comps = array(e + ENT_COMPONENTS);
            if (comps == null) continue;
            int count = comps[1];
            if (!contains(comps[0], count, site)) continue;               // not its own component
            if (count > bestCount) { best = site; bestCount = count; }
        }
        if (best < 0) return;                    // menus, loading, between levels
        player = best;
        entity = i32at(player + BHV_ENTITY);
        ai = i32at(player + BHV_AI);
        human = i32at(player + BHV_HUMAN);
        health = findService(ai, VT_PLAYER_HEALTH);
        if (!moneyStill(florins)) florins = findMoney();
        if (player != loggedPlayer) {
            loggedPlayer = player;
            Log.i(TAG, String.format("player %08x entity %08x ai %08x health %08x florins %08x comps %d",
                    player, entity, ai, health, florins, bestCount));
        }
    }

    /** Walk a service array for the object whose vtable is {@code vt}. */
    private int findService(int owner, int vt) {
        if (!guestPointer(owner)) return 0;
        int[] a = array(owner + AI_SERVICES);
        if (a == null) return 0;
        int data = a[0], n = Math.min(a[1], ARR_MAX);
        for (int i = 0; i < n; i++) {
            int p = i32at(data + i * ARR_STRIDE);
            if (!guestPointer(p)) continue;
            if (i32at(p) == vt) return p;
        }
        return 0;
    }

    private static final int BFS_MAX = 400;
    private static final int BFS_DEPTH = 3;

    /**
     * The florin container, found by walking the player's object graph.
     *
     * <p>The documented path - {@code Human}, then the inventory array at {@code +0x20} - does not
     * hold on this build, and a wrong offset is worse than no offset: the cheat would hold a
     * number nobody reads. So the graph is walked outward a few links, every array-shaped field of
     * every object it meets is tried, and the first array whose entries all look like containers
     * with one of type 1 wins. This runs only when the held container stops validating.
     */
    private int findMoney() {
        int[] queue = new int[BFS_MAX];
        int[] depth = new int[BFS_MAX];
        int head = 0, tail = 0;
        queue[tail] = player;
        depth[tail] = 0;
        tail++;
        while (head < tail) {
            int obj = queue[head];
            int d = depth[head];
            head++;

            for (int off = 0; off <= 0x100; off += 4) {
                int p = containerAt(obj, off, FLORIN_TYPE);
                if (p == 0) continue;
                Log.i(TAG, String.format("florins: obj %08x +0x%02x = %d",
                        obj, off, i32at(p + INV_VALUE)));
                return p;
            }

            if (d + 1 >= BFS_DEPTH) continue;
            for (int off = 0; off <= 0x100 && tail < BFS_MAX; off += 4) {
                int p = i32at(obj + off);
                if (!guestPointer(p) || seen(queue, tail, p)) continue;
                queue[tail] = p;
                depth[tail] = d + 1;
                tail++;
            }
        }
        return 0;
    }

    private static boolean seen(int[] queue, int n, int value) {
        for (int i = 0; i < n; i++) if (queue[i] == value) return true;
        return false;
    }

    /** The container of {@code type} in the array at {@code owner+off}, or 0. */
    private int containerAt(int owner, int off, int type) {
        int[] a = array(owner + off);
        if (a == null) return 0;
        int n = a[1];
        if (n < 1 || n > 0x40) return 0;
        int money = 0;
        for (int i = 0; i < n; i++) {
            int p = i32at(a[0] + i * ARR_STRIDE);
            if (!guestPointer(p)) return 0;
            int t = i32at(p + INV_TYPE);
            int v = i32at(p + INV_VALUE);
            if (t < 0 || t > 0x40 || v < 0 || v > 20000000) return 0;
            if (t == type) money = p;
        }
        return money;
    }

    /** Cheap check that the bound container is still the one we want. */
    private boolean moneyStill(int obj) {
        if (!guestPointer(obj)) return false;
        if (i32at(obj + INV_TYPE) != FLORIN_TYPE) return false;
        int v = i32at(obj + INV_VALUE);
        return v >= 0 && v <= 20000000;
    }

    /** Engine array at {@code base}: {data pointer, element count}. */
    private int[] array(int base) {
        long d = mem.peekI32(base);
        long p = mem.peekI32(base + 4);
        if (d == Ac2Mem.FAIL || p == Ac2Mem.FAIL) return null;
        int data = (int) d;
        if (!guestPointer(data)) return null;
        return new int[]{data, (int) ((p >>> 16) & 0x3FFF)};
    }

    private boolean contains(int data, int count, int value) {
        int n = Math.min(count, ARR_MAX);
        for (int i = 0; i < n; i++) if (i32at(data + i * ARR_STRIDE) == value) return true;
        return false;
    }

    // ------------------------------------------------------------------ spot

    private float[] pos() {
        if (player == 0 || entity == 0) return null;
        float x = f32at(entity + ENT_POS), y = f32at(entity + ENT_POS + 4),
                z = f32at(entity + ENT_POS + 8);
        if (!isCoord(x) || !isCoord(y) || !isCoord(z)) return null;
        if (x == 0f && y == 0f && z == 0f) return null;
        return new float[]{x, y, z};
    }

    private void writePos(float[] p) {
        if (entity == 0) return;
        mem.pokeF32(entity + ENT_POS, p[0]);
        mem.pokeF32(entity + ENT_POS + 4, p[1]);
        mem.pokeF32(entity + ENT_POS + 8, p[2]);
    }

    private static boolean isCoord(float v) {
        return !Float.isNaN(v) && !Float.isInfinite(v) && Math.abs(v) < 1e6f;
    }

    private static boolean guestPointer(int p) {
        final long u = p & 0xFFFFFFFFL;
        return u >= 0x1000 && u < 0xFFFF0000L;
    }

    // ------------------------------------------------------------------ io

    private int i32at(int va) {
        long v = mem.peekI32(va);
        return v == Ac2Mem.FAIL ? -1 : (int) v;
    }

    private float f32at(int va) {
        long v = mem.peekI32(va);
        return v == Ac2Mem.FAIL ? Float.NaN : Float.intBitsToFloat((int) v);
    }

    private void blob(String tag, int base, int len) {
        byte[] buf = new byte[len];
        if (mem.read(base, buf, len) != len) {
            Log.i(TAG, "  blob " + Integer.toHexString(base) + " unreadable");
            return;
        }
        for (int i = 0; i < len; i += 32) {
            StringBuilder sb = new StringBuilder(String.format("  %08x:", base + i));
            for (int j = 0; j < 32 && i + j < len; j += 4) {
                sb.append(String.format(" %08x", (buf[i + j] & 0xFF) | ((buf[i + j + 1] & 0xFF) << 8)
                        | ((buf[i + j + 2] & 0xFF) << 16) | ((buf[i + j + 3] & 0xFF) << 24)));
            }
            Log.i(TAG, sb.toString());
        }
    }
}
