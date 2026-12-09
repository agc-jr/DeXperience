package br.neimar.centraldex;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small helpers for the look shared by every screen: dark, big, easy to aim at from a sofa. */
final class Ui {
    static final int BG = 0xff0b1016;
    static final int CARD = 0xff18212b;
    static final int CARD_FOCUS = 0xff22364a;
    static final int ACCENT = 0xff4fc3f7;
    static final int TEXT_DIM = 0xff9fb0c0;

    private Ui() { }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private static GradientDrawable round(Context c, int color, int stroke, int strokeColor, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        if (stroke > 0) g.setStroke(dp(c, stroke), strokeColor);
        return g;
    }

    /** Background that lights up when the view has focus (controller, keyboard) or is pressed. */
    static StateListDrawable focusBg(Context c, float radius) {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable on = round(c, CARD_FOCUS, 3, ACCENT, radius);
        s.addState(new int[] { android.R.attr.state_focused }, on);
        s.addState(new int[] { android.R.attr.state_pressed }, on);
        s.addState(new int[] { }, round(c, CARD, 1, 0xff2a3846, radius));
        return s;
    }

    /**
     * Makes a view a target for every kind of input: focusable for the controller and
     * keyboard, grows a little when focused, and takes the focus when the mouse passes
     * over it (Samsung DeX), so there is always one clear "selected" thing.
     */
    static void makeTarget(final View v, float radius) {
        v.setFocusable(true);
        v.setFocusableInTouchMode(false);
        v.setClickable(true);
        v.setBackground(focusBg(v.getContext(), radius));
        v.setOnFocusChangeListener((view, has) -> {
            view.animate().scaleX(has ? 1.06f : 1f).scaleY(has ? 1.06f : 1f).setDuration(120).start();
            view.setElevation(has ? dp(view.getContext(), 8) : 0);
        });
        v.setOnHoverListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_HOVER_ENTER) view.requestFocus();
            return false;
        });
    }

    /** A big card: emoji on top, title, and a line of explanation. */
    static LinearLayout card(Context c, String emoji, String title, String sub, View.OnClickListener l) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        int p = dp(c, 16);
        v.setPadding(p, p, p, p);
        TextView e = text(c, emoji, 54, Color.WHITE, false);
        e.setGravity(Gravity.CENTER);
        v.addView(e);
        TextView t = text(c, title, 22, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(c, 8), 0, dp(c, 4));
        v.addView(t);
        TextView s = text(c, sub, 14, TEXT_DIM, false);
        s.setGravity(Gravity.CENTER);
        v.addView(s);
        makeTarget(v, 22);
        v.setOnClickListener(l);
        return v;
    }

    /** A rounded button with a label (pill). */
    static TextView pill(Context c, String label, View.OnClickListener l) {
        TextView t = text(c, label, 16, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        makeTarget(t, 24);
        t.setOnClickListener(l);
        return t;
    }

    /** Full screen: the system bars come back only with a swipe. */
    @SuppressWarnings("deprecation")
    static void hideBars(Window w) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
