package br.neimar.centraldex;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

/**
 * Every screen of the app: full screen, and a game controller works like a TV remote.
 *   A / Start = select, B = back, X / Y = options of the selected item,
 *   L1 / R1 = previous / next section.
 * The d-pad and left stick are turned into arrow keys by Android itself (when a
 * controller sends them as axes, which is common): motion events are left alone so
 * that conversion happens, and the arrows then move the selection as usual.
 * Keyboard arrows, Enter and Esc, and the mouse, work as usual.
 */
public abstract class BaseActivity extends Activity {

    /**
     * On a big screen (DeX on a TV is 1920x1080 "dp", so everything would come out
     * tiny) the app is zoomed until the short side is about 600dp, the size it was
     * laid out for. The phone is left as it is.
     */
    @Override
    protected void attachBaseContext(Context base) {
        Configuration cur = base.getResources().getConfiguration();
        int small = cur.smallestScreenWidthDp;
        if (small > 640 && cur.densityDpi > 0) {
            Configuration o = new Configuration();
            o.densityDpi = cur.densityDpi * small / 600;
            o.fontScale = cur.fontScale;
            super.attachBaseContext(base);
            applyOverrideConfiguration(o);
            return;
        }
        super.attachBaseContext(base);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setBackgroundColor(Ui.BG);
    }

    /**
     * Full screen from the moment it shows, not only once clicked: opened by itself on
     * DeX the window has no focus yet, and DeX keeps its bars until asked again.
     */
    @Override
    protected void onResume() {
        super.onResume();
        final View d = getWindow().getDecorView();
        Ui.hideBars(getWindow());
        d.post(() -> Ui.hideBars(getWindow()));
        d.postDelayed(() -> Ui.hideBars(getWindow()), 400);
        d.postDelayed(() -> Ui.hideBars(getWindow()), 1200);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) Ui.hideBars(getWindow());
    }

    /** X / Y (or the Menu key): options for the selected item. */
    protected void onOptions(View focused) { }

    /** L1 / R1: -1 = previous section, +1 = next. */
    protected void onShoulder(int dir) { }

    /** The last button the app received, for the check in Settings. */
    static String sLastKey = "";

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode(), to = k;
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            sLastKey = KeyEvent.keyCodeToString(k).replace("KEYCODE_", "")
                    + (e.getDevice() != null ? "  (" + e.getDevice().getName() + ")" : "");
            onKeySeen();
        }
        int dir = arrowDirection(k);
        if (dir != 0) {
            // Move the selection here, the same way for controller, keyboard and remote,
            // instead of relying on the system's own navigation (which did not move it).
            if (e.getAction() == KeyEvent.ACTION_DOWN) moveFocus(dir);
            return true;
        }
        switch (k) {
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_START:
                to = KeyEvent.KEYCODE_DPAD_CENTER;
                break;
            case KeyEvent.KEYCODE_BUTTON_B:
                to = KeyEvent.KEYCODE_BACK;
                break;
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_MENU:
                if (e.getAction() == KeyEvent.ACTION_UP)
                    onOptions(getCurrentFocus());
                return true;
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0)
                    onShoulder(k == KeyEvent.KEYCODE_BUTTON_L1 || k == KeyEvent.KEYCODE_PAGE_UP ? -1 : 1);
                return true;
        }
        if (to != k) {
            e = new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), to, e.getRepeatCount(),
                    e.getMetaState(), e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource());
        }
        return super.dispatchKeyEvent(e);
    }

    /** The item the first arrow press selects, when nothing is selected yet. */
    protected View defaultTarget() { return null; }

    /** Called when a button is pressed (Settings shows it). */
    protected void onKeySeen() { }

    private static int arrowDirection(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: return View.FOCUS_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return View.FOCUS_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return View.FOCUS_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return View.FOCUS_RIGHT;
            default: return 0;
        }
    }

    /** Selects the next item in that direction (or the first item, if nothing is selected). */
    private void moveFocus(int dir) {
        View cur = getCurrentFocus();
        if (cur == null || cur.isInTouchMode()) {
            // Coming from touch or mouse: just show the selection where it is (or on the first item).
            View start = cur != null ? cur : defaultTarget();
            if (start == null) start = firstTarget(getWindow().getDecorView());
            if (start != null) start.requestFocusFromTouch();
            return;
        }
        View next = cur.focusSearch(dir);
        if (next != null) next.requestFocus(dir);
    }

    private static View firstTarget(View v) {
        if (v.isFocusable() && v.isShown()) return v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View f = firstTarget(g.getChildAt(i));
                if (f != null) return f;
            }
        }
        return null;
    }
}
