package io.github.uelko.openthermalviewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** Button of the bottom bar: icon on a 24 unit grid plus label. */
public final class IconButton extends View {
    public static final int FREEZE = 0, SHUTTER = 1, PHOTO = 2, PALETTE = 3, MENU = 4, GALLERY = 5, BACK = 6, SAVE = 7, SHARE = 8;

    private final int icon;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private String label;
    private boolean on;

    public IconButton(Context c, int icon, String label) {
        super(c);
        this.icon = icon;
        density = c.getResources().getDisplayMetrics().density;
        setLabel(label);
        setClickable(true);
        setFocusable(true);
    }

    public void setLabel(String s) {
        label = s;
        setContentDescription(s);
        invalidate();
    }

    public void setOn(boolean v) {
        on = v;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int colour = !isEnabled() ? 0xFF56606A : on ? 0xFF9BE0FF : 0xFFF2F4F5;
        float d = density, cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (isPressed()) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF242B31);
            c.drawRoundRect(new RectF(4 * d, 4 * d, getWidth() - 4 * d, getHeight() - 4 * d), 12 * d, 12 * d, p);
        }
        c.save();
        c.rotate(ui, cx, cy);
        c.save();
        c.translate(cx - 12 * d, cy - 22 * d);
        c.scale(d, d);
        p.setColor(colour);
        p.setStrokeWidth(2);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStyle(Paint.Style.STROKE);
        drawIcon(c, colour);
        c.restore();
        p.setStyle(Paint.Style.FILL);
        p.setColor(colour);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextSize(12 * d);
        float room = (ui % 180 == 0 ? getWidth() : getHeight()) - 3 * d, need = p.measureText(label);
        if (need > room) p.setTextSize(12 * d * room / need);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(label, cx, cy + 20 * d, p);
        c.restore();
    }

    private void drawIcon(Canvas c, int colour) {
        switch (icon) {
            case FREEZE:
                if (on) {
                    Path t = new Path();
                    t.moveTo(7, 4);
                    t.lineTo(19, 12);
                    t.lineTo(7, 20);
                    t.close();
                    c.drawPath(t, p);
                } else {
                    c.drawLine(8, 5, 8, 19, p);
                    c.drawLine(16, 5, 16, 19, p);
                }
                break;
            case SHUTTER:                               // shutter flag in front of the sensor
                c.drawRoundRect(new RectF(3, 5, 21, 19), 2, 2, p);
                p.setStyle(Paint.Style.FILL);
                c.drawRect(3, 5, 12, 19, p);
                break;
            case PHOTO:
                if (on) {                                // recording: stop symbol
                    p.setColor(0xFFFF6B57);
                    c.drawCircle(12, 12, 10, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(8, 8, 16, 16), 1.5f, 1.5f, p);
                    break;
                }
                c.drawCircle(12, 12, 10, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 6.5f, p);
                break;
            case GALLERY:
                c.drawRoundRect(new RectF(6, 3, 21, 16), 2, 2, p);
                c.drawLine(3, 8, 3, 19, p);
                c.drawLine(3, 19.5f, 17, 19.5f, p);
                c.drawLine(8.5f, 13.5f, 12, 9.5f, p);
                c.drawLine(12, 9.5f, 14.5f, 12.5f, p);
                c.drawLine(14.5f, 12.5f, 18.5f, 8, p);
                break;
            case BACK:
                c.drawLine(4, 12, 20, 12, p);
                c.drawLine(4, 12, 11, 5, p);
                c.drawLine(4, 12, 11, 19, p);
                break;
            case SAVE:
                c.drawLine(12, 3, 12, 14, p);
                c.drawLine(7, 9.5f, 12, 14.5f, p);
                c.drawLine(17, 9.5f, 12, 14.5f, p);
                c.drawLine(4, 16, 4, 20, p);
                c.drawLine(4, 20, 20, 20, p);
                c.drawLine(20, 20, 20, 16, p);
                break;
            case SHARE:
                c.drawLine(7, 12, 17, 6, p);
                c.drawLine(7, 12, 17, 18, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(6, 12, 3, p);
                c.drawCircle(18, 5.5f, 3, p);
                c.drawCircle(18, 18.5f, 3, p);
                break;
            case PALETTE:
                p.setStyle(Paint.Style.FILL);
                int[] lut = io.github.uelko.openthermalviewer.core.Palettes.lut(palette);
                for (int i = 0; i < 20; i++) {
                    p.setColor(isEnabled() ? lut[i * 255 / 19] : colour);
                    c.drawRect(2 + i, 6, 3.05f + i, 18, p);
                }
                p.setStyle(Paint.Style.STROKE);
                p.setColor(colour);
                p.setStrokeWidth(1.5f);
                c.drawRoundRect(new RectF(2, 6, 22, 18), 2, 2, p);
                break;
            default:
                float[] knob = {15, 8, 13};
                for (int i = 0; i < 3; i++) {
                    float y = 5 + i * 7;
                    p.setStyle(Paint.Style.STROKE);
                    c.drawLine(3, y, 21, y, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(knob[i], y, 3, p);
                }
                break;
        }
    }

    private int palette, ui;

    /** Turns icon and text so they stay upright when the phone is held sideways. */
    public void setUi(int degrees) {
        ui = degrees;
        invalidate();
    }

    public void setPalette(int i) {
        palette = i;
        invalidate();
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();                                   // redraw pressed/enabled state
    }
}
