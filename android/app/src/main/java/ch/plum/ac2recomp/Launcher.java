package ch.plum.ac2recomp;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.io.InputStream;
import java.util.Locale;

/**
 * The start screen, drawn as one surface in the AC2 house style: full-bleed key art that
 * cross-fades, a bracketed brand line, status tiles, one heavy headline, and angular plates
 * for everything the player can press. Built in code so it needs no layout XML and scales
 * from a 720p phone to a 1440p tablet off a single unit value.
 *
 * <p>Touch, mouse and gamepad all drive the same action table: a press or a focused action
 * calls {@link #activate}. The activity keeps BUTTON_A / BUTTON_B and the hardware Back key,
 * which land in {@link #performClick()} and {@link #back()}.
 */
final class Launcher {
    interface Actions {
        void play();
        void openMods();
        int activeModCount();
        void importFolder();
        void importZip();
        void cancelImport();
        void onLanguageChanged(String lang);
        void clearJitCache();
        String jitCacheInfo();
        void copyLog();
        void quit();
        void recheck();
        String dataPath();
        void editPadLayout();
        void installDriver();
        void removeDrivers();
        /** Ids of the driver packs installed on the phone, in the order the row cycles them. */
        String[] installedDriverIds();
        /** The names those packs were shipped under, index for index with the ids. */
        String[] installedDriverNames();
    }

    static final int ACCENT = 0xFFBE443C;

    // AC2's own red ramp, the same one the touch pad uses.
    private static final int RED_DEEP = 0xFF5F2019;
    private static final int RED = 0xFF8A2D23;
    private static final int RED_HOT = 0xFFBE443C;
    private static final int RED_LITE = 0xFFE85B4B;
    private static final int BONE = 0xFFF4F1EC;
    private static final int DIM = 0xFFA9A49B;
    private static final int OK = 0xFF93D07A;

    private static final int PAGE_MAIN = 0, PAGE_IMPORT = 1, PAGE_SETTINGS = 2;

    private static final int A_NONE = -1;
    private static final int A_PLAY = 0, A_SETTINGS = 1, A_MODS = 2, A_IMPORT = 3, A_EXIT = 4, A_BACK = 5,
            A_FOLDER = 6, A_ZIP = 7, A_CANCEL = 8, A_CHECK = 9,
            /* settings rows get a block of their own: at 10 a seventh row would have collided with
               A_JIT and A_COPYLOG, and a focus ring would have lit two rows at once */
            A_SET_BASE = 20, A_JIT = 40, A_COPYLOG = 41, A_IMPORT2 = 42, A_LAYOUT = 43,
            A_DRIVER_INSTALL = 44, A_DRIVER_REMOVE = 45;
    private static final int A_COUNT = 46;

    private static final int BUTTON_NORMAL = 0, BUTTON_PRIMARY = 1, BUTTON_GHOST = 2;

    private static final String[] CHIPS = { "AssassinsCreedIIGame.exe", ".forge", "DataPC", "Saves" };

    final View root;
    private final Activity a;
    private final Actions act;
    private final SharedPreferences prefs;
    private final Surface view;
    private final String versionName;

    private boolean ready, importing;
    private String detail = "", notice = "";
    private int page = PAGE_MAIN;
    private long doneBytes, totalBytes, rate;
    private String transferFile = "";
    private float progress;

