package br.neimar.centraldex;

import android.app.AppOpsManager;
import android.content.Context;
import android.os.Process;

import java.util.HashSet;
import java.util.Set;

/**
 * Per-game choices made in the options panel, and the permission they share.
 *   "Girar 180°"       games that lock the screen to one landscape side come out upside
 *                      down with a controller that plugs into the USB-C port (GameSir X2).
 *   "Mouse como toque" games that ignore the mouse (SDL2 ports like Northgard) get the
 *                      mouse as a finger, through the helper (see {@link HelperLink}).
 * {@link GameSession} applies them while the game runs.
 */
final class Rotation {
    static final String TURN = "rot180", MOUSE = "mouse_touch", PAD = "pad_nintendo", SCREEN_PAD = "screen_pad",
            FIT = "fit_screen", LAND = "landscape", PAD_MOUSE = "pad_mouse", P1 = "pad_first";

    private Rotation() { }

    static boolean wants(Context c, String pkg) { return has(c, TURN, pkg); }
    static void setWants(Context c, String pkg, boolean on) { put(c, TURN, pkg, on); }

    static boolean wantsMouse(Context c, String pkg) { return has(c, MOUSE, pkg); }
    static void setWantsMouse(Context c, String pkg, boolean on) { put(c, MOUSE, pkg, on); }

    /** "Botões estilo Nintendo": A/B and X/Y swapped, through the helper. */
    static boolean wantsPad(Context c, String pkg) { return has(c, PAD, pkg); }
    static void setWantsPad(Context c, String pkg, boolean on) { put(c, PAD, pkg, on); }

    /** "Controle na tela": the phone becomes the controller while the game is on the TV. */
    static boolean wantsScreenPad(Context c, String pkg) { return has(c, SCREEN_PAD, pkg); }
    static void setWantsScreenPad(Context c, String pkg, boolean on) { put(c, SCREEN_PAD, pkg, on); }

    /** Assistir, "Tela cheia no DeX": the helper stretches the app's window (Netflix). */
    static boolean wantsFit(Context c, String pkg) { return has(c, FIT, pkg); }
    static void setWantsFit(Context c, String pkg, boolean on) { put(c, FIT, pkg, on); }

    /** Assistir, "Sempre deitado": landscape on the phone screen (mirrored on the TV). */
    static boolean wantsLand(Context c, String pkg) { return has(c, LAND, pkg); }
    static void setWantsLand(Context c, String pkg, boolean on) { put(c, LAND, pkg, on); }

    /** "Controle como mouse": left stick moves a mouse, Y / X click. */
    static boolean wantsPadMouse(Context c, String pkg) { return has(c, PAD_MOUSE, pkg); }
    static void setWantsPadMouse(Context c, String pkg, boolean on) { put(c, PAD_MOUSE, pkg, on); }

    /** "Controle é o jogador 1": the controller comes back as the newest device, first in the list. */
    static boolean wantsP1(Context c, String pkg) { return has(c, P1, pkg); }
    static void setWantsP1(Context c, String pkg, boolean on) { put(c, P1, pkg, on); }

    private static boolean has(Context c, String key, String pkg) {
        return Prefs.set(c, key).contains(pkg);
    }

    private static void put(Context c, String key, String pkg, boolean on) {
        Set<String> s = new HashSet<>(Prefs.set(c, key));
        if (on) s.add(pkg); else s.remove(pkg);
        Prefs.get(c).edit().putStringSet(key, s).apply();
    }

    /** Usage access: needed to notice the game was left. */
    static boolean hasUsageAccess(Context c) {
        AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }
}
