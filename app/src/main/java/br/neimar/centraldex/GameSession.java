package br.neimar.centraldex;

import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;

/**
 * While a game opened from DeXperience is in front, applies its options:
 *   - Girar 180°: an invisible 1x1 window over the game asks Android for the other
 *     landscape side, which wins over what the game asked for (phone screen only);
 *   - Mouse como toque: the helper holds the mouse and turns it into a finger, and
 *     {@link MouseCursor} draws the pointer.
 * The game being left is seen through usage access (checked every 2 s); then, or when
 * the screen goes off, everything goes back to normal.
 */
final class GameSession {
    private static final long POLL_MS = 2000;
    /** Screens that may come up over the game without it having been left. */
    private static final String[] PASS = {
            "com.samsung.android.game.gametools", "com.samsung.android.game.gos",
            "com.android.systemui", "com.google.android.gms" };

    private static String sPkg, sLastFg;
    private static long sSince, sQueried;
    private static int sDisplay;
    private static View sTurnView;
    private static boolean sMouse, sPad, sScreenPad, sFit;
    private static BroadcastReceiver sScreenOff;
    private static DisplayManager.DisplayListener sDisplays;
    private static final Handler sHandler = new Handler(Looper.getMainLooper());

    private GameSession() { }

    /** True while a game with "Controle na tela" is being played. */
    static boolean screenPadActive() { return sScreenPad; }

    /** L3 + R3 on the controller: 0 off, 1 back to DeXperience, 2 close the app and go back. */
    static final String HOTKEY = "pad_hotkey";
    private static boolean sHotkey;

    static int hotkey(Context c) { return Prefs.get(c).getInt(HOTKEY, 1); }

    /** True if the game has an option that needs a session. */
    static boolean needed(Context c, String pkg, int display) {
        return (display == Display.DEFAULT_DISPLAY && (Rotation.wants(c, pkg) || Rotation.wantsLand(c, pkg)))
                || (display != Display.DEFAULT_DISPLAY && Rotation.wantsFit(c, pkg))
                || Rotation.wantsMouse(c, pkg)
                || Rotation.wantsPad(c, pkg) || Rotation.wantsPadMouse(c, pkg) || Rotation.wantsP1(c, pkg)
                || hotkey(c) != 0
                || screenPad(c, pkg, display);
    }

    /** "Controle na tela" only with wireless DeX: by cable the phone stays a phone. */
    private static boolean screenPad(Context c, String pkg, int display) {
        return display != Display.DEFAULT_DISPLAY && Rotation.wantsScreenPad(c, pkg) && Dex.isWireless(c);
    }

