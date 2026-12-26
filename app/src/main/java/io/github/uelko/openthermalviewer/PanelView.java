package io.github.uelko.openthermalviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import io.github.uelko.openthermalviewer.core.L;
import io.github.uelko.openthermalviewer.core.Palettes;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Panel on top of the image (palettes, options, keypad, diagnostics). Drawn by hand so that it turns
 * with the phone like all other texts: at the bottom when upright, on the right when sideways.
 */
public final class PanelView extends View {
    public interface Pick { void set(int i); }
    public interface Toggle { void set(boolean on); }
    public interface Value { void set(float v); }

    private static final int BG = 0xF5181D22, FIELD = 0xFF2A333A, ACCENT = 0xFFFFB454;
    private static final int TEXT = ThermalView.TEXT, DIM = ThermalView.DIM;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final float k;                               // dp -> px
    private final List<Row> rows = new ArrayList<Row>();
    private final RectF panel = new RectF();             // in reader coordinates
    private String title = "";
    private float maxShare = 1, scroll;
    private Runnable onClose;
    private int ui;

    private Row grabbed;
    private float downX, downY, lastY;
    private boolean moved, inside;

    public PanelView(Context c) {
        super(c);
        k = c.getResources().getDisplayMetrics().density;
        setVisibility(GONE);
    }

    // ---- Building ------------------------------------------------------------

    /** Clears the panel; add rows afterwards. share: maximum fraction of the height in portrait. */
    public PanelView open(String title, float share, Runnable onClose) {
        this.title = title;
        this.onClose = onClose;
        maxShare = share;
        rows.clear();
        scroll = 0;
        grabbed = null;
        setVisibility(VISIBLE);
        invalidate();
        return this;
    }

    public void close() {
        setVisibility(GONE);
        Runnable r = onClose;
        onClose = null;
        if (r != null) r.run();
    }

    public boolean isOpen() { return getVisibility() == VISIBLE; }
    public float scrollPosition() { return scroll; }

    public void scrollTo(float s) {
        scroll = s;
        invalidate();
    }

    public void setUi(int degrees) {
        ui = degrees;
        invalidate();
    }

    private abstract static class Row {
        final float h;                                   // dp

        Row(float h) { this.h = h; }

        abstract void draw(Canvas c, float w);
        boolean grab(float x, float y, float w) { return false; }
        void drag(float x, float w) { }
        void tap(float x, float y, float w) { }
    }

    public PanelView choice(final String label, final String[] names, final int[] sel, final Pick pick) {
        rows.add(new Row(72) {
            @Override void draw(Canvas c, float w) {
                text(c, label, 0, 16 * k, 13, DIM, Paint.Align.LEFT);
                float cw = w / names.length;
                round(c, 0, 24 * k, w, 62 * k, 9, FIELD);
                for (int i = 0; i < names.length; i++) {
                    boolean on = i == sel[0];
                    if (on) round(c, i * cw + 3 * k, 27 * k, (i + 1) * cw - 3 * k, 59 * k, 7, ACCENT);
                    text(c, names[i], (i + 0.5f) * cw, 48 * k, 14, on ? ThermalView.BG : TEXT, Paint.Align.CENTER);
                }
            }

            @Override void tap(float x, float y, float w) {
                int i = Math.max(0, Math.min(names.length - 1, (int) (x / w * names.length)));
                if (y < 24 * k || i == sel[0]) return;
                sel[0] = i;
                pick.set(i);
            }
        });
        return this;
    }

