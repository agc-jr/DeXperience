package br.neimar.centraldex.helper;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.FileDescriptor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A virtual USB HID device through uhid (the shell user is in the uhid group), fed by the app.
 *
 * Used for "Layout Xbox": the app takes the real controller off Android by claiming its USB
 * interface, reads its reports, swaps the button bits and sends them here; this device has the
 * real one's descriptor, name and ids, so Android and the games see the same controller, with
 * the buttons in the other places.
 */
final class Hid {
    private static final int UHID_DESTROY = 1, UHID_CREATE2 = 11, UHID_INPUT2 = 12;
    private static final int UHID_EVENT_SIZE = 4380;

    private FileDescriptor mFd;
    private final byte[] mOut = new byte[UHID_EVENT_SIZE];
    private final byte[] mJunk = new byte[UHID_EVENT_SIZE];

    boolean create(String name, int vendor, int product, int version, byte[] descriptor) {
        try {
            mFd = Os.open("/dev/uhid", OsConstants.O_RDWR | OsConstants.O_NONBLOCK, 0);
            ByteBuffer b = ByteBuffer.allocate(UHID_EVENT_SIZE).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(UHID_CREATE2);
            put(b, name, 128);
            put(b, "dexperience/hid", 64);
            put(b, "", 64);
            b.putShort((short) descriptor.length);
            b.putShort((short) 0x03);          // BUS_USB
            b.putInt(vendor);
            b.putInt(product);
            b.putInt(version);
            b.putInt(0);
            b.put(descriptor);
            Os.write(mFd, b.array(), 0, UHID_EVENT_SIZE);
            System.out.println("controle virtual criado: \"" + name + "\" "
                    + Integer.toHexString(vendor) + ":" + Integer.toHexString(product)
                    + " (" + descriptor.length + " bytes de descritor)");
            return true;
        } catch (Exception e) {
            System.out.println("não criei o controle virtual: " + e);
            destroy();
            return false;
        }
    }

    void input(byte[] report, int len) {
        if (mFd == null) return;
        try {
            // The kernel queues start/open/close notes for us; nothing to do with them.
            try { while (Os.read(mFd, mJunk, 0, mJunk.length) > 0) { } } catch (ErrnoException ignored) { }
            ByteBuffer b = ByteBuffer.wrap(mOut).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(0, UHID_INPUT2);
            b.putShort(4, (short) len);
            System.arraycopy(report, 0, mOut, 6, len);
            Os.write(mFd, mOut, 0, 6 + len);
        } catch (Exception e) {
            System.out.println("relatório recusado: " + e);
        }
    }

    void destroy() {
        if (mFd == null) return;
        try {
            ByteBuffer b = ByteBuffer.allocate(UHID_EVENT_SIZE).order(ByteOrder.LITTLE_ENDIAN);
            b.putInt(UHID_DESTROY);
            Os.write(mFd, b.array(), 0, UHID_EVENT_SIZE);
        } catch (Exception ignored) { }
        try { Os.close(mFd); } catch (ErrnoException ignored) { }
        mFd = null;
        System.out.println("controle virtual removido");
    }

    private static void put(ByteBuffer b, String s, int size) {
        byte[] t = s.getBytes();
        int start = b.position();
        b.put(t, 0, Math.min(t.length, size - 1));
        b.position(start + size);
    }

    static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
