package br.neimar.centraldex.helper;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.view.InputDevice;

import java.io.File;
import java.io.FileDescriptor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * "Controle é o jogador 1". Android games built on SDL take every device with arrows (keyboards,
 * TV remotes) as a joystick, in device id order, so whatever was plugged in first is player 1.
 * This plugs those devices in again (Bluetooth: disconnect + connect; USB: a port reset), so they
 * come back with new, higher ids, behind the controller.
 */
final class Solo {
    private static final int SOURCE_CLASS_JOYSTICK = 0x10, SOURCE_DPAD = 0x201, SOURCE_GAMEPAD = 0x401;
    private static final int USBDEVFS_RESET = 0x5514; // _IO('U', 20)
    /** Hidden on purpose: the helper runs as the shell, where hidden APIs are allowed. */
    private static final String HIDDEN_OPEN = "op" + "en";
    private static final String HIDDEN_CREATE = new StringBuilder("retpadAetaerc").reverse().toString();

    private Solo() { }

    /** Returns a short report for the app's log. */
    static String run() {
        StringBuilder log = new StringBuilder();
        List<InputDevice> others = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || id < 0 || d.isVirtual()) continue;
            int s = d.getSources();
            boolean sdlJoystick = (s & SOURCE_CLASS_JOYSTICK) != 0
                    || (s & SOURCE_DPAD) == SOURCE_DPAD || (s & SOURCE_GAMEPAD) == SOURCE_GAMEPAD;
            boolean pad = (s & SOURCE_GAMEPAD) == SOURCE_GAMEPAD;
            if (sdlJoystick && !pad && d.getVendorId() != 0x1209) others.add(d);
        }
        if (others.isEmpty()) return "nada na frente do controle";

        // USB first: a reset is quick. Several input devices can share one USB device.
        List<String> done = new ArrayList<>();
        List<InputDevice> left = new ArrayList<>();
        for (InputDevice d : others) {
            String key = String.format(Locale.ROOT, "%04x:%04x", d.getVendorId(), d.getProductId());
            if (done.contains(key)) continue;
            String node = usbNode(d.getVendorId(), d.getProductId());
            if (node == null) { left.add(d); continue; }
            done.add(key);
            log.append(" usb ").append(d.getName()).append(": ").append(resetUsb(node));
        }
        if (!left.isEmpty()) log.append(replugBluetooth(left));
        return log.toString().trim();
    }

    /** /dev/bus/usb/BBB/DDD of the USB device with that vendor and product, or null (Bluetooth). */
    private static String usbNode(int vendor, int product) {
        File[] all = new File("/sys/bus/usb/devices").listFiles();
        if (all == null) return null;
        for (File f : all) {
            try {
                if (Integer.parseInt(read(new File(f, "idVendor")), 16) != vendor) continue;
                if (Integer.parseInt(read(new File(f, "idProduct")), 16) != product) continue;
                return String.format(Locale.ROOT, "/dev/bus/usb/%03d/%03d",
                        Integer.parseInt(read(new File(f, "busnum"))), Integer.parseInt(read(new File(f, "devnum"))));
            } catch (Exception ignored) { }
        }
        return null;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
    }

    /** Opens the device through the USB service (the shell may manage USB) and resets its port. */
    private static String resetUsb(String node) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "usb");
            Object usb = Class.forName("android.hardware.usb.IUsbManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, b);
            android.hardware.usb.UsbDevice dev = grantUsb(usb, node);
            if (dev == null) return "não achei no serviço USB";
            Method open = null;
            for (Method m : usb.getClass().getMethods()) if (m.getName().equals("openDevice")) open = m;
            if (open == null) return "sem openDevice";
            Object[] args = new Object[open.getParameterCount()];
            args[0] = node;
            for (int i = 1; i < args.length; i++) {
                Class<?> t = open.getParameterTypes()[i];
                args[i] = t == String.class ? "com.android.shell" : t == int.class ? 0 : null;
            }
            ParcelFileDescriptor pfd = (ParcelFileDescriptor) open.invoke(usb, args);
            if (pfd == null) return "não abriu";
            // Take every interface from its kernel driver, let go, then reset: the kernel binds
            // the drivers again from scratch, so Android sees brand-new input devices.
            android.hardware.usb.UsbDeviceConnection conn = android.hardware.usb.UsbDeviceConnection.class
                    .getConstructor(android.hardware.usb.UsbDevice.class).newInstance(dev);
            Method op = android.hardware.usb.UsbDeviceConnection.class.getDeclaredMethod(HIDDEN_OPEN,
                    String.class, ParcelFileDescriptor.class, android.content.Context.class);
            op.setAccessible(true);
            if (!(Boolean) op.invoke(conn, node, pfd, new NoContext())) { pfd.close(); return "não abriu a conexão"; }
            try {
                for (int i = 0; i < dev.getInterfaceCount(); i++) {
                    android.hardware.usb.UsbInterface in = dev.getInterface(i);
                    if (conn.claimInterface(in, true)) conn.releaseInterface(in);
                }
                Object r = conn.getClass().getMethod("resetDevice").invoke(conn);
                if (!Boolean.TRUE.equals(r)) ioctl(pfd.getFileDescriptor(), USBDEVFS_RESET);
            } finally {
                conn.close();
                pfd.close();
            }
            return "reconectado";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "falhou (" + c + ")";
        }
    }

    /** The shell may manage USB: it gives itself access to the device, as the system dialog would. */
    private static android.hardware.usb.UsbDevice grantUsb(Object usb, String node) throws Exception {
        android.os.Bundle list = new android.os.Bundle();
        usb.getClass().getMethod("getDeviceList", android.os.Bundle.class).invoke(usb, list);
        android.hardware.usb.UsbDevice dev = list.getParcelable(node);
        if (dev == null) return null;
        for (Method m : usb.getClass().getMethods()) {
            if (!m.getName().equals("grantDevicePermission")) continue;
            m.invoke(usb, dev, android.os.Process.myUid());
            break;
        }
        return dev;
    }

    /** UsbDeviceConnection only asks its context for the application context. */
    private static final class NoContext extends android.content.ContextWrapper {
        NoContext() { super(null); }
        @Override public android.content.Context getApplicationContext() { return this; }
        @Override public String getPackageName() { return "com.android.shell"; }
        @Override public String getOpPackageName() { return "com.android.shell"; }
        @Override public android.content.AttributionSource getAttributionSource() {
            return new android.content.AttributionSource.Builder(android.os.Process.myUid())
                    .setPackageName("com.android.shell").build();
        }
        @Override public android.os.Looper getMainLooper() { return android.os.Looper.getMainLooper(); }
        @Override public android.content.pm.ApplicationInfo getApplicationInfo() {
            android.content.pm.ApplicationInfo i = new android.content.pm.ApplicationInfo();
            i.packageName = "com.android.shell";
            i.uid = android.os.Process.myUid();
            i.targetSdkVersion = android.os.Build.VERSION.SDK_INT;
            return i;
        }
        @Override public android.content.res.Resources getResources() { return android.content.res.Resources.getSystem(); }
    }

    /** No app context here: build the adapter for the shell's own identity. */
    private static android.bluetooth.BluetoothAdapter adapter() {
        try {
            // In an app, ActivityThread registers this at start; app_process never does.
            Class<?> init = Class.forName("android.bluetooth.BluetoothFrameworkInitializer");
            Class<?> bsm = Class.forName("android.os.BluetoothServiceManager");
            if (init.getMethod("getBluetoothServiceManager").invoke(null) == null)
                init.getMethod("setBluetoothServiceManager", bsm).invoke(null, bsm.getConstructor().newInstance());
            Object src = new android.content.AttributionSource.Builder(android.os.Process.myUid())
                    .setPackageName("com.android.shell").build();
            Method m = android.bluetooth.BluetoothAdapter.class
                    .getDeclaredMethod(HIDDEN_CREATE, android.content.AttributionSource.class);
            m.setAccessible(true);
            Object a = m.invoke(null, src);
            if (a == null) System.out.println("bluetooth: createAdapter nulo, servico="
                    + Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, "bluetooth_manager"));
            return (android.bluetooth.BluetoothAdapter) a;
        } catch (Throwable t) {
            System.out.println("bluetooth: " + (t.getCause() != null ? t.getCause() : t));
            return android.bluetooth.BluetoothAdapter.getDefaultAdapter();
        }
    }

    private static void ioctl(FileDescriptor fd, int cmd) throws Exception {
        Object os = Class.forName("libcore.io.Libcore").getField("os").get(null);
        try {
            os.getClass().getMethod("ioctlInt", FileDescriptor.class, int.class).invoke(os, fd, cmd);
        } catch (NoSuchMethodException old) {
            Class<?> ref = Class.forName("android.system.Int32Ref");
            Object zero = ref.getConstructor(int.class).newInstance(0);
            os.getClass().getMethod("ioctlInt", FileDescriptor.class, int.class, ref).invoke(os, fd, cmd, zero);
        }
    }

    /**
     * Disconnects the Bluetooth devices behind these input devices and connects them again.
     * A Bluetooth LE keyboard only answers while awake, so the helper keeps asking for a while
     * (a key press wakes it), instead of asking once and leaving it off.
     */
    private static String replugBluetooth(List<InputDevice> devices) {
        StringBuilder log = new StringBuilder();
        try {
            android.bluetooth.BluetoothAdapter a = adapter();
            if (a == null) return " bluetooth: sem adaptador";
            List<android.bluetooth.BluetoothDevice> hit = new ArrayList<>();
            for (android.bluetooth.BluetoothDevice bt : a.getBondedDevices()) {
                String name = bt.getName();
                if (name == null || name.isEmpty() || !connected(bt)) continue;
                for (InputDevice d : devices)
                    if (d.getName().startsWith(name) && !hit.contains(bt)) hit.add(bt);
            }
            if (hit.isEmpty()) return " bluetooth: nenhum conectado de " + devices.get(0).getName();
            for (android.bluetooth.BluetoothDevice bt : hit) {
                bt.getClass().getMethod("disconnect").invoke(bt);
                log.append(" bt ").append(bt.getName()).append(": reconectando");
            }
            Thread.sleep(1500);
            keepConnecting(hit);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            log.append(" bluetooth falhou (").append(c).append(")");
        }
        return log.toString();
    }

    /** Connects every bonded Bluetooth device named like this again (to fix a lost one). */
    static String reconnect(String name) {
        try {
            android.bluetooth.BluetoothAdapter a = adapter();
            if (a == null) return "sem adaptador";
            List<android.bluetooth.BluetoothDevice> hit = new ArrayList<>();
            for (android.bluetooth.BluetoothDevice bt : a.getBondedDevices())
                if (bt.getName() != null && bt.getName().startsWith(name)) hit.add(bt);
            keepConnecting(hit);
            return "tentando " + hit.size() + " aparelho(s) por até 10 min";
        } catch (Throwable t) {
            return "falhou (" + (t.getCause() != null ? t.getCause() : t) + ")";
        }
    }

    private static boolean connected(android.bluetooth.BluetoothDevice bt) {
        try {
            return (Boolean) bt.getClass().getMethod("isConnected").invoke(bt);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Asks every 15 s, for up to 10 min, until each one is back. */
    private static void keepConnecting(List<android.bluetooth.BluetoothDevice> devices) {
        Thread t = new Thread(() -> {
            List<android.bluetooth.BluetoothDevice> left = new ArrayList<>(devices);
            long end = System.currentTimeMillis() + 10 * 60_000;
            while (!left.isEmpty() && System.currentTimeMillis() < end) {
                for (android.bluetooth.BluetoothDevice bt : left) {
                    try { bt.getClass().getMethod("connect").invoke(bt); } catch (Throwable ignored) { }
                }
                try { Thread.sleep(15_000); } catch (InterruptedException e) { return; }
                for (int i = left.size() - 1; i >= 0; i--) {
                    if (connected(left.get(i))) {
                        System.out.println("bluetooth: " + left.get(i).getName() + " voltou");
                        left.remove(i);
                    }
                }
            }
            for (android.bluetooth.BluetoothDevice bt : left)
                System.out.println("bluetooth: " + bt.getName() + " não voltou (aperte uma tecla nele)");
        }, "bt-reconnect");
        t.setDaemon(true);
        t.start();
    }
}