    /** Slider; tapping the value runs edit (keypad). */
    public PanelView slider(final String label, final float value, final float min, final float max, final float step,
                            final String format, final Value target, final Runnable edit) {
        rows.add(new Row(68) {
            float v = value;

            @Override void draw(Canvas c, float w) {
                text(c, label, 0, 20 * k, 14, TEXT, Paint.Align.LEFT);
                String s = String.format(Locale.getDefault(), format, v);
                p.setTextSize(14 * k);
                float tw = p.measureText(s);
                if (edit != null) round(c, w - tw - 20 * k, 2 * k, w, 30 * k, 7, FIELD);
                text(c, s, w - 10 * k, 21 * k, 14, ACCENT, Paint.Align.RIGHT);
                float x = 10 * k + (v - min) / (max - min) * (w - 20 * k), y = 47 * k;
                round(c, 0, y - 2 * k, w, y + 2 * k, 2, FIELD);
                round(c, 0, y - 2 * k, x, y + 2 * k, 2, ACCENT);
                p.setColor(ACCENT);
                c.drawCircle(x, y, 9 * k, p);
            }

            @Override boolean grab(float x, float y, float w) { return y > 32 * k; }

            @Override void drag(float x, float w) {
                float f = Math.max(0, Math.min(1, (x - 10 * k) / (w - 20 * k)));
                float n = Math.round((min + f * (max - min)) / step) * step;
                n = Math.max(min, Math.min(max, n));
                if (n == v) return;
                v = n;
                target.set(v);
            }

            @Override void tap(float x, float y, float w) {
                if (y > 32 * k) drag(x, w);
                else if (edit != null && x > w / 2) edit.run();
            }
        });
        return this;
    }

    public PanelView toggle(final String label, final boolean value, final Toggle t) {
        rows.add(new Row(48) {
            boolean on = value;

            @Override void draw(Canvas c, float w) {
                text(c, label, 0, 29 * k, 14, TEXT, Paint.Align.LEFT);
                round(c, w - 44 * k, 13 * k, w, 35 * k, 11, on ? ACCENT : FIELD);
                p.setColor(on ? ThermalView.BG : DIM);
                c.drawCircle(on ? w - 11 * k : w - 33 * k, 24 * k, 8 * k, p);
            }

            @Override void tap(float x, float y, float w) {
                on = !on;
                t.set(on);
            }
        });
        return this;
    }

    public PanelView buttons(final String[] names, final Pick pick) {
        rows.add(new Row(56) {
            @Override void draw(Canvas c, float w) {
                float cw = (w + 8 * k) / names.length;
                for (int i = 0; i < names.length; i++) {
                    round(c, i * cw, 8 * k, (i + 1) * cw - 8 * k, 48 * k, 9, FIELD);
                    text(c, names[i], (i + 0.5f) * cw - 4 * k, 33 * k, 14, TEXT, Paint.Align.CENTER);
                }
            }

            @Override void tap(float x, float y, float w) {
                pick.set(Math.max(0, Math.min(names.length - 1, (int) (x / w * names.length))));
            }
        });
        return this;
    }

    /** All palettes with a preview, two per row. */
    public PanelView palettes(final int[] sel, final Pick pick) {
        for (int r = 0; r < (Palettes.COUNT + 1) / 2; r++) {
            final int first = r * 2;
            rows.add(new Row(58) {
                @Override void draw(Canvas c, float w) {
                    float cw = (w + 10 * k) / 2;
                    for (int i = 0; i < 2 && first + i < Palettes.COUNT; i++) {
                        int n = first + i;
                        boolean on = n == sel[0];
                        float x = i * cw, iw = cw - 10 * k;
                        round(c, x, 3 * k, x + iw, 55 * k, 9, on ? 0xFF3A2F1E : FIELD);
                        int[] lut = Palettes.lut(n);
                        float x0 = x + 8 * k, gw = iw - 16 * k;
                        p.setStyle(Paint.Style.FILL);
                        for (int j = 0; j < 64; j++) {
                            p.setColor(lut[j * 255 / 63]);
                            c.drawRect(x0 + gw * j / 64, 10 * k, Math.min(x0 + gw, x0 + gw * (j + 1) / 64 + 1), 28 * k, p);
                        }
                        text(c, Palettes.name(n), x0, 46 * k, 13, on ? ACCENT : TEXT, Paint.Align.LEFT);
                        if (on) {
                            p.setStyle(Paint.Style.STROKE);
                            p.setStrokeWidth(1.5f * k);
                            p.setColor(ACCENT);
                            c.drawRoundRect(new RectF(x, 3 * k, x + iw, 55 * k), 9 * k, 9 * k, p);
                        }
                    }
                }

                @Override void tap(float x, float y, float w) {
                    int n = first + (x > w / 2 ? 1 : 0);
                    if (n >= Palettes.COUNT) return;
                    sel[0] = n;
                    pick.set(n);
                }
            });
        }
        return this;
    }

