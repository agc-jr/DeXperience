package br.neimar.centraldex.helper;

import android.os.Looper;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The DeXperience helper ("ajudante"). It is not part of the app's own process: it is
 * started over adb (see the "Ajudante" screen) and runs as the shell user, which may do
 * two things an app may not: read input devices directly, holding them for itself, and
 * inject touches. With that it turns a mouse into a finger for games that ignore the mouse.
 *
 *   adb shell "CLASSPATH=$(pm path br.neimar.centraldex | cut -d: -f2) setsid nohup app_process / br.neimar.centraldex.helper.Main <app uid> >/dev/null 2>&1 &"
 *
 * It listens on 127.0.0.1:47474 and only talks to the DeXperience app (checked by uid).
 * Lines in:  PING | MOUSE ON <display> <w> <h> <speed> | MOUSE OFF
 *            PAD ON <swap A/B 0|1> <swap X/Y 0|1> | PAD OFF | QUIT
 * Lines out: PONG <version> | C <x> <y> (where the cursor is) | E <message>
 * When the app goes away the mouse is let go, so it can never stay stuck.
 */
public final class Main {
    static final int VERSION = 8;
    static final int PORT = 47474;

    private static PrintWriter sOut;
    private static Mouse sMouse;
    private static Pad sPad;
    private static Hid sHid;
    /** A second device: the mouse and keyboard of "Controle na tela". */
    private static Hid sHidB;

    public static void main(String[] args) throws Exception {
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        int appUid = args.length > 0 ? Integer.parseInt(args[0].trim()) : -1;
        ServerSocket server;
        try {
            server = new ServerSocket(PORT, 2, InetAddress.getByName("127.0.0.1"));
        } catch (java.io.IOException alreadyRunning) {
            System.out.println("o ajudante já está rodando");
            return;
        }
        System.out.println("ajudante do DeXperience rodando (app uid " + appUid + ")");
        // If the helper is stopped (the start script kills the old one), give the controller back.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { Fit.stop(); Hotkey.stop(); stopHid(); stopPad(); }));
        while (true) {
            Socket s = server.accept();
            int uid = uidOf(s.getPort());
            if (appUid >= 0 && uid != appUid) {
                System.out.println("conexão recusada de uid " + uid);
                s.close();
                continue;
            }
            serve(s);
        }
    }