    static void start(Context ctx, String pkg, int display) {
        final Context c = ctx.getApplicationContext();
        stop(c);
        sPkg = pkg;
        sDisplay = display;
        sLastFg = null;
        sSince = System.currentTimeMillis();
        sQueried = sSince - 1000;

        if (display == Display.DEFAULT_DISPLAY && Rotation.wants(c, pkg))
            turn(c, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE);
        else if (display == Display.DEFAULT_DISPLAY && Rotation.wantsLand(c, pkg))
            turn(c, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        boolean fit = display != Display.DEFAULT_DISPLAY && Rotation.wantsFit(c, pkg);
        if (fit) { sFit = true; fit(c, pkg, display); }
        if (Rotation.wantsMouse(c, pkg)) {
            sMouse = true;
            // The game may still be turning the screen: give it a moment, then follow changes.
            sHandler.postDelayed(() -> mouseOn(c), 1200);
            sDisplays = new DisplayManager.DisplayListener() {
                @Override public void onDisplayChanged(int id) { if (id == sDisplay && sMouse) mouseOn(c); }
                @Override public void onDisplayAdded(int id) { }
                @Override public void onDisplayRemoved(int id) { if (id == sDisplay) stop(c); }
            };
            ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).registerDisplayListener(sDisplays, sHandler);
        }

        if (screenPad(c, pkg, display)) {
            sScreenPad = true;
            VirtualPad.show(c);
        }
        if (Rotation.wantsPadMouse(c, pkg)) {
            sPad = true;
            HelperLink.padMouseOn(c, Rotation.wantsPad(c, pkg));
        } else if (Rotation.wantsP1(c, pkg)) {
            // A swapped (virtual) controller would come after the real one: player 1 stays real.
            HelperLink.soloPad(c);
        } else if (Rotation.wantsPad(c, pkg)) {
            sPad = true;
            HelperLink.padOn(c);
        }

        final int hk = hotkey(c);
        if (hk != 0) {
            sHotkey = true;
            final String line = "HOTKEY ON " + (hk == 2 ? "C" : "B") + " " + pkg + " " + display + " "
                    + new android.content.ComponentName(c, ChooserActivity.class).flattenToShortString();
            new Thread(() -> HelperLink.sendConnected(c, line), "helper-hotkey").start();
        }

        sScreenOff = new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) { stop(c); }
        };
        c.registerReceiver(sScreenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        sHandler.postDelayed(poll(c), POLL_MS);
        Prefs.log(c, "jogo " + pkg + " na tela #" + display + ":"
                + (sTurnView != null ? (Rotation.wants(c, pkg) ? " girado 180°" : " deitado") : "")
                + (fit ? " tela cheia" : "") + (sMouse ? " mouse como toque" : "")
                + (Rotation.wantsPadMouse(c, pkg) ? " controle como mouse" : Rotation.wantsP1(c, pkg) ? " controle é o jogador 1" : sPad ? " layout Xbox" : "")
                + (sScreenPad ? " controle na tela" : "")
                + (Rotation.hasUsageAccess(c) ? "" : " (sem acesso de uso: volta ao apagar a tela)"));
    }

    static void stop(Context ctx) {
        Context c = ctx.getApplicationContext();
        sHandler.removeCallbacksAndMessages(null);
        if (sScreenOff != null) {
            try { c.unregisterReceiver(sScreenOff); } catch (RuntimeException ignored) { }
            sScreenOff = null;
        }
        if (sDisplays != null) {
            ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).unregisterDisplayListener(sDisplays);
            sDisplays = null;
        }
        if (sTurnView != null) {
            try {
                ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).removeView(sTurnView);
            } catch (RuntimeException ignored) { }
            sTurnView = null;
        }
        if (sMouse) {
            HelperLink.mouseOff(c);
            sMouse = false;
        }
        if (sPad) {
            HelperLink.padOff(c);
            sPad = false;
        }
        if (sFit) {
            sFit = false;
            new Thread(() -> HelperLink.send("FIT OFF")).start();
        }
        if (sHotkey) {
            sHotkey = false;
            new Thread(() -> HelperLink.send("HOTKEY OFF")).start();
        }
        if (sScreenPad) {
            VirtualPad.hide();
            VirtualPad.bubbleOff();
            sScreenPad = false;
        }
        if (sPkg != null) Prefs.log(c, "saiu do jogo: tudo de volta ao normal");
        sPkg = null;
    }

    /** What is changed now on the controller or mouse ("Layout Xbox", ...), or null when nothing is. */
    static String active(Context c) {
        if (sPkg == null && !HelperLink.padHeld()) return null;
        java.util.List<String> on = new java.util.ArrayList<>();
        if (sPkg != null && Rotation.wantsPadMouse(c, sPkg)) on.add("controle como mouse");
        if (sPkg != null && Rotation.wantsPad(c, sPkg)) on.add("botões A/B trocados");
        if (sPkg == null || (on.isEmpty() && sPad)) on.add("controle alterado");
        if (sMouse) on.add("mouse como toque");
        if (sScreenPad) on.add("controle na tela");
        if (on.isEmpty()) return null;
        return android.text.TextUtils.join(" + ", on);
    }

    /** "Desfazer" on the home screen: the controller and mouse back to normal, whatever was on. */
    static void reset(Context c) {
        stop(c);
        HelperLink.padOff(c);
        HelperLink.mouseOff(c);
    }

    // ---- Girar 180° ----

    private static void turn(Context c, int orientation) {
        if (!Settings.canDrawOverlays(c)) {
            Prefs.log(c, "girar 180°: falta a permissão de aparecer sobre outros apps");
            return;
        }
        View v = new View(c);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.screenOrientation = orientation;
        // At most 80% opaque, or Android blocks touches that land under it.
        lp.alpha = 0.8f;
        try {
            ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(v, lp);
            sTurnView = v;
        } catch (RuntimeException e) {
            Prefs.log(c, "girar 180°: não consegui (" + e.getClass().getSimpleName() + ")");
        }
    }

    // ---- Tela cheia (DeX) ----

    /** Asks the helper to stretch the app's windows over the DeX screen as they come up. */
    private static void fit(Context c, String pkg, int display) {
        Display d = ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(display);
        if (d == null) return;
        android.graphics.Point size = new android.graphics.Point();
        d.getSize(size);            // the part apps may use: without the DeX taskbar
        final String line = "FIT " + pkg + " " + display + " 0 0 " + size.x + " " + size.y;
        new Thread(() -> {
            if (!HelperLink.sendConnected(c, line))
                Prefs.log(c, "tela cheia: o ajudante não está ligado");
        }).start();
    }

    // ---- Mouse como toque ----

    private static void mouseOn(Context c) {
        Display d = ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(sDisplay);
        if (d == null) return;
        android.graphics.Point size = new android.graphics.Point();
        d.getRealSize(size);
        HelperLink.mouseOn(c, sDisplay, size.x, size.y);
    }

    // ---- noticing the game was left ----

    private static Runnable poll(final Context c) {
        return new Runnable() {
            @Override public void run() {
                if (sPkg == null) return;
                if (Rotation.hasUsageAccess(c)) {
                    long now = System.currentTimeMillis();
                    UsageStatsManager um = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
                    UsageEvents ev = um.queryEvents(sQueried, now);
                    UsageEvents.Event e = new UsageEvents.Event();
                    while (ev.hasNextEvent()) {
                        ev.getNextEvent(e);
                        if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED && !passes(e.getPackageName()))
                            sLastFg = e.getPackageName();
                    }
                    sQueried = now;
                    if (sLastFg != null && !sLastFg.equals(sPkg) && now - sSince > 4000) {
                        stop(c);
                        return;
                    }
                }
                sHandler.postDelayed(this, POLL_MS);
            }
        };
    }

    private static boolean passes(String pkg) {
        if (pkg == null) return true;   // back in DeXperience counts as leaving the game
        for (String p : PASS) if (p.equals(pkg)) return true;
        return false;
    }
}