    public PanelView lines(String s) {
        for (final String l : s.split("\n")) {
            rows.add(new Row(18) {
                @Override void draw(Canvas c, float w) {
                    text(c, l, 0, 13 * k, 11, TEXT, Paint.Align.LEFT);
                }
            });
        }
        return this;
    }

    /** Keypad; the first key replaces the old value. */
    public PanelView keypad(final String start, final String unit, final Value ok) {
        final String dot = String.valueOf(L.decimal());
        final String[] keys = {"7", "8", "9", "4", "5", "6", "1", "2", "3", "−", "0", dot};
        final String[] entry = {start};
        final boolean[] fresh = {true};
        rows.add(new Row(52) {
            @Override void draw(Canvas c, float w) {
                round(c, 0, 2 * k, w, 44 * k, 9, 0xFF0E1114);
                text(c, entry[0] + " " + unit, w - 14 * k, 31 * k, 22, fresh[0] ? DIM : ACCENT, Paint.Align.RIGHT);
            }
        });
        for (int r = 0; r < 4; r++) {
            final int first = r * 3;
            rows.add(new Row(50) {
                @Override void draw(Canvas c, float w) {
                    float cw = (w + 8 * k) / 3;
                    for (int i = 0; i < 3; i++) {
                        round(c, i * cw, 3 * k, (i + 1) * cw - 8 * k, 46 * k, 9, FIELD);
                        text(c, keys[first + i], (i + 0.5f) * cw - 4 * k, 31 * k, 19, TEXT, Paint.Align.CENTER);
                    }
                }

                @Override void tap(float x, float y, float w) {
                    String key = keys[first + Math.max(0, Math.min(2, (int) (x / w * 3)))];
                    String e = fresh[0] ? "" : entry[0];
                    fresh[0] = false;
                    if (key.equals("−")) e = e.startsWith("−") ? e.substring(1) : "−" + e;
                    else if (key.equals(dot)) e = e.contains(dot) ? e : (e.isEmpty() || e.equals("−") ? e + "0" + dot : e + dot);
                    else if (e.length() < 7) e += key;
                    entry[0] = e;
                }
            });
        }
        return buttons(new String[]{L.s("Delete", "Löschen"), L.s("Apply", "Übernehmen")}, new Pick() {
            @Override public void set(int i) {
                if (i == 0) {
                    fresh[0] = false;
                    String e = entry[0];
                    entry[0] = e.isEmpty() ? e : e.substring(0, e.length() - 1);
                    return;
                }
                float v;
                try {
                    v = Float.parseFloat(entry[0].replace(',', '.').replace('−', '-'));
                } catch (NumberFormatException ex) {
                    entry[0] = "";                       // incomplete: stay open
                    return;
                }
                ok.set(v);
                close();
            }
        });
    }

    // ---- Drawing ----------------------------------------------------------

    private float userW() { return ui % 180 == 0 ? getWidth() : getHeight(); }
    private float userH() { return ui % 180 == 0 ? getHeight() : getWidth(); }

    private void layoutPanel() {
        float w = userW(), h = userH(), content = 56 * k + contentHeight();
        if (w <= h) {
            panel.set(0, h - Math.min(content, h * maxShare), w, h);
        } else {
            panel.set(w - Math.min(380 * k, w * 0.6f), h - Math.min(content, h), w, h);
        }
        scroll = Math.max(0, Math.min(content - panel.height(), scroll));
    }

