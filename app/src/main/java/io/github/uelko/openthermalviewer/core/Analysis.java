package io.github.uelko.openthermalviewer.core;

/** Raw values -> °C (emissivity corrected) -> statistics -> colour image. */
public final class Analysis {
    private static final double KELVIN = 273.15;

    /**
     * Low gain does not deliver 1/64 K but is linear to it. Derived from two shots of the same scene in
     * both ranges (one P3, 22..38 °C, residuals mostly below 0.5 K). Beyond that it is an extrapolation.
     */
    private static final double LOW_SLOPE = 4.915, LOW_OFFSET = -877.7;

    public float[] celsius = new float[0];
    public int[] argb = new int[0];
    public int w, h, hiI, loI;
    public float hi, lo, avg, centre;
    public float rangeLo, rangeHi;

    private final float[] table = new float[65536];    // raw -> °C, saves a pow() per pixel
    private float tableE = Float.NaN, tableR = Float.NaN;
    private boolean tableLow;
    private float[] smooth = new float[0], diff = new float[0];   // raw values with fractions
    private float noise = -1;                          // estimated noise of one frame, in raw units
    private boolean restart = true;
    private float[] hold = new float[0];                 // per pixel maximum of smooth
    private boolean holdEmpty = true, holdLow;
    private float[] shown = new float[0];                // what is displayed: smooth or hold
    private float easeLo = Float.NaN, easeHi = Float.NaN;

    public void resetRange() {
        easeLo = easeHi = Float.NaN;
        restart = true;
        noise = -1;
    }

    /** Starts max hold afresh from the current image. */
    public void resetHold() { holdEmpty = true; }

    /** The raw values behind the displayed image, rounded to camera units. */
    public char[] rawValues() {
        char[] r = new char[w * h];
        for (int i = 0; i < r.length; i++) r[i] = (char) Math.min(65535, Math.round(shown[i]));
        return r;
    }

    private void hold(Frame f, boolean on, boolean fresh) {
        if (!on || holdLow != f.low) holdEmpty = true;
        holdLow = f.low;
        if (!on) return;
        if (holdEmpty) System.arraycopy(smooth, 0, hold, 0, hold.length);
        else if (fresh) for (int i = 0; i < hold.length; i++) if (smooth[i] > hold[i]) hold[i] = smooth[i];
        holdEmpty = false;
    }