    Launcher(Activity a, SharedPreferences prefs, Actions act) {
        this.a = a;
        this.prefs = prefs;
        this.act = act;
        String ver = "";
        try {
            ver = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        versionName = MainActivity.nativeIsLazyJit() ? ver + " \u00b7 LAZY JIT" : ver;
        view = new Surface(a);
        root = view;
    }

    // ------------------------------------------------------------------ state, called by the activity

    void refreshTexts() {
        view.textDirty = true;
        view.panelDirty = true;
        view.invalidate();
    }

    void setReady(boolean ready, String detail) {
        this.ready = ready;
        this.detail = detail != null ? detail : "";
        this.notice = "";
        view.textDirty = true;
        view.invalidate();
    }

    void importStarted() {
        importing = true;
        progress = 0f;
        doneBytes = totalBytes = 0;
        rate = 0;
        transferFile = "";
        page = PAGE_IMPORT;
        view.invalidate();
    }

    void importProgress(String file, long done, long total, long bps) {
        transferFile = file != null ? file : "";
        doneBytes = done;
        totalBytes = total;
        rate = bps;
        if (total > 0) progress = (float) ((double) done / (double) total);
        view.invalidate();
    }

    void importFinished(boolean ok, String msg) {
        importing = false;
        progress = 0f;
        if (ok) ready = true;
        notice = msg != null ? msg : "";
        page = PAGE_MAIN;
        view.textDirty = true;
        view.invalidate();
    }

    void setStatusNotice(String msg) {
        notice = msg != null ? msg : "";
        view.invalidate();
    }

    void showMain() {
        page = PAGE_MAIN;
        view.focusedAction = A_NONE;
        view.invalidate();
    }

    void showImport() {
        if (importing) return;
        page = PAGE_IMPORT;
        view.focusedAction = A_NONE;
        view.invalidate();
    }

    void showSettings() {
        page = PAGE_SETTINGS;
        view.focusedAction = A_NONE;
        view.settingsScroll = 0f;
        invalidateCaches();          // packs and the JIT cache may have changed since last time
        view.invalidate();
    }

    void refreshPage() {
        view.textDirty = true;
        view.panelDirty = true;
        invalidateCaches();          // driver install/remove and JIT clears land here
        view.invalidate();
    }

    /** Gamepad B / Back on the start screen: one page up. */
    boolean back() {
        // The copy runs on its own thread and keeps going; leaving the page only stops watching
        // it. Swallowing the gesture left CANCEL as the only way out.
        if (page != PAGE_MAIN) {
            showMain();
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ settings store

    // settings: key, labelRes, values (stored), labelsRes (0 = native language names)
    static final String[] SETTING_KEYS = { "lang", "driver", "res", "gfx", "fps", "touch", "sprint", "log" };
    static final int[] SETTING_LABELS = { R.string.set_lang, R.string.set_driver, R.string.set_res,
            R.string.set_gfx, R.string.set_fps, R.string.set_touch, R.string.set_sprint,
            R.string.set_log };
    static final String[] SETTING_VALS = {
            "English|German|French|Italian|Spanish",
            "auto|turnip|system",
            "native|900|720|540",
            "ingame|high|medium|low",
            "30|60",
            "auto|on|off",
            "on|off",
            "0|1",
    };
    static final int[] SETTING_VAL_LABELS = { 0, R.string.set_driver_vals, R.string.set_res_vals,
            R.string.set_gfx_vals, R.string.set_fps_vals, R.string.set_touch_vals,
            R.string.set_sprint_vals, R.string.set_log_vals };
    static final String[] LANG_NAMES = { "English", "Deutsch", "Fran\u00e7ais", "Italiano", "Espa\u00f1ol" };

    static String get(SharedPreferences p, String key) {
        if (key.equals("lang") && !p.contains("lang")) return S.defaultLang();
        for (int i = 0; i < SETTING_KEYS.length; i++) {
            if (SETTING_KEYS[i].equals(key)) return p.getString(key, SETTING_VALS[i].split("\\|")[0]);
        }
        return "";
    }

    /**
     * The Vulkan driver row is the three fixed modes plus one entry per installed pack, so a
     * phone holding three drivers can still choose between them. A pack is named {@code c:<id>};
     * if it is deleted the name matches nothing and the launch falls back to auto.
     */
    /* The surface redraws every frame, so anything that touches the filesystem is read once and
       kept until something that can change it says otherwise. */
    private String[] drvIds, drvNames;
    private String jitInfo;
    private boolean jitInfoLoaded;

    void invalidateCaches() {
        drvIds = null;
        drvNames = null;
        jitInfoLoaded = false;
        jitInfo = null;
    }

    private String[] driverIdsCached() {
        if (drvIds == null) drvIds = act.installedDriverIds();
        return drvIds;
    }

    private String[] driverNamesCached() {
        if (drvNames == null) drvNames = act.installedDriverNames();
        return drvNames;
    }

    private String jitInfoCached() {
        if (!jitInfoLoaded) {
            String info = act.jitCacheInfo();
            jitInfo = info != null ? info : "";
            jitInfoLoaded = true;
        }
        return jitInfo;
    }

    private String[] driverKeys() {
        String[] ids = driverIdsCached();
        String[] keys = new String[3 + ids.length];
        keys[0] = "auto";
        keys[1] = "turnip";
        keys[2] = "system";
        for (int i = 0; i < ids.length; i++) keys[3 + i] = "c:" + ids[i];
        return keys;
    }

    private String[] driverLabels() {
        String[] base = S.list(R.string.set_driver_vals);
        String[] names = driverNamesCached();
        String[] out = new String[3 + names.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = i < 3 ? (i < base.length ? base[i] : "") : names[i - 3];
        }
        return out;
    }

    private String valueLabel(int idx) {
        String cur = get(prefs, SETTING_KEYS[idx]);
        String[] vals;
        String[] labels;
        if (SETTING_KEYS[idx].equals("driver")) {
            vals = driverKeys();
            labels = driverLabels();
            if ("custom".equals(cur)) cur = vals.length > 3 ? vals[3] : cur;
        } else {
            vals = SETTING_VALS[idx].split("\\|");
            labels = SETTING_VAL_LABELS[idx] == 0 ? LANG_NAMES : S.list(SETTING_VAL_LABELS[idx]);
        }
        for (int i = 0; i < vals.length && i < labels.length; i++) {
            if (vals[i].equals(cur)) return labels[i];
        }
        return labels.length > 0 ? labels[0] : cur;
    }

    private void cycleSetting(int idx, boolean backwards) {
        String[] vals = SETTING_KEYS[idx].equals("driver")
                ? driverKeys()
                : SETTING_VALS[idx].split("\\|");
        String cur = get(prefs, SETTING_KEYS[idx]);
        if ("custom".equals(cur) && vals.length > 3) cur = vals[3];
        int i = 0;
        for (int k = 0; k < vals.length; k++) if (vals[k].equals(cur)) i = k;
        int next = backwards ? (i - 1 + vals.length) % vals.length : (i + 1) % vals.length;
        prefs.edit().putString(SETTING_KEYS[idx], vals[next]).apply();
        if (SETTING_KEYS[idx].equals("lang")) act.onLanguageChanged(vals[next]);
        else view.invalidate();
    }

    // ------------------------------------------------------------------ the surface

    private final class Surface extends View {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint.FontMetrics metrics = new Paint.FontMetrics();
        private final Path shape = new Path();
        private final RectF tmp = new RectF();

        private final RectF[] hit = new RectF[A_COUNT];
        /* The two arrows of a value row, in the same screen coordinates as hit[]. activate()
           used to guess the direction from which half of the row the finger was in, which put
           both arrows on the forward side and made the ‹ glyph a lie. */
        private final RectF[] rowPrev = new RectF[A_COUNT];
        private final RectF[] rowNext = new RectF[A_COUNT];
        private final int[] active = new int[A_COUNT];
        private final float[] pressFill = new float[A_COUNT];
        private final LinearGradient[] pressGrad = new LinearGradient[A_COUNT];
        private final float[] pressGradLeft = new float[A_COUNT];
        private final float[] pressGradRight = new float[A_COUNT];

        private Bitmap[] art;
        private int shadeWidth, shadeHeight;
        private LinearGradient horizontalShade, verticalShade, subpageShade;
        private long startedAt, lastFrame;

        private int pressedAction = A_NONE, focusedAction = A_NONE;

        /* Settings list scrolling. Rows are laid out in content space; the list is drawn through a
           translation, so a hit test has to be shifted by the same amount. */
        private float settingsScroll, settingsMaxScroll, settingsViewTop, settingsViewBottom;
        private float scrollFromY, scrollFromValue;
        private boolean scrollDragging;
        private int activeCount;

        boolean textDirty = true, panelDirty = true;
        private StaticLayout detailLayout, primaryPathLayout, primaryNoteLayout,
                secondaryPathLayout, secondaryNoteLayout, importNoteLayout, settingsNoteLayout;
        private String detailKey = "";
        private float panelUnit = -1f;
        private int detailTextWidth = -1, panelTextWidth = -1, importTextWidth = -1, settingsTextWidth = -1;
        private float settingsNoteTop = -1f;
        private String settingsNoteText = "";   // the note is laid out once per language

        private final Typeface heavy = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        private final Typeface semi = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final Typeface plain = Typeface.create("sans-serif", Typeface.NORMAL);

        Surface(Activity context) {
            super(context);
            for (int i = 0; i < A_COUNT; i++) {
                hit[i] = new RectF();
                rowPrev[i] = new RectF();
                rowNext[i] = new RectF();
            }
            setBackgroundColor(Color.BLACK);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            setContentDescription("Assassin's Creed II launcher");
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            startedAt = SystemClock.uptimeMillis();
            lastFrame = startedAt;
            requestFocus();
        }

        @Override public void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE) {
                startedAt = SystemClock.uptimeMillis();
                invalidate();
            }
        }

        // -------------------------------------------------------------- assets

        private void ensureArt() {
            if (art != null) return;
            art = new Bitmap[4];
            String[] names = { "launcher/art1.jpg", "launcher/art2.jpg", "launcher/art3.jpg", "launcher/art4.jpg" };
            for (int i = 0; i < names.length; i++) {
                try (InputStream in = a.getAssets().open(names[i])) {
                    art[i] = BitmapFactory.decodeStream(in);
                } catch (Exception ignored) { }
            }
        }

        // -------------------------------------------------------------- geometry helpers

        private float unit() {
            float density = getResources().getDisplayMetrics().density;
            float usableDp = Math.max(1f, getHeight()) / density;
            float scale = Math.max(0.8f, Math.min(2.2f, usableDp / 360f));
            return density * scale;
        }

        private Typeface font(int weight) {
            if (weight >= 700) return heavy;
            if (weight >= 500) return semi;
            return plain;
        }

        private void configure(TextPaint target, float size, int weight, int color, float spacing, float u) {
            target.setTypeface(font(weight));
            target.setTextSize(size * u);
            target.setColor(color);
            target.setLetterSpacing(size <= 0f ? 0f : spacing / size);
            target.setStyle(Paint.Style.FILL);
        }

        private static int withAlpha(int color, float alpha) {
            int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
            return (color & 0x00FFFFFF) | (a << 24);
        }

        private float baselineOf(float top, float lineHeight, Paint p) {
            p.getFontMetrics(metrics);
            return top + (lineHeight - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent;
        }

        private Path cut(RectF r, float cut) {
            shape.rewind();
            shape.moveTo(r.left, r.top);
            shape.lineTo(r.right, r.top);
            shape.lineTo(r.right, r.bottom - cut);
            shape.lineTo(r.right - cut, r.bottom);
            shape.lineTo(r.left, r.bottom);
            shape.close();
            return shape;
        }

        private void place(int action, float left, float top, float right, float bottom) {
            hit[action].set(left, top, right, bottom);
            // one control too many on a page would otherwise be an AIOOBE inside onDraw, which is
            // a crash loop rather than a missing button
            if (activeCount >= active.length) return;
            active[activeCount++] = action;
        }

        private void drawClippedText(Canvas c, String value, float x, float top, float lineHeight,
                                     float size, int weight, int color, float spacing, float u, float maxWidth) {
            if (value == null) return;
            configure(text, size, weight, color, spacing, u);
            String shown = value;
            if (maxWidth > 0f && text.measureText(value) > maxWidth) {
                float ellipsis = text.measureText("\u2026");
                int count = text.breakText(value, true, Math.max(0f, maxWidth - ellipsis), null);
                shown = value.substring(0, Math.max(0, count)) + "\u2026";
            }
            c.drawText(shown, x, baselineOf(top, lineHeight, text), text);
        }

        /** Same slot, but squeezes the type down to a floor before it resorts to an ellipsis. */
        private void drawFitText(Canvas c, String value, float x, float top, float lineHeight,
                                 float size, float minSize, int weight, int color, float spacing,
                                 float u, float maxWidth) {
            if (value == null) return;
            configure(text, size, weight, color, spacing, u);
            while (size > minSize && text.measureText(value) > maxWidth) {
                size = Math.max(minSize, size - 0.25f);
                spacing = spacing * size / (size + 0.25f);
                configure(text, size, weight, color, spacing, u);
            }
            String shown = value;
            if (maxWidth > 0f && text.measureText(value) > maxWidth) {
                float ellipsis = text.measureText("\u2026");
                int count = text.breakText(value, true, Math.max(0f, maxWidth - ellipsis), null);
                shown = value.substring(0, Math.max(0, count)) + "\u2026";
            }
            c.drawText(shown, x, baselineOf(top, lineHeight, text), text);
        }

        private void drawLine(Canvas c, String value, float x, float top, float lineHeight, float size,
                              int weight, int color, float spacing, float u) {
            configure(text, size, weight, color, spacing, u);
            c.drawText(value, x, baselineOf(top, lineHeight, text), text);
        }

        private void drawCentered(Canvas c, String value, RectF bounds, float size, int weight, int color,
                                  float spacing, float u, float horizontalPadding) {
            configure(text, size, weight, color, spacing, u);
            float maxWidth = Math.max(0f, bounds.width() - horizontalPadding * 2f);
            String shown = value;
            if (text.measureText(value) > maxWidth) {
                float ellipsis = text.measureText("\u2026");
                int count = text.breakText(value, true, Math.max(0f, maxWidth - ellipsis), null);
                shown = value.substring(0, Math.max(0, count)) + "\u2026";
            }
            float x = bounds.centerX() - text.measureText(shown) / 2f;
            c.drawText(shown, x, baselineOf(bounds.top, bounds.height(), text), text);
        }

        /** Centred like {@link #drawCentered}, but shrinks the type before ellipsising. */
        private void drawCenteredFit(Canvas c, String value, RectF bounds, float size, float minSize,
                                     int weight, int color, float spacing, float u, float horizontalPadding) {
            if (value == null) return;
            float maxWidth = Math.max(0f, bounds.width() - horizontalPadding * 2f);
            configure(text, size, weight, color, spacing, u);
            while (size > minSize && text.measureText(value) > maxWidth) {
                size = Math.max(minSize, size - 0.25f);
                configure(text, size, weight, color, spacing, u);
            }
            String shown = value;
            if (text.measureText(shown) > maxWidth) {
                float ellipsis = text.measureText("\u2026");
                int count = text.breakText(value, true, Math.max(0f, maxWidth - ellipsis), null);
                shown = value.substring(0, Math.max(0, count)) + "\u2026";
            }
            float x = bounds.centerX() - text.measureText(shown) / 2f;
            c.drawText(shown, x, baselineOf(bounds.top, bounds.height(), text), text);
        }

        private StaticLayout wrap(String value, float size, int weight, int color, float spacing, float u,
                                  int width, int maxLines) {
            TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            configure(p, size, weight, color, spacing, u);
            return StaticLayout.Builder.obtain(value == null ? "" : value, 0,
                            value == null ? 0 : value.length(), p, Math.max(1, width))
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(0f, 1f)
                    .setMaxLines(maxLines)
                    .setEllipsize(maxLines > 0 ? android.text.TextUtils.TruncateAt.END : null)
                    .build();
        }

        private void drawStatic(Canvas c, StaticLayout layout, float x, float y) {
            int save = c.save();
            c.translate(x, y);
            layout.draw(c);
            c.restoreToCount(save);
        }

        // -------------------------------------------------------------- backdrop

        private void drawBackdrop(Canvas c, long now) {
            int width = getWidth(), height = getHeight();
            c.drawColor(Color.BLACK);
            ensureArt();
            long elapsed = Math.max(0L, now - startedAt);
            int count = art != null ? art.length : 0;
            if (count > 0) {
                long hold = 6500L;
                int slide = (int) (elapsed / hold);
                int index = slide % count;
                long phase = elapsed % hold;
                float zoom = 1.04f + 0.12f * Math.min(1f, phase / 11000f);
                if (slide > 0 && phase < 1300L) {
                    int previous = (index + count - 1) % count;
                    drawSlide(c, art[previous], 1f, 1.15f);
                    drawSlide(c, art[index], easeOut(phase / 1300f), zoom);
                } else {
                    drawSlide(c, art[index], 1f, zoom);
                }

                if (slide > 0 && phase < 950L) {
                    float p = easeOut(phase / 950f);
                    float band = width * 0.4f;
                    float x = (p * 1.5f - 0.25f) * width;
                    fillPaint.setShader(new LinearGradient(x - band / 2f, 0f, x + band / 2f, 0f,
                            new int[] { Color.TRANSPARENT, withAlpha(0xFFFF463C, 0.42f), Color.TRANSPARENT },
                            null, Shader.TileMode.CLAMP));
                    c.drawRect(0f, 0f, width, height, fillPaint);
                    fillPaint.setShader(null);
                }
            }

            ensureShades(width, height);
            fillPaint.setShader(horizontalShade);
            c.drawRect(0f, 0f, width, height, fillPaint);
            fillPaint.setShader(verticalShade);
            c.drawRect(0f, 0f, width, height, fillPaint);
            fillPaint.setShader(null);

            // Pages with dense text need the art pushed back further than the start screen does.
            if (page != PAGE_MAIN) {
                fillPaint.setColor(withAlpha(Color.BLACK, 0.42f));
                c.drawRect(0f, 0f, width, height, fillPaint);
                fillPaint.setShader(subpageShade);
                c.drawRect(0f, 0f, width, height, fillPaint);
                fillPaint.setShader(null);
            }
        }

        private void drawSlide(Canvas c, Bitmap bitmap, float alpha, float zoom) {
            if (bitmap == null || bitmap.isRecycled() || alpha <= 0f) return;
            float scale = Math.max(getWidth() / (float) bitmap.getWidth(),
                    getHeight() / (float) bitmap.getHeight()) * zoom;
            float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
            tmp.set((getWidth() - w) / 2f, (getHeight() - h) / 2f,
                    (getWidth() + w) / 2f, (getHeight() + h) / 2f);
            bitmapPaint.setAlpha(Math.round(Math.min(1f, alpha) * 255f));
            c.drawBitmap(bitmap, null, tmp, bitmapPaint);
            bitmapPaint.setAlpha(255);
        }

        private void ensureShades(int width, int height) {
            if (shadeWidth == width && shadeHeight == height) return;
            shadeWidth = width;
            shadeHeight = height;
            horizontalShade = new LinearGradient(0f, 0f, width, 0f,
                    new int[] { withAlpha(Color.BLACK, 0.90f), withAlpha(Color.BLACK, 0.66f),
                            withAlpha(Color.BLACK, 0.18f), withAlpha(Color.BLACK, 0.08f) },
                    new float[] { 0f, 0.38f, 0.62f, 1f }, Shader.TileMode.CLAMP);
            verticalShade = new LinearGradient(0f, 0f, 0f, height,
                    new int[] { withAlpha(Color.BLACK, 0.58f), Color.TRANSPARENT,
                            Color.TRANSPARENT, withAlpha(Color.BLACK, 0.70f) },
                    new float[] { 0f, 0.20f, 0.62f, 1f }, Shader.TileMode.CLAMP);
            subpageShade = new LinearGradient(0f, 0f, width * 0.72f, 0f,
                    new int[] { withAlpha(Color.BLACK, 0.86f), withAlpha(Color.BLACK, 0.52f),
                            Color.TRANSPARENT },
                    new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);
        }

        // -------------------------------------------------------------- header and hud

        private void drawHeader(Canvas c, float left, float right, float top, float u, long now) {
            float barHeight = 44f * u;
            // AC2 marks its chrome with a red rule; the title hangs off it like a plaque.
            fillPaint.setShader(new LinearGradient(left, top, left, top + barHeight,
                    new int[] { RED_LITE, RED_HOT, RED_DEEP }, new float[] { 0f, 0.42f, 1f },
                    Shader.TileMode.CLAMP));
            c.drawRect(left, top + 1f * u, left + 3.5f * u, top + barHeight, fillPaint);
            fillPaint.setShader(null);
            fillPaint.setColor(withAlpha(Color.BLACK, 0.30f));
            c.drawRect(left + 4.5f * u, top + 1f * u, left + 6.5f * u, top + barHeight, fillPaint);

            float x = left + 16f * u;
            drawLine(c, "[", x, top, barHeight, 26f, 500, RED_LITE, 0f, u);
            configure(text, 26f, 500, RED_LITE, 0f, u);
            x += text.measureText("[");
            float brandSize = 25f;
            drawLine(c, "ASSASSIN'S CREED ", x, top, barHeight, brandSize, 700, BONE, 0.8f, u);
            configure(text, brandSize, 700, BONE, 0.8f, u);
            x += text.measureText("ASSASSIN'S CREED ");
            drawLine(c, "II", x, top, barHeight, brandSize, 700, RED_LITE, 0.8f, u);
            configure(text, brandSize, 700, RED_LITE, 0.8f, u);
            x += text.measureText("II");
            drawLine(c, "]", x, top, barHeight, 26f, 500, RED_LITE, 0f, u);

            RectF exit = new RectF(right - 100f * u, top + 8f * u, right, top + 38f * u);
            boolean root = page == PAGE_MAIN;
            place(root ? A_EXIT : A_BACK, exit.left, exit.top, exit.right, exit.bottom);
            drawButton(c, root ? A_EXIT : A_BACK, exit, S.t(root ? R.string.btn_exit : R.string.btn_back),
                    BUTTON_GHOST, true, u, now);
        }

        private void drawHud(Canvas c, float left, float right, float y, float u, long now) {
            float progressIn = easeOut((now - startedAt - 500L) / 1000f);
            float width = (right - left) * progressIn;
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(withAlpha(Color.WHITE, 0.16f));
            c.drawRect(left, y, left + width, y + u, fillPaint);
            fillPaint.setColor(RED_HOT);
            c.drawRect(left, y, left + Math.min(width, 44f * u), y + 2f * u, fillPaint);
        }

        // -------------------------------------------------------------- primitives

        private void drawButton(Canvas c, int action, RectF bounds, String label, int variant,
                                boolean enabled, float u, long now) {
            boolean live = enabled && (variant == BUTTON_PRIMARY || pressedAction == action || focusedAction == action);
            float target = live ? 1f : 0f;
            float amount = 1f - (float) Math.exp(-Math.max(0f, 16f) / 110f);
            pressFill[action] += (target - pressFill[action]) * amount;

            Path outline = cut(bounds, Math.min(9f * u, bounds.height() * 0.25f));
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xB2080808);
            c.drawPath(outline, fillPaint);
            float fill = pressFill[action];
            if (fill > 0.002f) {
                float edge = bounds.left + bounds.width() * fill;
                float jag = bounds.height() * 0.30f * fill;
                shape.rewind();
                shape.moveTo(bounds.left, bounds.top);
                shape.lineTo(edge, bounds.top);
                shape.lineTo(edge + jag, bounds.top + bounds.height() / 3f);
                shape.lineTo(edge, bounds.top + bounds.height() * 2f / 3f);
                shape.lineTo(edge, bounds.bottom);
                shape.lineTo(bounds.left, bounds.bottom);
                shape.close();
                if (pressGrad[action] == null || pressGradLeft[action] != bounds.left
                        || pressGradRight[action] != bounds.right) {
                    pressGrad[action] = new LinearGradient(bounds.left, 0f, bounds.right, 0f,
                            new int[] { RED_DEEP, RED, RED_HOT }, null, Shader.TileMode.CLAMP);
                    pressGradLeft[action] = bounds.left;
                    pressGradRight[action] = bounds.right;
                }
                fillPaint.setShader(pressGrad[action]);
                c.drawPath(shape, fillPaint);
                fillPaint.setShader(null);
                if (variant == BUTTON_PRIMARY) {
                    float glow = 0.5f + 0.5f * (float) Math.sin(now / 1300.0 * Math.PI);
                    fillPaint.setColor(withAlpha(Color.WHITE, 0.07f * glow));
                    c.drawPath(shape, fillPaint);
                }
            }

            int border;
            if (!enabled) border = withAlpha(Color.WHITE, 0.12f);
            else if (focusedAction == action) border = withAlpha(BONE, 0.85f);
            else if (variant == BUTTON_PRIMARY) border = withAlpha(RED_HOT, 0.72f);
            else border = withAlpha(Color.WHITE, 0.24f);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(Math.max(1f, u));
            linePaint.setColor(border);
            c.drawPath(cut(bounds, Math.min(9f * u, bounds.height() * 0.25f)), linePaint);
            linePaint.setStyle(Paint.Style.FILL);

            int labelColor = enabled ? BONE : DIM;
            int bracketColor = live ? BONE : withAlpha(RED_HOT, 0.5f);
            float inset = (live ? 15f : 9f) * u;
            RectF b = tmp;
            b.set(bounds.left + inset - 8f * u, bounds.top, bounds.left + inset + 8f * u, bounds.bottom);
            drawCentered(c, "[", b, 22f, 400, bracketColor, 0f, u, 0f);
            b.set(bounds.right - inset - 8f * u, bounds.top, bounds.right - inset + 8f * u, bounds.bottom);
            drawCentered(c, "]", b, 22f, 400, bracketColor, 0f, u, 0f);

            float size = 13.5f, spacing = 2.2f;
            float available = Math.max(1f, bounds.width() - 48f * u);
            configure(text, size, 500, labelColor, spacing, u);
            while (text.measureText(label) > available && size > 10.5f) {
                size = Math.max(10.5f, size - 0.5f);
                spacing = 2.2f * size / 13.5f;
                configure(text, size, 500, labelColor, spacing, u);
            }
            drawCentered(c, label, bounds, size, 500, labelColor, spacing, u, 24f * u);
        }

        private void drawTile(Canvas c, RectF bounds, String label, String value, boolean ok, float u, long now) {
            int color = ok ? OK : RED_HOT;
            // A dark plate first: the key art behind these tiles is bright enough to swallow
            // a translucent tint on its own.
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0x8C050505);
            c.drawPath(cut(bounds, 8f * u), fillPaint);
            fillPaint.setColor(withAlpha(color, 0.14f));
            c.drawPath(cut(bounds, 8f * u), fillPaint);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(Math.max(1f, u));
            linePaint.setColor(withAlpha(color, 0.28f));
            c.drawPath(cut(bounds, 8f * u), linePaint);
            linePaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(color);
            c.drawRect(bounds.left, bounds.top, bounds.left + 3f * u, bounds.bottom, fillPaint);

            float cx = bounds.left + 24f * u, cy = bounds.centerY();
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(1.5f * u);
            linePaint.setColor(withAlpha(color, 0.65f));
            c.drawCircle(cx, cy, 9.5f * u, linePaint);
            linePaint.setStyle(Paint.Style.FILL);
            if (ok) {
                linePaint.setColor(color);
                linePaint.setStrokeWidth(2.2f * u);
                linePaint.setStrokeCap(Paint.Cap.ROUND);
                linePaint.setStyle(Paint.Style.STROKE);
                shape.rewind();
                shape.moveTo(cx - 5f * u, cy);
                shape.lineTo(cx - 1f * u, cy + 4f * u);
                shape.lineTo(cx + 6f * u, cy - 5f * u);
                c.drawPath(shape, linePaint);
                linePaint.setStrokeCap(Paint.Cap.BUTT);
            } else {
                float blink = 0.25f + 0.75f * (0.5f + 0.5f * (float) Math.sin(now / 700.0 * Math.PI));
                fillPaint.setColor(withAlpha(color, blink));
                c.drawCircle(cx, cy, 3.5f * u, fillPaint);
                fillPaint.setColor(withAlpha(color, blink * 0.25f));
                c.drawCircle(cx, cy, 6.5f * u, fillPaint);
            }
            fillPaint.setStyle(Paint.Style.FILL);

            float tx = bounds.left + 45f * u;
            float max = bounds.right - tx - 12f * u;
            drawFitText(c, label, tx, bounds.top + 9f * u, 10f * u, 9.5f, 7.5f, 500,
                    withAlpha(BONE, 0.62f), 1.3f, u, max);
            drawFitText(c, value, tx, bounds.top + 24f * u, 20f * u,
                    15.5f, 11f, 700, color, 1.4f, u, max);
        }

        private void drawStatus(Canvas c, float x, float top, float width, String message, float u, long now) {
            drawLine(c, ">", x, top, 18f * u, 12f, 600, RED_HOT, 0f, u);
            configure(text, 12f, 600, RED_HOT, 0f, u);
            float messageX = x + text.measureText(">") + 6f * u;
            float available = Math.max(0f, width - (messageX - x) - 16f * u);
            configure(text, 12f, 500, BONE, 1.4f, u);
            String shown = message;
            if (text.measureText(shown) > available) {
                int count = text.breakText(shown, true, available, null);
                shown = shown.substring(0, Math.max(0, count));
            }
            drawLine(c, shown, messageX, top, 18f * u, 12f, 500, BONE, 1.4f, u);
            float textWidth = text.measureText(shown);
            float phase = (now % 1040L) / 1040f;
            float alpha = phase < 0.5f ? phase * 2f : (1f - phase) * 2f;
            fillPaint.setColor(withAlpha(RED_HOT, alpha));
            c.drawRect(messageX + textWidth + 4f * u, top + 3.5f * u,
                    messageX + textWidth + 10f * u, top + 14.5f * u, fillPaint);
        }

        private void drawGlitch(Canvas c, String value, float x, float top, float lineHeight, float size,
                                int weight, int color, float spacing, float u, long now) {
            long t = now - startedAt - 2400L;
            boolean active = t >= 0L && t % 6500L < 220L;
            float shift = active ? (((t % 6500L) / 55L) % 2L == 0L ? -5f : 4f) * u : 0f;
            if (active) {
                drawLine(c, value, x + shift * 1.4f, top, lineHeight, size, weight, RED_HOT, spacing, u);
            }
            drawLine(c, value, x - shift * 0.4f, top, lineHeight, size, weight, color, spacing, u);
        }

        // -------------------------------------------------------------- page: main

        private void drawMain(Canvas c, float left, float right, float contentTop, float contentBottom,
                              float u, long now) {
            float gap = 26f * u;
            float columns = Math.max(1f, right - left - gap);
            float leftWidth = columns * 1.08f / 2f;
            float rightWidth = columns * 0.92f / 2f;
            float rightLeft = left + leftWidth + gap;

            float headline = getHeight() / u < 300f ? 26f : (getHeight() / u < 340f ? 31f : 38f);
            float tileHeight = 52f * u;
            float buttonHeight = 42f * u;
            float groupHeight = tileHeight + 10f * u + headline * 2f * u + 10f * u + 18f * u
                    + 8f * u + 30f * u + 10f * u + buttonHeight;
            float groupTop = contentTop + Math.max(0f, (contentBottom - contentTop - groupHeight) / 2f);

            float tileWidth = (leftWidth - 8f * u) / 2f;
            tmp.set(left, groupTop, left + tileWidth, groupTop + tileHeight);
            drawTile(c, tmp, S.t(R.string.tile_data),
                    S.t(ready ? R.string.tile_detected : R.string.tile_not_found), ready, u, now);
            RectF second = new RectF(left + tileWidth + 8f * u, groupTop, left + leftWidth, groupTop + tileHeight);
            boolean touchOn = !"off".equals(get(prefs, "touch"));
            drawTile(c, second, S.t(R.string.tile_touch),
                    S.t(touchOn ? R.string.tile_enabled : R.string.tile_disabled), touchOn, u, now);

            float headlineTop = groupTop + tileHeight + 10f * u;
            drawGlitch(c, S.t(ready ? R.string.head_data : R.string.head_files), left, headlineTop,
                    headline * u, headline, 700, BONE, 0.2f, u, now);
            drawLine(c, S.t(ready ? R.string.head_found : R.string.head_missing), left,
                    headlineTop + headline * u, headline * u, headline, 700,
                    ready ? OK : RED_HOT, 0.2f, u);

            float statusTop = headlineTop + headline * 2f * u + 10f * u;
            String message;
            if (importing) message = S.t(R.string.status_importing);
            else if (!notice.isEmpty()) message = notice;
            else if (ready) message = S.t(R.string.ready_play);
            else message = S.t(R.string.wait_data);
            drawStatus(c, left, statusTop, leftWidth, message, u, now);

            String line = detail;
            if (!ready && line.length() > 110) line = S.t(R.string.setup_hint);
            if (!line.isEmpty()) {
                int textWidth = Math.max(1, Math.round(leftWidth - 4f * u));
                if (detailLayout == null || !line.equals(detailKey) || detailTextWidth != textWidth) {
                    detailLayout = wrap(line, 10f, 500, 0xFFC9C3B9, 0.5f, u, textWidth, 2);
                    detailKey = line;
                    detailTextWidth = textWidth;
                }
                drawStatic(c, detailLayout, left, statusTop + 26f * u);
            }

            float buttonsTop = statusTop + 18f * u + 8f * u + 30f * u + 10f * u;
            float buttonWidth = (leftWidth - 8f * u) / 2f;
            float b1 = left, b2 = left + buttonWidth + 8f * u, b3 = left + leftWidth;
            if (ready) {
                tmp.set(b1, buttonsTop, b1 + buttonWidth, buttonsTop + buttonHeight);
                place(A_SETTINGS, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_SETTINGS, hit[A_SETTINGS], S.t(R.string.btn_settings), BUTTON_NORMAL, true, u, now);
                tmp.set(b2, buttonsTop, b3, buttonsTop + buttonHeight);
                place(A_PLAY, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_PLAY, hit[A_PLAY], S.t(R.string.btn_play), BUTTON_PRIMARY, true, u, now);
            } else {
                tmp.set(b1, buttonsTop, b1 + buttonWidth, buttonsTop + buttonHeight);
                place(A_IMPORT, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_IMPORT, hit[A_IMPORT], S.t(R.string.btn_import), BUTTON_PRIMARY, true, u, now);
                tmp.set(b2, buttonsTop, b3, buttonsTop + buttonHeight);
                place(A_CHECK, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_CHECK, hit[A_CHECK], S.t(R.string.btn_check_again), BUTTON_NORMAL, true, u, now);
            }

            // right column: utilities, then the file panel, then the requirement chips
            float utilityWidth = Math.max(1f, Math.min(128f * u, (rightWidth - 8f * u) / 2f));
            float utilityTop = contentTop + 14f * u;
            RectF archive = new RectF(right - utilityWidth, utilityTop, right, utilityTop + 34f * u);
            place(A_IMPORT2, archive.left, archive.top, archive.right, archive.bottom);
            drawButton(c, A_IMPORT2, archive, S.t(R.string.btn_import_short), BUTTON_GHOST, true, u, now);
            RectF mods = new RectF(archive.left - utilityWidth - 8f * u, utilityTop,
                    archive.left - 8f * u, utilityTop + 34f * u);
            int activeMods = act.activeModCount();
            String modsLabel = activeMods > 0 ? S.f(R.string.btn_mods_active, activeMods) : S.t(R.string.btn_mods);
            place(A_MODS, mods.left, mods.top, mods.right, mods.bottom);
            drawButton(c, A_MODS, mods, modsLabel, BUTTON_GHOST, true, u, now);

            float chipsHeight = chipsHeight(rightWidth, u);
            float chipsTop = contentBottom - chipsHeight;
            drawPathPanel(c, rightLeft, chipsTop - 8f * u, rightWidth, u, now);
            drawChips(c, rightLeft, chipsTop, rightWidth, u);
        }

        // -------------------------------------------------------------- page: import

        private void drawImport(Canvas c, float left, float right, float contentTop, float contentBottom,
                                float u, long now) {
            float gap = 26f * u;
            float columns = Math.max(1f, right - left - gap);
            float leftWidth = columns * 1.08f / 2f;
            float rightWidth = columns * 0.92f / 2f;
            float rightLeft = left + leftWidth + gap;

            float headline = getHeight() / u < 340f ? 31f : 38f;
            drawGlitch(c, S.t(R.string.import_title1), left, contentTop, headline * u,
                    headline, 700, BONE, 0.2f, u, now);
            drawLine(c, S.t(R.string.import_title2), left, contentTop + headline * u, headline * u,
                    headline, 700, RED_HOT, 0.2f, u);

            float y = contentTop + headline * 2f * u + 14f * u;
            float noteWidth = Math.max(1, Math.round(leftWidth - 24f * u));
            if (panelDirty || importNoteLayout == null || importTextWidth != noteWidth) {
                importNoteLayout = wrap(S.t(R.string.import_info), 10.5f, 500, BONE, 0.4f, u, (int) noteWidth, 5);
                importTextWidth = (int) noteWidth;
            }
            RectF note = new RectF(left, y, left + leftWidth,
                    y + importNoteLayout.getHeight() + 16f * u);
            fillPaint.setColor(0xB2080808);
            c.drawPath(cut(note, 10f * u), fillPaint);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(Math.max(1f, u));
            linePaint.setColor(withAlpha(Color.WHITE, 0.14f));
            c.drawPath(cut(note, 10f * u), linePaint);
            linePaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(withAlpha(RED_HOT, 0.9f));
            c.drawRect(note.left, note.top + 4f * u, note.left + 2.5f * u, note.bottom - 4f * u, fillPaint);
            drawStatic(c, importNoteLayout, note.left + 12f * u, note.top + 8f * u);

            float buttonsTop = note.bottom + 14f * u;
            float buttonHeight = 42f * u;
            float buttonWidth = (leftWidth - 8f * u) / 2f;
            if (importing) {
                float barTop = buttonsTop;
                float barHeight = 8f * u;
                fillPaint.setColor(withAlpha(Color.WHITE, 0.14f));
                c.drawRect(left, barTop, left + leftWidth, barTop + barHeight, fillPaint);
                fillPaint.setColor(RED_HOT);
                c.drawRect(left, barTop, left + leftWidth * Math.min(1f, Math.max(0f, progress)),
                        barTop + barHeight, fillPaint);
                String state = totalBytes > 0
                        ? String.format(Locale.US, "%.2f / %.2f GB \u00b7 %.0f MB/s",
                        doneBytes / 1e9, totalBytes / 1e9, rate / 1e6)
                        : S.t(R.string.status_counting);
                drawLine(c, state, left, barTop + 12f * u, 18f * u, 11f, 500, BONE, 1f, u);
                if (!transferFile.isEmpty()) {
                    drawClippedText(c, transferFile, left, barTop + 34f * u + 4f * u, 10f * u,
                            10.5f, 400, DIM, 0.3f, u, leftWidth - 4f * u);
                }
                tmp.set(left, buttonsTop + 54f * u, left + buttonWidth, buttonsTop + 54f * u + buttonHeight);
                place(A_CANCEL, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_CANCEL, hit[A_CANCEL], S.t(R.string.btn_cancel), BUTTON_NORMAL, true, u, now);
            } else {
                tmp.set(left, buttonsTop, left + buttonWidth, buttonsTop + buttonHeight);
                place(A_FOLDER, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_FOLDER, hit[A_FOLDER], S.t(R.string.btn_pick_folder), BUTTON_PRIMARY, true, u, now);
                tmp.set(left + buttonWidth + 8f * u, buttonsTop, left + leftWidth,
                        buttonsTop + buttonHeight);
                place(A_ZIP, tmp.left, tmp.top, tmp.right, tmp.bottom);
                drawButton(c, A_ZIP, hit[A_ZIP], S.t(R.string.btn_pick_zip), BUTTON_NORMAL, true, u, now);
            }

            float chipsHeight = chipsHeight(rightWidth, u);
            float chipsTop = contentBottom - chipsHeight;
            drawPathPanel(c, rightLeft, chipsTop - 8f * u, rightWidth, u, now);
            drawChips(c, rightLeft, chipsTop, rightWidth, u);
        }

        // -------------------------------------------------------------- page: settings

        /**
         * Every row of the settings page in draw order: the value settings first, then the action
         * rows. One list, so the row count and a row's action can never disagree again.
         */
        private int[] settingRows() {
            int[] tail = MainActivity.nativeIsLazyJit()
                    ? new int[] { A_LAYOUT, A_JIT, A_COPYLOG, A_DRIVER_INSTALL, A_DRIVER_REMOVE }
                    : new int[] { A_LAYOUT, A_COPYLOG, A_DRIVER_INSTALL, A_DRIVER_REMOVE };
            int[] rows = new int[SETTING_KEYS.length + tail.length];
            for (int i = 0; i < SETTING_KEYS.length; i++) rows[i] = A_SET_BASE + i;
            System.arraycopy(tail, 0, rows, SETTING_KEYS.length, tail.length);
            return rows;
        }

        private void drawSettings(Canvas c, float left, float right, float contentTop, float contentBottom,
                                  float u, long now) {
            float width = Math.max(1f, right - left);
            drawLine(c, S.t(R.string.settings_title), left, contentTop, 16f * u, 14f, 700, BONE, 1.2f, u);
            float listTop = contentTop + 34f * u;

            int[] actionsOf = settingRows();
            int rows = actionsOf.length;
            int columns = 2;
            int perColumn = (rows + columns - 1) / columns;
            float rowGap = 10f * u;
            float rowHeight = 38f * u;
            float columnWidth = (width - rowGap) / columns;

            float noteTop = listTop + perColumn * (rowHeight + 8f * u) + 10f * u;
            int noteWidth = Math.max(1, Math.round(width - 4f * u));
            String noteText = S.t(R.string.settings_note);
            // width and top are the same in every language; the text is what changes
            if (settingsNoteLayout == null || settingsTextWidth != noteWidth || settingsNoteTop != noteTop
                    || !noteText.equals(settingsNoteText)) {
                settingsNoteLayout = wrap(noteText, 10f, 500, 0xFFC9C3B9, 0.4f, u, noteWidth, 3);
                settingsTextWidth = noteWidth;
                settingsNoteTop = noteTop;
                settingsNoteText = noteText;
            }

            // The list outgrew the screen at seven settings plus its three action rows, and the
            // note under it was the first thing to fall off the bottom. It scrolls now, under a
            // title and a footer that stay put, so nothing can be pushed out of reach again.
            float viewTop = listTop;
            float viewBottom = contentBottom - 26f * u;
            float contentHeight = noteTop + settingsNoteLayout.getHeight() - viewTop;
            settingsMaxScroll = Math.max(0f, contentHeight - Math.max(1f, viewBottom - viewTop));
            if (settingsScroll > settingsMaxScroll) settingsScroll = settingsMaxScroll;
            if (settingsScroll < 0f) settingsScroll = 0f;
            settingsViewTop = viewTop;
            settingsViewBottom = viewBottom;

            c.save();
            c.clipRect(left, viewTop, right, viewBottom);
            c.translate(0f, -settingsScroll);

            for (int i = 0; i < rows; i++) {
                int column = i / perColumn;
                int row = i % perColumn;
                if (column >= columns) break;
                float x = left + column * (columnWidth + rowGap);
                float y = listTop + row * (rowHeight + 8f * u);
                RectF bounds = tmp;
                bounds.set(x, y, x + columnWidth, y + rowHeight);
                int action = actionsOf[i];
                place(action, bounds.left, bounds.top, bounds.right, bounds.bottom);
                drawSettingRow(c, i, action, bounds, u);
            }

            drawStatic(c, settingsNoteLayout, left, noteTop);
            c.restore();

            if (settingsMaxScroll > 0.5f) {
                float track = Math.max(1f, viewBottom - viewTop);
                float thumb = Math.max(44f * u, track * track / Math.max(1f, contentHeight));
                float t = settingsScroll / settingsMaxScroll;
                float ty = viewTop + (track - thumb) * t;
                float rx = right - 2.6f * u;
                fillPaint.setColor(withAlpha(BONE, 0.10f));
                c.drawRoundRect(rx, viewTop, rx + 1.6f * u, viewBottom, 1f, 1f, fillPaint);
                fillPaint.setColor(withAlpha(RED_HOT, 0.55f));
                c.drawRoundRect(rx, ty, rx + 1.6f * u, ty + thumb, 1f, 1f, fillPaint);
            }

            // The install and remove rows live on this page, so their answer has to land here.
            // The main page has its own notice line; without this the string was set and never
            // painted until the player walked back.
            if (notice.isEmpty()) {
                drawLine(c, S.t(R.string.settings_saved), left, contentBottom - 14f * u, 14f * u,
                        9.5f, 600, RED_HOT, 1.4f, u);
            } else {
                drawClippedText(c, notice, left, contentBottom - 14f * u, 14f * u,
                        9.5f, 600, RED_HOT, 1.4f, u, Math.max(1f, width - 130f * u));
            }
            drawLine(c, "v" + versionName, right - 120f * u, contentBottom - 12f * u, 12f * u,
                    9.5f, 500, withAlpha(DIM, 200), 1f, u);
        }

        private void drawSettingRow(Canvas c, int row, int action, RectF bounds, float u) {
            fillPaint.setColor(0xA6080808);
            c.drawPath(cut(bounds, 7f * u), fillPaint);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(Math.max(1f, 0.7f * u));
            linePaint.setColor(withAlpha(Color.WHITE, 0.13f));
            c.drawPath(cut(bounds, 7f * u), linePaint);
            linePaint.setStyle(Paint.Style.FILL);
            boolean focus = focusedAction == action || pressedAction == action;
            fillPaint.setColor(withAlpha(RED_HOT, focus ? 0.42f : 0.20f));
            c.drawRect(bounds.left, bounds.top + 5f * u, bounds.left + 2f * u, bounds.bottom - 5f * u, fillPaint);
            if (focus) {
                fillPaint.setColor(withAlpha(RED, 0.16f));
                c.drawRect(bounds, fillPaint);
            }

            String label;
            if (row < SETTING_KEYS.length) label = S.t(SETTING_LABELS[row]);
            else if (action == A_LAYOUT) label = S.t(R.string.set_layout);
            else if (action == A_DRIVER_INSTALL) label = S.t(R.string.set_driver_install);
            else if (action == A_DRIVER_REMOVE) label = S.t(R.string.set_driver_remove);
            else if (action == A_JIT) {
                String info = jitInfoCached();
                label = info != null && !info.isEmpty()
                        ? S.f(R.string.btn_clear_jit_size, info) : S.t(R.string.btn_clear_jit);
            } else label = S.t(R.string.btn_copy_log);

            float labelX = bounds.left + 12f * u;
            if (row < SETTING_KEYS.length) {
                float groupWidth = Math.min(178f * u, bounds.width() * 0.56f);
                float groupLeft = bounds.right - groupWidth - 4f * u;
                float arrowWidth = Math.min(28f * u, groupWidth * 0.20f);
                RectF prev = new RectF(groupLeft, bounds.top + 4f * u, groupLeft + arrowWidth, bounds.bottom - 4f * u);
                RectF next = new RectF(bounds.right - 4f * u - arrowWidth, bounds.top + 4f * u,
                        bounds.right - 4f * u, bounds.bottom - 4f * u);
                float labelMax = groupLeft - labelX - 8f * u;
                drawFitText(c, label, labelX, bounds.top, bounds.height(), 12.5f, 9.5f, 500, BONE,
                        0.4f, u, labelMax);
                RectF value = new RectF(prev.right + 2f * u, bounds.top, next.left - 2f * u, bounds.bottom);
                drawCenteredFit(c, valueLabel(row), value, 12.5f, 9.5f, 600, BONE, 0.3f, u, 2f * u);
                drawCentered(c, "\u2039", prev, 22f, 500, RED_LITE, 0f, u, 0f);
                drawCentered(c, "\u203a", next, 22f, 500, RED_LITE, 0f, u, 0f);
                // the glyphs are 22px; give each one a finger-wide target either side
                float grab = 5f * u;
                rowPrev[action].set(prev.left - grab, bounds.top, prev.right + grab, bounds.bottom);
                rowNext[action].set(next.left - grab, bounds.top, next.right + grab, bounds.bottom);
            } else {
                drawLine(c, label, labelX, bounds.top, bounds.height(), 12.5f, 500, BONE, 0.4f, u);
                RectF run = new RectF(bounds.right - 84f * u, bounds.top, bounds.right - 10f * u, bounds.bottom);
                String verb = action == A_LAYOUT ? "EDIT  \u203a"
                        : action == A_DRIVER_INSTALL ? "ADD  \u203a"
                        : action == A_DRIVER_REMOVE ? "CLEAR  \u203a" : "RUN  \u203a";
                drawCentered(c, verb, run, 12.5f, 700, RED_HOT, 0.25f, u, 3f * u);
            }
        }

        // -------------------------------------------------------------- file panel and chips

        private void ensurePanelLayouts(float width, float u) {
            int textWidth = Math.max(1, Math.round(width - 16f * u - 14f * u - 38f * u));
            if (!panelDirty && panelTextWidth == textWidth && Math.abs(panelUnit - u) < 0.01f) return;
            primaryPathLayout = wrap(S.t(R.string.panel_path1), 13f, 700, BONE, 0.2f, u, textWidth, 2);
            primaryNoteLayout = wrap(S.t(R.string.panel_note1), 10.5f, 500, DIM, 0.6f, u, textWidth, 3);
            secondaryPathLayout = wrap(act.dataPath(), 12f, 700, BONE, 0.2f, u, textWidth, 3);
            secondaryNoteLayout = wrap(S.t(R.string.panel_note2), 10.5f, 500, DIM, 0.6f, u, textWidth, 3);
            panelTextWidth = textWidth;
            panelUnit = u;
            panelDirty = false;
        }

        private float entryHeight(StaticLayout pathLayout, StaticLayout noteLayout, float u) {
            return Math.max(31f * u, 11f * u + u + pathLayout.getHeight() + u + noteLayout.getHeight());
        }

        private float panelHeight(float u) {
            return 10f * u + 13f * u + 8f * u + entryHeight(primaryPathLayout, primaryNoteLayout, u)
                    + 8f * u + entryHeight(secondaryPathLayout, secondaryNoteLayout, u) + 14f * u;
        }

        private void drawPathEntry(Canvas c, float left, float top, float width, String number, String tag,
                                   StaticLayout pathLayout, StaticLayout noteLayout, float u) {
            float textX = left + 38f * u;
            drawLine(c, number, left, top, 31f * u, 26f, 700, withAlpha(Color.WHITE, 0.32f), 0f, u);
            drawLine(c, tag, textX, top, 11f * u, 9f, 500, RED_HOT, 2.4f, u);
            float pathY = top + 12f * u;
            drawStatic(c, pathLayout, textX, pathY);
            drawStatic(c, noteLayout, textX, pathY + pathLayout.getHeight() + u);
        }

        private void drawPathPanel(Canvas c, float left, float bottom, float width, float u, long now) {
            ensurePanelLayouts(width, u);
            float height = panelHeight(u);
            RectF bounds = tmp;
            bounds.set(left, bottom - height, left + width, bottom);
            fillPaint.setColor(0xC0050505);
            c.drawPath(cut(bounds, 12f * u), fillPaint);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(Math.max(1f, u));
            linePaint.setColor(withAlpha(Color.WHITE, 0.16f));
            c.drawPath(cut(bounds, 12f * u), linePaint);
            linePaint.setStyle(Paint.Style.FILL);
            float edgeAlpha = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(now / 1600.0 * Math.PI));
            fillPaint.setColor(withAlpha(RED_HOT, edgeAlpha));
            c.drawRect(left, bounds.top, left + 3f * u, bottom, fillPaint);

            float contentX = left + 16f * u;
            float contentWidth = width - 30f * u;
            float y = bounds.top + 10f * u;
            drawLine(c, S.t(R.string.panel_title), contentX, y, 13f * u, 10.5f, 500,
                    0xFFD5CFC6, 2.4f, u);
            y += 21f * u;
            drawPathEntry(c, contentX, y, contentWidth, "01", S.t(R.string.panel_rec),
                    primaryPathLayout, primaryNoteLayout, u);
            y += entryHeight(primaryPathLayout, primaryNoteLayout, u) + 8f * u;
            drawPathEntry(c, contentX, y, contentWidth, "02", S.t(R.string.panel_private),
                    secondaryPathLayout, secondaryNoteLayout, u);
        }

