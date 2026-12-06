package ch.plum.ac2recomp;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

/**
 * Invisible text target for the Android soft keyboard. The game reads text the Windows way
 * (WM_KEYDOWN + ToUnicode, e.g. the profile name on the first start), so every committed
 * character becomes a Windows key press (with Shift for capitals), Backspace and Enter included.
 * Presses are paced (one every ~80 ms, held ~40 ms): the game inserts one character per frame at
 * its cursor, so a burst within one frame came out reversed.
 */
final class TextSink extends View {
    interface Keys { void key(int vk, boolean down); }
    private final Keys keys;
    private final Handler h = new Handler(Looper.getMainLooper());
    private long next;                       // uptime when the next press may start
    static final long HOLD_MS = 40, GAP_MS = 80;

    TextSink(Context c, Keys keys) {
        super(c);
        this.keys = keys;
        setFocusable(true);
        setFocusableInTouchMode(true);
    }

    @Override public boolean onCheckIsTextEditor() { return true; }

    @Override public InputConnection onCreateInputConnection(EditorInfo out) {
        out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        out.imeOptions = EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN;
        return new BaseInputConnection(this, false) {
            @Override public boolean commitText(CharSequence text, int pos) {
                for (int i = 0; i < text.length(); i++) type(text.charAt(i));
                return true;
            }
            @Override public boolean deleteSurroundingText(int before, int after) {
                // "before" is backspace, "after" is forward delete. Treating (0,1) as a backspace
                // deleted the character to the left of a caret the player had moved to the right.
                if (before > 0) for (int i = 0; i < before; i++) tap(0x08);
                else if (after > 0) for (int i = 0; i < after; i++) tap(0x2E);
                else tap(0x08);          // an IME that reports neither still means one delete
                return true;
            }
            @Override public boolean performEditorAction(int action) { tap(0x0D); return true; }
            @Override public boolean sendKeyEvent(KeyEvent e) {
                if (e.getAction() != KeyEvent.ACTION_DOWN) return true;
                if (e.getKeyCode() == KeyEvent.KEYCODE_DEL) tap(0x08);
                else if (e.getKeyCode() == KeyEvent.KEYCODE_ENTER) tap(0x0D);
                else if (e.getUnicodeChar() != 0) type((char) e.getUnicodeChar());
                return true;
            }
        };
    }

    private void at(long t, int vk, boolean down) { h.postAtTime(() -> keys.key(vk, down), t); }
    private void press(int vk, boolean shift) {
        long t = Math.max(SystemClock.uptimeMillis(), next);
        if (shift) at(t, 0x10, true);
        at(t + 5, vk, true);
        at(t + 5 + HOLD_MS, vk, false);
        if (shift) at(t + 10 + HOLD_MS, 0x10, false);
        next = t + GAP_MS;
    }
    private void tap(int vk) { press(vk, false); }

    /**
     * One character to a Windows key press. The game reads VK + ToUnicode, so a character that has
     * no key produces nothing: accented letters would need a dead-key state we cannot set from
     * here, and are logged instead of being dropped in silence. Everything printable on a US
     * layout maps.
     */
    private void type(char ch) {
        int vk = 0; boolean shift = false;
        if (ch >= 'a' && ch <= 'z') vk = 'A' + (ch - 'a');
        else if (ch >= 'A' && ch <= 'Z') { vk = ch; shift = true; }
        else if (ch >= '0' && ch <= '9') vk = ch;
        else {
            switch (ch) {
                case ' ':  vk = 0x20; break;
                case '-':  vk = 0xBD; break;
                case '_':  vk = 0xBD; shift = true; break;
                case '=':  vk = 0xBB; break;
                case '+':  vk = 0xBB; shift = true; break;
                case '.':  vk = 0xBE; break;
                case ',':  vk = 0xBC; break;
                case '<':  vk = 0xBC; shift = true; break;
                case '!':  vk = '1'; shift = true; break;
                case '?':  vk = 0xBF; shift = true; break;
                case '/':  vk = 0xBF; break;
                case ';':  vk = 0xBA; break;
                case ':':  vk = 0xBA; shift = true; break;
                case '\'': vk = 0xDE; break;
                case '"':  vk = 0xDE; shift = true; break;
                case '@':  vk = '2'; shift = true; break;
                case '#':  vk = '3'; shift = true; break;
                case '(':  vk = '9'; shift = true; break;
                case ')':  vk = '0'; shift = true; break;
                default:   break;
            }
        }
        if (vk == 0) {
            Log.d("TextSink", "no key for U+" + String.format("%04X", (int) ch) + ", dropped");
            return;
        }
        press(vk, shift);
    }

    void toggle() {
        InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return;
        if (isFocused() && imm.isActive(this)) { imm.hideSoftInputFromWindow(getWindowToken(), 0); clearFocus(); }
        else { requestFocus(); imm.showSoftInput(this, InputMethodManager.SHOW_FORCED); }
    }
}