    /**
     * Temporal noise filter per pixel. Still areas are averaged over many frames; where the 3x3
     * neighbourhood changes by clearly more than the noise, the new frame wins at once (no trailing).
     */
    private void denoise(Frame f, int mode) {
        int n = w * h;
        if (restart || mode == Settings.OFF) {
            for (int i = 0; i < n; i++) smooth[i] = f.thermal[i];
            restart = false;
            return;
        }
        for (int i = 0; i < n; i++) diff[i] = f.thermal[i] - smooth[i];
        float[] sample = new float[n / 11];
        for (int i = 0; i < sample.length; i++) sample[i] = Math.abs(diff[i * 11]);
        java.util.Arrays.sort(sample);
        float s = Math.max(1, sample[sample.length / 2] * 1.48f);
        // Rise slowly only, otherwise the filter would mistake camera motion for noise.
        noise = noise < 0 ? s : noise + (s - noise) * (s < noise ? 0.2f : 0.01f);

        float base = mode == Settings.STRONG ? 0.06f : 0.15f;
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - 1), y1 = Math.min(h - 1, y + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - 1), x1 = Math.min(w - 1, x + 1);
                float m = 0;
                for (int v = y0; v <= y1; v++) for (int u = x0; u <= x1; u++) m += diff[v * w + u];
                m = Math.abs(m) / ((y1 - y0 + 1) * (x1 - x0 + 1)) * 3 / noise;     // in sigmas of the mean
                float k = Math.max(0, Math.min(1, (m - 3) / 3));
                smooth[y * w + x] += diff[y * w + x] * (base + (1 - base) * k);
            }
        }
    }

    /** An extreme marker stays put until another place is clearly hotter/colder. */
    public int sticky(int old, int now, boolean low) {
        if (old < 0 || old >= celsius.length) return now;
        return Math.abs(celsius[now] - celsius[old]) > (low ? 1.5f : 0.3f) ? now : old;
    }

    /** Mean over 3x3 pixels, like the measuring spot of a handheld camera. */
    public float spot(int x, int y) {
        float sum = 0;
        int n = 0;
        for (int v = Math.max(0, y - 1); v <= Math.min(h - 1, y + 1); v++) {
            for (int u = Math.max(0, x - 1); u <= Math.min(w - 1, x + 1); u++) {
                sum += celsius[v * w + u];
                n++;
            }
        }
        return sum / n;
    }

    /** @param fresh new camera frame (true) or just changed settings (false) */
    public void update(Frame f, Settings s, boolean fresh) {
        if (w != f.w || h != f.h) {
            w = f.w;
            h = f.h;
            celsius = new float[w * h];
            argb = new int[w * h];
            smooth = new float[w * h];
            diff = new float[w * h];
            hold = new float[w * h];
            holdEmpty = true;
            hiI = loI = -1;
            resetRange();
        }
        if (tableLow != f.low) resetRange();
        if (tableE != s.emissivity || tableR != s.reflected || tableLow != f.low) {
            buildTable(s.emissivity, s.reflected, f.low);
        }
        if (fresh || restart) denoise(f, s.noiseFilter);
        hold(f, s.maxHold, fresh);
        shown = s.maxHold ? hold : smooth;
        int hiNow = 0, loNow = 0;

        lo = Float.MAX_VALUE;
        hi = -Float.MAX_VALUE;
        double sum = 0;
        for (int i = 0; i < celsius.length; i++) {
            int r = (int) shown[i];
            float c = table[r];
            if (r < 65535) c += (table[r + 1] - c) * (shown[i] - r);
            celsius[i] = c;
            sum += c;
            if (c < lo) { lo = c; loNow = i; }
            if (c > hi) { hi = c; hiNow = i; }
        }
        avg = (float) (sum / celsius.length);
        boolean raw = s.noiseFilter == Settings.OFF;
        hiI = raw ? hiNow : sticky(hiI, hiNow, f.low);
        loI = raw ? loNow : sticky(loI, loNow, f.low);
        centre = spot(w / 2, h / 2);

        if (Float.isNaN(easeLo)) {
            easeLo = lo;
            easeHi = hi;
        } else if (fresh) {
            easeLo += (lo - easeLo) * 0.08f;
            easeHi += (hi - easeHi) * 0.08f;
        }
        if (s.manual) {
            rangeLo = s.fixedLo;
            rangeHi = Math.max(s.fixedHi, s.fixedLo + 0.1f);
        } else {
            rangeLo = s.smooth ? easeLo : lo;
            rangeHi = s.smooth ? easeHi : hi;
            float missing = Math.max(s.minSpan, 0.1f) - (rangeHi - rangeLo);
            if (missing > 0) {                          // widen symmetrically to the minimum span
                rangeLo -= missing / 2;
                rangeHi += missing / 2;
            }
        }
        colour(f, s);
    }

    /** Statistics of a rectangle {x0, y0, x1, y1} (inclusive): {min, max, mean, minIndex, maxIndex}. */
    public float[] region(int[] r) {
        float mn = Float.MAX_VALUE, mx = -Float.MAX_VALUE;
        double sum = 0;
        int mnI = 0, mxI = 0;
        for (int y = r[1]; y <= r[3]; y++) {
            for (int x = r[0]; x <= r[2]; x++) {
                int i = y * w + x;
                float c = celsius[i];
                sum += c;
                if (c < mn) { mn = c; mnI = i; }
                if (c > mx) { mx = c; mxI = i; }
            }
        }
        int n = (r[2] - r[0] + 1) * (r[3] - r[1] + 1);
        return new float[]{mn, mx, (float) (sum / n), mnI, mxI};
    }

    private void colour(Frame f, Settings s) {
        if (s.source == Settings.IR) {
            for (int i = 0; i < argb.length; i++) {
                int v = f.ir[i] & 0xFF;
                argb[i] = 0xFF000000 | v << 16 | v << 8 | v;
            }
            return;
        }
        int[] lut = Palettes.lut(s.palette);
        float inv = 255f / (rangeHi - rangeLo);
        boolean blend = s.source == Settings.BLEND;
        for (int i = 0; i < argb.length; i++) {
            int k = (int) ((celsius[i] - rangeLo) * inv);
            int c = lut[k < 0 ? 0 : k > 255 ? 255 : k];
            if (blend) {
                // IR brightness only modulates the colour, never the readings.
                float m = 0.55f + (f.ir[i] & 0xFF) / 255f * 0.7f;
                int r = Math.min(255, (int) ((c >> 16 & 0xFF) * m));
                int g = Math.min(255, (int) ((c >> 8 & 0xFF) * m));
                int b = Math.min(255, (int) ((c & 0xFF) * m));
                c = 0xFF000000 | r << 16 | g << 8 | b;
            }
            argb[i] = c;
        }
    }

    private void buildTable(float e, float reflected, boolean low) {
        tableLow = low;
        tableE = e;
        tableR = reflected;
        double refl4 = Math.pow(reflected + KELVIN, 4);
        for (int raw = 0; raw < table.length; raw++) {
            double k = raw / 64.0;
            if (low) k = Math.max(0, LOW_SLOPE * k + LOW_OFFSET);
            if (e > 0 && e < 1) {
                double v = (Math.pow(k, 4) - (1 - e) * refl4) / e;
                k = v > 0 ? Math.pow(v, 0.25) : 0;
            }
            table[raw] = (float) (k - KELVIN);
        }
    }
}
