package br.neimar.centraldex.helper;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Layout Xbox": A⇄B and X⇄Y swapped on a controller.
 *
 * Re-injecting the buttons does not work: since Android 13 every injected event is stamped
 * with the virtual keyboard's device id, and games (SDL ones at least) then no longer take it
 * for a controller. So the helper holds the real controller for itself and plays it back
 * through a virtual USB controller made with uhid (the shell user is in the uhid group).
 * Android and the games see that one as an ordinary controller. The real one is disabled in
 * Android while this runs, so games don't pick the silent one as player 1.
 *
 * The virtual controller is a plain HID gamepad: buttons 1..15 become BTN_SOUTH..BTN_THUMBR
 * (the same codes the GameSir sends), sticks X/Y and Z/Rz, triggers Brake/Accelerator and a hat.
 */
final class Pad {
    private static final int EV_SYN = 0, EV_KEY = 1, EV_ABS = 3;
    private static final int UHID_DESTROY = 1, UHID_CREATE2 = 11, UHID_INPUT2 = 12;
    private static final int UHID_EVENT_SIZE = 4380;

    private static final byte[] DESCRIPTOR = bytes(
            0x05, 0x01, 0x09, 0x05, 0xA1, 0x01,                 // Generic Desktop, Gamepad, Application
            0x05, 0x09, 0x19, 0x01, 0x29, 0x0F,                 //   Buttons 1..15
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x0F, 0x81, 0x02,
            0x75, 0x01, 0x95, 0x01, 0x81, 0x03,                 //   1 bit padding
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35,   // X Y Z Rz
            0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02,
            0x05, 0x02, 0x09, 0xC5, 0x09, 0xC4,                 //   Brake, Accelerator
            0x15, 0x00, 0x26, 0xFF, 0x00, 0x75, 0x08, 0x95, 0x02, 0x81, 0x02,
            0x05, 0x01, 0x09, 0x39,                             //   Hat switch
            0x15, 0x00, 0x25, 0x07, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
            0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
            0x65, 0x00, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,     //   4 bits padding
            0xC0);

    private final boolean mSwapAB, mSwapXY;
    /**
     * "Controle como mouse" (Assistir): the left stick moves a mouse, R2 clicks, L2 right-clicks;
     * the right stick is the media remote (up/down volume, right/left next/previous track).
     * The D-pad, A, B, X, Y and the rest stay a controller, so apps' own buttons keep working.
     */
    private final boolean mMouse;
    private Hid mMouseHid, mMediaHid;
    private float mLx, mLy, mRx, mRy, mAccX, mAccY;
    private int mMouseBtns;
    private long mLastTick, mLastVol;
    private boolean mTrackArmed = true;
    /** Consumer control: bit 0 volume up, 1 volume down, 2 next track, 3 previous track. */
    private static final byte[] MEDIA_DESCRIPTOR = bytes(
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x04,
            0x09, 0xE9, 0x09, 0xEA, 0x09, 0xB5, 0x09, 0xB6, 0x81, 0x02,
            0x95, 0x04, 0x81, 0x01,
            0xC0);
    private static final byte[] MOUSE_DESCRIPTOR = bytes(
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01, 0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x05, 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0);
    private final List<Dev> mDevs = new ArrayList<>();
    private volatile boolean mRun;
    private Thread mThread;

    /** One real controller and its virtual twin. */
    private static final class Dev {
        String path, name;
        int androidId = -1;
        boolean disabled;
        FileDescriptor fd, uhid;
        final Map<Integer, int[]> ranges = new HashMap<>();     // ABS code -> {min, max, flat}
        int buttons;                                            // bit n = button n+1
        final byte[] axes = new byte[4];                        // X Y Z Rz, -127..127
        int brake, gas;                                         // 0..255
        int hatX, hatY;
        boolean changed;
    }

    Pad(boolean swapAB, boolean swapXY, boolean mouse) {
        mSwapAB = swapAB;
        mSwapXY = swapXY;
        mMouse = mouse;
    }

