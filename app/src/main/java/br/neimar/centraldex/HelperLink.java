package br.neimar.centraldex;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Talks to the helper (br.neimar.centraldex.helper.Main), started over adb, on
 * 127.0.0.1:47474. All network work happens on a background thread; cursor positions
 * coming back are drawn by {@link MouseCursor} on the main thread.
 */
final class HelperLink {
    static final String START_CMD =
            "adb shell \"CLASSPATH=$(pm path br.neimar.centraldex | cut -d: -f2) setsid nohup app_process / "
            + "br.neimar.centraldex.helper.Main $(pm list packages -U br.neimar.centraldex | sed 's/.*uid://') "
            + ">/dev/null 2>&1 &\"";
    private static final int PORT = 47474;

    private static final Handler sMain = new Handler(Looper.getMainLooper());
    private static Socket sSock;
    private static PrintWriter sOut;
    private static int sDisplay = -1, sW, sH;

    private HelperLink() { }

    public interface Answer { void running(boolean yes); }

    /** Asks (in the background) whether the helper is running; answers on the main thread. */
    static void check(Answer a) {
        new Thread(() -> {
            boolean ok;
            // The helper serves one connection at a time: if ours is open, that is the answer.
            synchronized (HelperLink.class) {
                if (sSock != null && !sSock.isClosed() && sOut != null && !sOut.checkError()) {
                    sMain.post(() -> a.running(true));
                    return;
                }
            }
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", PORT), 800);
                s.setSoTimeout(1500);
                PrintWriter w = new PrintWriter(s.getOutputStream(), true);
                w.println("PING");
                String l = new BufferedReader(new InputStreamReader(s.getInputStream())).readLine();
                ok = l != null && l.startsWith("PONG");
            } catch (Exception e) {
                ok = false;
            }
            final boolean r = ok;
            sMain.post(() -> a.running(r));
        }, "helper-check").start();
    }

    /** CPU / GPU temperatures and load, which only the helper can read (-1 = unknown). */
    public interface StatsAnswer { void got(int cpuTemp, int gpuTemp, int cpuLoad, int gpuLoad, int skinTemp); }

    private static volatile StatsAnswer sStats;
    private static volatile long sStatsFailedAt;

    /** Asks for the numbers; the answer comes on the main thread, if the helper is running. */
    static void stats(Context ctx, StatsAnswer a) {
        sStats = a;
        if (System.currentTimeMillis() - sStatsFailedAt < 30000) return;
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            if (!connect(c)) { sStatsFailedAt = System.currentTimeMillis(); return; }
            send("STATS");
        }, "helper-stats").start();
    }

    /** Mouse as a finger on this display, of this size (skipped if already so). */
    static void mouseOn(Context ctx, int display, int w, int h) {
        final Context c = ctx.getApplicationContext();
        if (display == sDisplay && w == sW && h == sH && sOut != null) return;
        sDisplay = display;
        sW = w;
        sH = h;
        MouseCursor.show(c, display);
        new Thread(() -> {
            if (!connect(c)) {
                sMain.post(() -> {
                    MouseCursor.hide();
                    android.widget.Toast.makeText(c, "Mouse como toque: o ajudante não está ligado (veja Configurações)",
                            android.widget.Toast.LENGTH_LONG).show();
                });
                sDisplay = -1;
                return;
            }
            float speed = Prefs.get(c).getFloat("mouse_speed", 1.0f);
            synchronized (HelperLink.class) {
                if (sOut != null) sOut.println("MOUSE ON " + display + " " + w + " " + h + " " + speed);
            }
        }, "helper-on").start();
    }

    static void mouseOff(Context c) {
        sDisplay = -1;
        MouseCursor.hide();
        sendOff("MOUSE OFF");
    }

    /** Controller with A/B and X/Y swapped ("Botões estilo Nintendo"). */
    static void padOn(Context ctx) {
        final Context c = ctx.getApplicationContext();
        sPad = true;
        new Thread(() -> {
            if (!connect(c)) {
                sPad = false;
                sMain.post(() -> android.widget.Toast.makeText(c,
                        "Layout Xbox: o ajudante não está ligado (veja Configurações)",
                        android.widget.Toast.LENGTH_LONG).show());
                return;
            }
            // A USB controller is taken off Android and played back with the buttons swapped;
            // anything else goes the older way (the helper reads it and adds a second controller).
            if (!UsbPad.start(c)) sendConnected(c, "PAD ON 1 1");
        }, "helper-pad").start();
    }

    /**
     * "Controle como mouse": the helper holds the controller and plays it back as a controller
     * plus a mouse (left stick, R2 / L2 clicks) and media keys (right stick). swap: Layout Xbox too.
     */
    static void padMouseOn(Context ctx, boolean swap) {
        final Context c = ctx.getApplicationContext();
        sPad = true;
        new Thread(() -> {
            if (!connect(c)) {
                sPad = false;
                sMain.post(() -> android.widget.Toast.makeText(c,
                        "Controle como mouse: o ajudante não está ligado (veja Configurações)",
                        android.widget.Toast.LENGTH_LONG).show());
                return;
            }
            sendConnected(c, swap ? "PAD ON 1 1 M" : "PAD ON 0 0 M");
        }, "helper-pad-mouse").start();
    }

    /**
     * "Controle é o jogador 1": SDL games take keyboards and TV remotes as joysticks too, in device
     * id order. The helper plugs those in again (Bluetooth reconnect, USB driver rebind), so they
     * come back with higher ids, behind the controller. Not a session: nothing to undo later.
     */
    static void soloPad(Context ctx) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            if (!connect(c)) {
                sMain.post(() -> android.widget.Toast.makeText(c,
                        "Controle é o jogador 1: o ajudante não está ligado (veja Configurações)",
                        android.widget.Toast.LENGTH_LONG).show());
                return;
            }
            if (!send("SOLO")) sendConnected(c, "SOLO");
        }, "helper-solo").start();
    }

    static void padOff(Context c) {
        sPad = false;
        new Thread(() -> {
            UsbPad.stop();
            sendOff("PAD OFF");
        }, "helper-pad-off").start();
    }

    /** Force-stops these apps (Modo jogo); false when the helper is not running. Call off the main thread. */
    static boolean kill(Context c, java.util.List<String> pkgs) {
        if (!connect(c.getApplicationContext())) return false;
        return send("KILL " + android.text.TextUtils.join(" ", pkgs));
    }

    /** Connects if needed, then sends; call off the main thread. */
    static boolean sendConnected(Context c, String line) {
        if (connect(c.getApplicationContext()) && send(line)) return true;
        drop();     // a dead connection: once more, on a fresh one
        return connect(c.getApplicationContext()) && send(line);
    }

    private static synchronized void drop() {
        try { if (sSock != null) sSock.close(); } catch (Exception ignored) { }
        sSock = null;
        sOut = null;
    }

    /** Sends one line; false when the helper is not there (or went away). */
    static boolean send(String line) {
        synchronized (HelperLink.class) {
            if (sOut == null) return false;
            sOut.println(line);
            return !sOut.checkError();
        }
    }

    private static volatile boolean sPad;

    /** True while a controller option (swapped buttons, controller as mouse) is on. */
    static boolean padHeld() { return sPad; }

    /** Turns one thing off; when nothing is left on, hangs up (the helper then lets go of everything). */
    private static void sendOff(final String cmd) {
        new Thread(() -> {
            synchronized (HelperLink.class) {
                if (sOut != null) sOut.println(cmd);
                if (sDisplay < 0 && !sPad) {
                    try { if (sSock != null) sSock.close(); } catch (Exception ignored) { }
                    sSock = null;
                    sOut = null;
                }
            }
        }, "helper-off").start();
    }

    /** Opens the connection if needed, and starts reading what the helper says. */
    private static synchronized boolean connect(final Context c) {
        if (sSock != null && sSock.isConnected() && !sSock.isClosed()) return true;
        try {
            final Socket s = new Socket();
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 1000);
            s.setTcpNoDelay(true);
            sSock = s;
            sOut = new PrintWriter(s.getOutputStream(), true);
            new Thread(() -> read(c, s), "helper-read").start();
            return true;
        } catch (Exception e) {
            Prefs.log(c, "ajudante: não conectou (" + e.getClass().getSimpleName() + ")");
            sSock = null;
            sOut = null;
            return false;
        }
    }

    private static void read(Context c, Socket s) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String l;
            while ((l = in.readLine()) != null) {
                if (l.startsWith("S ")) {
                    final String[] p = l.split(" ");
                    final StatsAnswer sa = sStats;
                    if (sa != null && p.length >= 6) sMain.post(() -> sa.got(Integer.parseInt(p[1]),
                            Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]), Integer.parseInt(p[5])));
                } else                 if (l.startsWith("C ")) {
                    String[] p = l.split(" ");
                    final int x = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]);
                    MouseCursor.moveTo(x, y);
                } else if (l.equals("I L3+R3")) {
                    // Back in DeXperience: the game's controller options end here, at once.
                    sMain.post(() -> GameSession.stop(c));
                } else if (l.startsWith("E ")) {
                    final String msg = l.substring(2);
                    Prefs.log(c, "ajudante: " + msg);
                    sMain.post(() -> android.widget.Toast.makeText(c, "Ajudante: " + msg,
                            android.widget.Toast.LENGTH_SHORT).show());
                }
            }
        } catch (Exception ignored) {
        }
        // The helper went away (restarted, stopped): forget this connection, so the next
        // command connects again instead of writing into a dead one.
        synchronized (HelperLink.class) {
            if (sSock == s) {
                try { s.close(); } catch (Exception ignored) { }
                sSock = null;
                sOut = null;
            }
        }
        sMain.post(MouseCursor::hide);
    }
}
