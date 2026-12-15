package br.neimar.centraldex;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.view.Display;

/** Samsung DeX and external displays. */
final class Dex {
    static final String DEX_PKG = "com.sec.android.desktopmode.uiservice";

    private Dex() { }

    /**
     * True while Samsung DeX (desktop mode) is on. Asked of the phone's own screen the
     * answer is "no" even in DeX, so every external screen is asked too.
     */
    static boolean isDexMode(Context c) {
        if (isDexConfig(c.getResources().getConfiguration())) return true;
        DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
        for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            try {
                if (isDexConfig(c.createDisplayContext(d).getResources().getConfiguration())) return true;
            } catch (RuntimeException ignored) { }
        }
        return false;
    }

    /** Samsung's documented check, on one screen's configuration. */
    private static boolean isDexConfig(Configuration config) {
        try {
            Class<?> k = config.getClass();
            return k.getField("SEM_DESKTOP_MODE_ENABLED").getInt(k)
                    == k.getField("semDesktopModeEnabled").getInt(config);
        } catch (Throwable notSamsung) {
            return false;
        }
    }

    /** The external screen (TV, monitor, DeX desktop), or null if there is none. */
    static Display externalDisplay(Context c) {
        DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
        Display best = null;
        for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY || !isRealScreen(d)) continue;
            if (best == null || d.getMode().getPhysicalWidth() > best.getMode().getPhysicalWidth())
                best = d;
        }
        return best;
    }

    /** A screen a person looks at: not the phone, and not a hidden one an app made for recording. */
    static boolean isRealScreen(Display d) {
        return d.getDisplayId() != Display.DEFAULT_DISPLAY && (d.getFlags() & Display.FLAG_PRIVATE) == 0
                && d.getMode().getPhysicalWidth() > 100;
    }

    /**
     * The screen the DeX desktop is drawn on. On One UI 5 that is not the HDMI screen
     * itself but a screen of its own ("Desktop", usually #2) laid over it; whatever is
     * put on the HDMI screen stays hidden underneath. Apps may not be shown it in the
     * list of screens, so the low numbers are asked one by one. -1 if not found.
     */
    static int dexDisplay(Context c) {
        DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
        int named = -1;
        for (int id = 1; id < 16; id++) {
            Display d = dm.getDisplay(id);
            if (d == null) continue;
            try {
                if (isDexConfig(c.createDisplayContext(d).getResources().getConfiguration())
                        && d.getMode().getPhysicalWidth() > 100) return id;
            } catch (RuntimeException ignored) { }
            if (named < 0 && "Desktop".equalsIgnoreCase(d.getName())) named = id;
        }
        if (named >= 0) return named;
        for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) continue;
            try {
                if (isDexConfig(c.createDisplayContext(d).getResources().getConfiguration())) return d.getDisplayId();
            } catch (RuntimeException ignored) { }
        }
        return -1;
    }

    /**
     * True while the TV is reached without a cable (wireless DeX / Smart View): there is a
     * screen of type WIFI. Display.getType() is hidden, so it is asked by reflection, with
     * the screen's name as a fallback.
     */
    static boolean isWireless(Context c) {
        DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
        for (int id = 1; id < 64; id++) {
            Display d = dm.getDisplay(id);
            if (d == null) continue;
            try {
                if ((int) Display.class.getMethod("getType").invoke(d) == 3) return true;   // TYPE_WIFI
            } catch (Throwable ignored) { }
            String n = d.getName();
            if (n != null && n.startsWith("[TV]")) return true;
        }
        return false;
    }

    static String describe(Display d) {
        Display.Mode m = d.getMode();
        return "#" + d.getDisplayId() + " \"" + d.getName() + "\" " + m.getPhysicalWidth() + "x"
                + m.getPhysicalHeight() + " flags=0x" + Integer.toHexString(d.getFlags());
    }

    /**
     * Where to show things: the DeX desktop on the TV while DeX is on; otherwise the
     * phone, which the TV mirrors (putting an app on a mirroring TV would stop the mirror).
     */
    static int targetDisplay(Context c) {
        Display d = externalDisplay(c);
        boolean dex = isDexMode(c) || Prefs.get(c).getBoolean("dex_on", false);
        int desk = dex ? dexDisplay(c) : -1;
        Prefs.log(c, "DeX " + (dex ? "ligado" : "desligado") + ", tela externa: "
                + (d != null ? describe(d) : "nenhuma") + (desk >= 0 ? ", área do DeX #" + desk : ""));
        if (!dex) return Display.DEFAULT_DISPLAY;
        if (desk >= 0) return desk;
        return d != null ? d.getDisplayId() : Display.DEFAULT_DISPLAY;
    }

    private static final String WINDOWING_API = "Landroid/app/ActivityOptions;->setLaunchWindowingMode";

    /**
     * Android blocks apps from asking for a maximized window (setLaunchWindowingMode is
     * a hidden API). The system setting below lets just that one method through; with
     * the permission granted over adb (WRITE_SECURE_SETTINGS) the app can set it itself.
     * It counts from the app's next start. Returns true if it is (now) set.
     */
    static boolean allowMaximize(Context c) {
        if (c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        try {
            android.content.ContentResolver r = c.getContentResolver();
            String cur = android.provider.Settings.Global.getString(r, "hidden_api_blacklist_exemptions");
            if (cur != null && cur.contains(WINDOWING_API)) return true;
            String v = cur == null || cur.isEmpty() || "null".equals(cur) ? WINDOWING_API : cur + "," + WINDOWING_API;
            android.provider.Settings.Global.putString(r, "hidden_api_blacklist_exemptions", v);
            Prefs.log(c, "liberei abrir apps maximizados (vale a partir da próxima vez)");
            return true;
        } catch (RuntimeException e) {
            Prefs.log(c, "não consegui liberar abrir maximizado: " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** ActivityOptions.setLaunchWindowingMode (hidden): 1 = fullscreen, maximized in DeX. */
    private static boolean setFullscreen(ActivityOptions o) {
        try {
            ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class).invoke(o, 1);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Starts an activity on the given display, or wherever Android allows if it refuses.
     * On an external screen (DeX) the window asks for the whole screen.
     */
    static void start(Context c, Intent i, int displayId) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchDisplayId(displayId);
            // In DeX: maximized, not a floating window. If that can't be asked for,
            // a window as big as the screen.
            if (displayId != Display.DEFAULT_DISPLAY && !setFullscreen(o)) {
                Display d = ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(displayId);
                if (d != null)
                    o.setLaunchBounds(new Rect(0, 0, d.getMode().getPhysicalWidth(), d.getMode().getPhysicalHeight()));
            }
            c.startActivity(i, o.toBundle());
        } catch (RuntimeException refused) {
            Prefs.log(c, "a tela #" + displayId + " recusou (" + refused.getClass().getSimpleName() + "), abri no celular");
            c.startActivity(i);
        }
    }

    /**
     * Opens the quick settings panel, where the Samsung DeX tile turns DeX on and off
     * (off = back to mirroring the phone). Apps can't flip DeX themselves.
     * Returns false if the panel could not be opened.
     */
    static boolean openQuickSettings(Context c) {
        try {
            Object sb = c.getSystemService("statusbar");
            Class.forName("android.app.StatusBarManager").getMethod("expandSettingsPanel").invoke(sb);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Samsung's own DeX settings screen. */
    static boolean openDexSettings(Context c) {
        Intent i = new Intent().setComponent(new ComponentName(DEX_PKG,
                DEX_PKG + ".activity.settings.SettingsActivity"));
        try {
            start(c, i, Display.DEFAULT_DISPLAY);
            return true;
        } catch (RuntimeException e) {
            Intent l = c.getPackageManager().getLaunchIntentForPackage(DEX_PKG);
            if (l == null) return false;
            try {
                start(c, l, Display.DEFAULT_DISPLAY);
                return true;
            } catch (RuntimeException e2) {
                return false;
            }
        }
    }
}