    /** One connection at a time: the app. When it ends, everything held is let go. */
    private static void serve(Socket s) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            OutputStream os = s.getOutputStream();
            synchronized (Main.class) { sOut = new PrintWriter(os, true); }
            String line;
            while ((line = in.readLine()) != null) {
                String[] p = line.trim().split(" ");
                switch (p[0]) {
                    case "PING":
                        send("PONG " + VERSION);
                        break;
                    case "MOUSE":
                        if (p.length >= 6 && "ON".equals(p[1])) {
                            stopMouse();
                            sMouse = new Mouse(Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                                    Integer.parseInt(p[4]), Float.parseFloat(p[5]));
                            if (!sMouse.start()) { send("E nenhum mouse encontrado"); sMouse = null; }
                        } else {
                            stopMouse();
                        }
                        break;
                    case "PAD":
                        stopPad();
                        if (p.length >= 4 && "ON".equals(p[1])) {
                            sPad = new Pad("1".equals(p[2]), "1".equals(p[3]), p.length >= 5 && "M".equals(p[4]));
                            if (!sPad.start()) { send("E nenhum controle encontrado"); sPad = null; }
                        }
                        break;
                    case "HOTKEY":
                        // HOTKEY ON B|C <pkg> <display> <pkg/.Activity>, or HOTKEY OFF
                        if (p.length >= 6 && "ON".equals(p[1]) && p[3].matches("[A-Za-z0-9_.]+")
                                && p[5].matches("br\\.neimar\\.centraldex/[A-Za-z0-9_.]+")) {
                            Hotkey.start("C".equals(p[2]), p[3], Integer.parseInt(p[4]), p[5]);
                        } else {
                            Hotkey.stop();
                        }
                        break;
                    case "SOLO": {
                        String r = p.length >= 3 && "BT".equals(p[1])
                                ? Solo.reconnect(line.trim().substring(8)) : Solo.run();
                        System.out.println("controle é o jogador 1: " + r);
                        send("I " + r);
                        break;
                    }
                    case "KILL":
                        // Modo jogo: force-stop the apps the player chose (package names only).
                        for (int i = 1; i < p.length; i++) {
                            if (!p[i].matches("[A-Za-z0-9_.]+") || p[i].startsWith("br.neimar.centraldex")) continue;
                            try {
                                new ProcessBuilder("am", "force-stop", p[i]).start().waitFor();
                                System.out.println("modo jogo: fechei " + p[i]);
                            } catch (Exception e) {
                                System.out.println("não fechei " + p[i] + ": " + e);
                            }
                        }
                        break;
                    case "FIT":
                        // FIT <package> <display> <left> <top> <right> <bottom>: Tela cheia
                        if (p.length >= 2 && "OFF".equals(p[1])) Fit.stop();
                        else if (p.length >= 7 && p[1].matches("[A-Za-z0-9_.]+"))
                            Fit.start(p[1], Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4]),
                                    Integer.parseInt(p[5]), Integer.parseInt(p[6]));
                        break;
                    case "STATS":
                        send(Stats.line());
                        break;
                    case "R":
                        if (sHid != null && p.length >= 2) {
                            byte[] r = Hid.hex(p[1]);
                            sHid.input(r, r.length);
                        }
                        break;
                    case "HID":
                        // HID ON <vendor> <product> <version> <descriptor hex> <name...> | HID OFF
                        stopHid();
                        if (p.length >= 7 && "ON".equals(p[1])) {
                            String name = line.trim().split(" ", 7)[6];
                            sHid = new Hid();
                            if (!sHid.create(name, Integer.parseInt(p[2], 16), Integer.parseInt(p[3], 16),
                                    Integer.parseInt(p[4], 16), Hid.hex(p[5]))) {
                                send("E não consegui criar o controle virtual");
                                sHid = null;
                            }
                        }
                        break;
                    case "RB":
                        if (sHidB != null && p.length >= 2) {
                            byte[] r = Hid.hex(p[1]);
                            sHidB.input(r, r.length);
                        }
                        break;
                    case "HIDB":
                        if (sHidB != null) { sHidB.destroy(); sHidB = null; }
                        if (p.length >= 7 && "ON".equals(p[1])) {
                            String name = line.trim().split(" ", 7)[6];
                            sHidB = new Hid();
                            if (!sHidB.create(name, Integer.parseInt(p[2], 16), Integer.parseInt(p[3], 16),
                                    Integer.parseInt(p[4], 16), Hid.hex(p[5]))) sHidB = null;
                        }
                        break;
                    case "QUIT":
                        Fit.stop();
                        Hotkey.stop();
                        stopHid();
                        stopPad();
                        stopMouse();
                        System.exit(0);
                        break;
                    default:
                        break;
                }
            }
        } catch (Exception e) {
            System.out.println("conexão caiu: " + e);
        } finally {
            Fit.stop();
            Hotkey.stop();
            stopHid();
            stopPad();
            stopMouse();
            synchronized (Main.class) { sOut = null; }
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private static void stopMouse() {
        Mouse m = sMouse;
        sMouse = null;
        if (m != null) m.stop();
    }

    private static void stopHid() {
        if (sHid != null) { sHid.destroy(); sHid = null; }
        if (sHidB != null) { sHidB.destroy(); sHidB = null; }
    }

    private static void stopPad() {
        Pad p = sPad;
        sPad = null;
        if (p != null) p.stop();
    }

    /** L3+R3: the controller and mouse go back to normal at once, before DeXperience is in front. */
    static void letGo() {
        stopPad();
        stopMouse();
    }

    static void send(String msg) {
        synchronized (Main.class) {
            if (sOut != null) sOut.println(msg);
        }
    }

    /** The uid that owns the local end of a connection to us, from /proc/net/tcp(6). */
    private static int uidOf(int clientPort) {
        String want = String.format(":%04X", clientPort);
        for (String f : new String[] { "/proc/net/tcp6", "/proc/net/tcp" }) {
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String l;
                while ((l = r.readLine()) != null) {
                    String[] c = l.trim().split("\\s+");
                    if (c.length > 7 && c[1].endsWith(want) && c[2].endsWith(String.format(":%04X", PORT)))
                        return Integer.parseInt(c[7]);
                }
            } catch (Exception ignored) { }
        }
        return -1;
    }

    // ---------------------------------------------------------------------------------

    /**
     * Linux input devices that are mice: moves in X and Y and has a left button. The
     * shell user may not read /proc/bus/input or /sys/class/input, but the system's
     * own getevent tool may list the devices, so its listing is read.
     */
    static List<String> findMice() {
        List<String> out = new ArrayList<>();
        try {
            java.lang.Process p = new ProcessBuilder("getevent", "-pl").redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String l, dev = null;
            StringBuilder block = new StringBuilder();
            while ((l = r.readLine()) != null) {
                if (l.startsWith("add device")) {
                    if (dev != null && isMouse(block)) out.add(dev);
                    dev = l.substring(l.indexOf(':') + 1).trim();
                    block.setLength(0);
                } else {
                    block.append(l).append('\n');
                }
            }
            if (dev != null && isMouse(block)) out.add(dev);
            p.waitFor();
        } catch (Exception e) {
            System.out.println("não li a lista de dispositivos: " + e);
        }
        return out;
    }

    private static boolean isMouse(CharSequence block) {
        String b = block.toString();
        return b.contains("REL_X") && b.contains("REL_Y")
                && (b.contains("BTN_MOUSE") || b.contains("BTN_LEFT"));
    }

    // ---------------------------------------------------------------------------------

    /** Touches put into the screen as if a finger did them. */
    static final class Touch {
        private final Method mInject;
        private final Object mIm;
        private final Method mSetDisplay;
        private final int mDisplay;

        Touch(int display) throws Exception {
            Class<?> k = Class.forName("android.hardware.input.InputManager");
            mIm = k.getMethod("getInstance").invoke(null);
            mInject = k.getMethod("injectInputEvent", InputEvent.class, int.class);
            Method sd = null;
            try { sd = MotionEvent.class.getMethod("setDisplayId", int.class); } catch (Exception ignored) { }
            mSetDisplay = sd;
            mDisplay = display;
        }

        void send(long down, int action, float[][] pts) {
            int n = pts.length;
            MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[n];
            MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[n];
            for (int i = 0; i < n; i++) {
                pp[i] = new MotionEvent.PointerProperties();
                pp[i].id = i;
                pp[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                pc[i] = new MotionEvent.PointerCoords();
                pc[i].x = pts[i][0];
                pc[i].y = pts[i][1];
                pc[i].pressure = 1f;
                pc[i].size = 0.05f;
            }
            MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, n, pp, pc,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            try {
                if (mSetDisplay != null && mDisplay != 0) mSetDisplay.invoke(e, mDisplay);
                mInject.invoke(mIm, e, 0);   // 0 = don't wait
            } catch (Exception ex) {
                System.out.println("toque recusado: " + ex);
            }
            e.recycle();
        }
    }

    // ---------------------------------------------------------------------------------

    /**
     * Holds the mouse (so the game no longer sees it as a mouse), moves our own cursor,
     * and turns its buttons into touches:
     *   left / middle button held = a finger down (tap, drag, pan the camera)
     *   right button               = a long press
     *   wheel                      = two fingers pinching (zoom)
     */
    static final class Mouse {
        private static final int EVIOCGRAB = 0x40044590;
        private static final int EV_SYN = 0, EV_KEY = 1, EV_REL = 2;
        private static final int REL_X = 0, REL_Y = 1, REL_WHEEL = 8;
        private static final int BTN_LEFT = 272, BTN_RIGHT = 273, BTN_MIDDLE = 274;

        private final int mDisplay, mW, mH;
        private final float mSpeed;
        private final List<FileDescriptor> mFds = new ArrayList<>();
        private volatile boolean mRun;
        private Thread mThread;
        private Touch mTouch;

        private float mX, mY;
        private boolean mDown;
        private long mDownTime;
        private int mWheel;

        Mouse(int display, int w, int h, float speed) {
            mDisplay = display;
            mW = w;
            mH = h;
            mSpeed = speed;
            mX = w / 2f;
            mY = h / 2f;
        }

        boolean start() {
            try {
                mTouch = new Touch(mDisplay);
            } catch (Exception e) {
                send("E não consigo tocar na tela: " + e);
                return false;
            }
            for (String path : findMice()) {
                try {
                    FileDescriptor fd = Os.open(path, OsConstants.O_RDONLY | OsConstants.O_NONBLOCK, 0);
                    grab(fd);
                    mFds.add(fd);
                    System.out.println("mouse: " + path);
                } catch (Exception e) {
                    System.out.println("não abri " + path + ": " + e);
                }
            }
            if (mFds.isEmpty()) return false;
            mRun = true;
            mThread = new Thread(this::loop, "mouse");
            mThread.start();
            send("C " + (int) mX + " " + (int) mY);
            return true;
        }

        /** EVIOCGRAB through the platform's own ioctl helper (hidden, fine for the shell user). */
        static void grab(FileDescriptor fd) throws Exception {
            Class<?> os = Class.forName("libcore.io.Libcore");
            Object impl = os.getField("os").get(null);
            Method m;
            try {
                m = impl.getClass().getMethod("ioctlInt", FileDescriptor.class, int.class);
                m.invoke(impl, fd, EVIOCGRAB);
            } catch (NoSuchMethodException old) {
                Class<?> ref = Class.forName("android.system.Int32Ref");
                Object one = ref.getConstructor(int.class).newInstance(1);
                m = impl.getClass().getMethod("ioctlInt", FileDescriptor.class, int.class, ref);
                m.invoke(impl, fd, EVIOCGRAB, one);
            }
        }

        void stop() {
            mRun = false;
            if (mThread != null) {
                try { mThread.join(1000); } catch (InterruptedException ignored) { }
            }
            if (mDown) finger(MotionEvent.ACTION_UP);
            for (FileDescriptor fd : mFds) {
                try { Os.close(fd); } catch (ErrnoException ignored) { }   // closing lets the mouse go
            }
            mFds.clear();
        }

        private void loop() {
            StructPollfd[] polls = new StructPollfd[mFds.size()];
            for (int i = 0; i < polls.length; i++) {
                polls[i] = new StructPollfd();
                polls[i].fd = mFds.get(i);
                polls[i].events = (short) OsConstants.POLLIN;
            }
            byte[] buf = new byte[24 * 64];
            float dx = 0, dy = 0;
            while (mRun) {
                try {
                    if (Os.poll(polls, 200) <= 0) continue;
                    for (StructPollfd p : polls) {
                        if ((p.revents & OsConstants.POLLIN) == 0) continue;
                        int n = Os.read(p.fd, buf, 0, buf.length);
                        for (int o = 0; o + 24 <= n; o += 24) {
                            int type = (buf[o + 16] & 0xff) | (buf[o + 17] & 0xff) << 8;
                            int code = (buf[o + 18] & 0xff) | (buf[o + 19] & 0xff) << 8;
                            int value = (buf[o + 20] & 0xff) | (buf[o + 21] & 0xff) << 8
                                    | (buf[o + 22] & 0xff) << 16 | (buf[o + 23]) << 24;
                            if (type == EV_REL) {
                                if (code == REL_X) dx += value;
                                else if (code == REL_Y) dy += value;
                                else if (code == REL_WHEEL) mWheel += value;
                            } else if (type == EV_KEY) {
                                button(code, value);
                            } else if (type == EV_SYN) {
                                if (dx != 0 || dy != 0) { move(dx, dy); dx = dy = 0; }
                                if (mWheel != 0 && !mDown) { pinch(mWheel); mWheel = 0; }
                            }
                        }
                    }
                } catch (ErrnoException e) {
                    if (e.errno != OsConstants.EAGAIN && mRun) {
                        System.out.println("mouse desconectado: " + e);
                        send("E mouse desconectado");
                        mRun = false;
                    }
                } catch (Exception e) {
                    System.out.println("erro: " + e);
                }
            }
        }

        private void move(float dx, float dy) {
            // A little acceleration, like the system's: slow moves stay precise.
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            float k = mSpeed * (d > 6 ? Math.min(2.2f, 1f + (d - 6) / 20f) : 1f);
            mX = Math.max(0, Math.min(mW - 1, mX + dx * k));
            mY = Math.max(0, Math.min(mH - 1, mY + dy * k));
            if (mDown) finger(MotionEvent.ACTION_MOVE);
            send("C " + (int) mX + " " + (int) mY);
        }

        private void button(int code, int value) {
            if (code == BTN_LEFT || code == BTN_MIDDLE) {
                if (value == 1 && !mDown) { mDownTime = SystemClock.uptimeMillis(); mDown = true; finger(MotionEvent.ACTION_DOWN); }
                else if (value == 0 && mDown) { finger(MotionEvent.ACTION_UP); mDown = false; }
            } else if (code == BTN_RIGHT && value == 1 && !mDown) {
                // Long press: down, hold, up.
                mDownTime = SystemClock.uptimeMillis();
                mDown = true;
                finger(MotionEvent.ACTION_DOWN);
                SystemClock.sleep(650);
                finger(MotionEvent.ACTION_UP);
                mDown = false;
            }
        }

        private void finger(int action) {
            mTouch.send(mDownTime, action, new float[][] { { mX, mY } });
        }

        /** Two fingers around the cursor, apart (wheel up = zoom in) or together. */
        private void pinch(int ticks) {
            float dir = ticks > 0 ? 1 : -1;
            int steps = 6;
            float start = dir > 0 ? 60 : 160, end = dir > 0 ? 160 : 60;
            long down = SystemClock.uptimeMillis();
            float cx = Math.max(200, Math.min(mW - 200, mX)), cy = Math.max(200, Math.min(mH - 200, mY));
            mTouch.send(down, MotionEvent.ACTION_DOWN, new float[][] { { cx - start, cy } });
            int pd = MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
            mTouch.send(down, pd, new float[][] { { cx - start, cy }, { cx + start, cy } });
            for (int i = 1; i <= steps; i++) {
                float r = start + (end - start) * i / steps;
                SystemClock.sleep(12);
                mTouch.send(down, MotionEvent.ACTION_MOVE, new float[][] { { cx - r, cy }, { cx + r, cy } });
            }
            int pu = MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
            mTouch.send(down, pu, new float[][] { { cx - end, cy }, { cx + end, cy } });
            mTouch.send(down, MotionEvent.ACTION_UP, new float[][] { { cx - end, cy } });
        }
    }
}
