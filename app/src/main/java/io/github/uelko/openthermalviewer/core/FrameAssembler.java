package io.github.uelko.openthermalviewer.core;

/**
 * Assembles bulk packets into frames.
 *
 * One frame = [start marker 12 + pixel data] as one transfer, then [end marker 12].
 * The short 12 byte transfer is the only reliable frame boundary; anything inconsistent is
 * dropped and resynchronised (e.g. after a shutter event, which yields an overlong frame).
 */
public final class FrameAssembler {
    public static final int MARKER = 12;

    public final int w, h, total;
    public int frames, dropped, resyncs;

    private final byte[] buf;
    private int pos;
    private int lastCnt3 = -1;

    public FrameAssembler(int w, int h) {
        this.w = w;
        this.h = h;
        total = 2 * (2 * h + 2) * w + 2 * MARKER;
        buf = new byte[total];
    }

    public void reset() {
        pos = 0;
        lastCnt3 = -1;
    }

    /** Returns the frame once it is complete, otherwise null. */
    public Frame feed(byte[] data, int n) {
        if (n <= 0) return null;
        int end = pos + n;
        if ((n == MARKER && end < total) || (end >= total && n != MARKER) || end > total) {
            pos = 0;
            resyncs++;
            return null;
        }
        System.arraycopy(data, 0, buf, pos, n);
        pos = end;
        if (pos < total) return null;
        pos = 0;

        int tail = total - MARKER;
        for (int i = 2; i < 6; i++) {          // cnt1 must match in both markers
            if (buf[i] != buf[tail + i]) {
                resyncs++;
                return null;
            }
        }
        int cnt3 = u16(tail + 10);             // +40 per frame, wraps at 2048
        if (lastCnt3 >= 0) {
            int gap = (cnt3 - ((lastCnt3 + 40) % 2048) + 2048) % 2048;
            if (gap > 20 && gap < 2048 - 40) dropped += (gap + 20) / 40;
        }
        lastCnt3 = cnt3;
        frames++;

        Frame f = new Frame(w, h);
        int count = w * h, ti = MARKER + 2 * (h + 2) * w;
        for (int i = 0; i < count; i++) {
            f.ir[i] = buf[MARKER + 2 * i];
            f.thermal[i] = (char) u16(ti + 2 * i);
        }
        return f;
    }

    private int u16(int at) {
        return (buf[at] & 0xFF) | (buf[at + 1] & 0xFF) << 8;
    }
}
