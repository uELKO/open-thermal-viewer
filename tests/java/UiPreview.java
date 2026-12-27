import android.content.Context; import android.graphics.*; import android.view.*;
import io.github.uelko.openthermalviewer.*; import io.github.uelko.openthermalviewer.core.*;
import io.github.uelko.openthermalviewer.core.L; import java.io.File; import java.lang.reflect.Field; import java.nio.file.*; import java.util.*;
/** Renders the UI with a real P3 frame through the Java2D shim in tests/shim and checks the gestures. */
public class UiPreview {
    static final int W = 1080, H = 2200, BAR = Math.round(76 * 2.625f); static final float K = 2.625f;
    static boolean review;
    static ThermalView v; static PanelView p; static Settings s; static int ui, fails; static String event = "";
    static void check(String n, boolean ok) { System.out.println((ok ? "  OK    " : "  FAILED ") + n); if (!ok) fails++; }
    static void ev(View t, int a, float x, float y) { t.onTouchEvent(new MotionEvent(a, x, y)); }
    static void tap(View t, float x, float y) { ev(t, 0, x, y); ev(t, 1, x, y); }
    static void drag(View t, float x0, float y0, float x1, float y1) { ev(t, 0, x0, y0); for (int i = 1; i <= 8; i++) ev(t, 2, x0 + (x1 - x0) * i / 8, y0 + (y1 - y0) * i / 8); ev(t, 1, x1, y1); }
    static Object get(Object o, String n) throws Exception { Field f = o.getClass().getDeclaredField(n); f.setAccessible(true); return f.get(o); }
    static List<int[]> list(String n) throws Exception { return (List<int[]>) get(v, n); }
    static void turn(int u) { ui = u; v.setUi(u); p.setUi(u); }
    static void shot(String n) throws Exception {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(b);
        v.size(W, H - BAR); v.render(c);
        String[] l = {v.isFrozen() ? L.s("Resume", "Weiter") : L.s("Hold", "Halten"), L.s("Shutter", "Abgleich"), L.s("Photo/Video", "Foto/Video"), L.s("Gallery", "Galerie"), "Palette", L.s("Options", "Optionen")};
        int[] icons = {0, 1, 2, 5, 3, 4};
        if (review) { l = new String[]{L.s("Back", "Zurück"), L.s("Save", "Speichern"), L.s("Share", "Teilen"), "Palette", L.s("Options", "Optionen")}; icons = new int[]{6, 7, 8, 3, 4}; }
        int nb = icons.length;
        for (int i = 0; i < nb; i++) {
            IconButton k = new IconButton(new Context(), icons[i], l[i]); k.setPalette(s.palette); k.setUi(ui); k.size(W / nb, BAR);
            if (icons[i] == 2 && get(v, "sink") != null) { k.setOn(true); k.setLabel(L.s("Stop", "Stopp")); }
            c.save(); c.translate(i * W / nb, H - BAR); k.render(c); c.restore();
        }
        p.size(W, H); if (p.isOpen()) p.render(c);
        java.awt.image.BufferedImage o = b.i;
        if (ui % 180 != 0) {                              // turn it the way the phone is seen
            o = new java.awt.image.BufferedImage(H, W, 1); java.awt.Graphics2D g = o.createGraphics();
            g.translate(H / 2.0, W / 2.0); g.rotate(-Math.toRadians(ui)); g.drawImage(b.i, -W / 2, -H / 2, null);
        }
        if (n != null) javax.imageio.ImageIO.write(o, "png", new File("build/ui_" + n + ".png"));
    }
    static float[] px(float x, float y) throws Exception { float[] q = {x, y}; ((Matrix) get(v, "toScreen")).mapPoints(q); return q; }
    static void options() {
        PanelView.Value nv = new PanelView.Value() { public void set(float f) { event = "v" + f; } };
        Runnable e = new Runnable() { public void run() { event = "edit"; } };
        p.open(L.s("Options", "Optionen"), .6f, null).slider(L.s("Minimum span in auto", "Mindestspanne bei Auto"), 5, 0, 30, .5f, "%.1f K", nv, e).slider(L.s("Emissivity", "Emissionsgrad"), .95f, .1f, 1, .01f, "%.2f", nv, e)
         .slider(L.s("Reflected temperature", "Reflektierte Temperatur"), 25, -40, 150, 1, "%.1f °C", nv, e)
                  .choice(L.s("View", "Ansicht"), new String[]{L.s("Thermal", "Wärme"), L.s("Thermal + IR", "Wärme + IR"), L.s("IR only", "Nur IR")}, new int[]{0}, new PanelView.Pick() { public void set(int i) { event = "c" + i; } })
         .toggle(L.s("Max, min and centre in image", "Max, Min und Mitte im Bild"), true, null).toggle("Fahrenheit", false, null).choice(L.s("Measuring range", "Messbereich"), new String[]{L.s("up to 150 °C", "bis 150 °C"), L.s("up to 550 °C (estimated)", "bis 550 °C (geschätzt)")}, new int[]{0}, null).buttons(new String[]{L.s("Clear measurements", "Messungen löschen"), L.s("Diagnostics", "Diagnose")}, null);
    }
    static void keypad() { p.open(L.s("Upper limit", "Obere Grenze"), .8f, null).keypad("29" + L.decimal() + "6", "°C", new PanelView.Value() { public void set(float f) { event = "k" + f; } }); }
    /** Point in the panel (dp from its top left corner, as read) -> display pixel */
    static float[] pp(float x, float y) throws Exception {
        RectF r = (RectF) get(p, "panel"); float w = ui % 180 == 0 ? W : H, h = ui % 180 == 0 ? H : W;
        float ux = r.left + x * K - w / 2, uy = r.top + y * K - h / 2;
        float dx = ui == 90 ? -uy : ui == 270 ? uy : ui == 180 ? -ux : ux, dy = ui == 90 ? ux : ui == 270 ? -ux : ui == 180 ? -uy : uy;
        return new float[]{dx + W / 2f, dy + H / 2f};
    }
    static void ptap(float x, float y) throws Exception { float[] q = pp(x, y); tap(p, q[0], q[1]); }

