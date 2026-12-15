package br.neimar.centraldex;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.IntentFilter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The installed apps, and the two lists the launcher shows. */
final class Apps {
    static final String GAMES = "games", TV = "tv", CLOSE = "close";

    /** Streaming apps put on the "Assistir" list by default, when installed. */
    private static final Set<String> TV_DEFAULTS = new HashSet<>(Arrays.asList(
            "com.netflix.mediaclient", "com.google.android.youtube", "com.google.android.apps.youtube.kids",
            "com.amazon.avod.thirdpartyclient", "com.disney.disneyplus", "com.globo.globotv",
            "com.wbd.stream", "com.hbo.hbonow", "com.apple.atve.androidtv.appletv", "com.apple.atve.amazon.appletv",
            "com.crunchyroll.crunchyroid", "com.spotify.music", "tv.twitch.android.app",
            "com.plexapp.android", "org.xbmc.kodi", "com.stremio.one", "tv.pluto.android",
            "com.paramountplus.mobile", "com.cbs.app", "br.com.claro.now", "com.globo.globoplay",
            "com.google.android.apps.youtube.music", "com.deezer.android.app", "com.mubi",
            "com.starplus.app", "com.sbt.sbtvideos", "br.com.uol.playplus", "com.samsung.android.tvplus"));

    static final class Entry {
        final String pkg, label;
        final ComponentName component;
        final ApplicationInfo info;
        Drawable icon;   // loaded when first drawn

        Entry(String pkg, String label, ComponentName component, ApplicationInfo info) {
            this.pkg = pkg;
            this.label = label;
            this.component = component;
            this.info = info;
        }

        /** The icon, loaded once and kept; each call gives a copy, so two screens can show it at once. */
        Drawable icon(Context c) {
            Drawable d;
            synchronized (this) {
                if (icon == null) {
                    try {
                        icon = c.getPackageManager().getActivityIcon(component);
                    } catch (PackageManager.NameNotFoundException e) {
                        icon = c.getPackageManager().getDefaultActivityIcon();
                    }
                }
                d = icon;
            }
            Drawable.ConstantState cs = d.getConstantState();
            return cs != null ? cs.newDrawable(c.getResources()) : d;
        }
    }

    private Apps() { }

    // ---- the installed apps, read once and kept until an app is installed or removed ----

    private static List<Entry> sCache;
    private static boolean sWatching;

    /** Every app with an icon in the app drawer (one entry per app), sorted by name. */
    static synchronized List<Entry> launchable(Context c) {
        if (sCache == null) {
            Context app = c.getApplicationContext();
            sCache = Collections.unmodifiableList(load(app));
            if (!sWatching) {
                sWatching = true;
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_PACKAGE_ADDED);
                f.addAction(Intent.ACTION_PACKAGE_REMOVED);
                f.addAction(Intent.ACTION_PACKAGE_CHANGED);
                f.addAction(Intent.ACTION_PACKAGE_REPLACED);
                f.addDataScheme("package");
                BroadcastReceiver r = new BroadcastReceiver() {
                    @Override public void onReceive(Context ctx, Intent i) {
                        synchronized (Apps.class) { sCache = null; }
                        preload(ctx);
                    }
                };
                if (android.os.Build.VERSION.SDK_INT >= 33)
                    app.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
                else
                    app.registerReceiver(r, f);
            }
        }
        return sCache;
    }

    /** Reads the app list and the icons of both lists in the background, so the screens open at once. */
    static void preload(Context c) {
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            for (String list : new String[] { GAMES, TV })
                for (Entry e : list(app, list)) e.icon(app);
        }, "preload-apps").start();
    }

    private static List<Entry> load(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(i, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(c.getPackageName()) || !seen.add(pkg)) continue;
            out.add(new Entry(pkg, String.valueOf(r.loadLabel(pm)),
                    new ComponentName(pkg, r.activityInfo.name), r.activityInfo.applicationInfo));
        }
        final Collator col = Collator.getInstance(new Locale("pt", "BR"));
        Collections.sort(out, (a, b) -> col.compare(a.label, b.label));
        return out;
    }

    @SuppressWarnings("deprecation")
    static boolean isGame(ApplicationInfo ai) {
        return ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags & ApplicationInfo.FLAG_IS_GAME) != 0;
    }

    /** Detected automatically for a list (before the player's own changes). */
    static boolean detected(String list, Entry e) {
        return GAMES.equals(list) ? isGame(e.info) : TV.equals(list) && TV_DEFAULTS.contains(e.pkg);
    }

    static boolean onList(Context c, String list, Entry e, Set<String> added, Set<String> hidden) {
        return added.contains(e.pkg) || (detected(list, e) && !hidden.contains(e.pkg));
    }

    /** The apps on a list, most recently opened first, then by name. */
    static List<Entry> list(final Context c, String list) {
        Set<String> added = Prefs.set(c, list + "_added"), hidden = Prefs.set(c, list + "_hidden");
        List<Entry> out = new ArrayList<>();
        for (Entry e : launchable(c))
            if (onList(c, list, e, added, hidden)) out.add(e);
        final Collator col = Collator.getInstance(new Locale("pt", "BR"));
        Collections.sort(out, (a, b) -> {
            long la = Prefs.lastLaunched(c, a.pkg), lb = Prefs.lastLaunched(c, b.pkg);
            if (la != lb) return la > lb ? -1 : 1;
            return col.compare(a.label, b.label);
        });
        return out;
    }

    /** Opens an app on the same screen as the launcher (the TV / DeX desktop, or the phone). */
    static void open(Activity a, Entry e) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(e.component)
                .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            int display = a.getWindowManager().getDefaultDisplay().getDisplayId();
            // The game's options (turned 180°, mouse as touch) apply while it runs.
            if (GameSession.needed(a, e.pkg, display)) GameSession.start(a, e.pkg, display);
            if (onList(a, GAMES, e, Prefs.set(a, GAMES + "_added"), Prefs.set(a, GAMES + "_hidden")))
                GameMode.closeApps(a, e.pkg);
            Dex.start(a, i, display);
            Prefs.markLaunched(a, e.pkg);
        } catch (RuntimeException ex) {
            Toast.makeText(a, "Não consegui abrir " + e.label, Toast.LENGTH_SHORT).show();
        }
    }
}