    boolean start() {
        for (Dev d : findPads()) {
            try {
                d.fd = Os.open(d.path, OsConstants.O_RDONLY | OsConstants.O_NONBLOCK, 0);
            } catch (ErrnoException e) {
                System.out.println("não abri " + d.path + ": " + e);
                continue;
            }
            try {
                d.uhid = Os.open("/dev/uhid", OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0);
                create(d);
            } catch (Exception e) {
                System.out.println("não criei o controle virtual: " + e);
                Main.send("E não consegui criar o controle virtual: " + e.getMessage());
                close(d);
                continue;
            }
            try {
                Main.Mouse.grab(d.fd);
            } catch (Exception e) {
                System.out.println("não segurei " + d.path + ": " + e);
            }
            d.disabled = enable(d.androidId, false);
            mDevs.add(d);
            System.out.println("controle: " + d.path + " \"" + d.name + "\" id " + d.androidId
                    + (d.disabled ? " (desativado no Android)" : " (não consegui desativar no Android)")
                    + " -> controle virtual");
        }
        if (mDevs.isEmpty()) return false;
        if (mMouse) {
            mMouseHid = new Hid();
            if (!mMouseHid.create("DeXperience Controle como mouse", 0x1209, 0x0def, 0x100, MOUSE_DESCRIPTOR))
                mMouseHid = null;
            mMediaHid = new Hid();
            if (!mMediaHid.create("DeXperience Controle como mouse (mídia)", 0x1209, 0x0df0, 0x100, MEDIA_DESCRIPTOR))
                mMediaHid = null;
        }
        mRun = true;
        mThread = new Thread(this::loop, "pad");
        mThread.start();
        return true;
    }

    void stop() {
        mRun = false;
        if (mThread != null) {
            try { mThread.join(1000); } catch (InterruptedException ignored) { }
        }
        for (Dev d : mDevs) close(d);
        mDevs.clear();
        if (mMouseHid != null) { mMouseHid.destroy(); mMouseHid = null; }
        if (mMediaHid != null) { mMediaHid.destroy(); mMediaHid = null; }
    }

    private static void close(Dev d) {
        if (d.uhid != null) {
            try {
                Os.write(d.uhid, event(UHID_DESTROY).array(), 0, UHID_EVENT_SIZE);
            } catch (Exception ignored) { }
            try { Os.close(d.uhid); } catch (ErrnoException ignored) { }
            d.uhid = null;
        }
        if (d.fd != null) {
            try { Os.close(d.fd); } catch (ErrnoException ignored) { }   // lets the controller go
            d.fd = null;
        }
        if (d.disabled) {
            enable(d.androidId, true);
            d.disabled = false;
        }
    }

    // ---- the virtual controller ----

    private static ByteBuffer event(int type) {
        ByteBuffer b = ByteBuffer.allocate(UHID_EVENT_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, type);
        return b;
    }

    private static void create(Dev d) throws Exception {
        ByteBuffer b = event(UHID_CREATE2);
        b.position(4);
        put(b, "DeXperience Controle (layout Xbox)", 128);
        put(b, "dexperience/pad", 64);
        put(b, "", 64);
        b.putShort((short) DESCRIPTOR.length);
        b.putShort((short) 0x03);          // BUS_USB
        b.putInt(0x1209);                  // pid.codes vendor: nothing special-cased for it
        b.putInt(0x0dec);
        b.putInt(0x0100);
        b.putInt(0);
        b.put(DESCRIPTOR);
        Os.write(d.uhid, b.array(), 0, UHID_EVENT_SIZE);
    }

    private static void put(ByteBuffer b, String s, int size) {
        byte[] t = s.getBytes();
        int start = b.position();
        b.put(t, 0, Math.min(t.length, size - 1));
        b.position(start + size);
    }

    private static final int[][] HAT = {   // [y+1][x+1] -> HID hat value, 8 = centered
            { 7, 0, 1 },
            { 6, 8, 2 },
            { 5, 4, 3 } };

