package io.github.uelko.openthermalviewer;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import io.github.uelko.openthermalviewer.core.L;
import io.github.uelko.openthermalviewer.core.UsbPort;

import java.io.IOException;

final class AndroidUsbPort implements UsbPort {
    private final UsbDevice dev;
    private final UsbDeviceConnection con;
    private final UsbInterface ctrl, idle, stream;
    private final UsbEndpoint in;

    AndroidUsbPort(UsbManager manager, UsbDevice dev) throws IOException {
        this.dev = dev;
        ctrl = find(0, 0);
        idle = find(1, 0);
        stream = find(1, 1);
        UsbEndpoint ep = null;
        for (int i = 0; stream != null && i < stream.getEndpointCount(); i++) {
            if (stream.getEndpoint(i).getAddress() == 0x81) ep = stream.getEndpoint(i);
        }
        in = ep;
        if (ctrl == null || idle == null || in == null) {
            throw new IOException(L.s("Unexpected USB interfaces (see diagnostics)", "Unerwartete USB-Schnittstellen (siehe Diagnose)"));
        }
        con = manager.openDevice(dev);
        if (con == null) throw new IOException(L.s("Could not open the device", "Gerät lässt sich nicht öffnen"));
        if (!con.claimInterface(ctrl, true) || !con.claimInterface(idle, true)) {
            con.close();
            throw new IOException(L.s("Camera is in use by another app", "Kamera ist durch eine andere App belegt"));
        }
    }

    private UsbInterface find(int id, int alt) {
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface f = dev.getInterface(i);
            if (f.getId() == id && f.getAlternateSetting() == alt) return f;
        }
        return null;
    }

    static String describe(UsbDevice d) {
        StringBuilder sb = new StringBuilder(String.format("USB %04x:%04x class %02x",
                d.getVendorId(), d.getProductId(), d.getDeviceClass()));
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface f = d.getInterface(i);
            sb.append(String.format("\n  if %d alt %d class %02x/%02x", f.getId(), f.getAlternateSetting(),
                    f.getInterfaceClass(), f.getInterfaceSubclass()));
            for (int e = 0; e < f.getEndpointCount(); e++) {
                UsbEndpoint ep = f.getEndpoint(e);
                sb.append(String.format(" ep %02x type %d max %d", ep.getAddress(), ep.getType(),
                        ep.getMaxPacketSize()));
            }
        }
        return sb.toString();
    }

    /** Android additionally requires the camera permission for USB video class devices. */
    static boolean isVideoClass(UsbDevice d) {
        if (d.getDeviceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        }
        return false;
    }

    @Override public int control(int type, int request, int value, int index, byte[] data, int len, int timeout) {
        return con.controlTransfer(type, request, value, index, data, len, timeout);
    }

    @Override public int bulkIn(byte[] buf, int len, int timeout) {
        return con.bulkTransfer(in, buf, len, timeout);
    }

    @Override public void setStreamAlt(boolean on) throws IOException {
        if (!con.setInterface(on ? stream : idle)) throw new IOException("Changing the alternate setting failed");
    }

    @Override public void close() {
        con.releaseInterface(idle);
        con.releaseInterface(ctrl);
        con.close();
    }
}
