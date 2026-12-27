package io.github.uelko.openthermalviewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import io.github.uelko.openthermalviewer.core.L;
import io.github.uelko.openthermalviewer.core.Analysis;
import io.github.uelko.openthermalviewer.core.Capture;
import io.github.uelko.openthermalviewer.core.Frame;
import io.github.uelko.openthermalviewer.core.Palettes;
import io.github.uelko.openthermalviewer.core.Settings;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Thermal image with readings, scale, spots, areas and gestures. UI thread only.
 *
 * The camera is rigidly attached to the phone, so the image stays correct relative to the display
 * however it is held. The layout is always portrait; only texts turn, by {@link #ui} degrees.
 */
public final class ThermalView extends View {
    public interface Callbacks {
        void onMessageTapped();
        void onRangeModeTapped();
        /** a number below the scale was tapped */
        void onRangeValueTapped(boolean high);
    }

    /** Receives the annotated image of every camera frame while a video is being recorded. */
    public interface FrameSink {
        /** @return null to skip this frame */
        Canvas lock();
        void post(Canvas c);
    }

    static final int BG = 0xFF0E1114, TEXT = 0xFFF2F4F5, DIM = 0xFF9AA4AC;
    static final int HOT = 0xFFFF6B57, COLD = 0xFF5CB2FF, SPOT = 0xFFFFE08A, REGION = 0xFFB8F5C4;
    public static final float GAP = 0.5f, T_MIN = -40, T_MAX = 600;
    private static final Object MAX = new Object(), MIN = new Object(), CENTRE = new Object(), RANGE = new Object();
    private static final int MAX_SPOTS = 6, MAX_REGIONS = 4;
    private static final int NONE = 0, MOVE_SPOT = 1, MOVE_REGION = 2, SIZE_REGION = 3, DRAFT = 4,
            LOW = 5, HIGH = 6, LEVEL = 7, FOOT = 8;

    public Settings settings = new Settings();
    public Callbacks callbacks;

    private final Analysis a = new Analysis();
    private Frame frame;
    private Bitmap bmp;
    private boolean frozen;
    private String message, hint, toast;
    private String[] warnings = {};
    private FrameSink sink;
    private int sinkRotation;
    private String recording;
    private Capture loaded;                              // photo under evaluation, null when live
    private long holdSince;
    private final RectF holdPill = new RectF();
    private int ui;

    private final List<int[]> spots = new ArrayList<int[]>();      // sensor coordinates {x, y}
    private final List<int[]> regions = new ArrayList<int[]>();    // {x0, y0, x1, y1} inclusive
    private final List<RectF> regionLabels = new ArrayList<RectF>();
    private final Matrix toScreen = new Matrix(), toSensor = new Matrix();
    private final RectF area = new RectF(), clip = new RectF(), chip = new RectF();
    private final RectF bar = new RectF();
    private float footTop, domainLo, domainHi;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), img = new Paint();
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final float density;

    // Steady display: averaged values per measurement, text refreshed at most four times a second
    private final IdentityHashMap<Object, float[]> readings = new IdentityHashMap<Object, float[]>();
    private boolean fresh, tick;
    private long lastTick, holdUntil;

    // Overlay drawing context: screen or saved photo
    private float d;
    private int textRot;
    private RectF bounds;

    private float zoom = 1, panX, panY;
    private int action;
    private int[] target;
    private int ancX, ancY, offX, offY;
    private float downX, downY, lastX, lastY, startLo, startHi;
    private boolean moved, pinched;
    private final ScaleGestureDetector pinch;

    public ThermalView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector g) {
                float old = zoom;
                zoom = Math.max(1, Math.min(8, zoom * g.getScaleFactor()));
                float k = zoom / old;
                float fx = g.getFocusX() - area.centerX(), fy = g.getFocusY() - area.centerY();
                panX = fx - (fx - panX) * k;
                panY = fy - (fy - panY) * k;
                invalidate();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);               // otherwise a quick double tap zooms
    }

    /** Keeps the back gesture away from the sliders at the screen edge (API 29, missing in the old SDK). */
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        try {
            List<android.graphics.Rect> r = new ArrayList<android.graphics.Rect>();
            r.add(new android.graphics.Rect(0, h - Math.round(dp(94)), w, h));
            View.class.getMethod("setSystemGestureExclusionRects", List.class).invoke(this, r);
        } catch (Exception ignored) { }
    }

    // ---- State -----------------------------------------------------------

    public void setFrame(Frame f) {
        long now = System.nanoTime() / 1000000L;
        if (frozen || now < holdUntil) return;
        f.low = settings.lowGain;
        frame = f;
        fresh = true;
        if (now - lastTick >= 250) {
            tick = true;
            lastTick = now;
        }
        refresh(true);
    }

    /** Skips frames for a moment, e.g. while the camera switches its range. */
    public void hold(int ms) {
        holdUntil = System.nanoTime() / 1000000L + ms;
    }

    /**
     * Steadied display value no. slot (0..2) of a measurement: moving average over about half a second;
     * real jumps show up immediately.
     */
    private float steady(Object key, int slot, float v) {
        if (settings.noiseFilter == Settings.OFF) return v;
        float[] r = readings.get(key);
        if (r == null) {
            r = new float[]{Float.NaN, 0, Float.NaN, 0, Float.NaN, 0, -1, -1};
            readings.put(key, r);
        }
        int i = slot * 2;
        if (Float.isNaN(r[i]) || Math.abs(v - r[i]) > (frame.low ? 4 : 1)) {
            r[i] = r[i + 1] = v;
        } else if (fresh) {
            r[i] += (v - r[i]) * 0.1f;
            if (tick) r[i + 1] = r[i];
        }
        return r[i + 1];
    }

    /** Holds the markers inside an area just like the global max/min markers. */
    private int steadyIndex(int[] region, int slot, int now) {
        float[] r = readings.get(region);
        if (r == null) return now;
        int old = (int) r[slot], x = old % a.w, y = old / a.w;
        boolean inside = old >= 0 && x >= region[0] && x <= region[2] && y >= region[1] && y <= region[3];
        r[slot] = inside ? a.sticky(old, now, frame.low) : now;
        return (int) r[slot];
    }

    /** Recomputes after a settings change, also while frozen. */
    public void refresh(boolean fresh) {
        if (!fresh) readings.clear();
        if (frame != null) {
            a.update(frame, settings, fresh);
            if (bmp == null || bmp.getWidth() != a.w || bmp.getHeight() != a.h) {
                bmp = Bitmap.createBitmap(a.w, a.h, Bitmap.Config.ARGB_8888);
                clearMeasurements();
            }
            bmp.setPixels(a.argb, 0, a.w, 0, 0, a.w, a.h);
        }
        invalidate();
    }

    public void setUi(int degrees) {
        // A photo stays upright for the reader; live, the camera turns together with the phone.
        if (loaded != null && degrees != ui) {
            settings.rotation = (settings.rotation + degrees - ui + 360) % 360;
            zoom = 1;
            panX = panY = 0;
        }
        ui = degrees;
        invalidate();
    }

    public void setFrozen(boolean on) {
        frozen = on;
        invalidate();
    }

    public boolean isFrozen() { return frozen; }
    public boolean hasFrame() { return frame != null; }
    public void resetRange() { a.resetRange(); }
    public boolean isMeasuring() { return !spots.isEmpty() || !regions.isEmpty(); }

    // ---- Max hold ------------------------------------------------------------

    public void setMaxHold(boolean on) {
        settings.maxHold = on;
        restartHold();
    }

    public void restartHold() {
        holdSince = System.nanoTime();
        a.resetHold();
        refresh(false);
    }

    // ---- Captures ------------------------------------------------------------

    /** Raw data, settings and measurements of the image shown, or null without an image. */
    public Capture capture() {
        if (frame == null) return null;
        Capture c = new Capture();
        c.w = a.w;
        c.h = a.h;
        c.ir = frame.ir;
        c.thermal = a.rawValues();
        c.low = frame.low;
        c.maxHold = loaded != null ? loaded.maxHold : settings.maxHold;
        c.time = loaded != null ? loaded.time : System.currentTimeMillis();
        c.rotation = exportRotation();
        c.emissivity = settings.emissivity;
        c.reflected = settings.reflected;
        c.manual = settings.manual;
        c.lo = settings.fixedLo;
        c.hi = settings.fixedHi;
        c.minSpan = settings.minSpan;
        c.palette = settings.palette;
        c.source = settings.source;
        c.markers = settings.markers;
        c.spots = copy(spots);
        c.regions = copy(regions);
        return c;
    }

    private static int[][] copy(List<int[]> list) {
        int[][] r = new int[list.size()][];
        for (int i = 0; i < r.length; i++) r[i] = list.get(i).clone();
        return r;
    }

    /** Shows a saved photo for evaluation instead of live frames. */
    public void load(Capture c) {
        loaded = c;
        settings.noiseFilter = Settings.OFF;             // already filtered when it was taken
        settings.emissivity = c.emissivity;
        settings.reflected = c.reflected;
        settings.manual = c.manual;
        settings.fixedLo = c.lo;
        settings.fixedHi = c.hi;
        settings.minSpan = c.minSpan;
        settings.palette = c.palette;
        settings.source = c.source;
        settings.markers = c.markers;
        settings.rotation = (c.rotation + ui) % 360;
        Frame f = new Frame(c.w, c.h);
        System.arraycopy(c.ir, 0, f.ir, 0, f.ir.length);
        System.arraycopy(c.thermal, 0, f.thermal, 0, f.thermal.length);
        f.low = c.low;
        frame = f;
        domainLo = domainHi = 0;
        zoom = 1;
        panX = panY = 0;
        a.resetRange();
        refresh(true);
        clearMeasurements();                             // after refresh, which clears on a size change
        for (int[] s : c.spots) spots.add(s.clone());
        for (int[] r : c.regions) regions.add(r.clone());
    }

    /** Turns a loaded photo by 90 degrees. */
    public void turnPhoto() {
        settings.rotation = (settings.rotation + 90) % 360;
        resetZoom();
    }

    public void setMessage(String title, String sub) {
        message = title;
        hint = sub;
        invalidate();
    }

    public void setWarnings(String... w) {
        warnings = w;
        invalidate();
    }

    private final Runnable hideToast = new Runnable() {
        @Override public void run() {
            toast = null;
            invalidate();
        }
    };

    /** Own hint instead of a Toast, which would lie on its side when the phone is held sideways. */
    public void showToast(String s) {
        toast = s;
        removeCallbacks(hideToast);
        postDelayed(hideToast, 2500);
        invalidate();
    }

    public void clearMeasurements() {
        spots.clear();
        regions.clear();
        invalidate();
    }

    public void resetZoom() {
        zoom = 1;
        panX = panY = 0;
        invalidate();
    }

    /** Starts manual mode from the range currently shown, or returns to auto. */
    public void setManual(boolean on) {
        if (on && !settings.manual && frame != null) {
            settings.fixedLo = a.rangeLo;
            settings.fixedHi = a.rangeHi;
        }
        settings.manual = on;
        fitDomain();
        refresh(false);
    }

    /** Sets one limit; the other one moves out of the way if necessary. */
    public void setLimit(boolean high, float v) {
        v = Math.max(T_MIN, Math.min(T_MAX, v));
        if (high) {
            settings.fixedHi = Math.max(v, T_MIN + GAP);
            settings.fixedLo = Math.min(settings.fixedLo, settings.fixedHi - GAP);
        } else {
            settings.fixedLo = Math.min(v, T_MAX - GAP);
            settings.fixedHi = Math.max(settings.fixedHi, settings.fixedLo + GAP);
        }
        fitDomain();
        refresh(false);
    }

    /** Slider travel: some headroom on both sides of the chosen range. */
    private void fitDomain() {
        float pad = Math.max(3, (settings.fixedHi - settings.fixedLo) * 0.5f);
        domainLo = Math.max(T_MIN, settings.fixedLo - pad);
        domainHi = Math.min(T_MAX, settings.fixedHi + pad);
    }

    // ---- Drawing ----------------------------------------------------------

    private float dp(float v) { return v * density; }

    private boolean turned() { return ui % 180 != 0; }

    /** Rotation helpers: a vector as seen by the reader, in drawing coordinates. */
    private static float vx(int rot, float x, float y) {
        return rot == 90 ? -y : rot == 180 ? -x : rot == 270 ? y : x;
    }

    private static float vy(int rot, float x, float y) {
        return rot == 90 ? x : rot == 180 ? -y : rot == 270 ? -x : y;
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(BG);
        float w = getWidth(), h = getHeight();
        footTop = h - dp(90);
        area.set(0, dp(96), w, footTop);
        bar.set(dp(28), footTop + dp(10), w - dp(28), footTop + dp(24));
        d = density;
        textRot = ui;

        chip.setEmpty();
        holdPill.setEmpty();
        if (frame != null) {
            layoutImage();
            bounds = clip;
            c.save();
            c.clipRect(clip);
            drawImage(c, toScreen);
            drawOverlay(c, toScreen, true);
            c.restore();
            drawScale(c);

            if (zoom > 1.01f) chip.set(pill(c, String.format(Locale.getDefault(), L.s("%.1f×  reset", "%.1f×  zurücksetzen"), zoom), TEXT, 1, -1, 0));
            int n = 0;
            if (frozen) pill(c, L.s("FROZEN", "EINGEFROREN"), 0xFF9BE0FF, -1, -1, n++);
            if (recording != null) pill(c, recording, HOT, -1, -1, n++);
            if (settings.maxHold) {
                long t = (System.nanoTime() - holdSince) / 1000000000L;
                holdPill.set(pill(c, String.format(Locale.US, L.s("MAX HOLD %d:%02d  restart", "MAX-HOLD %d:%02d  neu starten"),
                        t / 60, t % 60), SPOT, -1, -1, n++));
            }
            for (String s : warnings) pill(c, s, HOT, -1, -1, n++);
        }
        readouts(c, w);
        if (message != null) drawMessage(c);
        if (toast != null) {
            if (frame == null) clip.set(area);
            pill(c, toast, TEXT, 0, 1, 0);
        }
        if (fresh && sink != null) {
            removeCallbacks(record);
            post(record);                                // after this traversal, with the readings just shown
        }
        fresh = tick = false;
    }

    /** Pill at the image border; sx/sy = -1, 0, 1 selects the side as seen by the reader. */
    private RectF pill(Canvas c, String s, int colour, int sx, int sy, int index) {
        p.setTypeface(medium);
        p.setTextSize(dp(13));
        float w = p.measureText(s) + dp(24), h = dp(30);
        float hw = (turned() ? clip.height() : clip.width()) / 2, hh = (turned() ? clip.width() : clip.height()) / 2;
        float ux = sx * (hw - w / 2 - dp(8)), uy = sy * (hh - h / 2 - dp(8) - index * dp(36));
        float cx = clip.centerX() + vx(ui, ux, uy), cy = clip.centerY() + vy(ui, ux, uy);
        begin(c, cx, cy, ui);
        fill(0xB3000000);
        c.drawRoundRect(new RectF(-w / 2, -h / 2, w / 2, h / 2), h / 2, h / 2, p);
        text(c, s, 0, dp(4.5f), dp(13), colour, Paint.Align.CENTER);
        c.restore();
        return box(cx, cy, w, h, ui);
    }

    private static RectF box(float cx, float cy, float w, float h, int rot) {
        if (rot % 180 != 0) {
            float t = w;
            w = h;
            h = t;
        }
        return new RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
    }

    private static void begin(Canvas c, float cx, float cy, int rot) {
        c.save();
        c.translate(cx, cy);
        c.rotate(rot);
    }

    private void fill(int colour) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(colour);
    }

    private void drawMessage(Canvas c) {
        if (frame != null) {
            fill(0xB30E1114);
            c.drawRect(area, p);
        }
        begin(c, area.centerX(), area.centerY(), ui);
        text(c, message, 0, -dp(10), dp(20), TEXT, Paint.Align.CENTER);
        float y = dp(20);
        if (hint != null) {
            for (String line : hint.split("\n")) {
                text(c, line, 0, y, dp(14), DIM, Paint.Align.CENTER);
                y += dp(21);
            }
        }
        c.restore();
    }

    /** Sensor -> screen: rotate, fit, zoom, pan. */
    private void layoutImage() {
        boolean t = settings.rotation % 180 != 0;
        float dw = t ? a.h : a.w, dh = t ? a.w : a.h;
        float fit = Math.min(area.width() / dw, area.height() / dh);
        float iw = dw * fit * zoom, ih = dh * fit * zoom;
        float mx = Math.max(0, (iw - area.width()) / 2), my = Math.max(0, (ih - area.height()) / 2);
        panX = Math.max(-mx, Math.min(mx, panX));
        panY = Math.max(-my, Math.min(my, panY));
        rotation(toScreen, settings.rotation);
        toScreen.postScale(fit * zoom, fit * zoom);
        toScreen.postTranslate(area.centerX() + panX - iw / 2, area.centerY() + panY - ih / 2);
        toScreen.invert(toSensor);
        clip.set(0, 0, a.w, a.h);
        toScreen.mapRect(clip);
        clip.set(Math.max(clip.left, area.left), Math.max(clip.top, area.top),
                Math.min(clip.right, area.right), Math.min(clip.bottom, area.bottom));
    }

    /** Rotates about the origin and shifts the result back into the positive quadrant. */
    private void rotation(Matrix m, int rot) {
        m.reset();
        m.postRotate(rot);
        if (rot == 90) m.postTranslate(a.h, 0);
        else if (rot == 180) m.postTranslate(a.w, a.h);
        else if (rot == 270) m.postTranslate(0, a.w);
    }

    private void drawImage(Canvas c, Matrix m) {
        img.setFilterBitmap(settings.interpolate);
        c.drawBitmap(bmp, m, img);
    }

    private void drawOverlay(Canvas c, Matrix m, boolean live) {
        if (live) regionLabels.clear();
        for (int i = 0; i < regions.size(); i++) region(c, m, i, live);
        if (settings.markers) {
            marker(c, m, a.hiI, HOT, temp(steady(MAX, 0, a.hi)));
            marker(c, m, a.loI, COLD, temp(steady(MIN, 0, a.lo)));
            float[] q = at(m, a.w / 2, a.h / 2);
            cross(c, q[0], q[1], 10 * d, 3 * d, TEXT);
        }
        for (int i = 0; i < spots.size(); i++) {
            int[] s = spots.get(i);
            float[] q = at(m, s[0], s[1]);
            if (!bounds.contains(q[0], q[1])) continue;
            cross(c, q[0], q[1], 13 * d, 4 * d, SPOT);
            label(c, q, 9 * d, (i + 1) + ":  " + temp(spotTemp(i)), SPOT);
        }
    }

    private static float[] at(Matrix m, int x, int y) {
        float[] q = {x + 0.5f, y + 0.5f};
        m.mapPoints(q);
        return q;
    }

    private static RectF onScreen(Matrix m, int[] r) {
        RectF s = new RectF(r[0], r[1], r[2] + 1, r[3] + 1);
        m.mapRect(s);
        return s;
    }

    private void region(Canvas c, Matrix m, int i, boolean live) {
        int[] r = regions.get(i);
        float[] v = a.region(r);
        RectF s = onScreen(m, r);
        for (int pass = 0; pass < 2; pass++) {
            stroke(pass == 0 ? 0x99000000 : REGION, (pass == 0 ? 3.5f : 1.5f) * d);
            c.drawRect(s, p);
        }
        String[] vals = {temp(steady(r, 0, v[1])), temp(steady(r, 1, v[0])), temp(steady(r, 2, v[2]))};
        dot(c, m, steadyIndex(r, 6, (int) v[4]), HOT);
        dot(c, m, steadyIndex(r, 7, (int) v[3]), COLD);
        if (live) {                                      // corner handles
            fill(REGION);
            for (int k = 0; k < 4; k++) {
                c.drawCircle(k % 2 == 0 ? s.left : s.right, k < 2 ? s.top : s.bottom, 4 * d, p);
            }
        }

        String[] lines = {"max", "min", L.s("avg", "Ø")};
        int[] cols = {HOT, COLD, TEXT};
        float w = 104 * d, h = 74 * d;
        boolean t = textRot % 180 != 0;
        float hw = (t ? s.height() : s.width()) / 2, hh = (t ? s.width() : s.height()) / 2;
        float cx = 0, cy = 0;
        for (int side = -1; side <= 1; side += 2) {     // above the frame, otherwise below
            float ux = -hw + w / 2, uy = side * (hh + h / 2 + 6 * d);
            cx = s.centerX() + vx(textRot, ux, uy);
            cy = s.centerY() + vy(textRot, ux, uy);
            RectF b = box(cx, cy, w, h, textRot);
            if (t ? b.left >= bounds.left && b.right <= bounds.right
                    : b.top >= bounds.top && b.bottom <= bounds.bottom) break;
        }
        RectF b = clamp(cx, cy, w, h);
        if (live) regionLabels.add(b);
        begin(c, b.centerX(), b.centerY(), textRot);
        fill(0xB3000000);
        c.drawRoundRect(new RectF(-w / 2, -h / 2, w / 2, h / 2), 6 * d, 6 * d, p);
        float x0 = -w / 2 + 7 * d, x1 = w / 2 - 7 * d, y = -h / 2 + 16 * d;
        text(c, L.s("A", "B") + (i + 1), x0, y, 13 * d, REGION, Paint.Align.LEFT);
        if (live) {
            stroke(DIM, 1.8f * d);
            float cxx = x1 - 5 * d, cyy = y - 4.5f * d, k = 4.5f * d;
            c.drawLine(cxx - k, cyy - k, cxx + k, cyy + k, p);
            c.drawLine(cxx - k, cyy + k, cxx + k, cyy - k, p);
        }
        for (int l = 0; l < 3; l++) {
            y += 17 * d;
            text(c, lines[l], x0, y, 13 * d, cols[l], Paint.Align.LEFT);
            text(c, vals[l], x1, y, 13 * d, cols[l], Paint.Align.RIGHT);
        }
        c.restore();
    }

    private void dot(Canvas c, Matrix m, int index, int colour) {
        float[] q = at(m, index % a.w, index / a.w);
        fill(0x99000000);
        c.drawCircle(q[0], q[1], 4.5f * d, p);
        fill(colour);
        c.drawCircle(q[0], q[1], 3 * d, p);
    }

    private void stroke(int colour, float width) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setColor(colour);
    }

    private void marker(Canvas c, Matrix m, int index, int colour, String t) {
        float[] q = at(m, index % a.w, index / a.w);
        if (!bounds.contains(q[0], q[1])) return;       // outside the zoomed section
        for (int pass = 0; pass < 2; pass++) {
            stroke(pass == 0 ? 0x99000000 : colour, (pass == 0 ? 4 : 2) * d);
            c.drawCircle(q[0], q[1], 7 * d, p);
        }
        label(c, q, 10 * d, t, colour);
    }

    private void cross(Canvas c, float x, float y, float r, float gap, int colour) {
        for (int pass = 0; pass < 2; pass++) {
            stroke(pass == 0 ? 0x99000000 : colour, (pass == 0 ? 3.5f : 1.5f) * d);
            c.drawLine(x - r, y, x - gap, y, p);
            c.drawLine(x + gap, y, x + r, y, p);
            c.drawLine(x, y - r, x, y - gap, p);
            c.drawLine(x, y + gap, x, y + r, p);
        }
    }

    /** Label to the upper right of the point (as seen by the reader), always kept inside the image. */
    private void label(Canvas c, float[] q, float off, String t, int colour) {
        p.setTextSize(13 * d);
        p.setTypeface(medium);
        float w = p.measureText(t) + 12 * d, h = 21 * d;
        float ux = off + w / 2, uy = -off - h / 2;
        RectF b = clamp(q[0] + vx(textRot, ux, uy), q[1] + vy(textRot, ux, uy), w, h);
        begin(c, b.centerX(), b.centerY(), textRot);
        fill(0xB3000000);
        c.drawRoundRect(new RectF(-w / 2, -h / 2, w / 2, h / 2), 5 * d, 5 * d, p);
        text(c, t, 0, 4.5f * d, 13 * d, colour, Paint.Align.CENTER);
        c.restore();
    }

    private RectF clamp(float cx, float cy, float w, float h) {
        RectF b = box(cx, cy, w, h, textRot);
        float hw = b.width() / 2 + 2 * d, hh = b.height() / 2 + 2 * d;
        cx = Math.max(bounds.left + hw, Math.min(bounds.right - hw, cx));
        cy = Math.max(bounds.top + hh, Math.min(bounds.bottom - hh, cy));
        return box(cx, cy, w, h, textRot);
    }

    // ---- Scale -------------------------------------------------------------

    private float barX(float t) {
        return bar.left + (t - domainLo) / (domainHi - domainLo) * bar.width();
    }

    private void drawScale(Canvas c) {
        if (settings.manual && domainHi <= domainLo) fitDomain();
        float x0 = settings.manual ? barX(settings.fixedLo) : bar.left;
        float x1 = settings.manual ? barX(settings.fixedHi) : bar.right;
        int[] lut = Palettes.lut(settings.palette);
        if (settings.manual) {                          // beyond the limits: saturation colours, dimmed
            fill(lut[0] & 0x66FFFFFF);
            c.drawRect(bar.left, bar.top, x0, bar.bottom, p);
            fill(lut[255] & 0x66FFFFFF);
            c.drawRect(x1, bar.top, bar.right, bar.bottom, p);
            stroke(0xFF3A444C, dp(1));
            c.drawRect(bar, p);
        }
        gradient(c, lut, x0, x1, bar.top, bar.bottom);
        if (settings.manual) {
            // Thin line: the temperature range actually present in the image
            float s0 = Math.max(bar.left, Math.min(bar.right, barX(a.lo)));
            float s1 = Math.max(bar.left, Math.min(bar.right, barX(a.hi)));
            fill(DIM);
            c.drawRect(s0, bar.bottom + dp(4), Math.max(s1, s0 + dp(2)), bar.bottom + dp(6), p);
            handle(c, x0);
            handle(c, x1);
        }
        float y = footTop + dp(61), w = getWidth();
        chipText(c, dp(46), y, temp(settings.manual ? a.rangeLo : steady(RANGE, 0, a.rangeLo)), TEXT, settings.manual);
        chipText(c, w - dp(46), y, temp(settings.manual ? a.rangeHi : steady(RANGE, 1, a.rangeHi)), TEXT, settings.manual);
        chipText(c, w / 2, y, settings.manual ? L.s("Manual", "Manuell") : "Auto", settings.manual ? SPOT : TEXT, true);
    }

    private void gradient(Canvas c, int[] lut, float x0, float x1, float top, float bottom) {
        float step = (x1 - x0) / 256;
        for (int i = 0; i < 256; i++) {
            fill(lut[i]);
            c.drawRect(x0 + i * step, top, Math.min(x1, x0 + (i + 1) * step + 0.5f), bottom, p);
        }
    }

    private void handle(Canvas c, float x) {
        RectF r = new RectF(x - dp(6), bar.top - dp(6), x + dp(6), bar.bottom + dp(6));
        fill(TEXT);
        c.drawRoundRect(r, dp(5), dp(5), p);
        stroke(BG, dp(1.5f));
        c.drawRoundRect(r, dp(5), dp(5), p);
        c.drawLine(x, bar.top + dp(2), x, bar.bottom - dp(2), p);
    }

    private void chipText(Canvas c, float cx, float cy, String s, int colour, boolean framed) {
        begin(c, cx, cy, ui);
        if (framed) {
            fill(0xFF20272D);
            c.drawRoundRect(new RectF(-dp(29), -dp(15), dp(29), dp(15)), dp(8), dp(8), p);
        }
        text(c, s, 0, dp(4.5f), dp(13), colour, Paint.Align.CENTER);
        c.restore();
    }

    private void readouts(Canvas c, float w) {
        String[] labels = {L.s("Centre", "Mitte"), "Max", "Min", L.s("Spot 1 − 2", "Punkt 1 − 2")}, v = {"–", "–", "–", "–"};
        int[] cols = {TEXT, HOT, COLD, SPOT};
        int n = 3;
        if (frame != null) {
            v[0] = temp(steady(CENTRE, 0, a.centre));
            v[1] = temp(steady(MAX, 0, a.hi));
            v[2] = temp(steady(MIN, 0, a.lo));
            if (spots.size() >= 2) {
                n = 4;
                float k = spotTemp(0) - spotTemp(1);
                v[3] = String.format(Locale.getDefault(), settings.fahrenheit ? "%.1f °F" : "%.1f K",
                        settings.fahrenheit ? k * 1.8f : k);
            }
        }
        for (int i = 0; i < n; i++) {
            begin(c, w / n * (i + 0.5f), dp(48), ui);
            text(c, labels[i], 0, -dp(9), dp(13), DIM, Paint.Align.CENTER);
            text(c, v[i], 0, dp(15), dp(20), cols[i], Paint.Align.CENTER);
            c.restore();
        }
    }

    private float spotTemp(int i) {
        int[] s = spots.get(i);
        return steady(s, 0, a.spot(s[0], s[1]));
    }

    private String temp(float c) {
        return settings.fahrenheit
                ? String.format(Locale.getDefault(), "%.1f °F", c * 1.8f + 32)
                : String.format(Locale.getDefault(), "%.1f °C", c);
    }

    private void text(Canvas c, String s, float x, float y, float size, int colour, Paint.Align align) {
        fill(colour);
        p.setTypeface(medium);
        p.setTextSize(size);
        p.setTextAlign(align);
        c.drawText(s, x, y, p);
        p.setTextAlign(Paint.Align.LEFT);
    }

    // ---- Export ------------------------------------------------------------

    /** Rotation for saving: upright for the way the phone is currently held. */
    private int exportRotation() {
        return (settings.rotation - ui + 360) % 360;
    }

    private int exportScale() { return Math.max(4, 1024 / a.w); }

    /** Size of photos and videos {width, height} for the given rotation; multiples of 16 as encoders want. */
    private int[] exportSize(int rot) {
        boolean t = rot % 180 != 0;
        int k = exportScale();
        return new int[]{(t ? a.h : a.w) * k, (t ? a.w : a.h) * k + 96};
    }

    /** The whole image (no zoom) with markers and scale, enlarged four times. */
    public Bitmap snapshot() {
        int rot = exportRotation();
        int[] size = exportSize(rot);
        Bitmap out = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
        drawExport(new Canvas(out), rot);
        return out;
    }

    private void drawExport(Canvas c, int rot) {
        int[] size = exportSize(rot);
        int iw = size[0], ih = size[1] - 96;
        RectF screen = bounds;
        d = 2;
        textRot = 0;
        bounds = new RectF(0, 0, iw, ih);
        c.drawColor(BG);
        Matrix m = new Matrix();
        rotation(m, rot);
        m.postScale(exportScale(), exportScale());
        c.save();
        c.clipRect(bounds);
        drawImage(c, m);
        drawOverlay(c, m, false);
        c.restore();
        gradient(c, Palettes.lut(settings.palette), 12 * d, iw - 12 * d, ih + 8 * d, ih + 20 * d);
        float y = ih + 38 * d;
        text(c, temp(a.rangeLo), 12 * d, y, 13 * d, TEXT, Paint.Align.LEFT);
        text(c, temp(a.rangeHi), iw - 12 * d, y, 13 * d, TEXT, Paint.Align.RIGHT);
        boolean max = loaded != null ? loaded.maxHold : settings.maxHold;
        text(c, String.format(Locale.getDefault(), "ε %.2f", settings.emissivity) + (max ? "  max hold" : ""), iw / 2f, y, 13 * d, DIM,
                Paint.Align.CENTER);
        d = density;
        textRot = ui;
        bounds = screen;
    }

    // ---- Video -------------------------------------------------------------

    /** Fixes the video orientation to the way the phone is held now. @return {width, height} */
    public int[] prepareVideo() {
        sinkRotation = exportRotation();
        return exportSize(sinkRotation);
    }

    public void setSink(FrameSink s) {
        sink = s;
        removeCallbacks(record);
        if (s != null) record.run();
    }

    /** Text of the recording badge, null for none. */
    public void setRecording(String text) {
        recording = text;
        invalidate();
    }

    private final Runnable record = new Runnable() {
        @Override public void run() {
            Canvas c = sink == null || frame == null ? null : sink.lock();
            if (c == null) return;
            try {
                drawExport(c, sinkRotation);
            } finally {
                sink.post(c);
            }
        }
    };

    /** All pixel temperatures in °C, oriented like the photo. Uses ";" where the decimal separator is a comma. */
    public String csv() {
        int rot = exportRotation();
        int dw = rot % 180 != 0 ? a.h : a.w, dh = rot % 180 != 0 ? a.w : a.h;
        char dot = L.decimal(), sep = dot == ',' ? ';' : ',';
        StringBuilder sb = new StringBuilder(dw * dh * 6);
        for (int y = 0; y < dh; y++) {
            for (int x = 0; x < dw; x++) {
                int sx = rot == 90 ? y : rot == 180 ? a.w - 1 - x : rot == 270 ? a.w - 1 - y : x;
                int sy = rot == 90 ? a.h - 1 - x : rot == 180 ? a.h - 1 - y : rot == 270 ? x : y;
                if (x > 0) sb.append(sep);
                int v = Math.round(a.celsius[sy * a.w + sx] * 100);
                if (v < 0) sb.append('-');
                v = Math.abs(v);
                sb.append(v / 100).append(dot).append((char) ('0' + v / 10 % 10)).append((char) ('0' + v % 10));
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    // ---- Gestures ------------------------------------------------------------

    @Override public boolean onTouchEvent(MotionEvent e) {
        boolean active = frame != null && message == null;
        if (active) pinch.onTouchEvent(e);
        float x = e.getX(), y = e.getY();
        if (e.getPointerCount() > 1) {                   // two fingers: their midpoint pans the image
            x = (e.getX(0) + e.getX(1)) / 2;
            y = (e.getY(0) + e.getY(1)) / 2;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x;
                downY = lastY = y;
                moved = pinched = false;
                target = null;
                action = active ? pick(x, y) : NONE;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (action == DRAFT && moved) regions.remove(target);
                pinched = true;
                action = NONE;
                lastX = x;
                lastY = y;
                invalidate();
                break;
            case MotionEvent.ACTION_MOVE:
                if (pinched) {
                    if (active && e.getPointerCount() > 1) {
                        panX += x - lastX;
                        panY += y - lastY;
                        lastX = x;
                        lastY = y;
                        invalidate();
                    }
                    break;
                }
                if (!moved && Math.hypot(x - downX, y - downY) > dp(8)) {
                    moved = true;
                    if (action == DRAFT) startDraft();
                }
                if (moved) drag(x, y);
                break;
            case MotionEvent.ACTION_UP:
                if (!moved && !pinched) tap(x, y);
                else if (action == DRAFT && target[2] - target[0] < 3 && target[3] - target[1] < 3) {
                    regions.remove(target);              // shaky tap, not a rectangle
                }
                if (action == LOW || action == HIGH || action == LEVEL) {
                    fitDomain();
                }
                action = NONE;
                invalidate();
                break;
            case MotionEvent.ACTION_CANCEL:
                if (action == DRAFT && moved) regions.remove(target);
                action = NONE;
                invalidate();
                break;
            default:
                break;
        }
        return true;
    }

    /** What is under the finger? */
    private int pick(float x, float y) {
        if (y >= footTop - dp(4)) {
            if (!settings.manual || y > bar.bottom + dp(12)) return FOOT;
            float l = barX(settings.fixedLo), h = barX(settings.fixedHi);
            startLo = settings.fixedLo;
            startHi = settings.fixedHi;
            float dl = Math.abs(x - l), dh = Math.abs(x - h);
            if (Math.min(dl, dh) < dp(24)) return dl < dh || (dl == dh && x < l) ? LOW : HIGH;
            return x > l && x < h ? LEVEL : x <= l ? LOW : HIGH;
        }
        if (!clip.contains(x, y)) return NONE;
        target = spotNear(x, y);
        if (target != null) return MOVE_SPOT;
        for (int i = regions.size() - 1; i >= 0; i--) {
            int[] r = regions.get(i);
            float[] c0 = at(toScreen, r[0], r[1]), c1 = at(toScreen, r[2], r[3]);
            for (int k = 0; k < 4; k++) {
                float cx = k % 2 == 0 ? c0[0] : c1[0], cy = k < 2 ? c0[1] : c1[1];
                if (Math.hypot(cx - x, cy - y) < dp(22)) {
                    target = r;
                    int[] opposite = sensorAt(k % 2 == 0 ? c1[0] : c0[0], k < 2 ? c1[1] : c0[1]);
                    ancX = opposite[0];
                    ancY = opposite[1];
                    return SIZE_REGION;
                }
            }
            if (onScreen(toScreen, r).contains(x, y)) {
                target = r;
                int[] s = sensorAt(x, y);
                offX = s[0] - r[0];
                offY = s[1] - r[1];
                return MOVE_REGION;
            }
        }
        return DRAFT;
    }

    private void startDraft() {
        if (regions.size() >= MAX_REGIONS) {
            action = NONE;
            showToast(L.s("At most " + MAX_REGIONS + " areas", "Höchstens " + MAX_REGIONS + " Messbereiche"));
            return;
        }
        int[] s = sensorAt(downX, downY);
        ancX = s[0];
        ancY = s[1];
        target = new int[]{ancX, ancY, ancX, ancY};
        regions.add(target);
    }

    private void drag(float x, float y) {
        int[] s = frame == null ? null : sensorAt(x, y);
        readings.remove(target);                        // while dragging, show the new place immediately
        float dt = settings.manual ? (x - downX) / bar.width() * (domainHi - domainLo) : 0;
        switch (action) {
            case MOVE_SPOT:
                target[0] = s[0];
                target[1] = s[1];
                break;
            case SIZE_REGION:
            case DRAFT:
                target[0] = Math.min(ancX, s[0]);
                target[1] = Math.min(ancY, s[1]);
                target[2] = Math.max(ancX, s[0]);
                target[3] = Math.max(ancY, s[1]);
                break;
            case MOVE_REGION:
                int w = target[2] - target[0], h = target[3] - target[1];
                target[0] = Math.max(0, Math.min(a.w - 1 - w, s[0] - offX));
                target[1] = Math.max(0, Math.min(a.h - 1 - h, s[1] - offY));
                target[2] = target[0] + w;
                target[3] = target[1] + h;
                break;
            case LOW:
                settings.fixedLo = Math.max(domainLo, Math.min(startHi - GAP, startLo + dt));
                break;
            case HIGH:
                settings.fixedHi = Math.min(domainHi, Math.max(startLo + GAP, startHi + dt));
                break;
            case LEVEL:
                dt = Math.max(domainLo - startLo, Math.min(domainHi - startHi, dt));
                settings.fixedLo = startLo + dt;
                settings.fixedHi = startHi + dt;
                break;
            default:
                return;
        }
        if (action >= LOW) refresh(false);
        else invalidate();
    }

    private void tap(float x, float y) {
        if (message != null) {
            if (callbacks != null) callbacks.onMessageTapped();
            return;
        }
        if (frame == null) return;
        if (y >= footTop - dp(4)) {
            if (callbacks == null) return;
            if (y > bar.bottom + dp(6) && x < dp(96)) callbacks.onRangeValueTapped(false);
            else if (y > bar.bottom + dp(6) && x > getWidth() - dp(96)) callbacks.onRangeValueTapped(true);
            else if (!settings.manual || y > bar.bottom + dp(6)) callbacks.onRangeModeTapped();
            return;
        }
        if (holdPill.contains(x, y)) {
            restartHold();
            return;
        }
        if (chip.contains(x, y)) {
            resetZoom();
            return;
        }
        for (int i = Math.min(regions.size(), regionLabels.size()) - 1; i >= 0; i--) {
            if (regionLabels.get(i).contains(x, y)) {
                regions.remove(i);
                invalidate();
                return;
            }
        }
        if (action == MOVE_SPOT) {
            spots.remove(target);
        } else if (clip.contains(x, y)) {
            if (spots.size() < MAX_SPOTS) spots.add(sensorAt(x, y));
            else showToast(L.s("At most " + MAX_SPOTS + " spots", "Höchstens " + MAX_SPOTS + " Punkte"));
        }
        invalidate();
    }

    private int[] spotNear(float x, float y) {
        int[] best = null;
        double bestD = dp(26);
        for (int[] s : spots) {
            float[] q = at(toScreen, s[0], s[1]);
            double e = Math.hypot(q[0] - x, q[1] - y);
            if (e < bestD) {
                bestD = e;
                best = s;
            }
        }
        return best;
    }

    private int[] sensorAt(float x, float y) {
        float[] q = {x, y};
        toSensor.mapPoints(q);
        return new int[]{Math.max(0, Math.min(a.w - 1, (int) q[0])), Math.max(0, Math.min(a.h - 1, (int) q[1]))};
    }
}