    private static void report(Dev d) throws Exception {
        ByteBuffer b = event(UHID_INPUT2);
        b.position(4);
        b.putShort((short) 9);
        b.put((byte) d.buttons).put((byte) (d.buttons >> 8));
        b.put(d.axes);
        b.put((byte) d.brake).put((byte) d.gas);
        b.put((byte) HAT[d.hatY + 1][d.hatX + 1]);
        Os.write(d.uhid, b.array(), 0, 4 + 2 + 9);
    }

    // ---- turning the real controller off and on in Android ----

    private static boolean enable(int id, boolean on) {
        if (id < 0) return false;
        try {
            Class<?> k = Class.forName("android.hardware.input.InputManager");
            Object im = k.getMethod("getInstance").invoke(null);
            Method m = k.getMethod(on ? "enableInputDevice" : "disableInputDevice", int.class);
            m.invoke(im, id);
            return true;
        } catch (Exception e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            System.out.println((on ? "não reativei " : "não desativei ") + id + ": " + c);
            return false;
        }
    }

    // ---- finding controllers ----

    private static List<Dev> findPads() {
        List<Dev> out = new ArrayList<>();
        try {
            Process p = new ProcessBuilder("getevent", "-p").redirectErrorStream(true).start();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String l;
            Dev d = null;
            boolean inAbs = false, inKey = false, gamepad = false;
            while ((l = r.readLine()) != null) {
                if (l.startsWith("add device")) {
                    if (d != null && gamepad) out.add(d);
                    d = new Dev();
                    d.path = l.substring(l.indexOf(':') + 1).trim();
                    gamepad = inAbs = inKey = false;
                    continue;
                }
                if (d == null) continue;
                String t = l.trim();
                if (t.startsWith("name:")) {
                    d.name = t.substring(5).trim().replace("\"", "");
                } else if (t.startsWith("KEY (0001):")) {
                    inKey = true; inAbs = false;
                    gamepad |= hasGamepadButton(t.substring(11));
                } else if (t.startsWith("ABS (0003):")) {
                    inAbs = true; inKey = false;
                    absLine(d, t.substring(11));
                } else if (t.matches("^[A-Z]{3} \\(\\w{4}\\):.*") || t.startsWith("input props")) {
                    inAbs = inKey = false;
                } else if (inKey) {
                    gamepad |= hasGamepadButton(t);
                } else if (inAbs) {
                    absLine(d, t);
                }
            }
            if (d != null && gamepad) out.add(d);
            p.waitFor();
        } catch (Exception e) {
            System.out.println("não li a lista de dispositivos: " + e);
        }
        // Never take our own virtual controller for a real one.
        out.removeIf(d -> d.name != null && d.name.startsWith("DeXperience"));
        for (Dev d : out) {
            for (int id : android.view.InputDevice.getDeviceIds()) {
                android.view.InputDevice dev = android.view.InputDevice.getDevice(id);
                if (dev != null && dev.getName().equals(d.name) && !dev.isVirtual()
                        && (dev.getSources() & android.view.InputDevice.SOURCE_JOYSTICK)
                                == android.view.InputDevice.SOURCE_JOYSTICK) {
                    d.androidId = id;
                    break;
                }
            }
        }
        return out;
    }

    /** The real controllers' /dev/input paths (for Hotkey, which only reads them). */
    static List<String> padPaths() {
        List<String> out = new ArrayList<>();
        for (Dev d : findPads()) out.add(d.path);
        return out;
    }

    /** BTN_SOUTH .. BTN_THUMBR (0x130..0x13e) in a line of hex key codes. */
    private static boolean hasGamepadButton(String codes) {
        for (String c : codes.trim().split("\\s+")) {
            try {
                int v = Integer.parseInt(c, 16);
                if (v >= 0x130 && v <= 0x13e) return true;
            } catch (NumberFormatException ignored) { }
        }
        return false;
    }

    /** "0000  : value 128, min 0, max 255, fuzz 0, flat 15, resolution 0" */
    private static void absLine(Dev d, String t) {
        t = t.trim();
        int colon = t.indexOf(':');
        if (colon < 0) return;
        try {
            int code = Integer.parseInt(t.substring(0, colon).trim(), 16);
            d.ranges.put(code, new int[] { num(t, "min "), num(t, "max "), num(t, "flat ") });
        } catch (Exception ignored) { }
    }

