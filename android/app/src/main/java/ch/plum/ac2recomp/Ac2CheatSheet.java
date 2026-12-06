package ch.plum.ac2recomp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.List;

/**
 * The cheat sheet, drawn in the pad's own material: translucent near-black slabs with one light
 * rim, AC2's red ramp for anything that is on, condensed tracked capitals.
 *
 * <p>Rows are the engine's list itself, so a preset added in {@link Ac2Cheats} appears here with no
 * further work. Tap a row to arm or step its scan, hold it to log the neighbourhood of what it
 * holds. Nothing here touches memory: the engine owns that, on its own thread.
 */
final class Ac2CheatSheet extends View {
    private static final int TEXT       = 0xFFF4F1EC;
    private static final int TEXT_DIM   = 0xFF8E8A85;
    private static final int RED_DEEP   = 0xFF5F2019;
    private static final int RED_MID    = 0xFF8A2D23;
    private static final int RED_BRIGHT = 0xFFBE443C;
    private static final int GREEN      = 0xFF9BD48A;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final Typeface cond = Typeface.create("sans-serif-condensed", Typeface.NORMAL);

    private final Ac2Cheats cheats;
    private final Runnable onClose;
    private float s = 1f;

    private final RectF closeRect = new RectF();
    private Ac2Cheats.Cheat pressed;
    private float downX, downY;
    private long downAt;

    Ac2CheatSheet(Context ctx, Ac2Cheats cheats, Runnable onClose) {
        super(ctx);
        this.cheats = cheats;
        this.onClose = onClose;
        setWillNotDraw(false);
        fill.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        text.setTypeface(cond);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = y; downAt = SystemClock.uptimeMillis();
                if (closeRect.contains(x, y)) { pressed = null; return true; }
                pressed = rowAt(x, y);
                // The sheet is modal over a live game: a DOWN that misses every row still has to
                // be swallowed here, or the pad under it gets the tap and Ezio moves.
                return true;
            case MotionEvent.ACTION_UP: {
                boolean still = Math.abs(x - downX) < 24f * s && Math.abs(y - downY) < 24f * s;
                long held = SystemClock.uptimeMillis() - downAt;
                if (closeRect.contains(x, y) && held < 600 && still) { onClose.run(); return true; }
                Ac2Cheats.Cheat under = rowAt(x, y);
                if (pressed != null && under == pressed) {
                    if (held >= 600 && still) {
                        cheats.dump(pressed);
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    } else if (still) {
                        cheats.tap(pressed);
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    }
                    invalidate();
                }
                pressed = null;
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = null;
                return true;
        }
        return true;
    }

    private Ac2Cheats.Cheat rowAt(float x, float y) {
        float top = cardTop();
        List<Ac2Cheats.Cheat> list = cheats.cheats();
        for (int i = 0; i < list.size(); i++) {
            r.set(cardLeft(), rowY(top, i), cardRight(), rowY(top, i) + rowH());
            if (r.contains(x, y)) return list.get(i);
        }
        return null;
    }

    private float cardLeft()  { return 560f * s; }
    private float cardRight() { return Math.min(getWidth(), 2152f * s); }
    private float cardTop()   { return 190f * s; }
    private float headerH()   { return 132f * s; }
    private float rowH()      { return 118f * s; }
    private float rowGap()    { return 12f * s; }
    private float footerH()   { return 132f * s; }

    private float rowY(float top, int i) { return top + headerH() + 28f * s + i * (rowH() + rowGap()); }

    private float cardBottom() {
        int n = cheats.cheats().size();
        return cardTop() + headerH() + 28f * s + n * (rowH() + rowGap()) + footerH();
    }

    private Path chamfer(Path p, float x0, float y0, float x1, float y1, float cut) {
        p.reset();
        p.moveTo(x0 + cut, y0);
        p.lineTo(x1, y0);
        p.lineTo(x1, y1 - cut);
        p.lineTo(x1 - cut, y1);
        p.lineTo(x0, y1);
        p.lineTo(x0, y0 + cut);
        p.close();
        return p;
    }

    @Override protected void onDraw(Canvas c) {
        s = getWidth() / 2712f;
        if (s <= 0f) return;

        fill.setShader(null);
        fill.setColor(0xC4060505);
        c.drawRect(0f, 0f, getWidth(), getHeight(), fill);

        float l = cardLeft(), t = cardTop(), rr = cardRight(), b = cardBottom();
        float cut = 22f * s;

        chamfer(path, l, t, rr, b, cut);
        fill.setColor(0xF00D0B0B);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(2.2f, 2.6f * s));
        line.setColor(0xD9000000);
        c.drawPath(path, line);
        chamfer(path, l + 2.4f * s, t + 2.4f * s, rr - 2.4f * s, b - 2.4f * s, cut);
        line.setStrokeWidth(Math.max(1.1f, 1.4f * s));
        line.setColor(0x9EF2EEE7);
        c.drawPath(path, line);

