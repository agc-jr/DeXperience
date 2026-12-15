package br.neimar.centraldex;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Controle na tela": the phone's screen becomes a controller while the game is on the TV
 * (wireless DeX). Four layouts, switched with the "Layout" button:
 *   Clássico  - D-pad, ABXY, shoulders, Select/Start/Home
 *   Analógico - two sticks, a small D-pad, ABXY, shoulders
 *   Mouse     - a touchpad, click buttons and a scroll strip
 *   Teclado   - a keyboard
 *
 * It is an overlay window that never takes the focus: touching the phone must not move the
 * keyboard focus to the phone, or the buttons would go to the phone instead of the game.
 * The buttons reach the game through the helper as real (virtual) USB devices: a gamepad,
 * and a mouse + keyboard only while one of those layouts is on (a keyboard plugged in hides
 * the phone's own on-screen keyboard).
 *
 * Closing it during a game leaves a small floating button on the phone to bring it back.
 */
final class VirtualPad {
    // Plain HID gamepad: 15 buttons, sticks X/Y Z/Rz, triggers Brake/Accelerator, hat.
    private static final int[] DESCRIPTOR = {
            0x05, 0x01, 0x09, 0x05, 0xA1, 0x01,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x0F,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x0F, 0x81, 0x02,
            0x75, 0x01, 0x95, 0x01, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,
            0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02,
            0x05, 0x02, 0x09, 0xC5, 0x09, 0xC4,
            0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02,
            0x05, 0x01, 0x09, 0x39,
            0x15, 0x00, 0x25, 0x07, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
            0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
            0x65, 0x00, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,
            0xC0 };
    // Keyboard (report 1: modifiers, reserved, 6 keys) and mouse (report 2: buttons, x, y, wheel).
    private static final int[] KBM_DESCRIPTOR = {
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
            0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
            0xC0,
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, 0x02, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x05, 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0 };
    // Button numbers as Linux maps a gamepad: 1 A, 2 B, 4 X, 5 Y, 7 L1, 8 R1, 9 L2, 10 R2,
    // 11 Select, 12 Start, 13 Home, 14 L3, 15 R3.
    private static final int BA = 1, BB = 2, BX = 4, BY = 5, L1 = 7, R1 = 8, L2 = 9, R2 = 10,
            SELECT = 11, START = 12, HOME = 13;

    static final int CLASSIC = 0, STICKS = 1, MOUSE = 2, KEYS = 3;
    private static final String[] NAMES = { "Clássico", "Analógico", "Mouse", "Teclado" };
    private static final String PREF = "pad_layout";

    private static View sView, sBubble;
    private static WindowManager sWm;
    private static final ExecutorService sNet = Executors.newSingleThreadExecutor();

    private VirtualPad() { }

    static boolean showing() { return sView != null; }

    static void toggle(Context c) {
        if (showing()) hide(); else show(c);
    }

    /** A context for overlay windows on the phone's own screen. */
    private static Context phone(Context app) {
        Display phone = ((DisplayManager) app.getSystemService(Context.DISPLAY_SERVICE))
                .getDisplay(Display.DEFAULT_DISPLAY);
        return app.createDisplayContext(phone)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
    }

    static void show(Context ctx) {
        if (sView != null) return;
        final Context app = ctx.getApplicationContext();
        if (!android.provider.Settings.canDrawOverlays(app)) {
            Toast.makeText(app, "Controle na tela: permita \"Sobrepor a outros apps\" nas Configurações",
                    Toast.LENGTH_LONG).show();
            return;
        }
        bubbleOff();
        Context pc = phone(app);
        sWm = pc.getSystemService(WindowManager.class);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE            // the focus stays with the game
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        lp.setTitle("DeXperience controle na tela");
        int mode = Prefs.get(app).getInt(PREF, CLASSIC);
        PadView v = new PadView(pc, app, mode);
        try {
            sWm.addView(v, lp);
            sView = v;
        } catch (RuntimeException e) {
            Prefs.log(app, "controle na tela: " + e.getMessage());
            return;
        }
        sNet.execute(() -> {
            if (!HelperLink.sendConnected(app, "HID ON 1209 0ded 100 " + hex(DESCRIPTOR) + " DeXperience Controle na tela")) {
                v.post(() -> Toast.makeText(app,
                        "Controle na tela: o ajudante não está ligado (veja Configurações)", Toast.LENGTH_LONG).show());
                return;
            }
            if (mode >= MOUSE) kbm(true);
        });
    }

    static void hide() {
        if (sView == null) return;
        try { sWm.removeView(sView); } catch (RuntimeException ignored) { }
        sView = null;
        sNet.execute(() -> HelperLink.send("HID OFF"));   // takes the mouse and keyboard too
    }

    /** ✕ Fechar: during a game, leave the floating button to come back. */
    private static void closedByUser(Context app) {
        hide();
        if (GameSession.screenPadActive() || Dex.isWireless(app)) bubbleOn(app);
    }

    private static void kbm(boolean on) {
        HelperLink.send(on ? "HIDB ON 1209 0dee 100 " + hex(KBM_DESCRIPTOR) + " DeXperience Mouse e teclado"
                : "HIDB OFF");
    }

    private static String hex(int[] d) {
        StringBuilder s = new StringBuilder();
        for (int b : d) s.append(String.format("%02x", b));
        return s.toString();
    }

    private static void send(String cmd, byte[] r) {
        StringBuilder s = new StringBuilder(cmd).append(' ');
        for (byte b : r) s.append(String.format("%02x", b & 0xff));
        final String line = s.toString();
        sNet.execute(() -> HelperLink.send(line));
    }

    // ---- the floating button that brings the controller back ----

    static void bubbleOn(Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (sBubble != null || sView != null || !android.provider.Settings.canDrawOverlays(app)) return;
        Context pc = phone(app);
        final WindowManager wm = pc.getSystemService(WindowManager.class);
        float d = pc.getResources().getDisplayMetrics().density;
        TextView t = new TextView(pc);
        t.setText("🎮");
        t.setTextSize(26);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xE0202630);
        bg.setStroke((int) (2 * d), 0xFF4E8DF2);
        t.setBackground(bg);
        int size = (int) (64 * d);
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.x = Prefs.get(app).getInt("bubble_x", (int) (16 * d));
        lp.y = Prefs.get(app).getInt("bubble_y", (int) (120 * d));
        lp.setTitle("DeXperience voltar ao controle");
        final int slop = (int) (10 * d);
        t.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; long t0; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); ox = lp.x; oy = lp.y;
                        t0 = e.getEventTime(); moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                        if (moved) {
                            lp.x = ox + (int) dx; lp.y = oy + (int) dy;
                            try { wm.updateViewLayout(v, lp); } catch (RuntimeException ignored) { }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            Prefs.get(app).edit().putInt("bubble_x", lp.x).putInt("bubble_y", lp.y).apply();
                        } else if (e.getEventTime() - t0 > 700) {
                            bubbleOff();       // long press: away with it
                            Toast.makeText(app, "Controle na tela: abra de novo pelo DeXperience",
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            show(app);
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
        try {
            wm.addView(t, lp);
            sBubble = t;
            sBubbleWm = wm;
        } catch (RuntimeException e) {
            Prefs.log(app, "botão do controle: " + e.getMessage());
        }
    }

    private static WindowManager sBubbleWm;

    static void bubbleOff() {
        if (sBubble == null) return;
        try { sBubbleWm.removeView(sBubble); } catch (RuntimeException ignored) { }
        sBubble = null;
    }

    // ---- the controller ----

    private static final int K_PAD = 0, K_CLOSE = 1, K_LAYOUT = 2, K_MOUSE = 3, K_KEY = 4, K_MOD = 5, K_GOTO = 6;
    private static final int GREY = 0xFF7A7F87, DARK = 0xFF5A5F67, BAR = 0xFF3A3F47, KEY = 0xFF2C3038;

    /** One button on the screen. */
    private static final class Btn {
        final int kind, id, color;
        final String label;
        final boolean round;
        final RectF r = new RectF();
        Btn(int kind, int id, String label, int color, boolean round) {
            this.kind = kind; this.id = id; this.label = label; this.color = color; this.round = round;
        }
    }

    /** A thumbstick: where it is, and the finger holding it. */
    private static final class Stick {
        float cx, cy, r, x, y;
        int pid = -1;
        boolean on;
    }

    private static final class PadView extends View {
        private final Context mApp;
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG), mText = new Paint(Paint.ANTI_ALIAS_FLAG),
                mLine = new Paint(Paint.ANTI_ALIAS_FLAG), mHint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Btn> mBtns = new ArrayList<>();
        private int mMode, mW, mH;
        private float mU;
        // gamepad
        private boolean mDpad;
        private float mPadX, mPadY, mPadR;
        private final Stick mLeft = new Stick(), mRight = new Stick();
        private int mButtons, mHat = 8;
        // mouse
        private final RectF mTouchpad = new RectF(), mScroll = new RectF();
        private int mTpPid = -1, mScPid = -1, mMouseBtns;
        private float mTpX, mTpY, mTpSX, mTpSY, mAccX, mAccY, mScY;
        private long mTpT;
        private boolean mTpMoved;
        // keyboard
        private int[] mKeys = new int[0];
        private int mMods, mSticky;

        PadView(Context c, Context app, int mode) {
            super(c);
            mApp = app;
            mMode = mode;
            setBackgroundColor(0xFF101216);
            mText.setColor(Color.WHITE);
            mText.setTextAlign(Paint.Align.CENTER);
            mText.setFakeBoldText(true);
            mHint.setColor(0x88FFFFFF);
            mHint.setTextAlign(Paint.Align.CENTER);
            mLine.setStyle(Paint.Style.STROKE);
            mLine.setColor(0x55FFFFFF);
            setHapticFeedbackEnabled(true);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            mW = w;
            mH = h;
            layout();
        }

        private void setMode(int m) {
            releaseAll();
            boolean wasKbm = mMode >= MOUSE, isKbm = m >= MOUSE;
            mMode = m;
            Prefs.get(mApp).edit().putInt(PREF, m).apply();
            if (wasKbm != isKbm) sNet.execute(() -> kbm(isKbm));
            layout();
            invalidate();
            Toast.makeText(mApp, "Controle na tela: " + NAMES[m], Toast.LENGTH_SHORT).show();
        }

        private Btn add(int kind, int id, String label, int color, boolean round) {
            Btn b = new Btn(kind, id, label, color, round);
            mBtns.add(b);
            return b;
        }

        private void circle(Btn b, float cx, float cy, float r) { b.r.set(cx - r, cy - r, cx + r, cy + r); }

        private void rect(Btn b, float x, float y, float w, float h) { b.r.set(x, y, x + w, y + h); }

        private void layout() {
            int w = mW, h = mH;
            if (w == 0) return;
            float u = Math.min(w / 2f, h) / 10f;                 // layout unit
            mU = u;
            mBtns.clear();
            mLeft.r = 0;
            mRight.r = 0;
            mDpad = false;
            mTouchpad.setEmpty();
            mScroll.setEmpty();
            float top = u * 0.6f, sw = u * 2.9f, sh = u * 1.4f;
            // Top bar: layout and close in the middle
            rect(add(K_LAYOUT, 0, "⇄ " + NAMES[(mMode + 1) % 4], BAR, false), w / 2f - u * 3.7f, top, u * 3.5f, u * 1.2f);
            rect(add(K_CLOSE, 0, "✕ Fechar", BAR, false), w / 2f + u * 0.2f, top, u * 3.5f, u * 1.2f);

            if (mMode == CLASSIC || mMode == STICKS) {
                rect(add(K_PAD, L2, "L2", GREY, false), u * 0.8f, top, sw, sh);
                rect(add(K_PAD, L1, "L1", GREY, false), u * 0.8f + sw + u * 0.4f, top, sw, sh);
                rect(add(K_PAD, R1, "R1", GREY, false), w - u * 0.8f - 2 * sw - u * 0.4f, top, sw, sh);
                rect(add(K_PAD, R2, "R2", GREY, false), w - u * 0.8f - sw, top, sw, sh);
                rect(add(K_PAD, SELECT, "Select", DARK, false), w / 2f - u * 2.9f, h * 0.38f, u * 2.6f, u * 1.1f);
                rect(add(K_PAD, START, "Start", DARK, false), w / 2f + u * 0.3f, h * 0.38f, u * 2.6f, u * 1.1f);
                circle(add(K_PAD, HOME, "⌂", DARK, true), w / 2f, h * 0.62f, u * 0.85f);
                mDpad = true;
            }
            if (mMode == CLASSIC) {
                mPadX = w * 0.18f;
                mPadY = h * 0.6f;
                mPadR = u * 2.5f;
                abxy(w * 0.8f, h * 0.6f, u * 2.1f, u * 1.25f);
            } else if (mMode == STICKS) {
                stick(mLeft, w * 0.15f, h * 0.56f, u * 2.1f);
                mPadX = w * 0.33f;
                mPadY = h * 0.80f;
                mPadR = u * 1.4f;
                abxy(w * 0.85f, h * 0.50f, u * 1.7f, u * 1.0f);
                stick(mRight, w * 0.67f, h * 0.80f, u * 1.6f);
            } else if (mMode == MOUSE) {
                float y0 = u * 2.4f, y1 = h - u * 0.6f, tx1 = w * 0.66f;
                mTouchpad.set(u * 0.6f, y0, tx1, y1);
                mScroll.set(tx1 + u * 0.3f, y0, tx1 + u * 1.6f, y1);
                float x0 = mScroll.right + u * 0.4f, cw = w - u * 0.6f - x0;
                rect(add(K_MOUSE, 1, "Clique", 0xFF4E8DF2, false), x0, y0, cw, u * 3.1f);
                rect(add(K_MOUSE, 2, "Botão direito", DARK, false), x0, y0 + u * 3.4f, cw, u * 1.6f);
                rect(add(K_GOTO, KEYS, "⌨ Teclado", BAR, false), x0, y0 + u * 5.3f, cw, y1 - y0 - u * 5.3f);
                rect(add(K_KEY, 41, "Esc", DARK, false), u * 0.8f, top, sw, sh * 0.85f);
            } else {
                keyboard(w, h, u);
            }
            mText.setTextSize(u * 0.7f);
            mHint.setTextSize(u * 0.45f);
            mLine.setStrokeWidth(u * 0.08f);
        }

        private void abxy(float fx, float fy, float off, float br) {
            circle(add(K_PAD, BY, "Y", 0xFFF2C14E, true), fx, fy - off, br);
            circle(add(K_PAD, BX, "X", 0xFF4E8DF2, true), fx - off, fy, br);
            circle(add(K_PAD, BB, "B", 0xFFE5534B, true), fx + off, fy, br);
            circle(add(K_PAD, BA, "A", 0xFF57C46A, true), fx, fy + off, br);
        }

        private void stick(Stick s, float cx, float cy, float r) {
            s.cx = cx; s.cy = cy; s.r = r; s.x = 0; s.y = 0; s.pid = -1;
        }

        // HID keyboard usages
        private static final String[][] ROWS = {
                { "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "⌫" },
                { "Tab", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "Enter" },
                { "Esc", "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "/" },
                { "Shift", "Z", "X", "C", "V", "B", "N", "M", ",", ".", "↑", "🖱" },
                { "Ctrl", "Alt", " ", "←", "↓", "→" } };

        private static int usage(String k) {
            if (k.length() == 1) {
                char ch = k.charAt(0);
                if (ch >= 'A' && ch <= 'Z') return 4 + ch - 'A';
                if (ch >= '1' && ch <= '9') return 30 + ch - '1';
                switch (ch) {
                    case '0': return 39;
                    case '-': return 45;
                    case ';': return 51;
                    case ',': return 54;
                    case '.': return 55;
                    case '/': return 56;
                    case ' ': return 44;
                    case '⌫': return 42;
                    case '↑': return 82;
                    case '↓': return 81;
                    case '←': return 80;
                    case '→': return 79;
                    default: return 0;
                }
            }
            switch (k) {
                case "Tab": return 43;
                case "Enter": return 40;
                case "Esc": return 41;
                default: return 0;
            }
        }

        private void keyboard(int w, int h, float u) {
            float x0 = u * 0.4f, y0 = u * 2.3f, gap = u * 0.15f;
            float rowH = (h - u * 0.3f - y0) / ROWS.length;
            for (int r = 0; r < ROWS.length; r++) {
                String[] row = ROWS[r];
                float units = 0;
                for (String k : row) units += weight(k);
                float kw = (w - 2 * x0) / units, x = x0, y = y0 + r * rowH;
                for (String k : row) {
                    float ww = weight(k) * kw;
                    Btn b;
                    if ("Shift".equals(k)) b = add(K_MOD, 0x02, k, DARK, false);
                    else if ("Ctrl".equals(k)) b = add(K_MOD, 0x01, k, DARK, false);
                    else if ("Alt".equals(k)) b = add(K_MOD, 0x04, k, DARK, false);
                    else if ("🖱".equals(k)) b = add(K_GOTO, MOUSE, k, BAR, false);
                    else b = add(K_KEY, usage(k), " ".equals(k) ? "espaço" : k, KEY, false);
                    rect(b, x + gap, y + gap, ww - 2 * gap, rowH - 2 * gap);
                    x += ww;
                }
            }
        }

        private static float weight(String k) {
            switch (k) {
                case " ": return 6.5f;
                case "Ctrl": case "Alt": return 1.5f;
                case "←": case "↓": case "→": return 1.0f;
                case "Enter": case "Shift": case "Tab": case "Esc": return 1.3f;
                default: return 1f;
            }
        }

        // ---- drawing ----

        @Override
        protected void onDraw(Canvas c) {
            if (mDpad) {
                float a = mPadR / 3f;
                for (int i = 0; i < 4; i++) {
                    float dx = i == 1 ? a * 2 : i == 3 ? -a * 2 : 0, dy = i == 0 ? -a * 2 : i == 2 ? a * 2 : 0;
                    boolean on = (i == 0 && up()) || (i == 2 && down()) || (i == 1 && right()) || (i == 3 && left());
                    mFill.setColor(on ? 0xFF9AA4B2 : KEY);
                    c.drawRoundRect(mPadX + dx - a, mPadY + dy - a, mPadX + dx + a, mPadY + dy + a, a * 0.3f, a * 0.3f, mFill);
                }
                mFill.setColor(KEY);
                c.drawRect(mPadX - a, mPadY - a, mPadX + a, mPadY + a, mFill);
                c.drawCircle(mPadX, mPadY, mPadR * 1.05f, mLine);
            }
            for (Stick s : new Stick[] { mLeft, mRight }) {
                if (s.r == 0) continue;
                mFill.setColor(0xFF1C2027);
                c.drawCircle(s.cx, s.cy, s.r, mFill);
                c.drawCircle(s.cx, s.cy, s.r, mLine);
                mFill.setColor(s.pid >= 0 ? 0xFF9AA4B2 : DARK);
                c.drawCircle(s.cx + s.x * s.r, s.cy + s.y * s.r, s.r * 0.45f, mFill);
            }
            if (!mTouchpad.isEmpty()) {
                mFill.setColor(0xFF1A1D23);
                c.drawRoundRect(mTouchpad, mU * 0.5f, mU * 0.5f, mFill);
                c.drawRoundRect(mTouchpad, mU * 0.5f, mU * 0.5f, mLine);
                c.drawText("Arraste para mover o mouse • toque para clicar",
                        mTouchpad.centerX(), mTouchpad.centerY(), mHint);
                mFill.setColor(mScPid >= 0 ? DARK : 0xFF1A1D23);
                c.drawRoundRect(mScroll, mU * 0.5f, mU * 0.5f, mFill);
                c.drawRoundRect(mScroll, mU * 0.5f, mU * 0.5f, mLine);
                float ty = mScroll.centerY() - (mText.descent() + mText.ascent()) / 2;
                c.drawText("↕", mScroll.centerX(), ty, mText);
            }
            for (Btn b : mBtns) {
                mFill.setColor(lit(b) ? lighter(b.color) : b.color);
                if (b.round) c.drawOval(b.r, mFill);
                else c.drawRoundRect(b.r, Math.min(b.r.height(), b.r.width()) / 2.5f,
                        Math.min(b.r.height(), b.r.width()) / 2.5f, mFill);
                float size = Math.min(mU * 0.7f, b.r.height() * 0.5f);
                mText.setTextSize(size);
                float ty = b.r.centerY() - (mText.descent() + mText.ascent()) / 2;
                c.drawText(b.label, b.r.centerX(), ty, mText);
            }
        }

        private boolean lit(Btn b) {
            switch (b.kind) {
                case K_PAD: return (mButtons & (1 << (b.id - 1))) != 0;
                case K_MOUSE: return (mMouseBtns & b.id) != 0;
                case K_KEY: for (int k : mKeys) if (k == b.id) return true; return false;
                case K_MOD: return ((mSticky | mMods) & b.id) != 0;
                default: return false;
            }
        }

        private static int lighter(int c) {
            return Color.rgb(Math.min(255, Color.red(c) + 70), Math.min(255, Color.green(c) + 70),
                    Math.min(255, Color.blue(c) + 70));
        }

        private boolean up() { return mHat == 7 || mHat == 0 || mHat == 1; }
        private boolean right() { return mHat == 1 || mHat == 2 || mHat == 3; }
        private boolean down() { return mHat == 3 || mHat == 4 || mHat == 5; }
        private boolean left() { return mHat == 5 || mHat == 6 || mHat == 7; }

        // ---- touch ----

        private Btn hit(float x, float y) {
            for (Btn b : mBtns) {
                RectF r = new RectF(b.r);
                float slack = b.kind == K_KEY || b.kind == K_MOD ? 0 : 0.15f;   // keys sit close together
                r.inset(-b.r.width() * slack, -b.r.height() * slack);
                if (r.contains(x, y)) return b;
            }
            return null;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int act = e.getActionMasked();
            int idx = e.getActionIndex(), pid = e.getPointerId(idx);
            boolean changedSticks = false;

            if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_POINTER_DOWN) {
                float x = e.getX(idx), y = e.getY(idx);
                Btn b = hit(x, y);
                if (b != null && b.kind == K_CLOSE) { closedByUser(mApp); return true; }
                if (b != null && b.kind == K_LAYOUT) { setMode((mMode + 1) % 4); return true; }
                if (b != null && b.kind == K_GOTO) { setMode(b.id); return true; }
                if (b != null && b.kind == K_MOD) {
                    mSticky ^= b.id;
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    invalidate();
                    return true;
                }
                for (Stick s : new Stick[] { mLeft, mRight }) {
                    if (s.r > 0 && s.pid < 0 && Math.hypot(x - s.cx, y - s.cy) < s.r * 1.3f) {
                        s.pid = pid;
                        changedSticks |= move(s, x, y);
                    }
                }
                if (mTpPid < 0 && mTouchpad.contains(x, y)) {
                    mTpPid = pid; mTpX = mTpSX = x; mTpY = mTpSY = y; mTpT = e.getEventTime(); mTpMoved = false;
                }
                if (mScPid < 0 && mScroll.contains(x, y)) { mScPid = pid; mScY = y; invalidate(); }
            } else if (act == MotionEvent.ACTION_MOVE) {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    int id = e.getPointerId(i);
                    float x = e.getX(i), y = e.getY(i);
                    for (Stick s : new Stick[] { mLeft, mRight }) if (s.pid == id) changedSticks |= move(s, x, y);
                    if (id == mTpPid) mouseMove(x, y);
                    if (id == mScPid) {
                        int steps = (int) ((mScY - y) / (mU * 0.6f));
                        if (steps != 0) {
                            mScY -= steps * mU * 0.6f;
                            mouse(mMouseBtns, 0, 0, Math.max(-127, Math.min(127, steps)));
                        }
                    }
                }
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_POINTER_UP || act == MotionEvent.ACTION_CANCEL) {
                boolean all = act != MotionEvent.ACTION_POINTER_UP;
                for (Stick s : new Stick[] { mLeft, mRight }) {
                    if (s.pid >= 0 && (all || s.pid == pid)) { s.pid = -1; s.x = 0; s.y = 0; changedSticks = true; }
                }
                if (mTpPid >= 0 && (all || mTpPid == pid)) {
                    if (!mTpMoved && e.getEventTime() - mTpT < 250 && act != MotionEvent.ACTION_CANCEL) {
                        mouse(mMouseBtns | 1, 0, 0, 0);    // a tap is a click
                        mouse(mMouseBtns, 0, 0, 0);
                    }
                    mTpPid = -1;
                }
                if (mScPid >= 0 && (all || mScPid == pid)) { mScPid = -1; invalidate(); }
            }

            // Buttons held: worked out again from every finger that isn't on a stick or the touchpad
            int gone = act == MotionEvent.ACTION_POINTER_UP ? idx : -1;
            boolean none = act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL;
            int buttons = 0, hat = 8, mouseBtns = 0;
            List<Integer> keys = new ArrayList<>();
            if (!none) {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (i == gone) continue;
                    int id = e.getPointerId(i);
                    if (id == mLeft.pid || id == mRight.pid || id == mTpPid || id == mScPid) continue;
                    float x = e.getX(i), y = e.getY(i);
                    if (mDpad) {
                        float dx = x - mPadX, dy = y - mPadY;
                        double dist = Math.hypot(dx, dy);
                        if (dist < mPadR * 1.2f) {
                            if (dist > mPadR * 0.25f) {
                                // 8 directions; HID hat: 0 up, clockwise
                                double ang = Math.toDegrees(Math.atan2(dx, -dy));
                                if (ang < 0) ang += 360;
                                hat = (int) Math.round(ang / 45) % 8;
                            }
                            continue;
                        }
                    }
                    Btn b = hit(x, y);
                    if (b == null) continue;
                    if (b.kind == K_PAD) buttons |= 1 << (b.id - 1);
                    else if (b.kind == K_MOUSE) mouseBtns |= b.id;
                    else if (b.kind == K_KEY && keys.size() < 6 && !keys.contains(b.id)) keys.add(b.id);
                }
            }
            if (buttons != mButtons || hat != mHat || changedSticks) {
                if ((buttons & ~mButtons) != 0 || (hat != mHat && hat != 8))
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                mButtons = buttons;
                mHat = hat;
                pad();
                invalidate();
            }
            if (mouseBtns != mMouseBtns) {
                if ((mouseBtns & ~mMouseBtns) != 0) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                mMouseBtns = mouseBtns;
                mouse(mouseBtns, 0, 0, 0);
                invalidate();
            }
            int[] k = new int[keys.size()];
            for (int i = 0; i < k.length; i++) k[i] = keys.get(i);
            if (!Arrays.equals(k, mKeys)) {
                boolean pressed = k.length > mKeys.length;
                if (pressed) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    mMods = mSticky;               // Shift / Ctrl / Alt tapped before go with this key
                } else if (k.length == 0) {
                    mSticky = 0;                   // ...and are spent once it is let go
                }
                mKeys = k;
                keyboardReport();
                if (k.length == 0 && mMods != 0) { mMods = 0; keyboardReport(); }
                invalidate();
            }
            return true;
        }

        /** Puts a stick where the finger is; true if it moved. */
        private boolean move(Stick s, float x, float y) {
            float dx = (x - s.cx) / s.r, dy = (y - s.cy) / s.r;
            float len = (float) Math.hypot(dx, dy);
            if (len > 1) { dx /= len; dy /= len; }
            if (len < 0.08f) { dx = 0; dy = 0; }       // a little dead zone
            boolean changed = Math.abs(dx - s.x) > 0.01f || Math.abs(dy - s.y) > 0.01f;
            s.x = dx;
            s.y = dy;
            if (changed) invalidate();
            return changed;
        }

        private void mouseMove(float x, float y) {
            if (Math.hypot(x - mTpSX, y - mTpSY) > mU * 0.25f) mTpMoved = true;
            mAccX += (x - mTpX) * 1.6f;
            mAccY += (y - mTpY) * 1.6f;
            mTpX = x;
            mTpY = y;
            while (Math.abs(mAccX) >= 1 || Math.abs(mAccY) >= 1) {
                int dx = (int) Math.max(-127, Math.min(127, mAccX)), dy = (int) Math.max(-127, Math.min(127, mAccY));
                mAccX -= dx;
                mAccY -= dy;
                mouse(mMouseBtns, dx, dy, 0);
            }
        }

        private void pad() {
            byte[] r = { (byte) mButtons, (byte) (mButtons >> 8),
                    (byte) Math.round(mLeft.x * 127), (byte) Math.round(mLeft.y * 127),
                    (byte) Math.round(mRight.x * 127), (byte) Math.round(mRight.y * 127),
                    (byte) ((mButtons & (1 << (L2 - 1))) != 0 ? 255 : 0),
                    (byte) ((mButtons & (1 << (R2 - 1))) != 0 ? 255 : 0),
                    (byte) mHat };
            send("R", r);
        }

        private static void mouse(int buttons, int dx, int dy, int wheel) {
            send("RB", new byte[] { 2, (byte) buttons, (byte) dx, (byte) dy, (byte) wheel });
        }

        private void keyboardReport() {
            byte[] r = new byte[9];
            r[0] = 1;
            r[1] = (byte) mMods;
            for (int i = 0; i < mKeys.length && i < 6; i++) r[3 + i] = (byte) mKeys[i];
            send("RB", r);
        }

        /** Lets go of everything (when the layout changes). */
        private void releaseAll() {
            mLeft.pid = mRight.pid = mTpPid = mScPid = -1;
            mLeft.x = mLeft.y = mRight.x = mRight.y = 0;
            if (mButtons != 0 || mHat != 8) { mButtons = 0; mHat = 8; pad(); }
            if (mMode >= MOUSE) {
                if (mMouseBtns != 0) { mMouseBtns = 0; mouse(0, 0, 0, 0); }
                if (mKeys.length != 0 || mMods != 0) { mKeys = new int[0]; mMods = 0; keyboardReport(); }
                mSticky = 0;
            }
        }
    }
}
