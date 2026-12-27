package io.github.uelko.openthermalviewer.core;

/** Command format of the P3 (18 bytes, CRC16/XMODEM over bytes 0..15). */
public final class Protocol {
    public static final int VID = 0x3474;
    public static final int PID_P3 = 0x45A2;

    // {cmdType (BE), param, register, response length}
    public static final int[] READ_NAME = {0x0101, 0x0081, 0x0001, 30};
    public static final int[] READ_VERSION = {0x0101, 0x0081, 0x0002, 12};
    public static final int[] READ_SERIAL = {0x0101, 0x0081, 0x0007, 64};
    public static final int[] READ_HW_VERSION = {0x0101, 0x0081, 0x000A, 64};
    public static final int[] START_STREAM = {0x012F, 0x0081, 0x0000, 1};
    public static final int[] GAIN_LOW = {0x012F, 0x0041, 0x0000, 0};
    public static final int[] GAIN_HIGH = {0x012F, 0x0041, 0x0001, 0};
    public static final int[] SHUTTER = {0x0136, 0x0043, 0x0000, 0};

    // Automatic shutter (FFC). Known from the vendor library, so always verify by reading back.
    public static final int[] AUTO_SHUTTER_OFF = {0x1002, 0x0041, 0x0000, 0};
    public static final int[] AUTO_SHUTTER_ON = {0x1002, 0x0041, 0x0001, 0};
    public static final int[] READ_AUTO_SHUTTER = {0x1002, 0x0081, 0x0001, 1};

    private Protocol() {}

    public static int crc16(byte[] b, int len) {
        int crc = 0;
        for (int n = 0; n < len; n++) {
            crc ^= (b[n] & 0xFF) << 8;
            for (int i = 0; i < 8; i++) {
                crc = ((crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1) & 0xFFFF;
            }
        }
        return crc;
    }

    public static byte[] build(int[] cmd) {
        byte[] b = new byte[18];
        b[0] = (byte) (cmd[0] >> 8);
        b[1] = (byte) cmd[0];
        le16(b, 2, cmd[1]);
        le16(b, 4, cmd[2]);
        le16(b, 12, cmd[3]);
        le16(b, 16, crc16(b, 16));
        return b;
    }

    private static void le16(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
    }
}
