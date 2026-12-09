package br.neimar.centraldex;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Everything the app remembers. */
final class Prefs {
    private Prefs() { }

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences("hub", Context.MODE_PRIVATE);
    }

    /** Open the chooser by itself when a TV or monitor connects. */
    static boolean autoOpen(Context c) { return get(c).getBoolean("auto_open", true); }
    static void setAutoOpen(Context c, boolean on) { get(c).edit().putBoolean("auto_open", on).apply(); }

    // ---- app lists: "games" and "tv" ----

    static Set<String> set(Context c, String key) {
        return new HashSet<>(get(c).getStringSet(key, new HashSet<String>()));
    }

    private static void putSet(Context c, String key, Set<String> s) {
        get(c).edit().putStringSet(key, s).apply();
    }

    /** Puts an app on a list (even if it is not detected as a game / streaming app). */
    static void addApp(Context c, String list, String pkg) {
        Set<String> a = set(c, list + "_added"), h = set(c, list + "_hidden");
        a.add(pkg);
        h.remove(pkg);
        putSet(c, list + "_added", a);
        putSet(c, list + "_hidden", h);
    }

    /** Takes an app off a list (and keeps it off even if it is detected). */
    static void removeApp(Context c, String list, String pkg) {
        Set<String> a = set(c, list + "_added"), h = set(c, list + "_hidden");
        a.remove(pkg);
        h.add(pkg);
        putSet(c, list + "_added", a);
        putSet(c, list + "_hidden", h);
    }

    static void markLaunched(Context c, String pkg) {
        get(c).edit().putLong("last_" + pkg, System.currentTimeMillis()).apply();
    }

    static long lastLaunched(Context c, String pkg) {
        return get(c).getLong("last_" + pkg, 0);
    }

    // ---- what the watcher saw (shown in Settings; helps to tune DeX detection) ----

    static void log(Context c, String line) {
        String now = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(new Date());
        String old = get(c).getString("log", "");
        String all = now + "  " + line + "\n" + old;
        if (all.length() > 4000) all = all.substring(0, 4000);
        get(c).edit().putString("log", all).apply();
    }

    static String log(Context c) { return get(c).getString("log", ""); }
}
