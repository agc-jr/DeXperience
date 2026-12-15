package br.neimar.centraldex;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * The mouse pointer while the helper holds the mouse (Android's own pointer is gone
 * then). A small window over the game that lets every touch through; the arrow's tip
 * is the window's top-left corner, which is where the finger lands.
 */
final class MouseCursor {
    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static WindowManager sWm;
    private static View sView;
    private static WindowManager.LayoutParams sLp;
    private static volatile int sX, sY;
    private static volatile boolean sPending;

    private MouseCursor() { }

    static void show(final Context c, final int displayId) {
        sMain.post(() -> {
            hideNow();
            if (!android.provider.Settings.canDrawOverlays(c)) return;
            Context ctx = c;
            Display d = ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(displayId);
            if (d == null) return;
            if (Build.VERSION.SDK_INT >= 30)
                ctx = c.createDisplayContext(d).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            else if (displayId != Display.DEFAULT_DISPLAY)
                ctx = c.createDisplayContext(d);
            float density = ctx.getResources().getDisplayMetrics().density;
            int size = Math.round(22 * density);
            sView = new Arrow(ctx);
            sLp = new WindowManager.LayoutParams(size, Math.round(size * 1.4f),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            sLp.gravity = Gravity.TOP | Gravity.LEFT;
            // At most 80% opaque, or Android blocks touches that land under it.
            sLp.alpha = 0.8f;
            if (Build.VERSION.SDK_INT >= 28)
                sLp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            Point p = center(d);
            sLp.x = p.x;
            sLp.y = p.y;
            sWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            try {
                sWm.addView(sView, sLp);
            } catch (RuntimeException e) {
                sView = null;
            }
        });
    }

    private static final class Point { int x, y; }

    private static Point center(Display d) {
        android.graphics.Point s = new android.graphics.Point();
        d.getRealSize(s);
        Point p = new Point();
        p.x = s.x / 2;
        p.y = s.y / 2;
        return p;
    }

    /** From the helper's thread: coalesced, so a fast mouse doesn't flood the screen. */
    static void moveTo(int x, int y) {
        sX = x;
        sY = y;
        if (sPending) return;
        sPending = true;
        sMain.post(() -> {
            sPending = false;
            if (sView == null) return;
            sLp.x = sX;
            sLp.y = sY;
            try { sWm.updateViewLayout(sView, sLp); } catch (RuntimeException ignored) { }
        });
    }

    static void hide() {
        sMain.post(MouseCursor::hideNow);
    }

    private static void hideNow() {
        if (sView != null) {
            try { sWm.removeView(sView); } catch (RuntimeException ignored) { }
            sView = null;
        }
    }

    /** A classic arrow, white with a dark outline. */
    private static final class Arrow extends View {
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG), mLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();

        Arrow(Context c) {
            super(c);
            mFill.setColor(Color.WHITE);
            mLine.setColor(0xff101010);
            mLine.setStyle(Paint.Style.STROKE);
            mLine.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), s = 1.5f;
            mLine.setStrokeWidth(Math.max(2f, w / 12f));
            mPath.reset();
            mPath.moveTo(s, s);
            mPath.lineTo(s, h * 0.78f);
            mPath.lineTo(w * 0.28f, h * 0.60f);
            mPath.lineTo(w * 0.46f, h - s);
            mPath.lineTo(w * 0.62f, h * 0.92f);
            mPath.lineTo(w * 0.44f, h * 0.55f);
            mPath.lineTo(w - s, h * 0.55f);
            mPath.close();
            c.drawPath(mPath, mFill);
            c.drawPath(mPath, mLine);
        }
    }
}
