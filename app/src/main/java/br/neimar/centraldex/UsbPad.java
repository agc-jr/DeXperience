package br.neimar.centraldex;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.view.InputDevice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Layout Xbox" for a USB controller (the GameSir X2 Type-C).
 *
 * Android 13 strips the controller's identity from injected button events, and a second,
 * virtual controller next to the real one is ignored by games that only use player 1. So the
 * real one has to leave Android: claiming its USB interface makes the kernel let it go, and it
 * disappears as an input device. Its reports are then read here, the A/B and X/Y bits swapped,
 * and sent to the helper, which plays them back through a virtual HID device with the same
 * descriptor, name and ids. Releasing the interface gives the controller back to Android.
 */
final class UsbPad {
    private static final String ACTION = "br.neimar.centraldex.USB_PERMISSION";
    // Buttons as Linux numbers them on a gamepad: 1 = A (south), 2 = B (east), 4 = X (north), 5 = Y (west).
    private static final int A = 1, B = 2, X = 4, Y = 5;

    private static volatile Thread sThread;
    private static volatile boolean sRun;
    private static BroadcastReceiver sAsk;

    private UsbPad() { }

    /** Starts it if a USB controller is plugged in; false when there is none. */
    static boolean start(Context ctx) {
        final Context c = ctx.getApplicationContext();
        stop();
        final UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        final UsbDevice dev = findController(um);
        if (dev == null) return false;
        if (um.hasPermission(dev)) {
            run(c, um, dev);
            return true;
        }
        sAsk = new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                try { c.unregisterReceiver(this); } catch (RuntimeException ignored) { }
                sAsk = null;
                if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) run(c, um, dev);
                else Prefs.log(c, "layout Xbox: acesso ao controle USB negado");
            }
        };
        IntentFilter f = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(sAsk, f, Context.RECEIVER_NOT_EXPORTED);
        else c.registerReceiver(sAsk, f);
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        um.requestPermission(dev, PendingIntent.getBroadcast(c, 0,
                new Intent(ACTION).setPackage(c.getPackageName()), flags));
        return true;
    }

    static void stop() {
        sRun = false;
        Thread t = sThread;
        if (t != null) {
            try { t.join(1500); } catch (InterruptedException ignored) { }
        }
        sThread = null;
    }

    /** The USB device behind a controller Android knows (same vendor and product ids). */
    private static UsbDevice findController(UsbManager um) {
        List<int[]> pads = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual() || d.getName().startsWith("DeXperience")) continue;
            if ((d.getSources() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
                pads.add(new int[] { d.getVendorId(), d.getProductId() });
        }
        for (UsbDevice u : um.getDeviceList().values()) {
            for (int[] p : pads) {
                if (u.getVendorId() == p[0] && u.getProductId() == p[1]) return u;
            }
        }
        return null;
    }

    private static void run(final Context c, final UsbManager um, final UsbDevice dev) {
        sRun = true;
        Thread t = new Thread(() -> loop(c, um, dev), "usb-pad");
        sThread = t;
        t.start();
    }

    private static void loop(Context c, UsbManager um, UsbDevice dev) {
        UsbDeviceConnection conn = um.openDevice(dev);
        if (conn == null) {
            Prefs.log(c, "layout Xbox: não abri o controle USB");
            return;
        }
        UsbInterface intf = null;
        byte[] desc = null;
        // Find the HID interface that is the gamepad (the GameSir also has a media-keys one).
        for (int i = 0; i < dev.getInterfaceCount() && intf == null; i++) {
            UsbInterface f = dev.getInterface(i);
            if (f.getInterfaceClass() != UsbConstants.USB_CLASS_HID) continue;
            if (!conn.claimInterface(f, true)) continue;
            byte[] d = reportDescriptor(conn, f.getId());
            if (d != null && isGamepad(d)) {
                intf = f;
                desc = d;
            } else {
                conn.releaseInterface(f);
            }
        }
        UsbEndpoint in = null;
        if (intf != null) {
            for (int i = 0; i < intf.getEndpointCount(); i++) {
                UsbEndpoint e = intf.getEndpoint(i);
                if (e.getDirection() == UsbConstants.USB_DIR_IN
                        && e.getType() == UsbConstants.USB_ENDPOINT_XFER_INT) in = e;
            }
        }
        if (intf == null || in == null) {
            if (intf != null) conn.releaseInterface(intf);
            conn.close();
            Prefs.log(c, "layout Xbox: o controle USB não tem a parte de controle que eu conheço");
            HelperLink.send("PAD ON 1 1");     // try the other way
            return;
        }

        Map<Integer, int[]> bits = buttonBits(desc);
        String name = (dev.getManufacturerName() != null ? dev.getManufacturerName() + " " : "")
                + (dev.getProductName() != null ? dev.getProductName() : "Controle");
        int version = 0x0100;
        try {
            String[] v = dev.getVersion().split("\\.");
            version = Integer.parseInt(v[0]) << 8 | Integer.parseInt(v[1], 16);
        } catch (Exception ignored) { }
        boolean ok = HelperLink.send(String.format("HID ON %x %x %x %s %s",
                dev.getVendorId(), dev.getProductId(), version, hex(desc, desc.length), name));
        Prefs.log(c, "layout Xbox: " + name + " pelo USB" + (ok ? "" : " (ajudante não respondeu)"));

        byte[] buf = new byte[Math.max(64, in.getMaxPacketSize())];
        long checked = System.currentTimeMillis();
        while (sRun && ok) {
            int n = conn.bulkTransfer(in, buf, buf.length, 200);
            if (n > 0) {
                swap(buf, n, bits);
                ok = HelperLink.send("R " + hex(buf, n));
            }
            long now = System.currentTimeMillis();
            if (now - checked > 2000) {
                checked = now;
                if (!um.getDeviceList().containsValue(dev)) break;   // unplugged
            }
        }
        HelperLink.send("HID OFF");
        conn.releaseInterface(intf);      // the kernel takes the controller back
        conn.close();
        Prefs.log(c, "layout Xbox: controle devolvido ao Android");
    }

    private static byte[] reportDescriptor(UsbDeviceConnection conn, int intf) {
        byte[] b = new byte[4096];
        // GET_DESCRIPTOR (standard, interface), type 0x22 = HID report
        int n = conn.controlTransfer(0x81, 0x06, 0x2200, intf, b, b.length, 1000);
        if (n <= 0) return null;
        byte[] out = new byte[n];
        System.arraycopy(b, 0, out, 0, n);
        return out;
    }

    /** Generic Desktop usage Gamepad (5) or Joystick (4) at the top. */
    private static boolean isGamepad(byte[] d) {
        for (int i = 0; i + 3 < d.length; i++) {
            if ((d[i] & 0xff) == 0x05 && d[i + 1] == 0x01 && (d[i + 2] & 0xff) == 0x09
                    && (d[i + 3] == 0x05 || d[i + 3] == 0x04)) return true;
        }
        return false;
    }

    /**
     * Where buttons 1, 2, 4 and 5 sit in the input reports: button -> {report id, bit offset}
     * (the offset counts the report id byte when there is one).
     */
    private static Map<Integer, int[]> buttonBits(byte[] d) {
        Map<Integer, int[]> out = new HashMap<>();
        Map<Integer, Integer> offsets = new HashMap<>();
        int page = 0, size = 0, count = 0, id = 0, min = 0, max = 0;
        boolean anyId = false;
        List<Integer> usages = new ArrayList<>();
        int i = 0;
        while (i < d.length) {
            int p = d[i] & 0xff;
            if (p == 0xFE) { i += 3 + (i + 1 < d.length ? d[i + 1] & 0xff : 0); continue; }   // long item
            int len = p & 3;
            if (len == 3) len = 4;
            int type = (p >> 2) & 3, tag = p >> 4;
            int v = 0;
            for (int k = 0; k < len && i + 1 + k < d.length; k++) v |= (d[i + 1 + k] & 0xff) << (8 * k);
            i += 1 + len;
            if (type == 1) {                       // global
                if (tag == 0) page = v;
                else if (tag == 7) size = v;
                else if (tag == 8) { id = v; anyId = true; }
                else if (tag == 9) count = v;
            } else if (type == 2) {                // local
                if (tag == 0) usages.add(len == 4 ? v & 0xffff : v);
                else if (tag == 1) min = v;
                else if (tag == 2) max = v;
            } else if (type == 0) {                // main
                if (tag == 8) {                    // Input
                    int off = offsets.containsKey(id) ? offsets.get(id) : (anyId ? 8 : 0);
                    boolean constant = (v & 1) != 0;
                    if (page == 9 && !constant && size == 1) {
                        for (int k = 0; k < count; k++) {
                            int u = k < usages.size() ? usages.get(k) : min + k;
                            if (usages.isEmpty() && min + k > max) break;
                            out.put(u, new int[] { id, off + k });
                        }
                    }
                    offsets.put(id, off + size * count);
                }
                usages.clear();
                min = max = 0;
            }
        }
        return out;
    }

    private static void swap(byte[] r, int n, Map<Integer, int[]> bits) {
        swapBits(r, n, bits.get(A), bits.get(B));
        swapBits(r, n, bits.get(X), bits.get(Y));
    }

    private static void swapBits(byte[] r, int n, int[] a, int[] b) {
        if (a == null || b == null || a[0] != b[0]) return;
        if (a[0] != 0 && (r[0] & 0xff) != a[0]) return;     // another report
        int ba = a[1], bb = b[1];
        if (ba / 8 >= n || bb / 8 >= n) return;
        boolean va = (r[ba / 8] & (1 << (ba % 8))) != 0, vb = (r[bb / 8] & (1 << (bb % 8))) != 0;
        if (va == vb) return;
        r[ba / 8] ^= (byte) (1 << (ba % 8));
        r[bb / 8] ^= (byte) (1 << (bb % 8));
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String hex(byte[] b, int n) {
        char[] c = new char[n * 2];
        for (int i = 0; i < n; i++) {
            c[i * 2] = HEX[(b[i] >> 4) & 15];
            c[i * 2 + 1] = HEX[b[i] & 15];
        }
        return new String(c);
    }
}
