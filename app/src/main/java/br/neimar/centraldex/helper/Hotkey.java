package br.neimar.centraldex.helper;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.FileDescriptor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * L3 + R3 on any controller, while an app opened by DeXperience runs: back to DeXperience
 * (or close the app first). Reads the controllers without holding them, so games still get
 * every press; a controller held by Pad reports its keys here through key().
 */
final class Hotkey {
    private static final int EV_KEY = 1, BTN_THUMBL = 0x13d, BTN_THUMBR = 0x13e;

    private static volatile String sPkg, sBack;
    private static volatile int sDisplay;
    private static volatile boolean sClose, sRun;
    private static Thread sThread;
    private static final Map<String, Integer> sDown = new HashMap<>();
    private static long sLast;

    private Hotkey() { }

    /** close: force-stop pkg first. back: the DeXperience activity to bring up, as pkg/.Class. */
    static synchronized void start(boolean close, String pkg, int display, String back) {
        stop();
        sClose = close;
        sPkg = pkg;
        sDisplay = display;
        sBack = back;
        sRun = true;
        sThread = new Thread(Hotkey::loop, "hotkey");
        sThread.start();
        System.out.println("L3+R3 " + (close ? "fecha " : "volta de ") + pkg);
    }

    static synchronized void stop() {
        sRun = false;
        sPkg = null;
        if (sThread != null) {
            sThread.interrupt();
            try { sThread.join(1000); } catch (InterruptedException ignored) { }
            sThread = null;
        }
        synchronized (sDown) { sDown.clear(); }
    }

    /** A controller key, from the watcher or from Pad (which holds its controller). */
    static void key(String path, int code, int value) {
        if (sPkg == null || (code != BTN_THUMBL && code != BTN_THUMBR) || value == 2) return;
        int bit = code == BTN_THUMBL ? 1 : 2;
        boolean both;
        synchronized (sDown) {
            int b = sDown.containsKey(path) ? sDown.get(path) : 0;
            b = value != 0 ? b | bit : b & ~bit;
            sDown.put(path, b);
            both = b == 3;
        }
        if (both) fire();
    }

    private static void fire() {
        long now = System.currentTimeMillis();
        if (now - sLast < 2000) return;
        sLast = now;
        final String pkg = sPkg, back = sBack;
        final boolean close = sClose;
        final int display = sDisplay;
        new Thread(() -> {
            System.out.println("L3+R3: " + (close ? "fechando " + pkg + " e " : "") + "voltando ao DeXperience");
            // Swapped buttons or the controller-mouse must not reach DeXperience: A would be B there.
            Main.letGo();
            if (close && pkg != null) Fit.out("am", "force-stop", pkg);
            if (!toFront(back.substring(0, back.indexOf('/'))))
                Fit.out("am", "start", "--display", String.valueOf(display), "-n", back, "-f", "0x10000000");
            Main.send("I L3+R3");
        }, "hotkey-fire").start();
    }

    /** Brings DeXperience's own task forward as it was (the list the app was opened from). */
    private static boolean toFront(String pkg) {
        try {
            int task = -1;
            for (String l : Fit.out("am", "stack", "list").split("\n")) {
                String t = l.trim();
                if (t.startsWith("taskId=") && t.contains(": " + pkg + "/")) {
                    task = Integer.parseInt(t.substring(7, t.indexOf(':')));
                    break;
                }
            }
            if (task < 0) return false;
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            for (java.lang.reflect.Method m : atm.getClass().getMethods()) {
                if (!m.getName().equals("moveTaskToFront")) continue;
                Object[] a = new Object[m.getParameterCount()];
                Class<?>[] t = m.getParameterTypes();
                boolean first = true;
                for (int i = 0; i < a.length; i++) {
                    if (t[i] == String.class) a[i] = "com.android.shell";
                    else if (t[i] == int.class) { a[i] = first ? task : 0; first = false; }
                }
                m.invoke(atm, a);
                return true;
            }
        } catch (Throwable e) {
            System.out.println("L3+R3: não trouxe a tarefa (" + (e.getCause() != null ? e.getCause() : e) + ")");
        }
        return false;
    }

    /** Watches every controller; looks for new ones every few seconds. */
    private static void loop() {
        List<String> paths = new ArrayList<>();
        List<FileDescriptor> fds = new ArrayList<>();
        byte[] buf = new byte[24 * 64];
        long rescan = 0;
        try {
            while (sRun) {
                if (System.currentTimeMillis() > rescan) {
                    rescan = System.currentTimeMillis() + 4000;
                    for (String p : Pad.padPaths()) {
                        if (paths.contains(p)) continue;
                        try {
                            fds.add(Os.open(p, OsConstants.O_RDONLY | OsConstants.O_NONBLOCK, 0));
                            paths.add(p);
                        } catch (ErrnoException ignored) { }
                    }
                }
                if (fds.isEmpty()) { Thread.sleep(1000); continue; }
                StructPollfd[] polls = new StructPollfd[fds.size()];
                for (int i = 0; i < polls.length; i++) {
                    polls[i] = new StructPollfd();
                    polls[i].fd = fds.get(i);
                    polls[i].events = (short) OsConstants.POLLIN;
                }
                if (Os.poll(polls, 500) <= 0) continue;
                for (int i = polls.length - 1; i >= 0; i--) {
                    if (polls[i].revents == 0) continue;
                    int n;
                    try {
                        n = Os.read(fds.get(i), buf, 0, buf.length);
                    } catch (ErrnoException e) {
                        if (e.errno == OsConstants.EAGAIN) continue;
                        try { Os.close(fds.get(i)); } catch (ErrnoException ignored) { }
                        fds.remove(i);      // unplugged: forget it, a rescan finds it again
                        paths.remove(i);
                        continue;
                    }
                    for (int o = 0; o + 24 <= n; o += 24) {
                        int type = (buf[o + 16] & 0xff) | (buf[o + 17] & 0xff) << 8;
                        int code = (buf[o + 18] & 0xff) | (buf[o + 19] & 0xff) << 8;
                        int value = (buf[o + 20] & 0xff) | (buf[o + 21] & 0xff) << 8;
                        if (type == EV_KEY) key(paths.get(i), code, value);
                    }
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            System.out.println("L3+R3 parou: " + e);
        } finally {
            for (FileDescriptor fd : fds) {
                try { Os.close(fd); } catch (ErrnoException ignored) { }
            }
        }
    }
}
