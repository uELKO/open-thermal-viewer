package io.github.uelko.openthermalviewer.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Everything needed to evaluate a photo again: raw sensor data plus the evaluation settings.
 * Stored inside the PNG as a private ancillary chunk, which other programs simply ignore.
 */
public final class Capture {
    private static final int VERSION = 1, MAX_ITEMS = 64;
    private static final byte[] CHUNK = {'t', 'h', 'R', 'm'};
    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};

    public int w, h;
    public byte[] ir;
    public char[] thermal;                               // 1/64 K as sent by the camera, unrotated
    public boolean low, maxHold;
    public long time;                                    // ms since 1970
    public int rotation;                                 // upright orientation
    public float emissivity, reflected, lo, hi, minSpan;
    public int palette, source;
    public boolean manual, markers;
    public int[][] spots = {}, regions = {};

    public byte[] encode() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            bytes.write(VERSION);
            DataOutputStream o = new DataOutputStream(new DeflaterOutputStream(bytes));
            o.writeShort(w);
            o.writeShort(h);
            o.writeBoolean(low);
            o.writeBoolean(maxHold);
            o.writeLong(time);
            o.writeShort(rotation);
            o.writeFloat(emissivity);
            o.writeFloat(reflected);
            o.writeBoolean(manual);
            o.writeFloat(lo);
            o.writeFloat(hi);
            o.writeFloat(minSpan);
            o.writeByte(palette);
            o.writeByte(source);
            o.writeBoolean(markers);
            items(o, spots);
            items(o, regions);
            o.write(ir);
            byte[] t = new byte[thermal.length * 2];
            for (int i = 0; i < thermal.length; i++) {
                t[i] = (byte) (thermal[i] >> 8);         // split planes compress better
                t[thermal.length + i] = (byte) thermal[i];
            }
            o.write(t);
            o.close();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);          // cannot happen in memory
        }
    }

    /** @throws IOException if the data is damaged or from a newer version */
    public static Capture decode(byte[] data) throws IOException {
        if (data.length < 1 || data[0] != VERSION) throw new IOException("Unknown capture version");
        DataInputStream in = new DataInputStream(new InflaterInputStream(
                new ByteArrayInputStream(data, 1, data.length - 1)));
        Capture c = new Capture();
        c.w = in.readUnsignedShort();
        c.h = in.readUnsignedShort();
        if (c.w < 16 || c.h < 16 || c.w > 1024 || c.h > 1024) throw new IOException("Bad size");
        c.low = in.readBoolean();
        c.maxHold = in.readBoolean();
        c.time = in.readLong();
        c.rotation = in.readUnsignedShort() / 90 % 4 * 90;
        c.emissivity = finite(in.readFloat(), 0.1f, 1);
        c.reflected = finite(in.readFloat(), -40, 600);
        c.manual = in.readBoolean();
        c.lo = finite(in.readFloat(), -40, 600);
        c.hi = finite(in.readFloat(), -40, 600);
        c.minSpan = finite(in.readFloat(), 0, 100);
        c.palette = Math.min(in.readUnsignedByte(), Palettes.COUNT - 1);
        c.source = Math.min(in.readUnsignedByte(), Settings.IR);
        c.markers = in.readBoolean();
        c.spots = items(in, 2, c.w, c.h);
        c.regions = items(in, 4, c.w, c.h);
        int n = c.w * c.h;
        c.ir = new byte[n];
        in.readFully(c.ir);
        byte[] t = new byte[n * 2];
        in.readFully(t);
        c.thermal = new char[n];
        for (int i = 0; i < n; i++) c.thermal[i] = (char) ((t[i] & 0xFF) << 8 | t[n + i] & 0xFF);
        return c;
    }

    private static float finite(float v, float min, float max) throws IOException {
        if (!(v >= min && v <= max)) throw new IOException("Bad value");
        return v;
    }

    private static void items(DataOutputStream o, int[][] list) throws IOException {
        o.writeByte(list.length);
        for (int[] e : list) for (int v : e) o.writeShort(v);
    }

    private static int[][] items(DataInputStream in, int size, int w, int h) throws IOException {
        int n = in.readUnsignedByte();
        if (n > MAX_ITEMS) throw new IOException("Too many measurements");
        int[][] list = new int[n][size];
        for (int[] e : list) {
            for (int i = 0; i < size; i++) {
                e[i] = in.readUnsignedShort();
                if (e[i] >= (i % 2 == 0 ? w : h)) throw new IOException("Measurement outside the image");
            }
            if (size == 4 && (e[0] > e[2] || e[1] > e[3])) throw new IOException("Bad area");
        }
        return list;
    }

    // ---- PNG ---------------------------------------------------------------

    /** Returns the PNG with this capture inserted in front of its final chunk. */
    public byte[] intoPng(byte[] png) throws IOException {
        int end = png.length - 12;                       // IEND: length, type, CRC
        if (end < 8 || png[end + 4] != 'I' || png[end + 5] != 'E' || png[end + 6] != 'N' || png[end + 7] != 'D') {
            throw new IOException("Not a complete PNG");
        }
        byte[] data = encode();
        CRC32 crc = new CRC32();
        crc.update(CHUNK);
        crc.update(data);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(png.length + data.length + 12);
        DataOutputStream o = new DataOutputStream(bytes);
        o.write(png, 0, end);
        o.writeInt(data.length);
        o.write(CHUNK);
        o.write(data);
        o.writeInt((int) crc.getValue());
        o.write(png, end, 12);
        return bytes.toByteArray();
    }

    /** @return the embedded capture, or null if the PNG has none */
    public static Capture fromPng(byte[] png) throws IOException {
        for (int i = 0; i < 8; i++) if (png.length < 8 || png[i] != SIGNATURE[i]) return null;
        int at = 8;
        while (at + 12 <= png.length) {
            int len = (png[at] & 0xFF) << 24 | (png[at + 1] & 0xFF) << 16 | (png[at + 2] & 0xFF) << 8 | png[at + 3] & 0xFF;
            if (len < 0 || len > png.length - at - 12) throw new IOException("Damaged PNG");
            boolean ours = true;
            for (int i = 0; i < 4; i++) ours &= png[at + 4 + i] == CHUNK[i];
            if (ours) {
                byte[] data = new byte[len];
                System.arraycopy(png, at + 8, data, 0, len);
                return decode(data);
            }
            at += len + 12;
        }
        return null;
    }
}
