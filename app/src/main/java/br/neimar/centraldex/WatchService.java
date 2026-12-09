package br.neimar.centraldex;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;

import java.util.HashSet;
import java.util.Set;

/**
 * Runs in the background (with a quiet notification, as Android requires) and opens
 * the chooser when a TV/monitor connects or Samsung DeX starts.
 */
public class WatchService extends Service implements DisplayManager.DisplayListener {
    static final String ACTION_TEST = "br.neimar.centraldex.TEST";
    /** Samsung DeX broadcasts (from Samsung's DeX developer guide). */
    static final String DEX_ENTER = "android.app.action.ENTER_KNOX_DESKTOP_MODE";
    static final String DEX_EXIT = "android.app.action.EXIT_KNOX_DESKTOP_MODE";

    private static final String CH_WATCH = "watch", CH_ALERT = "alert";
    private static final int ID_WATCH = 1, ID_ALERT = 2;
    private static final long SETTLE_MS = 2500;      // let DeX / the TV finish switching on
    private static final long COOLDOWN_MS = 20000;   // one chooser per connection

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Set<Integer> mScreens = new HashSet<>();
    private long mLastShown = -COOLDOWN_MS;
    private DisplayManager mDm;

    private final BroadcastReceiver mDexReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            boolean enter = DEX_ENTER.equals(i.getAction());
            Prefs.log(c, enter ? "aviso do sistema: DeX ligou" : "aviso do sistema: DeX desligou");
            Prefs.get(c).edit().putBoolean("dex_on", enter).apply();
            dexChanged(enter);
        }
    };

    /** Whether DeX was on the last time we looked (from the broadcast or from the screens). */
    private boolean mDexOn;
    private long mDexOnSince = -100000;
    private int mRecheckLeft;

    /** Looks at the screens again: DeX may have started without the broadcast. */
    private void checkDex() {
        boolean on = Dex.isDexMode(this);
        // Right after DeX starts its screen can still read "off" for a moment: ignore that.
        if (!on && SystemClock.elapsedRealtime() - mDexOnSince < 10000) return;
        if (on != mDexOn) {
            Prefs.log(this, on ? "vi o DeX ligar" : "vi o DeX desligar");
            Prefs.get(this).edit().putBoolean("dex_on", on).apply();
            dexChanged(on);
        }
    }

    private void dexChanged(boolean on) {
        if (on == mDexOn) return;
        mDexOn = on;
        if (!on) return;
        mDexOnSince = SystemClock.elapsedRealtime();
        restoreScreenIfFitted();   // DeX has its own screen; the phone goes back to normal
        long chosen = Prefs.get(this).getLong("desktop_chosen_at", 0);
        if (System.currentTimeMillis() - chosen < 120000) {
            // "Trabalhar" was picked in the chooser: the desktop is what was asked for.
            Prefs.get(this).edit().remove("desktop_chosen_at").apply();
            Prefs.log(this, "DeX ligado pelo Trabalhar: deixei a área de trabalho");
            return;
        }
        mLastShown = -COOLDOWN_MS;   // a new DeX session always gets the chooser
        schedule("DeX ligou");
    }

    /** DeX takes a few seconds to set its screen up, so look a few times. */
    private final Runnable mRecheck = new Runnable() {
        @Override public void run() {
            checkDex();
            if (!mDexOn && --mRecheckLeft > 0) mHandler.postDelayed(this, 1500);
        }
    };

    private void recheckSoon() {
        mRecheckLeft = 6;
        mHandler.removeCallbacks(mRecheck);
        mHandler.postDelayed(mRecheck, 1000);
    }

    static void startIfEnabled(Context c) {
        if (!Prefs.autoOpen(c)) return;
        try {
            c.startForegroundService(new Intent(c, WatchService.class));
        } catch (RuntimeException notAllowedNow) {
            Prefs.log(c, "não consegui iniciar o vigia: " + notAllowedNow.getClass().getSimpleName());
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, WatchService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_WATCH, "Esperando uma TV ou monitor",
                NotificationManager.IMPORTANCE_MIN));
        nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "Tela conectada",
                NotificationManager.IMPORTANCE_HIGH));

        Notification n = new Notification.Builder(this, CH_WATCH)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("DeXperience")
                .setContentText("Abre sozinho quando você conectar uma TV ou monitor")
                .setContentIntent(chooserPending(0))
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(ID_WATCH, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else
            startForeground(ID_WATCH, n);

        mDm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        for (Display d : mDm.getDisplays())
            if (Dex.isRealScreen(d)) mScreens.add(d.getDisplayId());   // already there: not a new connection
        mDm.registerDisplayListener(this, mHandler);

        IntentFilter f = new IntentFilter(DEX_ENTER);
        f.addAction(DEX_EXIT);
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(mDexReceiver, f, Context.RECEIVER_EXPORTED);
        else
            registerReceiver(mDexReceiver, f);
        mDexOn = Dex.isDexMode(this);
        Dex.allowMaximize(this);
        Apps.preload(this);
        Prefs.log(this, "vigia iniciado (" + mScreens.size() + " tela(s) externa(s) já conectada(s)"
                + (mDexOn ? ", DeX já ligado" : "") + ")");
        if (mScreens.isEmpty()) restoreScreenIfFitted();   // left fitted by a run that was cut short
    }

    /** Puts the phone's screen back to its own size, if the TV shape was applied. */
    private void restoreScreenIfFitted() {
        if (!ScreenFit.applied(this)) return;
        final Context c = getApplicationContext();
        new Thread(() -> ScreenFit.restore(c), "screen-restore").start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TEST.equals(intent.getAction())) {
            mLastShown = -COOLDOWN_MS;
            schedule("teste");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacksAndMessages(null);
        mDm.unregisterDisplayListener(this);
        unregisterReceiver(mDexReceiver);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    // ---- displays ----

    @Override
    public void onDisplayAdded(int id) {
        Display d = mDm.getDisplay(id);
        if (d == null) return;
        Prefs.log(this, "tela conectada " + Dex.describe(d));
        if (Dex.isRealScreen(d) && mScreens.add(id))
            schedule("tela conectada");
        recheckSoon();
    }

    @Override
    public void onDisplayRemoved(int id) {
        if (mScreens.remove(id)) Prefs.log(this, "tela desconectada #" + id);
        if (mScreens.isEmpty()) {
            mHandler.removeCallbacks(mShow);
            Prefs.get(this).edit().putBoolean("dex_on", false).apply();   // no TV, no DeX
            mDexOn = false;
            restoreScreenIfFitted();
        } else {
            recheckSoon();
        }
    }

    /** Turning DeX on or off with the TV already plugged in changes the screens. */
    @Override public void onDisplayChanged(int id) {
        if (id != Display.DEFAULT_DISPLAY) recheckSoon();
    }

    // ---- showing the chooser ----

    private void schedule(String why) {
        if (!Prefs.autoOpen(this) && !"teste".equals(why)) return;
        mHandler.removeCallbacks(mShow);
        mHandler.postDelayed(mShow, SETTLE_MS);
    }

    private final Runnable mShow = new Runnable() {
        @Override public void run() {
            long now = SystemClock.elapsedRealtime();
            if (now - mLastShown < COOLDOWN_MS) return;
            mLastShown = now;
            showChooser();
        }
    };

    private void showChooser() {
        int display = Dex.targetDisplay(this);
        final Display tv = Dex.externalDisplay(this);
        if (display == Display.DEFAULT_DISPLAY && tv != null && ScreenFit.enabled(this) && !ScreenFit.applied(this)) {
            // Mirroring: the phone's screen in the TV's shape (experimental, see Settings).
            final Context c = getApplicationContext();
            new Thread(() -> ScreenFit.fitTo(c, tv), "screen-fit").start();
        }
        if (Settings.canDrawOverlays(this)) {
            // Allowed to open screens from the background: straight to the TV.
            ChooserActivity open = ChooserActivity.sShown.get();
            if (open != null && !open.isFinishing() && open.displayId() != display) {
                // Already open on the other screen (the phone, before DeX started):
                // close it there and open it again on the right one.
                Prefs.log(this, "a escolha estava na tela #" + open.displayId() + ", mudando");
                open.finishAndRemoveTask();
                final int to = display;
                mHandler.postDelayed(() -> openChooserOn(to), 600);
            } else {
                openChooserOn(display);
            }
        } else {
            // Without that permission Android only lets us ask: a notification to tap.
            Notification n = new Notification.Builder(this, CH_ALERT)
                    .setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle("TV conectada")
                    .setContentText("Toque para escolher: jogar, assistir, trabalhar ou espelhar")
                    .setContentIntent(chooserPending(1))
                    .setFullScreenIntent(chooserPending(2), true)
                    .setCategory(Notification.CATEGORY_RECOMMENDATION)
                    .setAutoCancel(true)
                    .build();
            getSystemService(NotificationManager.class).notify(ID_ALERT, n);
            Prefs.log(this, "sem permissão de sobrepor: mostrei a notificação");
        }
    }

    private void openChooserOn(int display) {
        Intent i = new Intent(this, ChooserActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        Dex.start(this, i, display);
        Prefs.log(this, "abri a escolha na tela #" + display);
    }

    private PendingIntent chooserPending(int req) {
        Intent i = new Intent(this, ChooserActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(this, req, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
