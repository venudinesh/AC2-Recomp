package ch.plum.ac2recomp;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Assassin's Creed II on-screen gamepad.
 *
 * <p>Built on the layout the game itself documents on its control-reference overlay: rectangle
 * plates carrying wide-tracked capitals, hairline rings for the action cluster, a two-ring stick,
 * and the crest red as the single accent. No Xbox face letters â€” every control is named the way
 * AC2 names it (MEDS / BLADE / SWORD / FISTS, HEAD / PUNCH / GENTLE / FEET) and carries the drawn
 * weapon-wheel pictogram beside the word.
 *
 * <p>Geometry is authored against a 2712x1220 design frame and scaled from the view height.
 * Right-hand clusters are anchored to the view's actual width so the layout survives any
 * aspect ratio. Every stroke carries a dark halo because half the game's screens are white.
 *
 * <pre>
 *  PAUSE  MAP     CAM            VIAL  BLADE  SWORD  FIST
 *                                  LOCK-ON   SPRINT   (o) INV
 *
 *   (  o  )                                        HOOD
 *    stick                                     FIST    PALM
 *                                                    BOOT
 *
 *                        ---- crest ----
 * </pre>
 */
public class TouchPad extends View {
    public interface Listener { void onPad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry); }

    static final int DUP = 0x0001, DDOWN = 0x0002, DLEFT = 0x0004, DRIGHT = 0x0008,
            START = 0x0010, BACK = 0x0020, LS = 0x0040, RS = 0x0080,
            LB = 0x0100, RB = 0x0200, A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = -1, RT = -2;

    /* Measured off AC2's own captures, not guessed. Every chip is a translucent near-black
       slab with ONE light rim and one hairline of shadow just inside it â€” two light rims read
       as a wireframe, one light plus one dark reads as a physical edge. */
    private static final int INK        = 0xFF141212;
    private static final int PAPER      = 0xFFF4F1EC;
    private static final int PAPER_DIM  = 0xFFCAC6C1;
    private static final int TEXT       = 0xFFF4F1EC;
    private static final int HUD_WHITE  = 0xFFF4F1EC;

    /* The red is a material, never an outline: it fills, and its ramp runs top to bottom. */
    private static final int RED_DEEP   = 0xFF5F2019;
    private static final int RED_MID    = 0xFF8A2D23;
    private static final int RED_BRIGHT = 0xFFBE443C;
    private static final int RED_HOT    = 0xFFA20000;
    private static final int RED_LABEL  = 0xFFFFFFFF;
    private static final int RED_CHEVRON = 0xFF8E1B12;

    /* Body-part tints, measured off the remapping screen. All sit at the same value as the
       neutral disc, so the tint is a hue shift and never a brightening. */
    private static final int TINT_HEAD  = 0xFF6E662B;
    private static final int TINT_ARMED = 0xFF293754;
    private static final int TINT_EMPTY = 0xFF68221E;
    private static final int TINT_LEGS  = 0xFF264A27;
    private static final int TINT_NONE  = 0xFF434343;

    /* Pictograms: weapon-wheel glyphs first, then the utility glyphs. All hairline line art. */
    private static final int I_NONE = 0, I_VIAL = 1, I_BLADE = 2, I_SWORD = 3, I_FIST = 4,
            I_HOOD = 5, I_PALM = 6, I_BOOT = 7,
            I_PAUSE = 8, I_MAP = 9, I_CAM = 10, I_TARGET = 11, I_RUN = 12, I_SACK = 13;

    /**
     * The weapon controls use the game's own weapon-wheel art, extracted from the AC2 .forge
     * archives (only the weapon-icon set - no Xbox face glyphs). Indexed by the I_ constants;
     * a null keeps the drawn glyph. The files are white silhouettes with alpha, so they read
     * on both the dark idle plate and the red pressed one.
     */
    private static final String[] ICON_ART = {
            null,                                                        // I_NONE
            "pad/Icon_Weapon_Bandage_v03_Map_32x64.png",                  // I_VIAL  (MEDS)
            "pad/weapon_HiddenBlade_Map_128x128.png",                     // I_BLADE
            "pad/weapon_Scimitar_Map_128x128.png",                        // I_SWORD
            "pad/weapon_Fist_Map_128x128.png",                            // I_FIST
            "pad/PC_icon_head_Map_32x32.png",                             // I_HOOD  (AC2's own head prompt)
            "pad/PC_icon_openhand_Map_32x32.png",                         // I_PALM  (open hand = gentle / back)
            "pad/PC_icon_feet_Map_32x32.png",                             // I_BOOT  (feet = select)
            "pad/PC_icon_pause_Map_32x32.png",                            // I_PAUSE
            "pad/PC_icon_map_Map_32x32.png",                              // I_MAP
            "pad/PC_icon_centercamera_Map_32x32.png",                     // I_CAM
            "pad/PC_icon_targetlock_Map_32x32.png",                       // I_TARGET
            "pad/PC_icon_highprofile_Map_32x32.png",                      // I_RUN   (high profile)
            "pad/PC_icon_weaponwheel_Map_32x32.png",                      // I_SACK  (item wheel = inventory)
    };
    private final Map<Integer, Bitmap> iconArt = new HashMap<>();

    /** Where the pictogram sits inside a rectangle plate. */
    private static final int ARR_NONE = 0, ARR_ABOVE = 1, ARR_LEFT = 2;

    private enum Kind { RECT, RING, OCT }

    /**
     * Authored in design px. For RECT {@code ax} is the distance from the anchor edge to the near
     * edge, {@code w}/{@code h} the size. For RING {@code ax} is the distance from the anchor edge
     * to the centre and {@code rad} the radius.
     */
    private static final class Btn {
        final String id, label, menuLabel;   // menuLabel: what the same control is called in a menu
        final int bit, icon, arrange;
        final Kind kind;
        final boolean gameOnly;               // hidden while the pad is in MENU mode
        /* Two placements, one per set, both live and both editable. gSet/mSet are the stored
           values, ax..rad mirror the set currently on screen so every painter, hit test and
           drag reads a single source. */
        final float[] fg = new float[5], fm = new float[5];   // factory, for RESET
        final float[] gSet = new float[5], mSet = new float[5];
        float ax, ay, w, h, rad;             // design px, editable
        boolean visible = true;
        float cx, cy, hw, hh;                // view px, recomputed by applyGeometry()
        int pointer = -1;
        float press;   // 0 idle, 1 held; drives the squish and the rim

        Btn(String id, String label, String menuLabel, int bit, int icon, Kind kind,
            float ax, float ay, float w, float h, float rad, int arrange, boolean gameOnly,
            float[] menu) {
            this.id = id; this.label = label; this.menuLabel = menuLabel;
            this.bit = bit; this.icon = icon;
            this.kind = kind; this.arrange = arrange; this.gameOnly = gameOnly;
            fg[0] = ax; fg[1] = ay; fg[2] = w; fg[3] = h; fg[4] = rad;
            float[] m = menu != null ? menu : fg;
            System.arraycopy(m, 0, fm, 0, 5);
            System.arraycopy(fg, 0, gSet, 0, 5);
            System.arraycopy(m, 0, mSet, 0, 5);
            this.ax = ax; this.ay = ay; this.w = w; this.h = h; this.rad = rad;
        }
    }

    /** A placement, so the control table stays one line per control. */
    private static float[] at(float ax, float ay, float w, float h, float rad) {
        return new float[] { ax, ay, w, h, rad };
    }

    private static final float DH = 1220f;

    /**
     * Design px, absolute centres, against the real game frame. The game renders 2160x1220
     * inside 2712x1220, so the playfield runs x 276..2448 and 264 px of black bar sits either
     * side of it. Nothing goes in the bars except the mode chip and the two menu tabs.
     *
     * Reserved by AC2 itself and never covered: the live control prompts (x 1709..2305,
     * y 72..220), the notoriety avatar (top left), the minimap (x 2080..2582, y 792..1194).
     *
     * The last argument is the MENU placement. `null` means the control keeps its gameplay
     * position; the MENU set is only where a control has to move or grow to be usable in a
     * list. `gameOnly` controls are not in the MENU set at all.
     */
    private final Btn[] btns = {
            /* index-finger rail along the top edge, left hand */
            new Btn("lock",    "LOCK-ON", null,     LT,    I_TARGET, Kind.RECT, 620, 88, 380, 104, 0, ARR_LEFT, true, null),
            new Btn("cam",     "CAM",     "TAB \u2039", LB,  I_CAM,  Kind.RING, 920, 88, 0, 0, 46, ARR_NONE, false,
                    at(138, 772, 0, 0, 62)),

            /* the two you must never hit by accident, parked at the one point no thumb rests */
            new Btn("pause",   "PAUSE",   null,     START, I_PAUSE,  Kind.RECT, 1150, 88, 190, 96, 0, ARR_LEFT, false,
                    at(2380, 190, 210, 100, 0)),
            new Btn("map",     "MAP",     null,     BACK,  I_MAP,    Kind.RECT, 1380, 88, 190, 96, 0, ARR_LEFT, true, null),
            new Btn("inv",     "INV",     "TAB \u203a", RB,  I_SACK, Kind.RING, 1610, 88, 0, 0, 46, ARR_NONE, false,
                    at(138, 906, 0, 0, 62)),

            /* high profile is a hold, so it can live on the right edge outside the prompt band */
            new Btn("profile", "PROFILE", null,     RT,    I_RUN,    Kind.RING, 2380, 340, 0, 0, 56, ARR_NONE, true, null),

            /* quick inventory — a 2x2 block above the stick, left thumb reach */
            new Btn("fists",   "FISTS",   null,     DDOWN, I_FIST,   Kind.OCT, 400, 330, 210, 116, 0, ARR_ABOVE, true, null),
            new Btn("sword",   "SWORD",   null,     DRIGHT,I_SWORD,  Kind.OCT, 650, 330, 210, 116, 0, ARR_ABOVE, true, null),
            new Btn("blade",   "BLADE",   null,     DLEFT, I_BLADE,  Kind.OCT, 400, 505, 210, 116, 0, ARR_ABOVE, true, null),
            new Btn("meds",    "MEDS",    null,     DUP,   I_VIAL,   Kind.OCT, 650, 505, 210, 116, 0, ARR_ABOVE, true, null),

            /* action rhombus — four equal 212 px edges, all of it clear of the minimap */
            new Btn("head",    "",        null,     Y,     I_HOOD,   Kind.RING, 2210, 420, 0, 0, 70, ARR_NONE, true, null),
            new Btn("punch",   "",        null,     X,     I_FIST,   Kind.RING, 2360, 570, 0, 0, 66, ARR_NONE, true, null),
            /* in a menu the same two buttons are the game's own SELECT and BACK, and they want
               to be the size of a whole thumb, not of a combat tap */
            new Btn("gentle",  "",        "BACK",   B,     I_PALM,   Kind.RING, 2060, 570, 0, 0, 66, ARR_NONE, false,
                    at(2050, 960, 0, 0, 80)),
            new Btn("feet",    "",        "SELECT", A,     I_BOOT,   Kind.RING, 2210, 720, 0, 0, 66, ARR_NONE, false,
                    at(2300, 880, 0, 0, 100)),
    };

    /* Left stick, design px. The camera is not a stick: the right half of the screen is a drag
       surface, which is what a phone platformer of this vintage would have used, and it leaves
       the right-hand chrome clear. */
    private static final float ST_CX = 480, ST_CY = 890, ST_R = 190, ST_KNOB = 76;

    private final Listener listener;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface cond = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
    private final Path path = new Path();
    private final RectF r = new RectF();

    private float s = 1f;

    /* ---- stick fast run ------------------------------------------------------------------- */
    /**
     * Push the stick up and high profile is held for you, so sprinting is one thumb instead of
     * the stick plus the PROFILE ring. The ring keeps working exactly as it did - this only ever
     * adds RT while the stick is up, never takes a press away. Two thresholds so the edge does
     * not chatter against a thumb that sits right on it.
     */
    private static final String SPRINT_KEY = "sprint";
    private static final float RUN_ON = 0.78f, RUN_OFF = 0.62f;   // of the stick radius, pushed up
    private boolean autoRun = true;    // settings > fast run on stick
    private boolean fastRun;           // engaged right now
    private boolean loggedRun;         // last state written to the log

    /* The stick is editable like the buttons, so its design-px geometry is mutable too. */
    private float stAx = ST_CX, stAy = ST_CY, stAr = ST_R, stAk = ST_KNOB;
    private float stCx, stCy, stR, stKnob;

    private int stickPointer = -1, camPointer = -1;
    private float stickX0, stickY0, stickX, stickY;
    private float camX, camY, camDx, camDy;
    private long camLast;
    private int lastButtons, lastLt, lastRt, lastLx, lastLy, lastRx, lastRy;

    /* ---- layout editor -------------------------------------------------------------------- */
    private static final String LAYOUT_KEY = "touch_layout_v1";
    private static final String MODE_KEY   = "touch_game_mode";
    private static final String[] TB_LABEL = {"DONE", "SIZE-", "SIZE+", "HIDE", "RESET"};
    private final RectF[] tbRect = new RectF[TB_LABEL.length];
    private final android.content.SharedPreferences store;
    private boolean editMode;
    private Runnable onEditFinished;   // the launcher closes its editor overlay when DONE lands
    private Btn selBtn;
    private int selStick = -1;              // 0 the left stick, -1 none
    private int editPointer = -1, pinchPointer = -1;
    private float grabDx, grabDy, pinchDist, pinchBase;
    private float gearCx, gearCy, gearR;
    /* ---- cheat sheet door ------------------------------------------------------------------ */
    private float chCx, chCy, chR;
    private Runnable onCheats;                          // null until the launcher wires the sheet
    private java.util.function.BooleanSupplier cheatsOn;

    /**
     * Two control sets, one array. AC2's front end navigates with the stick, the D-pad, PAUSE,
     * BACK, confirm and cancel only; the weapon wheel, lock-on, high profile and the camera drag
     * are dead weight in a menu and cover the list the player is reading. So the pad has a MENU
     * set and a GAME set, and a chip in the left black bar flips between them. Buttons flagged
     * gameOnly are dropped in MENU, everything else stays, and the flag is per-button so the
     * editor can still move a hidden one.
     */
    private boolean gameMode = true;
    private float modeCx, modeCy, modeW, modeH;

    public TouchPad(Context c, Listener l) {
        super(c);
        listener = l;
        store = c.getSharedPreferences("launcher", Context.MODE_PRIVATE);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        text.setTypeface(cond);
        text.setTextAlign(Paint.Align.CENTER);
        setHapticFeedbackEnabled(true);
        gameMode = store.getBoolean(MODE_KEY, true);
        loadSprint();
        loadIconArt(c.getAssets());
        loadLayout();
    }

    /** Settings > fast run on stick. Re-read on every stick-down, so a change lands at once. */
    private void loadSprint() { autoRun = !"off".equals(store.getString(SPRINT_KEY, "on")); }

    /** Real in-game weapon icons from the app assets; a missing file leaves the plate blank. */
    private void loadIconArt(AssetManager am) {
        for (int id = 0; id < ICON_ART.length; id++) {
            String name = ICON_ART[id];
            if (name == null) continue;
            try (InputStream in = am.open(name)) {
                Bitmap bm = BitmapFactory.decodeStream(in);
                if (bm != null) iconArt.put(id, bm);
            } catch (IOException ignored) {
                // asset not packaged - fall back to the drawn glyph
            }
        }
    }

    void refreshLabels() { invalidate(); }

    /**
     * Re-read the stored layout. The settings page edits a TouchPad of its own, so the one the
     * game uses was built before the edit and would keep the old geometry until the app restarted.
     */
    void reloadLayout() {
        loadLayout();
        loadPlacements();
        applyGeometry();
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        s = h / DH;
        applyGeometry();
        layoutToolbar();
    }

    /**
     * Design px to view px, for every control and the stick. Called on resize and after every
     * edit, so the editor and the game always agree on where a control is.
     */
    private void applyGeometry() {
        for (Btn b : btns) {
            b.cx = b.ax * s;
            b.cy = b.ay * s;
            if (b.kind == Kind.RING) {
                b.hw = b.rad * s;
                b.hh = b.rad * s;
            } else {
                b.hw = b.w * 0.5f * s;
                b.hh = b.h * 0.5f * s;
            }
        }
        stCx = stAx * s; stCy = stAy * s; stR = stAr * s; stKnob = stAk * s;
        gearCx = getWidth() - 66f * s; gearCy = DH * s - 96f * s; gearR = 44f * s;
        chCx = gearCx; chCy = gearCy - gearR * 2.55f; chR = gearR * 0.86f;
        modeCx = 138f * s; modeCy = 610f * s; modeW = 168f * s; modeH = 132f * s;
        line.setStrokeWidth(Math.max(1.6f, 2.0f * s));
    }

    /** On screen right now, and therefore pressable. The editor ignores the mode. */
    private boolean shows(Btn b) { return b.visible && (gameMode || !b.gameOnly); }

    /**
     * The stick owns a disc around itself, not the whole lower-left quadrant: a quadrant-wide
     * grab swallowed every tap the game's own menus put there.
     */
    private boolean inStickZone(float x, float y) {
        float dx = x - stCx, dy = y - stCy, rr = stR * 1.45f;
        return dx * dx + dy * dy <= rr * rr;
    }
    private boolean inCameraZone(float x, float y) {
        return gameMode && x >= 1520 * s && y >= 200 * s && y <= 1080 * s;
    }

    private Btn hit(float x, float y) {
        for (Btn b : btns) {
            if (!shows(b)) continue;
            float dx = x - b.cx, dy = y - b.cy;
            if (b.kind == Kind.RING) {
                // a 46 px disc is smaller than a fingertip; the target is always at least 64 px
                float rr = Math.max(b.hw * 1.24f, 64f * s);
                if (dx * dx + dy * dy <= rr * rr) return b;
            } else if (Math.abs(dx) <= b.hw * 1.06f && Math.abs(dy) <= b.hh * 1.12f) {
                return b;
            }
        }
        return null;
    }

    /**
     * The camera is a drag surface, not a stick: any touch in the right half that does not land
     * on a control pans the view, which is the one piece of the pad that needs no chrome. It is
     * gameplay-only — in a menu the same right thumb is on SELECT and BACK.
     */
    private boolean inGear(float x, float y) {
        float dx = x - gearCx, dy = y - gearCy, rr = gearR * 1.35f;
        return dx * dx + dy * dy <= rr * rr;
    }

    /**
     * The cheat sheet's chip. Wired by the launcher; until it is, the chip is drawn but does
     * nothing, which is the same as the sheet not existing.
     */
    void setCheatChip(Runnable open, java.util.function.BooleanSupplier active) {
        onCheats = open;
        cheatsOn = active;
        invalidate();
    }

    private boolean inCheatChip(float x, float y) {
        if (onCheats == null) return false;
        float dx = x - chCx, dy = y - chCy, rr = chR * 1.45f;
        return dx * dx + dy * dy <= rr * rr;
    }

    private boolean inModeChip(float x, float y) {
        float hw = modeW * 0.5f, hh = modeH * 0.5f;
        return Math.abs(x - modeCx) <= hw && Math.abs(y - modeCy) <= hh;
    }

    /**
     * Flip between the MENU and GAME sets. Every held pointer is dropped first, otherwise a
     * button that vanishes mid-press would keep its bit latched in the backend forever.
     */
    private void toggleGameMode() {
        stashPlacements();
        gameMode = !gameMode;
        loadPlacements();
        applyGeometry();
        reset();
        store.edit().putBoolean(MODE_KEY, gameMode).apply();
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** Store the edit made to the set on screen before the other set replaces it. */
    private void stashPlacements() {
        for (Btn b : btns) {
            float[] a = gameMode ? b.gSet : b.mSet;
            a[0] = b.ax; a[1] = b.ay; a[2] = b.w; a[3] = b.h; a[4] = b.rad;
        }
    }

    private void loadPlacements() {
        for (Btn b : btns) {
            float[] a = gameMode ? b.gSet : b.mSet;
            b.ax = a[0]; b.ay = a[1]; b.w = a[2]; b.h = a[3]; b.rad = a[4];
        }
    }

    /** What the control is called in the set on screen. GENTLE is BACK in a menu, FEET is SELECT. */
    private String labelFor(Btn b) {
        return gameMode || b.menuLabel == null ? b.label : b.menuLabel;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (editMode) return editTouch(e);
        int act = e.getActionMasked(), idx = e.getActionIndex(), id = e.getPointerId(idx);
        // a fresh touch is the first moment after the settings page could have changed anything
        if (act == MotionEvent.ACTION_DOWN) loadSprint();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                float x = e.getX(idx), y = e.getY(idx);
                if (act == MotionEvent.ACTION_DOWN && inGear(x, y)) { setEditMode(true); return true; }
                if (act == MotionEvent.ACTION_DOWN && inCheatChip(x, y)) { onCheats.run(); return true; }
                if (act == MotionEvent.ACTION_DOWN && inModeChip(x, y)) { toggleGameMode(); return true; }
                Btn b = hit(x, y);
                if (b != null && b.pointer < 0) {
                    b.pointer = id;
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                } else if (b == null && stickPointer < 0 && inStickZone(x, y)) {
                    stickPointer = id; stickX0 = stickX = x; stickY0 = stickY = y;
                } else if (b == null && camPointer < 0 && inCameraZone(x, y)) {
                    camPointer = id; camX = x; camY = y; camDx = camDy = 0; camLast = e.getEventTime();
                } else if (act == MotionEvent.ACTION_DOWN) {
                    return false;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int pid = e.getPointerId(i);
                    if (pid == stickPointer) { stickX = e.getX(i); stickY = e.getY(i); }
                    else if (pid == camPointer) {
                        float dt = Math.max(8f, e.getEventTime() - camLast);
                        float vx = (e.getX(i) - camX) / dt, vy = (e.getY(i) - camY) / dt;
                        camDx = camDx * 0.5f + vx * 0.5f; camDy = camDy * 0.5f + vy * 0.5f;
                        camX = e.getX(i); camY = e.getY(i); camLast = e.getEventTime();
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_CANCEL:
                if (act == MotionEvent.ACTION_CANCEL) { reset(); break; }
                if (id == stickPointer) stickPointer = -1;
                if (id == camPointer) { camPointer = -1; camDx = camDy = 0; }
                for (Btn b : btns) if (b.pointer == id) b.pointer = -1;
                break;
        }
        report();
        invalidate();
        return true;
    }

    void reset() {
        stickPointer = camPointer = -1; camDx = camDy = 0;
        for (Btn b : btns) b.pointer = -1;
        report();
        invalidate();
    }

    private static int clamp(float v) { return Math.max(-32767, Math.min(32767, Math.round(v))); }

    private void report() {
        int buttons = 0, lt = 0, rt = 0, lx = 0, ly = 0, rx = 0, ry = 0;
        for (Btn b : btns) {
            if (b.pointer < 0 || !shows(b)) continue;
            if (b.bit == LT) lt = 255;
            else if (b.bit == RT) rt = 255;
            else buttons |= b.bit;
        }
        if (stickPointer >= 0) {
            float dx = (stickX - stickX0) / stR, dy = (stickY - stickY0) / stR;
            float len = (float) Math.hypot(dx, dy);
            if (len > 1f) { dx /= len; dy /= len; }
            lx = clamp(dx * 32767f); ly = clamp(-dy * 32767f);

            // Fast run off the stick: past the engage point high profile is held, short of the
            // release point it is let go. Menus have nothing to run in, so it is game mode only.
            float up = -dy;
            if (autoRun && gameMode) {
                if (!fastRun && up >= RUN_ON) fastRun = true;
                else if (fastRun && up < RUN_OFF) fastRun = false;
            } else {
                fastRun = false;
            }
        } else {
            fastRun = false;
        }
        if (fastRun) rt = 255;
        if (fastRun != loggedRun) {
            loggedRun = fastRun;
            Log.d("TouchPad", "fast run " + (fastRun ? "on" : "off") + " rt=" + rt);
        }
        if (camPointer >= 0) {
            rx = clamp(camDx / 1.2f * 32767f); ry = clamp(-camDy / 1.2f * 32767f);
        }
        if (buttons != lastButtons || lt != lastLt || rt != lastRt || lx != lastLx
                || ly != lastLy || rx != lastRx || ry != lastRy) {
            lastButtons = buttons; lastLt = lt; lastRt = rt;
            lastLx = lx; lastLy = ly; lastRx = rx; lastRy = ry;
            listener.onPad(buttons, lt, rt, lx, ly, rx, ry);
        }
        if (camPointer >= 0 && (camDx != 0 || camDy != 0)) {
            removeCallbacks(decay);
            postDelayed(decay, 40);
        }
    }

    private final Runnable decay = () -> {
        if (camPointer < 0) return;
        camDx *= 0.6f; camDy *= 0.6f;
        if (Math.abs(camDx) < 0.02f && Math.abs(camDy) < 0.02f) camDx = camDy = 0;
        report();
    };

    /* ---- text ---------------------------------------------------------------------------- */

    private float trackedWidth(Paint p, String t, float track) {
        float w = 0f;
        for (int i = 0; i < t.length(); i++) {
            w += p.measureText(t, i, i + 1);
            if (i > 0) w += track;
        }
        return w;
    }

    private void drawTracked(Canvas c, String t, float cx, float baseline, float track) {
        float x = cx - trackedWidth(text, t, track) * 0.5f;
        for (int i = 0; i < t.length(); i++) {
            float w = text.measureText(t, i, i + 1);
            c.drawText(t, i, i + 1, x + w * 0.5f, baseline, text);
            x += w + track;
        }
    }

    /**
     * Caption that shrinks until it clears the plate. AC2 never lets type touch an edge, and
     * GENTLE / LOCK-ON / SPRINT are long enough to do exactly that at the nominal size.
     */
    /**
     * Feathered dark scrim behind a caption. AC2 never sets HUD type straight onto the scene â€”
     * the prompt labels always sit on a soft dark pillow, which is the only way light type
     * survives the near-white Animus ground.
     */
    private void scrim(Canvas c, float cx, float baseline, float w, float h) {
        int[] alpha = {0x14, 0x1E, 0x2E, 0x40};
        for (int i = alpha.length - 1; i >= 0; i--) {
            float pad = (3f + i * 7f) * s;
            float x0 = cx - w * 0.5f - pad, x1 = cx + w * 0.5f + pad;
            float y0 = baseline - h * 0.78f - pad * 0.45f, y1 = baseline + h * 0.24f + pad * 0.45f;
            path.reset();
            chamfer(path, x0, y0, x1, y1, 12f * s);
            fill.setShader(null);
            fill.setColor((alpha[i] << 24));
            c.drawPath(path, fill);
        }
    }

    /** Painted width of a caption after the shrink-to-fit rule drawCaption() applies. */
    private float fittedWidth(String t, float size, float maxW, float track) {
        text.setTextSize(size);
        float w = trackedWidth(text, t, track);
        if (w > maxW) {
            float k = maxW / w;
            text.setTextSize(size * k);
            w = trackedWidth(text, t, track * k);
        }
        return w;
    }

    private void drawCaption(Canvas c, String t, float cx, float baseline,
                             float size, float maxW, float track, int col) {
        text.setTextSize(size);
        float w = trackedWidth(text, t, track);
        if (w > maxW) {
            float k = maxW / w;
            text.setTextSize(size * k);
            track *= k;
        }
        text.setColor(col);
        drawTracked(c, t, cx, baseline, track);
    }

    /* ---- weapon-wheel pictograms ---------------------------------------------------------- */
    /**
     * AC2 draws prompt glyphs as flat white silhouettes, never line art. Everything below is a
     * closed fill path in a unit box of half-size {@code u} centred on (cx, cy); negative detail
     * (the vial's cross, the fist's cuff, the map's creases) is punched out of that body and
     * refilled with the surface colour the glyph sits on.
     */
    /**
     * A control's pictogram, and only ever the game's own: the weapon-wheel textures for the
     * weapon slots, the PC prompt set for the rest. There is no drawn fallback - a missing
     * asset leaves the plate blank rather than putting art on screen the game never had.
     */
    private void icon(Canvas c, int id, float cx, float cy, float u) {
        Bitmap art = iconArt.get(id);
        if (art == null) return;
        // the PNGs are already the game's white silhouette; fit the long side to the glyph box,
        // with a little more room than a flat mark needs or it turns to mush on a 46 px disc
        float half = 1.15f * u;
        float k = Math.min(half * 2f / art.getWidth(), half * 2f / art.getHeight());
        float w = art.getWidth() * k, h = art.getHeight() * k;
        r.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);
        fill.setShader(null);
        fill.setAlpha(255);
        c.drawBitmap(art, null, r, fill);
    }

    /* ---- controls ------------------------------------------------------------------------- */

    /** Chamfered rectangle â€” AC2 has no rounded corner anywhere, and the chamfer is absolute. */
    private void chamfer(Path out, float x0, float y0, float x1, float y1, float c) {
        out.moveTo(x0 + c, y0);
        out.lineTo(x1 - c, y0);
        out.lineTo(x1, y0 + c);
        out.lineTo(x1, y1 - c);
        out.lineTo(x1 - c, y1);
        out.lineTo(x0 + c, y1);
        out.lineTo(x0, y1 - c);
        out.lineTo(x0, y0 + c);
        out.close();
    }

    /** Solid vertical red ramp, the one thing AC2 does to show a thing is selected. */
    private Shader redRamp(float top, float bottom) {
        return new LinearGradient(0f, top, 0f, bottom,
                new int[]{RED_DEEP, RED_MID, RED_BRIGHT},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
    }

    /**
     * Utility / trigger plate. Idle is a flat translucent slab with one light rim and one dark
     * line inside it; pressed is AC2's red selection chip with its ghost plates behind the left
     * edge â€” the "stepped" look is a stack of offset copies, not a decorative notch.
     */
    private void plate(Canvas c, Btn b) {
        String lb = labelFor(b);
        boolean on = b.pointer >= 0;
        float p = b.press;
        float k = 1f - 0.03f * p;

        float x0 = b.cx - b.hw * k, y0 = b.cy - b.hh * k;
        float x1 = b.cx + b.hw * k, y1 = b.cy + b.hh * k;
        float ch = Math.min(b.hh * 0.42f, b.hw * 0.20f);

        fill.setShader(null);
        path.reset();
        chamfer(path, x0 - 6f * s, y0 - 6f * s, x1 + 6f * s, y1 + 6f * s, ch + 2f * s);
        fill.setColor(on ? 0x4D090807 : 0x38090807);
        c.drawPath(path, fill);

        if (on) {
            // ghosts: three offset copies of the same plate, hanging left and down
            for (int i = 2; i >= 0; i--) {
                float ox = -(46f - i * 19f) * s, oy = -(6f - i * 7f) * s;
                path.reset();
                chamfer(path, x0 + ox, y0 + oy, x1 + ox, y1 + oy, ch);
                fill.setShader(new LinearGradient(0f, y0 + oy, 0f, y1 + oy,
                        new int[]{0x4D8E1B12, 0x4DA81E12},
                        new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                c.drawPath(path, fill);
                fill.setShader(null);
                line.setStrokeWidth(Math.max(1f, 1.2f * s));
                line.setColor(0x73C0301E);
                c.drawPath(path, line);
            }
        }

        r.set(x0, y0, x1, y1);
        path.reset();
        chamfer(path, x0, y0, x1, y1, ch);
        if (on) {
            fill.setShader(redRamp(y0, y1));
            c.drawPath(path, fill);
            fill.setShader(null);
            line.setStrokeWidth(Math.max(2.0f, 2.4f * s));
            line.setColor(0xB3000000);
            c.drawPath(path, line);
            path.reset();
            chamfer(path, x0 + 2.4f * s, y0 + 2.4f * s, x1 - 2.4f * s, y1 - 2.4f * s, ch);
            line.setStrokeWidth(Math.max(1.0f, 1.2f * s));
            line.setColor(0x47FFFFFF);
            c.drawPath(path, line);
            line.setStrokeWidth(Math.max(1.0f, 1.2f * s));
            line.setColor(0x59000000);
            c.drawLine(x0 + ch, y0 + 1.5f * s, x1 - ch, y0 + 1.5f * s, line);
        } else {
            fill.setColor(0xA8141212);
            c.drawPath(path, fill);
            // dark edge carries the shape on the pale Animus screens, light rim inside it
            line.setStrokeWidth(Math.max(2.2f, 2.6f * s));
            line.setColor(0xD9000000);
            c.drawPath(path, line);
            path.reset();
            chamfer(path, x0 + 2.4f * s, y0 + 2.4f * s, x1 - 2.4f * s, y1 - 2.4f * s, ch);
            line.setStrokeWidth(Math.max(1.1f, 1.4f * s));
            line.setColor(0x9EF2EEE7);
            c.drawPath(path, line);
            path.reset();
            chamfer(path, x0 + 7f * s, y0 + 7f * s, x1 - 7f * s, y1 - 7f * s, ch * 0.7f);
            line.setStrokeWidth(Math.max(1f, 1.2f * s));
            line.setColor(0x26FFFFFF);
            c.drawPath(path, line);
        }

        int iconCol = on ? 0xFFFFFFFF : PAPER;
        int capCol = on ? RED_LABEL : TEXT;

        if (b.arrange == ARR_LEFT) {
            // rule, then a hollow diamond, then the label â€” AC2's whole bullet vocabulary
            float midY = b.cy;
            icon(c, b.icon, x0 + 34f * s, midY, b.hh * 0.56f * k);
            text.setTypeface(cond);
            float capS = 27f * s;
            float capW = fittedWidth(lb, capS, b.hw * 1.36f, 2.2f * s);
            scrim(c, (x0 + 62f * s + x1 - 14f * s) * 0.5f, midY + 9f * s, capW, capS);
            drawCaption(c, lb, (x0 + 62f * s + x1 - 14f * s) * 0.5f, midY + 9f * s,
                    capS, b.hw * 1.36f, 2.2f * s, capCol);
        } else {
            icon(c, b.icon, b.cx, b.cy - 2f * s, b.hh * 0.44f * k);
            text.setTypeface(cond);
            float capS = 24f * s;
            float capW = fittedWidth(lb, capS, b.hw * 1.5f, 2.0f * s);
            scrim(c, b.cx, y1 + 22f * s, capW, capS);
            drawCaption(c, lb, b.cx, y1 + 22f * s, capS, b.hw * 1.5f,
                    2.0f * s, capCol);
        }

        if (on) chevron(c, x1 - 2f * s, b.cy);
    }

    /** Hollow rotated square. The solid diamond is reserved for one emphasis marker only. */
    private void hollow(Canvas c, float cx, float cy, float d, int col) {
        path.reset();
        path.moveTo(cx, cy - d);
        path.lineTo(cx + d, cy);
        path.lineTo(cx, cy + d);
        path.lineTo(cx - d, cy);
        path.close();
        line.setColor(col);
        line.setStrokeWidth(Math.max(1.2f, 1.6f * s));
        c.drawPath(path, line);
    }

    private void chevron(Canvas c, float x, float y) {
        float d = 11f * s;
        path.reset();
        path.moveTo(x, y - d);
        path.lineTo(x + d, y);
        path.lineTo(x, y + d);
        path.lineTo(x - d, y);
        path.close();
        fill.setShader(null);
        fill.setColor(RED_CHEVRON);
        c.drawPath(path, fill);
    }

    /**
     * Weapon plate: the wheel's material â€” translucent near-black, one light rim, one dark line,
     * an inset icon field, solid silhouette. Caption sits outside the chip, as AC2 sets it.
     */
    private void octagon(Canvas c, Btn b) {
        String lb = labelFor(b);
        boolean on = b.pointer >= 0;
        float p = b.press;
        float k = 1f - 0.03f * p;
        float x0 = b.cx - b.hw * k, y0 = b.cy - b.hh * k;
        float x1 = b.cx + b.hw * k, y1 = b.cy + b.hh * k;
        float ch = b.hh * 0.30f;

        fill.setShader(null);
        path.reset();
        chamfer(path, x0 - 5f * s, y0 - 5f * s, x1 + 5f * s, y1 + 5f * s, ch + 2f * s);
        fill.setColor(0x33090807);
        c.drawPath(path, fill);

        r.set(x0, y0, x1, y1);
        path.reset();
        chamfer(path, x0, y0, x1, y1, ch);
        fill.setColor(on ? 0xD1200B06 : 0xC7141212);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(2.4f, 2.8f * s));
        line.setColor(on ? 0xF2A20002 : 0xE6000000);
        c.drawPath(path, line);

        path.reset();
        chamfer(path, x0 + 2.6f * s, y0 + 2.6f * s, x1 - 2.6f * s, y1 - 2.6f * s, ch);
        line.setStrokeWidth(Math.max(1.1f, 1.4f * s));
        line.setColor(on ? 0x99FFD9CF : 0x9EF2EEE7);
        c.drawPath(path, line);

        // inset icon field
        path.reset();
        chamfer(path, x0 + 15f * s, y0 + 10f * s, x1 - 15f * s, y1 - 10f * s, ch * 0.50f);
        fill.setColor(0x5C000000);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(1f, 1.1f * s));
        line.setColor(0x21F4F1EC);
        c.drawPath(path, line);

        icon(c, b.icon, b.cx, b.cy, b.hh * 0.66f * k);

        // caption outside the chip, as AC2 sets it â€” the plate carries no text of its own
        text.setTypeface(cond);
        float capS = 26f * s;
        float capW = fittedWidth(lb, capS, b.hw * 1.34f, 2.2f * s);
        scrim(c, b.cx, y1 + 26f * s, capW, capS);
        drawCaption(c, lb, b.cx, y1 + 26f * s, capS, b.hw * 1.34f,
                2.2f * s, on ? RED_LABEL : 0xF2F4F1EC);
    }

    /** AC2 carries the body-part colour inside the prompt disc, not in a letter. */
    private static int discFor(int bit) {
        switch (bit) {
            case Y: return TINT_HEAD;
            case X: return TINT_ARMED;
            case B: return TINT_EMPTY;
            case A: return TINT_LEGS;
            default: return TINT_NONE;
        }
    }

    /**
     * Prompt disc. Measured construction: the interior is DARKER than the ring, the ring is a
     * wide mid-tone band set in from the edge, and the body-part tint is a flat low-alpha fill
     * under the glyph. Selected state swaps the ring for the wheel's hot red.
     */
    private void ring(Canvas c, Btn b) {
        String lb = labelFor(b);
        boolean on = b.pointer >= 0;
        float rad = b.hw * (1f - 0.03f * b.press);
        int tint = discFor(b.bit);

        fill.setShader(null);
        line.setStrokeWidth(Math.max(3.0f, 3.6f * s));
        line.setColor(0x73000000);
        c.drawCircle(b.cx, b.cy, rad + 1.6f * s, line);

        fill.setColor(0xA8100C08);
        c.drawCircle(b.cx, b.cy, rad, fill);
        fill.setColor(on ? 0xC4000000 : 0xB8000000 | (tint & 0x00FFFFFF));
        c.drawCircle(b.cx, b.cy, rad - 1f * s, fill);

        line.setStrokeWidth(Math.max(1.2f, 1.6f * s));
        line.setColor(0x73000000);
        c.drawCircle(b.cx, b.cy, rad - 9.5f * s, line);

        line.setStrokeWidth(Math.max(5.5f, rad * 0.115f));
        line.setColor(on ? 0xF2A20002 : 0xD9E9E5DE);
        c.drawCircle(b.cx, b.cy, rad - rad * 0.058f, line);

        line.setStrokeWidth(Math.max(1.1f, 1.3f * s));
        line.setColor(on ? 0x40FFFFFF : 0x4D000000);
        c.drawCircle(b.cx, b.cy, rad - rad * 0.13f, line);

        if (b.icon != I_NONE) {
            boolean cap = !lb.isEmpty();
            float gy = cap ? -rad * 0.22f : 0f;
            icon(c, b.icon, b.cx, b.cy + gy, rad * (cap ? 0.52f : 0.66f));
        }
        if (lb.isEmpty()) return;
        text.setTypeface(cond);
        float capS = Math.max(11f, rad * 0.26f);
        float capW = fittedWidth(lb, capS, rad * 1.26f, Math.max(1f, rad * 0.05f));
        scrim(c, b.cx, b.cy + rad * 0.58f, capW, capS);
        drawCaption(c, lb, b.cx, b.cy + rad * 0.58f,
                capS, rad * 1.26f, Math.max(1f, rad * 0.05f),
                on ? RED_LABEL : TEXT);
    }

    /**
     * The stick is built from the wheel's own material rather than a modern thumbstick: a
     * translucent octagon field with hairline spokes, diamonds on the axes, and a knob that has
     * its own rim so it reads on both the pale menus and open gameplay.
     */
    private void stick(Canvas c, float cx, float cy, float R, float knob,
                       boolean live, float kx, float ky, boolean run) {
        float ch = R * 0.42f;

        fill.setShader(null);
        path.reset();
        chamfer(path, cx - R, cy - R, cx + R, cy + R, ch);
        fill.setColor(0x0EF4F1EC);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(2.4f, 2.8f * s));
        line.setColor(0x59000000);
        c.drawPath(path, line);
        line.setStrokeWidth(Math.max(1.2f, 1.5f * s));
        line.setColor(live ? 0xE6F4F1EC : 0xB3F4F1EC);
        c.drawPath(path, line);

        path.reset();
        chamfer(path, cx - R * 0.62f, cy - R * 0.62f, cx + R * 0.62f, cy + R * 0.62f,
                ch * 0.62f);
        line.setColor(live ? 0x73F4F1EC : 0x40F4F1EC);
        c.drawPath(path, line);

        // hairline crosshair through the field: dark pass first so it holds on a white screen
        line.setStrokeWidth(Math.max(1.6f, 1.9f * s));
        line.setColor(0x40000000);
        c.drawLine(cx - R * 0.86f, cy, cx + R * 0.86f, cy, line);
        c.drawLine(cx, cy - R * 0.86f, cx, cy + R * 0.86f, line);
        line.setStrokeWidth(Math.max(1f, 1.1f * s));
        line.setColor(live ? 0x59F4F1EC : 0x3DF4F1EC);
        c.drawLine(cx - R * 0.86f, cy, cx + R * 0.86f, cy, line);
        c.drawLine(cx, cy - R * 0.86f, cx, cy + R * 0.86f, line);

        fill.setColor(live ? 0x8CF4F1EC : 0x66F4F1EC);
        float d = 5.5f * s;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            float tx = cx + (float) Math.cos(a) * R * 0.84f;
            float ty = cy + (float) Math.sin(a) * R * 0.84f;
            path.reset();
            path.moveTo(tx, ty - d);
            path.lineTo(tx + d, ty);
            path.lineTo(tx, ty + d);
            path.lineTo(tx - d, ty);
            path.close();
            line.setStrokeWidth(Math.max(1.4f, 1.7f * s));
            line.setColor(0x4D000000);
            c.drawPath(path, line);
            c.drawPath(path, fill);
        }

        float kr = knob;
        line.setStrokeWidth(Math.max(3f, 3.6f * s));
        line.setColor(0x4D000000);
        c.drawCircle(kx, ky, kr, line);

        fill.setColor(0xBD100C08);
        c.drawCircle(kx, ky, kr, fill);

        line.setStrokeWidth(Math.max(6f, kr * 0.16f));
        line.setColor(0x8CEDE9E2);
        c.drawCircle(kx, ky, kr - kr * 0.08f, line);

        line.setStrokeWidth(Math.max(1f, 1.2f * s));
        line.setColor(0x73000000);
        c.drawCircle(kx, ky, kr * 0.70f, line);

        hollow(c, kx, ky, kr * 0.24f, live ? 0xCCF4F1EC : 0x99F4F1EC);

        if (run) {
            // a hot ring just outside the knob: the one place the pad says high profile is being
            // held. Anchored to the knob, not the field, so it travels with the thumb.
            line.setStrokeWidth(Math.max(3f, 3.4f * s));
            line.setColor(RED_BRIGHT);
            c.drawCircle(kx, ky, kr * 1.18f, line);
        }
    }

    /**
     * Where the knob sits. A live stick is floating: it anchors under the thumb and the knob
     * rides the drag, clamped to the ring so it never leaves the field.
     */
    private float[] knobPos(boolean live, float cx, float cy, float x0, float y0,
                            float x, float y, float R) {
        float bx = cx, by = cy;
        if (live) {
            float ox = x0 - cx, oy = y0 - cy;
            float ol = (float) Math.hypot(ox, oy), lim = R * 0.45f;
            if (ol > lim) { bx = cx + ox / ol * lim; by = cy + oy / ol * lim; }
            else { bx = x0; by = y0; }
        }
        float dx = live ? x - x0 : 0f, dy = live ? y - y0 : 0f;
        float len = (float) Math.hypot(dx, dy);
        if (len > R) { dx = dx / len * R; dy = dy / len * R; }
        return new float[]{bx + dx, by + dy};
    }

    /** AC2 groups a set with a single hairline, never with a box around each item. */
    private void actionRhombus(Canvas c) {
        if (!gameMode) return;
        Btn head = null, right = null, feet = null, left = null;
        for (Btn b : btns) {
            if (b.bit == Y) head = b;
            else if (b.bit == B) right = b;
            else if (b.bit == A) feet = b;
            else if (b.bit == X) left = b;
        }
        if (head == null || right == null || feet == null || left == null) return;
        path.reset();
        path.moveTo(head.cx, head.cy);
        path.lineTo(right.cx, right.cy);
        path.lineTo(feet.cx, feet.cy);
        path.lineTo(left.cx, left.cy);
        path.close();
        line.setShader(null);
        line.setStrokeWidth(Math.max(1.4f, 1.6f * s));
        line.setColor(0x4D000000);
        c.drawPath(path, line);
        line.setStrokeWidth(Math.max(1f, 1.1f * s));
        line.setColor(0x59F4F1EC);
        c.drawPath(path, line);
    }

    /** Ease every button towards its target press value; keeps redrawing while any is moving. */
    private boolean animating() {
        boolean moving = false;
        for (Btn b : btns) {
            float target = b.pointer >= 0 ? 1f : 0f;
            if (Math.abs(b.press - target) > 0.02f) {
                b.press += (target - b.press) * 0.30f;
                moving = true;
            } else {
                b.press = target;
            }
        }
        return moving;
    }

    /**
     * Drag feedback for the camera surface. There is no stick drawn at rest — the right half of
     * the screen is a touch surface, so the only thing worth painting is the ring that says the
     * drag is live, with a pip that leans the way the view is being pushed.
     */
    private void cameraGhost(Canvas c) {
        if (camPointer < 0) return;
        float rr = 70f * s;
        line.setStrokeWidth(Math.max(2.4f, 2.8f * s));
        line.setColor(0x73000000);
        c.drawCircle(camX, camY, rr, line);
        line.setStrokeWidth(Math.max(1.2f, 1.5f * s));
        line.setColor(0xB3F4F1EC);
        c.drawCircle(camX, camY, rr, line);
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2.0 + Math.PI / 4.0;
            float ix = (float) Math.cos(a), iy = (float) Math.sin(a);
            c.drawLine(camX + ix * rr * 1.10f, camY + iy * rr * 1.10f,
                       camX + ix * rr * 1.42f, camY + iy * rr * 1.42f, line);
        }
        float len = (float) Math.hypot(camDx, camDy);
        if (len > 0.02f) {
            float k = Math.min(rr * 0.60f, len * 34f * s) / len;
            fill.setShader(null);
            fill.setColor(0xDDF4F1EC);
            c.drawCircle(camX + camDx * k, camY + camDy * k, 7f * s, fill);
        }
    }

    @Override protected void onDraw(Canvas c) {
        if (animating()) postInvalidateOnAnimation();
        // Over the game the pad is a transparent overlay. In the editor it is its own sheet:
        // an opaque floor, so the control reads against black instead of against live gameplay
        // or the start screen behind it. Plates are translucent by design and need that floor.
        if (editMode) c.drawColor(0xFF000000);
        actionRhombus(c);
        for (Btn b : btns) {
            if (!shows(b) && !editMode) continue;
            if (b.kind == Kind.RING) ring(c, b);
            else if (b.kind == Kind.OCT) octagon(c, b);
            else plate(c, b);
        }
        float[] lk = knobPos(stickPointer >= 0, stCx, stCy, stickX0, stickY0, stickX, stickY, stR);
        stick(c, stCx, stCy, stR, stKnob, stickPointer >= 0, lk[0], lk[1], fastRun);
        cameraGhost(c);
        gearChip(c);
        cheatChip(c);
        modeChip(c);
        if (editMode) editChrome(c);
    }

    /**
     * The MENU/GAME switch, in the left black bar where it touches no game pixel. Two stacked
     * cells rather than a word that changes, so the inactive set is always visible and the
     * player can see what a press will do.
     */
    private void modeChip(Canvas c) {
        if (editMode) return;
        float hw = modeW * 0.5f, hh = modeH * 0.5f;
        float x0 = modeCx - hw, x1 = modeCx + hw;
        float mid = modeCy;

        fill.setShader(null);
        path.reset();
        chamfer(path, x0, modeCy - hh, x1, modeCy + hh, 16f * s);
        fill.setColor(0x8C090807);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(1.2f, 1.4f * s));
        line.setColor(0x73F4F1EC);
        c.drawPath(path, line);

        for (int i = 0; i < 2; i++) {
            boolean on = (i == 0) == gameMode;           // 0 = GAME, 1 = MENU
            float top = i == 0 ? modeCy - hh : mid, bot = i == 0 ? mid : modeCy + hh;
            if (on) {
                path.reset();
                chamfer(path, x0 + 4f * s, top + 4f * s, x1 - 4f * s, bot - 4f * s, 13f * s);
                fill.setShader(new LinearGradient(0f, top, 0f, bot,
                        new int[] { RED_BRIGHT, RED_MID }, null, Shader.TileMode.CLAMP));
                c.drawPath(path, fill);
                fill.setShader(null);
            }
            text.setTypeface(cond);
            text.setTextSize(24f * s);
            text.setColor(on ? RED_LABEL : TEXT);
            drawTracked(c, i == 0 ? "GAME" : "MENU", modeCx, (top + bot) * 0.5f + 8f * s,
                    Math.max(1f, 2.2f * s));
        }
    }

    /**
     * The cheat sheet's door, directly above the gear: one chamfered plate in the same material,
     * tinted with AC2's red ramp while anything is being held so the state is readable without
     * opening the sheet.
     */
    private void cheatChip(Canvas c) {
        if (editMode) return;
        boolean on = cheatsOn != null && cheatsOn.getAsBoolean();
        float cx = chCx, cy = chCy, R = chR;
        fill.setShader(null);
        path.reset();
        chamfer(path, cx - R, cy - R, cx + R, cy + R, R * 0.42f);
        fill.setColor(on ? 0x998A2D23 : 0x4D090807);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(1.1f, 1.3f * s));
        line.setColor(on ? 0xE6C0301E : 0x80F4F1EC);
        c.drawPath(path, line);

        text.setTypeface(cond);
        text.setTextSize(R * 0.80f);
        text.setColor(on ? RED_LABEL : TEXT);
        drawTracked(c, "CHT", cx, cy + R * 0.30f, Math.max(0.5f, R * 0.05f));
    }

    /** The layout editor's door: a gear in the right-hand black bar, off every game pixel. */
    private void gearChip(Canvas c) {
        if (editMode) return;
        float cx = gearCx, cy = gearCy, R = gearR;
        fill.setShader(null);
        path.reset();
        chamfer(path, cx - R, cy - R, cx + R, cy + R, R * 0.42f);
        fill.setColor(0x4D090807);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(1.2f, 1.4f * s));
        line.setColor(0x80F4F1EC);
        c.drawPath(path, line);

        // a cog, not a reticle: a thick band with eight square teeth biting out of it
        line.setStrokeWidth(Math.max(3f, R * 0.26f));
        line.setColor(0xDFF4F1EC);
        c.drawCircle(cx, cy, R * 0.40f, line);
        line.setStrokeWidth(Math.max(3f, R * 0.24f));
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4.0;
            float ix = (float) Math.cos(a), iy = (float) Math.sin(a);
            c.drawLine(cx + ix * R * 0.50f, cy + iy * R * 0.50f,
                       cx + ix * R * 0.70f, cy + iy * R * 0.70f, line);
        }
        fill.setColor(0xDFF4F1EC);
        c.drawCircle(cx, cy, R * 0.11f, fill);
    }

    /* ---- layout editor -------------------------------------------------------------------- */

    void setEditMode(boolean on) {
        if (editMode == on) return;
        editMode = on;
        selBtn = null; selStick = -1;
        editPointer = pinchPointer = -1;
        reset();
        if (on) layoutToolbar();
        invalidate();
    }

    boolean isEditMode() { return editMode; }

    /** Called after DONE saves the layout and leaves the editor. */
    void setOnEditFinished(Runnable r) { onEditFinished = r; }

    private void layoutToolbar() {
        float chW = 150f * s, chH = 86f * s, gap = 12f * s;
        float total = TB_LABEL.length * chW + (TB_LABEL.length - 1) * gap;
        float x = (getWidth() - total) * 0.5f;
        float y = getHeight() - 116f * s;
        for (int i = 0; i < TB_LABEL.length; i++) {
            if (tbRect[i] == null) tbRect[i] = new RectF();
            tbRect[i].set(x, y, x + chW, y + chH);
            x += chW + gap;
        }
    }

    private void toolbar(int i) {
        switch (i) {
            case 0: saveLayout(); setEditMode(false); if (onEditFinished != null) onEditFinished.run(); break;
            case 1: setSelSize(selSize() / 1.08f); break;
            case 2: setSelSize(selSize() * 1.08f); break;
            case 3: if (selBtn != null) selBtn.visible = !selBtn.visible; break;
            case 4: resetLayout(); break;
        }
        applyGeometry();
        invalidate();
    }

    private float selSize() {
        if (selBtn != null) return selBtn.kind == Kind.RING ? selBtn.rad : selBtn.w;
        if (selStick == 0) return stAr;
        return 0f;
    }

    /** Size of the current selection. Rings scale their radius; plates scale width and height. */
    private void setSelSize(float v) {
        if (selBtn != null) {
            if (selBtn.kind == Kind.RING) {
                selBtn.rad = Math.max(26f, Math.min(150f, v));
            } else {
                float k = Math.max(1f, selBtn.w);
                selBtn.w = Math.max(90f, Math.min(460f, v));
                selBtn.h = Math.max(50f, Math.min(300f, selBtn.h * selBtn.w / k));
            }
        } else if (selStick == 0) {
            stAr = Math.max(70f, Math.min(280f, v));
            stAk = stAr * 0.40f;
        }
    }

    private void setSelCentre(float ax, float ay) {
        float wMax = getWidth() / s - 40f;
        ax = Math.max(40f, Math.min(wMax, ax));
        ay = Math.max(40f, Math.min(DH - 40f, ay));
        if (selBtn != null) {
            selBtn.ax = ax; selBtn.ay = ay;
        } else if (selStick == 0) {
            stAx = ax; stAy = ay;
        }
    }

    /** Nearest control whose bounds contain the point. Hidden ones are pickable in edit mode. */
    private Btn pick(float x, float y) {
        Btn best = null;
        float bestD = Float.MAX_VALUE;
        float pad = 12f * s;
        for (Btn b : btns) {
            float dx = x - b.cx, dy = y - b.cy;
            if (Math.abs(dx) <= b.hw + pad && Math.abs(dy) <= b.hh + pad) {
                float d = dx * dx + dy * dy;
                if (d < bestD) { bestD = d; best = b; }
            }
        }
        return best;
    }

    private int pickStick(float x, float y) {
        float dx = x - stCx, dy = y - stCy;
        if (dx * dx + dy * dy <= stR * stR) return 0;
        return -1;
    }

    private boolean editTouch(MotionEvent e) {
        int act = e.getActionMasked(), idx = e.getActionIndex(), id = e.getPointerId(idx);
        float x = e.getX(idx), y = e.getY(idx);
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                for (int i = 0; i < tbRect.length; i++) {
                    if (tbRect[i] != null && tbRect[i].contains(x, y)) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        toolbar(i);
                        return true;
                    }
                }
                // falls through to the grab below
            case MotionEvent.ACTION_POINTER_DOWN:
                if (editPointer < 0) {
                    Btn b = pick(x, y);
                    if (b != null) {
                        selBtn = b; selStick = -1;
                        grabDx = b.cx - x; grabDy = b.cy - y;
                        editPointer = id;
                    } else {
                        int st = pickStick(x, y);
                        if (st >= 0) {
                            selStick = st; selBtn = null;
                            grabDx = stCx - x; grabDy = stCy - y;
                        } else {
                            selBtn = null; selStick = -1;
                        }
                        editPointer = id;
                    }
                    pinchPointer = -1;
                } else if (pinchPointer < 0 && e.getPointerCount() >= 2 && selSize() > 0f) {
                    pinchPointer = id;
                    pinchDist = Math.max(1f, (float) Math.hypot(e.getX(0) - x, e.getY(0) - y));
                    pinchBase = selSize();
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (pinchPointer >= 0 && pinchDist > 1f) {
                    int other = -1;
                    for (int i = 0; i < e.getPointerCount(); i++) {
                        if (e.getPointerId(i) != id) { other = i; break; }
                    }
                    if (other >= 0) {
                        float d = (float) Math.hypot(e.getX(other) - x, e.getY(other) - y);
                        setSelSize(pinchBase * d / pinchDist);
                    }
                } else if (editPointer >= 0) {
                    setSelCentre((x + grabDx) / s, (y + grabDy) / s);
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (id == pinchPointer) pinchPointer = -1;
                if (id == editPointer) editPointer = -1;
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                editPointer = pinchPointer = -1;
                break;
        }
        applyGeometry();
        invalidate();
        return true;
    }

    private void editChrome(Canvas c) {
        if (tbRect[0] == null) layoutToolbar();

        // alignment grid at 100 design px â€” enough to line a control up, not a blueprint
        line.setShader(null);
        line.setStrokeWidth(Math.max(1f, 1f * s));
        line.setColor(0x2E000000);
        for (float gx = 100f; gx < getWidth() / s; gx += 100f)
            c.drawLine(gx * s, 0, gx * s, getHeight(), line);
        for (float gy = 100f; gy < DH; gy += 100f)
            c.drawLine(0, gy * s, getWidth(), gy * s, line);
        line.setColor(0x1AF4F1EC);
        for (float gx = 500f; gx < getWidth() / s; gx += 500f)
            c.drawLine(gx * s, 0, gx * s, getHeight(), line);
        for (float gy = 500f; gy < DH; gy += 500f)
            c.drawLine(0, gy * s, getWidth(), gy * s, line);

        // the playfield edges and the reserved HUD bands, the one boundary a control must keep
        line.setStrokeWidth(Math.max(1.4f, 1.6f * s));
        line.setColor(0x66BE443C);
        c.drawLine(276f * s, 0, 276f * s, getHeight(), line);
        c.drawLine(2448f * s, 0, 2448f * s, getHeight(), line);
        line.setColor(0x40BE443C);
        c.drawRect(1709f * s, 72f * s, 2305f * s, 220f * s, line);
        c.drawRect(2080f * s, 792f * s, 2582f * s, 1194f * s, line);

        for (Btn b : btns) {
            if (b == selBtn) continue;
            box(c, b.cx, b.cy, b.hw, b.hh, b.visible, false);
        }
        box(c, stCx, stCy, stR * 0.86f, stR * 0.86f, true, selStick == 0);
        if (selBtn != null) {
            box(c, selBtn.cx, selBtn.cy, selBtn.hw, selBtn.hh, selBtn.visible, true);
            boolean ring = selBtn.kind == Kind.RING;
            editTag(c, selBtn.cx, selBtn.cy + selBtn.hh + 36f * s,
                    selName(selBtn) + "  " + Math.round(ring ? selBtn.rad : selBtn.w)
                            + "\u00d7" + Math.round(ring ? selBtn.rad : selBtn.h));
        } else if (selStick >= 0) {
            editTag(c, stCx, stCy + stR + 36f * s,
                    "STICK  R" + Math.round(stAr));
        }

        drawToolbar(c);

        text.setTypeface(cond);
        text.setTextSize(28f * s);
        String hint = "DRAG TO MOVE \u00b7 PICK THEN SIZE \u00b1 \u00b7 HIDE \u00b7 DONE SAVES";
        float hy = getHeight() - 226f * s;
        scrim(c, getWidth() * 0.5f, hy, fittedWidth(hint, 28f * s, 900f * s, 2f * s), 34f * s);
        text.setColor(0xF2F4F1EC);
        drawTracked(c, hint, getWidth() * 0.5f, hy, 2f * s);
    }

    /** The selected control's own name and size, on a scrim so it reads on any scene. */
    private void editTag(Canvas c, float cx, float baseline, String tag) {
        text.setTypeface(cond);
        text.setTextSize(26f * s);
        float w = fittedWidth(tag, 26f * s, 460f * s, 2f * s);
        scrim(c, cx, baseline, w, 30f * s);
        text.setColor(0xF2F4F1EC);
        drawTracked(c, tag, cx, baseline, 2f * s);
    }

    private String selName(Btn b) {
        String lb = labelFor(b);
        if (lb != null && !lb.isEmpty()) return lb;
        switch (b.bit) {
            case Y: return "HEAD";
            case X: return "PUNCH";
            case B: return "GENTLE";
            case A: return "FEET";
            default: return b.id.toUpperCase(java.util.Locale.ROOT);
        }
    }

    private void box(Canvas c, float cx, float cy, float hw, float hh, boolean on, boolean sel) {
        float pad = sel ? 10f * s : 4f * s;
        float x0 = cx - hw - pad, y0 = cy - hh - pad;
        float x1 = cx + hw + pad, y1 = cy + hh + pad;
        path.reset();
        chamfer(path, x0, y0, x1, y1, 12f * s);
        line.setStrokeWidth(Math.max(1.2f, (sel ? 5f : 3.4f) * s));
        line.setColor(0x59000000);
        c.drawPath(path, line);
        line.setStrokeWidth(Math.max(1.2f, (sel ? 2.6f : 1.4f) * s));
        line.setColor(sel ? 0xFFBE443C : (on ? 0xE6F4F1EC : 0xE6BE443C));
        c.drawPath(path, line);

        float t = 20f * s;
        line.setColor(sel ? 0xFFF4F1EC : (on ? 0xFFF4F1EC : 0xFFBE443C));
        c.drawLine(x0, y0, x0 + t, y0, line);
        c.drawLine(x0, y0, x0, y0 + t, line);
        c.drawLine(x1, y0, x1 - t, y0, line);
        c.drawLine(x1, y0, x1, y0 + t, line);
        c.drawLine(x0, y1, x0 + t, y1, line);
        c.drawLine(x0, y1, x0, y1 - t, line);
        c.drawLine(x1, y1, x1 - t, y1, line);
        c.drawLine(x1, y1, x1, y1 - t, line);
    }

    private void drawToolbar(Canvas c) {
        for (int i = 0; i < tbRect.length; i++) {
            RectF q = tbRect[i];
            boolean hot = (i == 3 && selBtn != null && !selBtn.visible);
            path.reset();
            chamfer(path, q.left, q.top, q.right, q.bottom, 14f * s);
            fill.setShader(null);
            fill.setColor(hot ? 0xE67A2A22 : 0xE61A1614);
            c.drawPath(path, fill);
            line.setStrokeWidth(Math.max(1.6f, 2f * s));
            line.setColor(0x80000000);
            c.drawPath(path, line);
            line.setStrokeWidth(Math.max(1f, 1.2f * s));
            line.setColor(0xCCE9E5DE);
            c.drawPath(path, line);
            text.setTextSize(30f * s);
            text.setColor(PAPER);
            drawTracked(c, TB_LABEL[i], q.centerX(), q.centerY() + 10f * s, 2.2f * s);
        }
    }

    private void saveLayout() {
        stashPlacements();     // the set on screen holds the newest edits
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("v", 2);   // 2 = two placements per control; 1 had a single "b:" set
            for (Btn b : btns) {
                o.put("g:" + b.id, new org.json.JSONArray()
                        .put(b.gSet[0]).put(b.gSet[1]).put(b.gSet[2]).put(b.gSet[3]).put(b.gSet[4])
                        .put(b.visible));
                o.put("m:" + b.id, new org.json.JSONArray()
                        .put(b.mSet[0]).put(b.mSet[1]).put(b.mSet[2]).put(b.mSet[3]).put(b.mSet[4])
                        .put(b.visible));
            }
            o.put("s:left", new org.json.JSONArray().put(stAx).put(stAy).put(stAr).put(stAk));
            store.edit().putString(LAYOUT_KEY, o.toString()).apply();
        } catch (org.json.JSONException ignored) {
            // a layout that will not serialise is not a layout; keep the one in memory
        }
    }

    private void loadLayout() {
        String j = store.getString(LAYOUT_KEY, null);
        if (j == null || j.isEmpty()) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(j);
            boolean twoSets = o.optInt("v", 1) >= 2;
            for (Btn b : btns) {
                org.json.JSONArray g = o.optJSONArray("g:" + b.id);
                org.json.JSONArray m = twoSets ? o.optJSONArray("m:" + b.id) : null;
                org.json.JSONArray legacy = o.optJSONArray("b:" + b.id);   // one-set layouts
                if (g != null) readSet(g, b.gSet);
                else if (legacy != null) readSet(legacy, b.gSet);
                if (m != null) readSet(m, b.mSet);
                // a one-set layout describes gameplay only; the MENU set keeps its factory
                // placements, which are the ones designed for a menu
                org.json.JSONArray vis = g != null ? g : legacy;
                if (vis != null) b.visible = vis.optBoolean(5, true);
            }
            org.json.JSONArray l = o.optJSONArray("s:left");
            if (l != null) {
                stAx = (float) l.optDouble(0, stAx); stAy = (float) l.optDouble(1, stAy);
                stAr = (float) l.optDouble(2, stAr); stAk = (float) l.optDouble(3, stAk);
            }
            loadPlacements();
        } catch (Exception ignored) {
            // a corrupted layout falls back to the factory one instead of painting nothing
        }
    }

    private static void readSet(org.json.JSONArray a, float[] into) {
        for (int i = 0; i < 5; i++) into[i] = (float) a.optDouble(i, into[i]);
    }

    /** Factory placements in memory, without touching the store. */
    private void factoryPlacements() {
        for (Btn b : btns) {
            System.arraycopy(b.fg, 0, b.gSet, 0, 5);
            System.arraycopy(b.fm, 0, b.mSet, 0, 5);
            b.visible = true;
        }
        stAx = ST_CX; stAy = ST_CY; stAr = ST_R; stAk = ST_KNOB;
    }

    private void resetLayout() {
        factoryPlacements();
        loadPlacements();
        store.edit().remove(LAYOUT_KEY).apply();
        applyGeometry();
        invalidate();
    }

    /**
     * Leave the editor without saving: the factory geometry, then whatever the store holds on
     * top of it. Back used to be swallowed here — the game got the ESC and the editor stayed
     * open, with edits that were never written still driving the pad.
     */
    void cancelEdit() {
        if (!editMode) return;
        factoryPlacements();
        loadLayout();
        loadPlacements();
        setEditMode(false);
        applyGeometry();
        invalidate();
    }
}