    public static void main(String[] args) throws Exception {
        byte[] d = Files.readAllBytes(Paths.get("tests/fixtures/p3_frames.bin")); int o = 147456;
        Frame f = new Frame(256, 192), cold = new Frame(256, 192);
        for (int i = 0; i < 49152; i++) {
            f.ir[i] = d[o + i]; int t = o + 49152 + 2 * i; f.thermal[i] = (char) ((d[t] & 255) | (d[t + 1] & 255) << 8);
            t = 49152 + 2 * i; cold.thermal[i] = (char) ((d[t] & 255) | (d[t + 1] & 255) << 8);
        }
        v = new ThermalView(new Context()); s = v.settings; p = new PanelView(new Context());
        v.callbacks = new ThermalView.Callbacks() {
            public void onMessageTapped() { event = "msg"; } public void onRangeModeTapped() { event = "mode"; v.setManual(!s.manual); }
            public void onRangeValueTapped(boolean h) { event = "value" + h; } };

        v.setFrame(cold); shot(null); Analysis a = (Analysis) get(v, "a");
        check("Minimum span of 5 K on a flat scene (" + (a.hi - a.lo) + " K)", Math.abs(a.rangeHi - a.rangeLo - 5) < .01 && a.rangeLo < a.lo && a.rangeHi > a.hi);
        s.minSpan = 0; v.refresh(false); check("can be switched off", a.rangeHi - a.rangeLo < 3); s.minSpan = 5;
        v.resetRange(); v.setFrame(f); shot(null);

        float[] q = px(100.5f, 100.5f); tap(v, q[0], q[1]);  // Does the spot reading jitter?
        java.util.Random rnd = new java.util.Random(2); java.lang.reflect.Method mt = ThermalView.class.getDeclaredMethod("spotTemp", int.class); mt.setAccessible(true);
        for (int mode = 0; mode < 2; mode++) {
            s.noiseFilter = mode; v.refresh(false); float mi = 999, ma = -999; int changes = 0; float last = 0;
            for (int i = 0; i < 100; i++) {
                Frame g = new Frame(256, 192); for (int j = 0; j < 49152; j++) g.thermal[j] = (char) Math.round(f.thermal[j] + rnd.nextGaussian() * 6);
                v.setFrame(g); shot(null); float t = (Float) mt.invoke(v, 0);
                if (i > 30) { mi = Math.min(mi, t); ma = Math.max(ma, t); if (t != last) changes++; } last = t; Thread.sleep(15);
            }
            System.out.printf("        Spot reading, filter %s: spread %.3f K, %d changes in 69 frames%n", mode == 0 ? "off" : "normal", ma - mi, changes);
            if (mode == 1) check("Spot reading steady", ma - mi < .05 && changes < 30);
        }
        tap(v, q[0], q[1]); v.resetRange(); v.setFrame(f); v.refresh(false); shot(null);
        q = px(200.5f, 60.5f); tap(v, q[0], q[1]);
        q = px(60.5f, 150.5f); tap(v, q[0], q[1]);
        check("Tapping adds spots", list("spots").size() == 2 && list("spots").get(0)[0] == 200 && list("spots").get(0)[1] == 60);
        float[] c0 = px(90.5f, 100.5f), c1 = px(150.5f, 170.5f); drag(v, c0[0], c0[1], c1[0], c1[1]);
        int[] r = list("regions").get(0); float mn = 999, mx = -999; double sum = 0; int n = 0;
        for (int y = 100; y <= 170; y++) for (int x = 90; x <= 150; x++) { float t = a.celsius[y * 256 + x]; mn = Math.min(mn, t); mx = Math.max(mx, t); sum += t; n++; }
        float[] st = a.region(r);
        check("Dragging creates an area in the right place " + Arrays.toString(r), Arrays.equals(r, new int[]{90, 100, 150, 170}));
        check("Area min/max/mean", st[0] == mn && st[1] == mx && Math.abs(st[2] - sum / n) < 1e-3);
        shot("1_portrait");
        q = px(120.5f, 130.5f); float[] q2 = px(130.5f, 125.5f); drag(v, q[0], q[1], q2[0], q2[1]);
        check("Moving an area " + Arrays.toString(r), Arrays.equals(r, new int[]{100, 95, 160, 165}));
        q = px(100.5f, 95.5f); q2 = px(80.5f, 90.5f); drag(v, q[0], q[1], q2[0], q2[1]);
        check("Dragging a corner resizes " + Arrays.toString(r), Arrays.equals(r, new int[]{80, 90, 160, 165}));
        for (int u : new int[]{90, 180, 270}) { turn(u); shot("turned_" + u); }
        turn(270); shot("2_landscape");
        javax.imageio.ImageIO.write(v.snapshot().i, "png", new File("build/ui_photo.png"));
        // The CSV must match the photo: spot (200,60), export rotation 270-270=0
        float cell = Float.parseFloat(v.csv().split("\r\n")[60].split(L.decimal() == ',' ? ";" : ",")[200].replace(',', '.'));
        check("CSV upright like the photo", Math.abs(cell - a.celsius[60 * 256 + 200]) < .006);

        float foot = H - BAR - 90 * K, by = foot + 17 * K, cy = foot + 59 * K;
        tap(v, W / 2f, cy); check("Switching to manual adopts the range", s.manual && Math.abs(s.fixedHi - a.hi) < .1); shot("3_landscape_manual");
        float hi0 = s.fixedHi, lo0 = s.fixedLo; RectF bar = (RectF) get(v, "bar"); float dom = (Float) get(v, "domainHi") - (Float) get(v, "domainLo"), dl = (Float) get(v, "domainLo");
        float xh = bar.left + (hi0 - dl) / dom * bar.width(), xl = bar.left + (lo0 - dl) / dom * bar.width();
        drag(v, xh, by, xh - bar.width() * .1f, by); check("Max slider", Math.abs(s.fixedHi - (hi0 - dom * .1f)) < .05 && s.fixedLo == lo0);
        shot(null); tap(v, 60, cy); check("Tapping a number", event.equals("valuefalse"));
        v.setLimit(false, 80); check("Entering more than max moves max along", s.fixedLo == 80 && s.fixedHi == 80.5f);
        v.setLimit(false, 20); v.setLimit(true, 28); turn(0); shot("4_portrait_manual");

        v.onTouchEvent(new MotionEvent(0, 500, 700)); v.onTouchEvent(new MotionEvent(5, 500, 700, 700, 900)); ScaleGestureDetector g = ScaleGestureDetector.last; g.f = 3; g.fx = 600; g.fy = 800; g.l.onScale(g);
        v.render(new Canvas(Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888))); float px0 = (Float) get(v, "panX");
        v.onTouchEvent(new MotionEvent(2, 550, 700, 750, 900)); v.onTouchEvent(new MotionEvent(1, 550, 700));
        check("Two fingers pan without adding a measurement", Math.abs((Float) get(v, "panX") - px0 - 50) < 1 && list("regions").size() == 1 && list("spots").size() == 2);
        shot("5_zoom"); v.resetZoom(); shot(null);
        RectF lb = ((List<RectF>) get(v, "regionLabels")).get(0); tap(v, lb.centerX(), lb.centerY()); check("Tapping the label deletes the area", list("regions").isEmpty());