    private static int num(String t, String key) {
        int i = t.indexOf(key) + key.length();
        int j = i;
        while (j < t.length() && (Character.isDigit(t.charAt(j)) || t.charAt(j) == '-')) j++;
        return Integer.parseInt(t.substring(i, j));
    }

    // ---- passing input along ----

    private void loop() {
        StructPollfd[] polls = new StructPollfd[mDevs.size()];
        for (int i = 0; i < polls.length; i++) {
            polls[i] = new StructPollfd();
            polls[i].fd = mDevs.get(i).fd;
            polls[i].events = (short) OsConstants.POLLIN;
        }
        byte[] buf = new byte[24 * 64];
        byte[] junk = new byte[UHID_EVENT_SIZE];
        while (mRun) {
            try {
                // The kernel queues start/open/close notes for us; nothing to do with them.
                for (Dev d : mDevs) {
                    try { while (Os.read(d.uhid, junk, 0, junk.length) > 0) { } } catch (ErrnoException ignored) { }
                }
                boolean moving = mMouseHid != null && (Math.abs(mLx) > DEAD || Math.abs(mLy) > DEAD || Math.abs(mRx) > 0.5f || Math.abs(mRy) > 0.5f || !mTrackArmed);
                int n0 = Os.poll(polls, moving ? 12 : 200);
                if (mMouseHid != null) mouseTick();
                if (n0 <= 0) continue;
                for (int i = 0; i < polls.length; i++) {
                    if ((polls[i].revents & OsConstants.POLLIN) == 0) continue;
                    Dev d = mDevs.get(i);
                    int n = Os.read(d.fd, buf, 0, buf.length);
                    for (int o = 0; o + 24 <= n; o += 24) {
                        int type = (buf[o + 16] & 0xff) | (buf[o + 17] & 0xff) << 8;
                        int code = (buf[o + 18] & 0xff) | (buf[o + 19] & 0xff) << 8;
                        int value = (buf[o + 20] & 0xff) | (buf[o + 21] & 0xff) << 8
                                | (buf[o + 22] & 0xff) << 16 | (buf[o + 23]) << 24;
                        if (type == EV_KEY) key(d, code, value);
                        else if (type == EV_ABS) abs(d, code, value);
                        else if (type == EV_SYN && d.changed) { report(d); d.changed = false; }
                    }
                }
            } catch (ErrnoException e) {
                if (e.errno != OsConstants.EAGAIN && mRun) {
                    System.out.println("controle desconectado: " + e);
                    Main.send("E controle desconectado");
                    mRun = false;
                }
            } catch (Exception e) {
                System.out.println("erro: " + e);
            }
        }
    }

    private static final int BTN_SOUTH = 0x130, BTN_EAST = 0x131, BTN_NORTH = 0x133, BTN_WEST = 0x134;
    private static final int BTN_TL2 = 0x138, BTN_TR2 = 0x139;

    private int swap(int code) {
        if (mSwapAB && code == BTN_SOUTH) return BTN_EAST;
        if (mSwapAB && code == BTN_EAST) return BTN_SOUTH;
        if (mSwapXY && code == BTN_NORTH) return BTN_WEST;
        if (mSwapXY && code == BTN_WEST) return BTN_NORTH;
        return code;
    }

    private void key(Dev d, int code, int value) {
        if (value == 2) return;                       // auto-repeat
        Hotkey.key(d.path, code, value);
        if (mMouseHid != null && (code == BTN_TL2 || code == BTN_TR2)) {
            click(code == BTN_TR2 ? 1 : 2, value != 0);   // R2: click, L2: right click
            return;
        }
        int bit = swap(code) - BTN_SOUTH;
        if (bit < 0 || bit > 14) return;
        if (value != 0) d.buttons |= 1 << bit; else d.buttons &= ~(1 << bit);
        d.changed = true;
    }