        private float chipsHeight(float width, float u) {
            float x = 0f, rows = 1f;
            for (String chip : CHIPS) {
                configure(text, 10.5f, 500, 0xFFCFC9C0, 0.8f, u);
                float item = text.measureText(chip) + 16f * u;
                if (x > 0f && x + item > width) {
                    rows++;
                    x = 0f;
                }
                x += item + 5f * u;
            }
            return rows * 18f * u + (rows - 1f) * 5f * u;
        }

        private void drawChips(Canvas c, float left, float top, float width, float u) {
            float x = left, y = top;
            for (String chip : CHIPS) {
                configure(text, 10.5f, 500, 0xFFCFC9C0, 0.8f, u);
                float itemWidth = text.measureText(chip) + 16f * u;
                if (x > left && x + itemWidth > left + width) {
                    x = left;
                    y += 23f * u;
                }
                RectF bounds = tmp;
                bounds.set(x, y, x + itemWidth, y + 18f * u);
                fillPaint.setStyle(Paint.Style.FILL);
                fillPaint.setColor(0x66000000);
                c.drawRect(bounds, fillPaint);
                linePaint.setStyle(Paint.Style.STROKE);
                linePaint.setStrokeWidth(Math.max(1f, u * 0.7f));
                linePaint.setColor(withAlpha(Color.WHITE, 0.20f));
                c.drawRect(bounds, linePaint);
                linePaint.setStyle(Paint.Style.FILL);
                drawCentered(c, chip, bounds, 10.5f, 500, 0xFFCFC9C0, 0.8f, u, 7f * u);
                x += itemWidth + 5f * u;
            }
        }

