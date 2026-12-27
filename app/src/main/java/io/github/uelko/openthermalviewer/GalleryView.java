package io.github.uelko.openthermalviewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import io.github.uelko.openthermalviewer.core.L;

import java.util.ArrayList;
import java.util.List;

/** Grid of saved photos and videos. Drawn by hand so that it turns with the phone like everything else. */
public final class GalleryView extends View {
    public static final class Item {
        public final Object id;                          // content Uri
        public final String name, label;
        public final boolean video;
        Bitmap thumb;
        boolean requested;

        public Item(Object id, String name, String label, boolean video) {
            this.id = id;
            this.name = name;
            this.label = label;
            this.video = video;
        }
    }

    public interface Callbacks {
        void onOpen(Item item);
        void onCloseGallery();
        /** Load a thumbnail in the background and hand it to {@link #setThumb}. */
        void onThumbNeeded(Item item);
    }

    private static final int KEEP_THUMBS = 60;

    public Callbacks callbacks;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), img = new Paint();
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final float k;
    private List<Item> items = new ArrayList<Item>();
    private boolean loading;
    private String toast;
    private int ui;
    private float scroll, speed, downX, downY, lastY;
    private long lastMove;
    private boolean moved;

    public GalleryView(Context c) {
        super(c);
        k = c.getResources().getDisplayMetrics().density;
        img.setFilterBitmap(true);
        setVisibility(GONE);
    }

    public void setLoading() {
        loading = true;
        invalidate();
    }

    public void setItems(List<Item> list) {
        for (Item n : list) {                            // keep thumbnails across a reload
            for (Item o : items) if (o.id.equals(n.id) && o.thumb != null) n.thumb = o.thumb;
        }
        items = list;
        loading = false;
        invalidate();
    }

    /** Forgets a thumbnail after its photo was changed. */
    public void refreshThumb(Object id) {
        for (Item i : items) {
            if (!i.id.equals(id)) continue;
            i.thumb = null;
            i.requested = false;
        }
        invalidate();
    }

    public void setThumb(Item i, Bitmap b) {
        i.thumb = b;
        invalidate();
    }

    public boolean isOpen() { return getVisibility() == VISIBLE; }

    public void setUi(int degrees) {
        ui = degrees;
        speed = 0;
        invalidate();
    }

    private final Runnable hideToast = new Runnable() {
        @Override public void run() {
            toast = null;
            invalidate();
        }
    };

    public void showToast(String s) {
        toast = s;
        removeCallbacks(hideToast);
        postDelayed(hideToast, 2500);
        invalidate();
    }

    // ---- Layout in reader coordinates ---------------------------------------

    private float userW() { return ui % 180 == 0 ? getWidth() : getHeight(); }
    private float userH() { return ui % 180 == 0 ? getHeight() : getWidth(); }
    private float head() { return 56 * k; }
    private int columns() { return Math.max(2, Math.round(userW() / (136 * k))); }
    private float cell() { return (userW() - 24 * k) / columns(); }
    private float rowHeight() { return cell() + 22 * k; }

    private float maxScroll() {
        int rows = (items.size() + columns() - 1) / columns();
        return Math.max(0, rows * rowHeight() + 20 * k - (userH() - head()));
    }

    // ---- Drawing -------------------------------------------------------------

    @Override protected void onDraw(Canvas c) {
        c.drawColor(ThermalView.BG);
        if (speed != 0) {                                // coast after a swipe
            scroll += speed;
            speed *= 0.95f;
            if (Math.abs(speed) < 0.5f || scroll < 0 || scroll > maxScroll()) speed = 0;
            invalidate();
        }
        scroll = Math.max(0, Math.min(maxScroll(), scroll));
        float w = userW(), h = userH();
        c.save();
        c.translate(getWidth() / 2f, getHeight() / 2f);
        c.rotate(ui);
        c.translate(-w / 2, -h / 2);
        text(c, L.s("Gallery", "Galerie"), 20 * k, 36 * k, 18, ThermalView.TEXT, Paint.Align.LEFT);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * k);
        p.setColor(ThermalView.DIM);
        float cx = w - 30 * k, cy = 29 * k, q = 7 * k;
        c.drawLine(cx - q, cy - q, cx + q, cy + q, p);
        c.drawLine(cx - q, cy + q, cx + q, cy - q, p);

        if (items.isEmpty()) {
            text(c, loading ? L.s("Loading …", "Lade …") : L.s("No photos yet", "Noch keine Fotos"),
                    w / 2, h / 2, 17, ThermalView.DIM, Paint.Align.CENTER);
        }
        c.save();
        c.clipRect(new RectF(0, head(), w, h));
        int cols = columns(), loaded = 0;
        float cell = cell(), rowH = rowHeight();
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            float x = 12 * k + i % cols * cell + 4 * k, y = head() + i / cols * rowH - scroll, s = cell - 8 * k;
            boolean visible = y + rowH > 0 && y < h;
            if (it.thumb != null) {
                if (!visible && ++loaded > KEEP_THUMBS) {
                    it.thumb = null;
                    it.requested = false;
                }
            } else if (visible && !it.requested && callbacks != null) {
                it.requested = true;
                callbacks.onThumbNeeded(it);
            }
            if (visible) tile(c, it, x, y, s);
        }
        c.restore();

        if (toast != null) {
            p.setTypeface(medium);
            p.setTextSize(13 * k);
            float tw = p.measureText(toast) / 2 + 14 * k, ty = h - 40 * k;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xF0303A42);
            c.drawRoundRect(new RectF(w / 2 - tw, ty - 16 * k, w / 2 + tw, ty + 16 * k), 16 * k, 16 * k, p);
            text(c, toast, w / 2, ty + 4.5f * k, 13, ThermalView.TEXT, Paint.Align.CENTER);
        }
        c.restore();
    }

    private void tile(Canvas c, Item it, float x, float y, float s) {
        RectF box = new RectF(x, y, x + s, y + s);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF1B2228);
        c.drawRoundRect(box, 6 * k, 6 * k, p);
        if (it.thumb != null) {                          // fill the square, cropping the longer side
            float bw = it.thumb.getWidth(), bh = it.thumb.getHeight(), f = Math.max(s / bw, s / bh);
            Matrix m = new Matrix();
            m.postScale(f, f);
            m.postTranslate(x + (s - bw * f) / 2, y + (s - bh * f) / 2);
            c.save();
            c.clipRect(box);
            c.drawBitmap(it.thumb, m, img);
            c.restore();
        }
        if (it.video) {
            float cx = x + s / 2, cy = y + s / 2;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x99000000);
            c.drawCircle(cx, cy, 19 * k, p);
            p.setColor(ThermalView.TEXT);
            Path t = new Path();
            t.moveTo(cx - 6 * k, cy - 9 * k);
            t.lineTo(cx + 10 * k, cy);
            t.lineTo(cx - 6 * k, cy + 9 * k);
            t.close();
            c.drawPath(t, p);
        }
        text(c, it.label, x + 2 * k, y + s + 14 * k, 11, ThermalView.DIM, Paint.Align.LEFT);
    }

    private void text(Canvas c, String s, float x, float y, float size, int colour, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(medium);
        p.setColor(colour);
        p.setTextSize(size * k);
        p.setTextAlign(align);
        c.drawText(s, x, y, p);
        p.setTextAlign(Paint.Align.LEFT);
    }

    // ---- Gestures ------------------------------------------------------------

    @Override public boolean onTouchEvent(MotionEvent e) {
        float dx = e.getX() - getWidth() / 2f, dy = e.getY() - getHeight() / 2f;
        float x = (ui == 90 ? dy : ui == 180 ? -dx : ui == 270 ? -dy : dx) + userW() / 2;
        float y = (ui == 90 ? -dx : ui == 180 ? -dy : ui == 270 ? dx : dy) + userH() / 2;
        long now = System.nanoTime() / 1000000L;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = lastY = y;
                moved = false;
                speed = 0;
                lastMove = now;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!moved && Math.hypot(x - downX, y - downY) > 8 * k) moved = true;
                if (moved) {
                    scroll -= y - lastY;
                    speed = (lastY - y) * 16 / Math.max(8, now - lastMove);     // px per 60 Hz frame
                }
                lastY = y;
                lastMove = now;
                break;
            case MotionEvent.ACTION_UP:
                if (now - lastMove > 80) speed = 0;      // finger rested before lifting
                if (!moved) tap(x, y);
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void tap(float x, float y) {
        if (callbacks == null) return;
        if (y < head()) {
            if (x > userW() - 64 * k) callbacks.onCloseGallery();
            return;
        }
        int col = (int) Math.floor((x - 12 * k) / cell()), row = (int) ((y - head() + scroll) / rowHeight());
        int i = row * columns() + col;
        if (col >= 0 && col < columns() && i < items.size()) callbacks.onOpen(items.get(i));
    }
}