    private void abs(Dev d, int code, int raw) {
        int[] r = d.ranges.get(code);
        float v = r == null || r[1] == r[0] ? 0.5f : (raw - r[0]) / (float) (r[1] - r[0]);   // 0..1
        v = Math.max(0f, Math.min(1f, v));
        if (mMouseHid != null) {
            switch (code) {
                case 0x00: mLx = v * 2 - 1; return;   // left stick: the mouse
                case 0x01: mLy = v * 2 - 1; return;
                case 0x02: mRx = v * 2 - 1; return;   // right stick: media
                case 0x05: mRy = v * 2 - 1; return;
                case 0x09: trigger(1, v); return;     // R2: click
                case 0x0a: trigger(2, v); return;     // L2: right click
                default: break;
            }
        }
        switch (code) {
            case 0x00: d.axes[0] = stick(v); break;   // X
            case 0x01: d.axes[1] = stick(v); break;   // Y
            case 0x02: d.axes[2] = stick(v); break;   // Z (right stick X)
            case 0x05: d.axes[3] = stick(v); break;   // Rz (right stick Y)
            case 0x0a: d.brake = Math.round(v * 255); break;
            case 0x09: d.gas = Math.round(v * 255); break;
            case 0x10: d.hatX = Integer.signum(raw); break;
            case 0x11: d.hatY = Integer.signum(raw); break;
            default: return;
        }
        d.changed = true;
    }

    private static final float DEAD = 0.15f;

    /** Moves the mouse for the time since the last tick, as far as the left stick is pushed. */
    private void mouseTick() {
        long now = System.nanoTime();
        float dt = mLastTick == 0 ? 0 : Math.min(0.05f, (now - mLastTick) / 1e9f);
        mLastTick = now;
        mAccX += speed(mLx) * dt;
        mAccY += speed(mLy) * dt;
        int dx = (int) Math.max(-127, Math.min(127, mAccX)), dy = (int) Math.max(-127, Math.min(127, mAccY));
        mAccX -= dx;
        mAccY -= dy;
        if (dx != 0 || dy != 0) mouse(dx, dy, 0);
        mediaTick(now);
    }

    /** Right stick: held up/down changes the volume step by step, a push right/left skips once. */
    private void mediaTick(long now) {
        if (mMediaHid == null) return;
        boolean vertical = Math.abs(mRy) >= Math.abs(mRx);
        if (vertical && Math.abs(mRy) > 0.6f) {
            if (now - mLastVol > 180_000_000L) {
                media(mRy < 0 ? 1 : 2);               // stick up: louder
                mLastVol = now;
            }
        } else if (!vertical && Math.abs(mRx) > 0.7f) {
            if (mTrackArmed) {
                media(mRx > 0 ? 4 : 8);               // right: next, left: previous
                mTrackArmed = false;
            }
        }
        if (Math.abs(mRx) < 0.3f) mTrackArmed = true;
    }

    private void media(int bit) {
        mMediaHid.input(new byte[] { (byte) bit }, 1);
        mMediaHid.input(new byte[] { 0 }, 1);
    }

    private void click(int bit, boolean down) {
        if (((mMouseBtns & bit) != 0) == down) return;
        if (down) mMouseBtns |= bit; else mMouseBtns &= ~bit;
        mouse(0, 0, 0);
    }

    /** Analog triggers: pressed past the middle, let go below a third (no flicker in between). */
    private void trigger(int bit, float v) {
        if (v > 0.5f) click(bit, true);
        else if (v < 0.3f) click(bit, false);
    }

    /** Pixels per second: slow near the middle for aiming, fast at the edge. */
    private static float speed(float v) {
        float a = Math.abs(v);
        if (a < DEAD) return 0;
        float m = (a - DEAD) / (1 - DEAD);
        return Math.signum(v) * (80 + 1500 * m * m);
    }

    private void mouse(int dx, int dy, int wheel) {
        if (mMouseHid == null) return;
        mMouseHid.input(new byte[] { (byte) mMouseBtns, (byte) dx, (byte) dy, (byte) wheel }, 4);
    }

    private static byte stick(float v) {
        return (byte) Math.round(v * 254 - 127);
    }

    private static byte[] bytes(int... v) {
        byte[] b = new byte[v.length];
        for (int i = 0; i < v.length; i++) b[i] = (byte) v[i];
        return b;
    }
}