        float hb = t + headerH();
        for (int i = 2; i >= 0; i--) {
            float ox = -(52f - i * 21f) * s, oy = -(6f - i * 7f) * s;
            chamfer(path, l + ox, t + oy, rr + ox, hb + oy, cut);
            fill.setShader(new LinearGradient(0f, t + oy, 0f, hb + oy,
                    new int[]{0x4D8E1B12, 0x4DA81E12}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawPath(path, fill);
            fill.setShader(null);
            line.setStrokeWidth(Math.max(1f, 1.2f * s));
            line.setColor(0x73C0301E);
            c.drawPath(path, line);
        }
        chamfer(path, l, t, rr, hb, cut);
        fill.setShader(new LinearGradient(0f, t, 0f, hb,
                new int[]{RED_BRIGHT, RED_MID, RED_DEEP}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(path, fill);
        fill.setShader(null);
        line.setStrokeWidth(Math.max(2.0f, 2.4f * s));
        line.setColor(0xB3000000);
        c.drawPath(path, line);

        text.setTypeface(cond);
        text.setTextSize(58f * s);
        text.setColor(0xFFFFFFFF);
        drawTracked(c, "CHEATS", l + 54f * s, t + headerH() * 0.66f, 7f * s);

        String signal = cheats.hasMemory()
                ? String.format(java.util.Locale.US, "MEMORY READY \u00b7 IMAGE %06X", cheats.imageBase())
                : "WAITING FOR GAME";
        text.setTextSize(26f * s);
        text.setColor(cheats.hasMemory() ? GREEN : TEXT_DIM);
        drawTracked(c, signal, l + 56f * s, t + headerH() * 0.93f, 2.4f * s);

        List<Ac2Cheats.Cheat> list = cheats.cheats();
        for (int i = 0; i < list.size(); i++) drawRow(c, list.get(i), rowY(t, i), l, rr);

        drawFooter(c, l, t, rr);
    }

    private void drawRow(Canvas c, Ac2Cheats.Cheat ch, float y, float l, float rr) {
        float h = rowH();
        float x0 = l + 32f * s, x1 = rr - 32f * s;
        float cut = 14f * s;
        boolean spot = ch.action != Ac2Cheats.ACT_TOGGLE;

        chamfer(path, x0, y, x1, y + h, cut);
        fill.setColor(ch.on ? 0x66000000 : 0x38141212);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(1.2f, 1.4f * s));
        line.setColor(ch.on ? 0x73C0301E : 0x66F4F1EC);
        c.drawPath(path, line);

        float mx = x0 + 54f * s, my = y + h * 0.5f, mr = 22f * s;
        path.reset();
        path.moveTo(mx, my - mr);
        path.lineTo(mx + mr, my);
        path.lineTo(mx, my + mr);
        path.lineTo(mx - mr, my);
        path.close();
        if (ch.on) {
            fill.setShader(new LinearGradient(0f, my - mr, 0f, my + mr,
                    new int[]{RED_BRIGHT, RED_MID}, null, Shader.TileMode.CLAMP));
            c.drawPath(path, fill);
            fill.setShader(null);
        } else {
            line.setStrokeWidth(Math.max(1.4f, 1.8f * s));
            line.setColor(0x8CF4F1EC);
            c.drawPath(path, line);
        }

        text.setColor(ch.on ? TEXT : 0xCCF4F1EC);
        text.setTextSize(40f * s);
        drawTracked(c, ch.label, mx + 46f * s, y + h * 0.44f, 2.6f * s);

        text.setTextSize(24f * s);
        text.setColor(TEXT_DIM);
        drawTracked(c, ch.note, mx + 46f * s, y + h * 0.76f, 1.6f * s);

        String value;
        int vcol;
        if (spot) {
            value = ch.status.isEmpty() ? (cheats.hasSpot() ? "MARKED" : "\u2014") : ch.status;
            vcol = ch.status.isEmpty() ? TEXT_DIM : GREEN;
        } else if (!cheats.hasMemory()) {
            value = "WAITING"; vcol = TEXT_DIM;
        } else if (ch.abs == 0) {
            value = ch.status.isEmpty() ? "UNBOUND" : ch.status;
            vcol = 0xFFE0A94A;
        } else if (ch.failed) {
            value = "NO SIGNAL"; vcol = 0xFFC4776A;
        } else if (ch.live == Ac2Mem.FAIL) {
            value = "\u2014"; vcol = TEXT_DIM;
        } else {
            value = Long.toString(ch.live); vcol = ch.on ? GREEN : TEXT;
        }

        text.setTextSize(34f * s);
        text.setColor(vcol);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(value, x1 - 30f * s, y + h * 0.52f + 12f * s, text);
        text.setTextAlign(Paint.Align.LEFT);

        if (!spot && ch.abs != 0 && ch.on) {
            text.setTextSize(20f * s);
            text.setColor(TEXT_DIM);
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText(String.format("%08X", ch.abs), x1 - 30f * s, y + h * 0.83f, text);
            text.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawFooter(Canvas c, float l, float t, float rr) {
        float y = cardBottom() - footerH() + 26f * s;
        text.setTextSize(23f * s);
        text.setColor(TEXT_DIM);
        drawTracked(c, "TAP TO ARM \u00b7 HOLD THE ROW TO LOG IT", l + 56f * s, y + 34f * s, 1.6f * s);

        float w = 230f * s, h = 78f * s;
        closeRect.set(rr - 56f * s - w, y, rr - 56f * s, y + h);
        path.reset();
        chamfer(path, closeRect.left, closeRect.top, closeRect.right, closeRect.bottom, 14f * s);
        fill.setColor(0xA8141212);
        c.drawPath(path, fill);
        line.setStrokeWidth(Math.max(1.6f, 2.0f * s));
        line.setColor(0x9EF2EEE7);
        c.drawPath(path, line);
        text.setColor(TEXT);
        text.setTextSize(32f * s);
        text.setTextAlign(Paint.Align.CENTER);
        drawTracked(c, "CLOSE", closeRect.centerX(), closeRect.centerY() + 11f * s, 3f * s);
        text.setTextAlign(Paint.Align.LEFT);
    }

    private void drawTracked(Canvas c, String v, float x, float baseline, float track) {
        float at = x;
        for (int i = 0; i < v.length(); i++) {
            String ch = v.substring(i, i + 1);
            c.drawText(ch, at, baseline, text);
            at += text.measureText(ch) + track;
        }
    }
}
