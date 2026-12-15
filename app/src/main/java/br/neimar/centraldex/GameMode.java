package br.neimar.centraldex;

import android.app.ActivityManager;
import android.content.Context;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * "Modo jogo": when a game is opened from DeXperience, the apps the player picked are closed,
 * so they don't take memory and processor from the game. Android already frees memory by
 * itself; this is only for apps that keep running in the background without being needed
 * (sync clients, companion apps...). With the helper running they are force-stopped (like
 * "Forçar parada" in the app info); without it, only the parts Android lets apps close.
 */
final class GameMode {
    private GameMode() { }

    static Set<String> chosen(Context c) {
        return Prefs.set(c, Apps.CLOSE + "_added");
    }

    static void closeApps(Context ctx, String game) {
        final Context c = ctx.getApplicationContext();
        final List<String> pkgs = new ArrayList<>();
        for (String p : chosen(c)) {
            if (!p.equals(game) && !p.equals(c.getPackageName())) pkgs.add(p);
        }
        if (pkgs.isEmpty()) return;
        new Thread(() -> {
            boolean viaHelper = HelperLink.kill(c, pkgs);
            if (!viaHelper) {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                for (String p : pkgs) am.killBackgroundProcesses(p);
            }
            Prefs.log(c, "modo jogo: " + pkgs.size() + " app(s) fechado(s)" + (viaHelper ? "" : " (sem o ajudante)"));
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                    Toast.makeText(c, "Modo jogo: " + pkgs.size() + (pkgs.size() == 1 ? " app fechado" : " apps fechados"),
                            Toast.LENGTH_SHORT).show());
        }, "game-mode").start();
    }
}
