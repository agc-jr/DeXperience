package br.neimar.centraldex;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.IBinder;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * Experimental: while the TV mirrors the phone, make the phone's screen the TV's shape
 * (like Smart View does), so a mirrored app fills the TV instead of showing black bars.
 * Changing the screen size needs WRITE_SECURE_SETTINGS, which only a computer can grant:
 *   adb shell pm grant br.neimar.centraldex android.permission.WRITE_SECURE_SETTINGS
 */
final class ScreenFit {
    static final String GRANT_CMD =
            "adb shell pm grant br.neimar.centraldex android.permission.WRITE_SECURE_SETTINGS";

    private ScreenFit() { }

    static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean enabled(Context c) { return Prefs.get(c).getBoolean("fit_tv", false); }
    static void setEnabled(Context c, boolean on) { Prefs.get(c).edit().putBoolean("fit_tv", on).apply(); }
    static boolean applied(Context c) { return Prefs.get(c).getBoolean("fit_applied", false); }

    /** Phone screen to the TV's shape. Returns true if it worked. */
    static boolean fitTo(Context c, Display tv) {
        if (!hasPermission(c)) {
            Prefs.log(c, "formato da TV: falta a permissão (comando no PC)");
            return false;
        }
        Display phone = ((DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE)).getDisplay(Display.DEFAULT_DISPLAY);
        Display.Mode pm = phone.getMode(), tm = tv.getMode();
        int pw = pm.getPhysicalWidth(), ph = pm.getPhysicalHeight();          // as the phone is built (portrait)
        int shortSide = Math.min(pw, ph), longMax = Math.max(pw, ph);
        double tvShape = (double) Math.max(tm.getPhysicalWidth(), tm.getPhysicalHeight())
                / Math.min(tm.getPhysicalWidth(), tm.getPhysicalHeight());   // 16:9 = 1.78
        int longSide = Math.min(longMax, (int) Math.round(shortSide * tvShape)) & ~1;
        int w = pw <= ph ? shortSide : longSide, h = pw <= ph ? longSide : shortSide;
        boolean ok = setSize(c, w + "x" + h, w, h);
        Prefs.log(c, "formato da TV " + w + "x" + h + ": " + (ok ? "ok" : "falhou"));
        if (ok) Prefs.get(c).edit().putBoolean("fit_applied", true).apply();
        return ok;
    }

    /** Back to the phone's own screen size. */
    static boolean restore(Context c) {
        boolean ok = setSize(c, "reset", 0, 0);
        Prefs.log(c, "tela do celular restaurada: " + (ok ? "ok" : "falhou"));
        if (ok) Prefs.get(c).edit().putBoolean("fit_applied", false).apply();
        return ok;
    }

    /** First the "wm size" command; if the system refuses it, the window service directly. */
    private static boolean setSize(Context c, String arg, int w, int h) {
        String out = run("wm", "size", arg);
        if (out == null) return true;
        Prefs.log(c, "wm size: " + out);
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "window");
            Object wm = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, b);
            if (w > 0)
                wm.getClass().getMethod("setForcedDisplaySize", int.class, int.class, int.class)
                        .invoke(wm, Display.DEFAULT_DISPLAY, w, h);
            else
                wm.getClass().getMethod("clearForcedDisplaySize", int.class).invoke(wm, Display.DEFAULT_DISPLAY);
            return true;
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            Prefs.log(c, "serviço de janelas: " + cause.getClass().getSimpleName() + " " + cause.getMessage());
            return false;
        }
    }

    /** Runs a system command; null if it worked, otherwise what went wrong. */
    private static String run(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            if (!p.waitFor(4, TimeUnit.SECONDS)) {
                p.destroy();
                return "demorou demais";
            }
            String out = read(p.getInputStream()).trim();
            return p.exitValue() == 0 && !out.contains("Exception") && !out.contains("rror") ? null
                    : "código " + p.exitValue() + " " + out;
        } catch (Exception e) {
            return e.getClass().getSimpleName() + " " + e.getMessage();
        }
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
        String s = b.toString("UTF-8");
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