        for (int u : new int[]{0, 270, 90}) {
            turn(u); String t = u == 0 ? "portrait" : "landscape"; final int[] sel = {0};
            p.open(L.s("Colour palette", "Farbpalette"), .6f, null).palettes(sel, new PanelView.Pick() { public void set(int i) { s.palette = i; v.refresh(false); } }); shot(null);
            ptap(300, 52 + 58 + 20); check("Choosing a palette at " + u + "°", s.palette == 3); shot(u == 90 ? null : "6_palettes_" + t); s.palette = 0; v.refresh(false);
            options(); shot(u == 90 ? null : "7_options_" + t);
            ptap(u == 0 ? 370 : 340, 52 + 15); check("Value field opens the keypad", event.equals("edit"));
            ptap(((RectF) get(p, "panel")).width() / K / 2, 52 + 3 * 68 + 45); check("Choice row", event.equals("c1"));
            keypad(); shot(u == 90 ? null : "8_keypad_" + t);
            float pw = ((RectF) get(p, "panel")).width() / K - 40, y0 = 52 + 52;
            ptap(20 + pw * .5f, y0 + 75); ptap(20 + pw * .9f, y0 + 125); ptap(20 + pw * .9f, y0 + 175); ptap(20 + pw * .1f, y0 + 75); ptap(20 + pw * .1f, y0 + 175); // 5 3 , 4 −
            ptap(20 + pw * .8f, y0 + 200 + 28); check("Keypad at " + u + "°: " + event, event.equals("k-53.4") && !p.isOpen());
        }
        turn(0); float was = a.hi; s.lowGain = true; v.hold(1000); v.refresh(false); v.setFrame(cold);
        check("Frame stays correct when switching ranges", Math.abs(a.hi - was) < .01);
        s.lowGain = false; v.hold(0); turn(270); final int[] size = v.prepareVideo(); final int[] n2 = {0}; final Bitmap[] vid = {null};
        v.setSink(new ThermalView.FrameSink() {
            public Canvas lock() { vid[0] = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888); return new Canvas(vid[0]); }
            public void post(Canvas c) { n2[0]++; } });
        v.setRecording("REC 0:12"); Thread.sleep(5); for (int i = 0; i < 5; i++) { v.setFrame(f); shot(null); shot(null); }
        check("Video gets each camera frame exactly once (" + n2[0] + ")", n2[0] == 6);
        check("Video size suits encoders " + size[0] + "x" + size[1], size[0] % 16 == 0 && size[1] % 16 == 0);
        turn(0); v.setFrame(f); shot("9_recording"); check("Turning the phone keeps the video format", vid[0].getWidth() == size[0]);
        javax.imageio.ImageIO.write(vid[0].i, "png", new File("build/ui_video.png")); v.setSink(null); v.setRecording(null);
        // Max hold badge
        turn(0); s.manual = false; v.setMaxHold(true); v.setFrame(f); shot("10_maxhold"); RectF hp = (RectF) get(v, "holdPill");
        check("Max hold badge", hp.width() > 0); tap(v, hp.centerX(), hp.centerY()); v.setMaxHold(false);
        // Evaluate a saved photo in a second view
        v.clearMeasurements(); q = px(200.5f, 60.5f); tap(v, q[0], q[1]); q = px(90.5f, 100.5f); q2 = px(150.5f, 170.5f); drag(v, q[0], q[1], q2[0], q2[1]);
        Capture cap = Capture.decode(v.capture().encode()); Bitmap th = v.snapshot(); s.markers = false; Bitmap before = v.snapshot(); s.markers = true;
        ThermalView live = v; ThermalView rv = new ThermalView(new Context()); rv.callbacks = live.callbacks; rv.settings.smooth = true;
        rv.load(cap); v = rv; s = rv.settings; review = true; shot("11_review");
        check("Photo reopens unchanged", Arrays.equals(rv.capture().encode(), cap.encode()) && list("spots").size() == 1 && list("regions").size() == 1);
        s.markers = false; Bitmap after = rv.snapshot(); s.markers = true; int diff = 0;   // live, the max marker is deliberately sticky
        for (int y = 0; y < after.getHeight(); y += 7) for (int x = 0; x < after.getWidth(); x += 7) {
            int c1p = before.i.getRGB(x, y), c2p = after.i.getRGB(x, y); if (Math.abs((c1p >> 8 & 255) - (c2p >> 8 & 255)) > 12) diff++; }
        check("Evaluation looks like the photo (" + diff + " of 17000 samples differ)", after.getWidth() == before.getWidth() && diff < 20);
        byte[] e0 = rv.capture().encode(); int w0 = rv.snapshot().getWidth(); turn(270); shot("12_review_landscape");
        check("Turning the phone is not a change to the photo", Arrays.equals(e0, rv.capture().encode()) && rv.snapshot().getWidth() == w0);
        s.emissivity = 0.5f; rv.refresh(false); check("New emissivity changes readings, not raw data", !Arrays.equals(e0, rv.capture().encode()) && Arrays.equals(rv.capture().thermal, cap.thermal));
        turn(0); rv.turnPhoto(); check("Rotating a photo", rv.snapshot().getWidth() != w0);
        // Gallery
        final GalleryView gv = new GalleryView(new Context()); final Bitmap thumb = th; List<GalleryView.Item> its = new ArrayList<GalleryView.Item>();
        for (int i = 0; i < 40; i++) its.add(new GalleryView.Item("id" + i, "n" + i, "27.12.26 14:" + (59 - i), i % 5 == 2));
        gv.callbacks = new GalleryView.Callbacks() { public void onOpen(GalleryView.Item i) { event = i.name; } public void onCloseGallery() { event = "closed"; }
            public void onThumbNeeded(GalleryView.Item i) { event = "t"; gv.setThumb(i, thumb); } };
        gv.setItems(its);
        for (int u : new int[]{0, 270}) {
            gv.setUi(u); gv.size(W, H); Bitmap gb = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); gv.render(new Canvas(gb)); gb = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888); gv.render(new Canvas(gb));
            java.awt.image.BufferedImage go = gb.i;
            if (u != 0) { go = new java.awt.image.BufferedImage(H, W, 1); java.awt.Graphics2D gg = go.createGraphics(); gg.translate(H / 2.0, W / 2.0); gg.rotate(-Math.toRadians(u)); gg.drawImage(gb.i, -W / 2, -H / 2, null); }
            javax.imageio.ImageIO.write(go, "png", new File("build/ui_13_gallery_" + u + ".png"));
            float ux = 200, uy = 56 * K + 100, dx = ux - (u == 0 ? W : H) / 2f, dy = uy - (u == 0 ? H : W) / 2f;
            tap(gv, u == 0 ? ux : dy + W / 2f, u == 0 ? uy : -dx + H / 2f); check("Gallery opens the tapped photo at " + u, event.equals("n0"));
        }
        gv.setUi(0); drag(gv, 500, 1500, 500, 700); gv.render(new Canvas(Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)));
        tap(gv, 200, 56 * K + 100); check("Gallery scrolls (" + event + ")", !event.equals("n0")); tap(gv, W - 60, 60); check("Gallery closes", event.equals("closed"));
        System.out.println(fails == 0 ? "\nall passed" : "\n" + fails + " failed"); System.exit(fails);
    }
}
