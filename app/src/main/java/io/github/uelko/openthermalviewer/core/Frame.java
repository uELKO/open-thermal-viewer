package io.github.uelko.openthermalviewer.core;

/** One sensor frame, unrotated. thermal in 1/64 kelvin (unsigned). */
public final class Frame {
    public final int w, h;
    public final byte[] ir;
    public final char[] thermal;
    /** taken in the 550 °C range; stored per frame so it stays correct after switching */
    public boolean low;

    public Frame(int w, int h) {
        this.w = w;
        this.h = h;
        ir = new byte[w * h];
        thermal = new char[w * h];
    }
}