        // -------------------------------------------------------------- frame

        @Override protected void onDraw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(50f, Math.max(0f, now - lastFrame));
            lastFrame = now;
            float u = unit();
            activeCount = 0;
            for (int i = 0; i < A_COUNT; i++) { hit[i].setEmpty(); rowPrev[i].setEmpty(); rowNext[i].setEmpty(); }

            float left = 26f * u;
            float right = getWidth() - 26f * u;
            float top = 12f * u;
            float bottom = getHeight() - 14f * u;

            drawBackdrop(c, now);
            drawHeader(c, left, right, top, u, now);
            float hudY = top + 50f * u;
            drawHud(c, left, right, hudY, u, now);
            float contentTop = hudY + 10f * u;

            if (page == PAGE_SETTINGS) drawSettings(c, left, right, contentTop, bottom, u, now);
            else if (page == PAGE_IMPORT) drawImport(c, left, right, contentTop, bottom, u, now);
            else drawMain(c, left, right, contentTop, bottom, u, now);

            if (focusedAction == A_NONE && activeCount > 0 && page == PAGE_MAIN) {
                focusedAction = hit[A_PLAY].isEmpty() ? active[0] : A_PLAY;
            }

            if (isShown()) postInvalidateOnAnimation();
        }

        // -------------------------------------------------------------- input

        private int actionAt(float x, float y) {
            if (page == PAGE_SETTINGS) {
                // the back button sits in the header, above the scrolled list: it is hit in
                // screen coordinates, before the window gate rejects everything outside it
                RectF backRect = hit[A_BACK];
                if (backRect != null && backRect.width() > 0f && backRect.contains(x, y)) return A_BACK;
                if (y < settingsViewTop || y > settingsViewBottom) return A_NONE;
                y += settingsScroll;
            }
            for (int i = 0; i < activeCount; i++) {
                RectF r = hit[active[i]];
                if (r.contains(x, y)) return active[i];
            }
            return A_NONE;
        }

        /**
         * Which way a tap on a value row steps it. The ‹ glyph is backwards, the › glyph is
         * forwards, and a tap anywhere else on the row keeps doing what it always did: forwards.
         */
        boolean backwardsAt(int action, float x, float y) {
            if (action < 0 || action >= A_COUNT) return false;
            RectF back = rowPrev[action];
            return back != null && !back.isEmpty() && back.contains(x, y);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    int action = actionAt(e.getX(), e.getY());
                    pressedAction = action;
                    focusedAction = action;
                    scrollFromY = e.getY();
                    scrollFromValue = settingsScroll;
                    scrollDragging = false;
                    invalidate();
                    // always claim the gesture: a drag that starts on empty space has to scroll
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (page == PAGE_SETTINGS && settingsMaxScroll > 0.5f
                            && Math.abs(e.getY() - scrollFromY) > 6f * unit()) {
                        scrollDragging = true;
                        pressedAction = A_NONE;
                        float dy = e.getY() - scrollFromY;
                        settingsScroll = Math.max(0f, Math.min(settingsMaxScroll, scrollFromValue - dy));
                        invalidate();
                        return true;
                    }
                    if (!scrollDragging && pressedAction != A_NONE
                            && actionAt(e.getX(), e.getY()) != pressedAction) {
                        pressedAction = A_NONE;
                        invalidate();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (scrollDragging) {
                        scrollDragging = false;
                        pressedAction = A_NONE;
                        invalidate();
                        return true;
                    }
                    int action = pressedAction;
                    pressedAction = A_NONE;
                    invalidate();
                    if (action != A_NONE && actionAt(e.getX(), e.getY()) == action) {
                        activate(action, e.getX(), e.getY());
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_CANCEL:
                    pressedAction = A_NONE;
                    invalidate();
                    return false;
                default:
                    return super.onTouchEvent(e);
            }
        }

        @Override public boolean onKeyDown(int keyCode, KeyEvent e) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP: moveFocus(0f, -1f); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: moveFocus(0f, 1f); return true;
                case KeyEvent.KEYCODE_DPAD_LEFT: moveFocus(-1f, 0f); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: moveFocus(1f, 0f); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_SPACE:
                    if (e.getRepeatCount() == 0) performClick();
                    return true;
                default:
                    return super.onKeyDown(keyCode, e);
            }
        }

        private void moveFocus(float dx, float dy) {
            if (activeCount == 0) return;
            RectF current = focusedAction != A_NONE ? hit[focusedAction] : null;
            float cx = current != null && !current.isEmpty() ? current.centerX() : getWidth() / 2f;
            float cy = current != null && !current.isEmpty() ? current.centerY() : getHeight() / 2f;
            int best = A_NONE;
            float bestScore = Float.MAX_VALUE;
            for (int i = 0; i < activeCount; i++) {
                int action = active[i];
                if (action == focusedAction) continue;
                RectF r = hit[action];
                float ax = r.centerX() - cx, ay = r.centerY() - cy;
                float along = ax * dx + ay * dy;
                if (along <= 1f) continue;
                float across = Math.abs(ax * dy - ay * dx);
                float score = along + across * 2f;
                if (score < bestScore) {
                    bestScore = score;
                    best = action;
                }
            }
            if (best != A_NONE) {
                focusedAction = best;
                invalidate();
            }
        }

        @Override public boolean performClick() {
            super.performClick();
            if (focusedAction != A_NONE) {
                RectF r = hit[focusedAction];
                activate(focusedAction, r.centerX(), r.centerY());
            }
            return true;
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            if (isFocused()) {
                if (focusedAction == A_NONE && activeCount > 0) {
                    focusedAction = active[0];
                    invalidate();
                }
            }
        }
    }

    // ------------------------------------------------------------------ actions

    private void activate(int action, float x, float y) {
        if (action >= A_SET_BASE && action < A_SET_BASE + SETTING_KEYS.length) {
            int idx = action - A_SET_BASE;
            cycleSetting(idx, view.backwardsAt(action, x, y));
            return;
        }
        switch (action) {
            case A_PLAY:
                if (ready) act.play();
                break;
            case A_SETTINGS:
                showSettings();
                break;
            case A_MODS:
                act.openMods();
                break;
            case A_IMPORT:
                // the copy runs on its own thread; clearing the flag here only threw away the
                // progress bar and the CANCEL button while the import kept going
                showImport();
                break;
            case A_IMPORT2:
                showImport();
                break;
            case A_EXIT:
                act.quit();
                break;
            case A_BACK:
                back();
                break;
            case A_FOLDER:
                act.importFolder();
                break;
            case A_ZIP:
                act.importZip();
                break;
            case A_CANCEL:
                act.cancelImport();
                break;
            case A_CHECK:
                act.recheck();
                break;
            case A_JIT:
                act.clearJitCache();
                break;
            case A_COPYLOG:
                act.copyLog();
                break;
            case A_LAYOUT:
                act.editPadLayout();
                break;
            case A_DRIVER_INSTALL:
                act.installDriver();
                break;
            case A_DRIVER_REMOVE:
                // one tap used to delete every installed pack; the purge row next door asks twice
                confirmRemoveDrivers();
                break;
            default:
                break;
        }
    }

    private void confirmRemoveDrivers() {
        String[] ids = driverIdsCached();
        if (ids.length == 0) { act.removeDrivers(); return; }    // nothing to lose
        new android.app.AlertDialog.Builder(a)
                .setTitle(S.t(R.string.set_driver_remove))
                .setMessage(S.f(R.string.driver_remove_confirm, ids.length))
                .setPositiveButton(S.t(R.string.driver_remove_yes), (d, w) -> act.removeDrivers())
                .setNegativeButton(S.t(R.string.btn_cancel), null)
                .show();
    }

    private static float easeOut(float value) {
        float v = Math.max(0f, Math.min(1f, value));
        return 1f - (float) Math.pow(1f - v, 4);
    }
}