    private float contentHeight() {
        float sum = 12;
        for (Row r : rows) sum += r.h;
        return sum * k;
    }

    @Override protected void onDraw(Canvas c) {
        layoutPanel();
        c.save();
        c.translate(getWidth() / 2f, getHeight() / 2f);
        c.rotate(ui);
        c.translate(-userW() / 2, -userH() / 2);
        round(c, panel.left, panel.top, panel.right, panel.bottom, 16, BG);
        text(c, title, panel.left + 20 * k, panel.top + 34 * k, 17, TEXT, Paint.Align.LEFT);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * k);
        p.setColor(DIM);
        float cx = panel.right - 28 * k, cy = panel.top + 28 * k, q = 6 * k;
        c.drawLine(cx - q, cy - q, cx + q, cy + q, p);
        c.drawLine(cx - q, cy + q, cx + q, cy - q, p);

        float w = panel.width() - 40 * k, top = panel.top + 52 * k;
        c.clipRect(new RectF(panel.left, top, panel.right, panel.bottom));
        float y = top - scroll;
        for (Row r : rows) {
            if (y + r.h * k > top && y < panel.bottom) {
                c.save();
                c.translate(panel.left + 20 * k, y);
                r.draw(c, w);
                c.restore();
            }
            y += r.h * k;
        }
        float hidden = 56 * k + contentHeight() - panel.height();
        if (hidden > 1) {                                // scroll bar
            float track = panel.bottom - top - 12 * k, len = track * track / (track + hidden);
            float sy = top + (track - len) * scroll / hidden;
            round(c, panel.right - 7 * k, sy, panel.right - 4 * k, sy + len, 2, 0xFF56606A);
        }
        c.restore();
    }

    private void round(Canvas c, float l, float t, float r, float b, float radius, int colour) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(colour);
        c.drawRoundRect(new RectF(l, t, r, b), radius * k, radius * k, p);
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
        layoutPanel();
        float dx = e.getX() - getWidth() / 2f, dy = e.getY() - getHeight() / 2f;
        float x = (ui == 90 ? dy : ui == 180 ? -dx : ui == 270 ? -dy : dx) + userW() / 2;
        float y = (ui == 90 ? -dx : ui == 180 ? -dy : ui == 270 ? dx : dy) + userH() / 2;
        float w = panel.width() - 40 * k, rx = x - panel.left - 20 * k;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = lastY = y;
                moved = false;
                inside = panel.contains(x, y);
                Row r = rowAt(x, y);
                grabbed = r != null && r.grab(rx, y - rowTop(r), w) ? r : null;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!moved && Math.hypot(x - downX, y - downY) > 8 * k) {
                    moved = true;
                    // A vertical swipe across a slider should scroll, not change it.
                    if (grabbed != null && Math.abs(y - downY) > Math.abs(x - downX)) grabbed = null;
                }
                if (moved && grabbed != null) grabbed.drag(rx, w);
                else if (moved && inside) scroll -= y - lastY;
                lastY = y;
                break;
            case MotionEvent.ACTION_UP:
                if (!moved) {
                    Row t = rowAt(x, y);
                    if (!inside || (y < panel.top + 52 * k && x > panel.right - 60 * k)) close();
                    else if (t != null) t.tap(rx, y - rowTop(t), w);
                }
                grabbed = null;
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private float rowTop(Row row) {
        float y = panel.top + 52 * k - scroll;
        for (Row r : rows) {
            if (r == row) break;
            y += r.h * k;
        }
        return y;
    }

    private Row rowAt(float x, float y) {
        if (!panel.contains(x, y) || y < panel.top + 52 * k) return null;
        float t = panel.top + 52 * k - scroll;
        for (Row r : rows) {
            if (y >= t && y < t + r.h * k) return r;
            t += r.h * k;
        }
        return null;
    }
}
