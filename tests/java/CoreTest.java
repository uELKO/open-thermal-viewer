import io.github.uelko.openthermalviewer.core.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Core versus reference bytes captured from the vendor app and a simulated camera replaying real P3 frames. */
public class CoreTest {
    static int fails;
    static void check(String n, boolean ok) { System.out.println((ok ? "  OK    " : "  FAILED ") + n); if (!ok) fails++; }

    static byte[][] ir = new byte[3][49152], th = new byte[3][98304];

    static void load() throws IOException {
        byte[] all = Files.readAllBytes(Paths.get("tests/fixtures/p3_frames.bin"));
        for (int i = 0; i < 3; i++) {
            System.arraycopy(all, i * 147456, ir[i], 0, 49152);
            System.arraycopy(all, i * 147456 + 49152, th[i], 0, 98304);
        }
    }

    static byte[] frame(int i, int seq) {
        byte[] f = new byte[197656];
        for (int k = 0; k < 49152; k++) f[12 + 2 * k] = ir[i][k];
        System.arraycopy(th[i], 0, f, 12 + 2 * 194 * 256, 98304);
        marker(f, 0, seq, seq * 40);
        marker(f, 197644, seq, (seq + 1) * 40);
        return f;
    }

    static void marker(byte[] f, int at, int cnt1, int cnt3) {
        f[at] = 12; cnt3 %= 2048;
        for (int i = 0; i < 4; i++) f[at + 2 + i] = (byte) (cnt1 >> 8 * i);
        f[at + 10] = (byte) cnt3; f[at + 11] = (byte) (cnt3 >> 8);
    }

    /** Speaks the P3 protocol and enforces the start sequence including its delays. */
    static class FakeCam implements UsbPort {
        final Deque<byte[]> transfers = new ArrayDeque<byte[]>();
        List<String> cmds = Collections.synchronizedList(new ArrayList<String>());
        byte[] cur; int off, seq, starts, stallAt = -1, dieAt = -1; boolean alt, ee, live, closed; long t1, tee; byte[] last; int autoFfc = 1; boolean knowsAuto = true;
        
        public int control(int t, int r, int v, int i, byte[] d, int len, int to) {
            if (r == 0x20 && t == 0x41) {
                last = d.clone();
                int c = (d[0] & 255) << 8 | d[1] & 255;
                cmds.add(String.format("%04x/%02x/%d", c, d[2], d[4]));
                if (c == 0x1002 && !knowsAuto) return -1;
                if (c == 0x1002 && (d[2] & 255) == 0x41) autoFfc = d[4];
                if (c == 0x012F && (d[2] & 255) == 0x81) {
                    starts++;
                    if (!alt) t1 = System.nanoTime();
                    else live = ee && System.nanoTime() - tee > 1900e6;
                }
                return 18;
            }
            if (r == 0x21 && t == 0xC1 && last[0] == 0x10) { d[0] = (byte) autoFfc; return 1; }
            if (r == 0x21 && t == 0xC1) { byte[] s = "P3".getBytes(); System.arraycopy(s, 0, d, 0, Math.min(len, 2)); return len; }
            if (r == 0x22 && t == 0xC1) return 1;
            if (r == 0xEE && t == 0x40 && i == 1) { ee = alt && System.nanoTime() - t1 > 900e6; tee = System.nanoTime(); return 0; }
            return -1;
        }
        public int bulkIn(byte[] b, int len, int to) {
            if (dieAt >= 0 && seq >= dieAt) return -1;
            if (!live || seq == stallAt) { try { Thread.sleep(to); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } return -1; }
            if (cur == null) {
                if (transfers.isEmpty()) {
                    try { Thread.sleep(2); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    byte[] f = frame(seq % 3, seq);
                    if (seq == 20) {                         // documented three-part frame after a shutter event
                        transfers.add(new byte[204800]); transfers.add(new byte[2060]); transfers.add(new byte[12]);
                    } else {
                        transfers.add(Arrays.copyOfRange(f, seq == 0 ? 50000 : 0, 197644));   // joining mid-frame
                        transfers.add(Arrays.copyOfRange(f, 197644, 197656));
                    }
                    seq++;
                }
                cur = transfers.poll(); off = 0;
            }
            int n = Math.min(len, cur.length - off);
            System.arraycopy(cur, off, b, 0, n);
            off += n;
            if (off == cur.length) cur = null;
            return n;
        }
        public void setStreamAlt(boolean on) { alt = on; if (!on) { live = ee = false; if (stallAt == seq) stallAt = -1; } }
        public void close() { closed = true; }
    }

    static class Log implements CameraSession.Listener {
        List<Frame> frames = Collections.synchronizedList(new ArrayList<Frame>());
        volatile String error = "-", info; volatile boolean ended;
        public void onStatus(CameraSession s, String t) { }
        public void onStreaming(CameraSession s, String i) { info = i; }
        public void onFrame(CameraSession s, Frame f) { frames.add(f); }
        public void onEnded(CameraSession s, String e) { error = e; ended = true; }
        volatile int auto = -1; public void onAutoShutter(CameraSession s, boolean on, int r) { auto = r; }
        public void log(String l) { System.out.println("        " + l); }
    }

    static CameraSession start(final FakeCam c, Log l) {
        CameraSession s = new CameraSession(new CameraSession.Opener() { public UsbPort open() { return c; } }, l, null);
        s.start();
        return s;
    }

    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }

    static boolean same(Frame f, int i) {
        for (int k = 0; k < 49152; k++) {
            if (f.ir[k] != ir[i][k] || f.thermal[k] != ((th[i][2 * k] & 255) | (th[i][2 * k + 1] & 255) << 8)) return false;
        }
        return true;
    }

    static Frame noisy(Frame f, Random r, int add) {
        Frame o = new Frame(f.w, f.h);
        for (int i = 0; i < o.thermal.length; i++) o.thermal[i] = (char) Math.round(f.thermal[i] + add + r.nextGaussian() * 6);
        return o;
    }

    public static void main(String[] x) throws Exception {
        load();
        Object[][] ref = {
            {Protocol.READ_NAME, "0101810001000000000000001e0000004f90"}, {Protocol.READ_VERSION, "0101810002000000000000000c0000001f63"},
            {Protocol.READ_SERIAL, "01018100070000000000000040000000104c"}, {Protocol.READ_HW_VERSION, "010181000a00000000000000400000001959"},
            {Protocol.START_STREAM, "012f81000000000000000000010000004930"}, {Protocol.GAIN_LOW, "012f41000000000000000000000000003c3a"},
            {Protocol.GAIN_HIGH, "012f41000100000000000000000000004939"}, {Protocol.SHUTTER, "01364300000000000000000000000000cd0b"}};
        check("Auto shutter command layout", hex(Protocol.build(Protocol.AUTO_SHUTTER_ON)).startsWith("100241000100") && hex(Protocol.build(Protocol.READ_AUTO_SHUTTER)).startsWith("10028100010000000000000001"));
        boolean ok = true;
        for (Object[] r : ref) ok &= hex(Protocol.build((int[]) r[0])).equals(r[1]);
        check("All commands byte-identical to the vendor app", ok);

        FakeCam cam = new FakeCam(); Log l = new Log();
        CameraSession s = start(cam, l);
        while (l.frames.size() < 10 && !l.ended) Thread.sleep(5);
        s.send(Protocol.SHUTTER);
        while (l.frames.size() < 60 && !l.ended) Thread.sleep(5);
        check("Stream starts, joining mid-frame is skipped", l.frames.size() >= 60 && same(l.frames.get(0), 1));
        ok = true;
        for (int i = 0; i < 19; i++) ok &= same(l.frames.get(i), (i + 1) % 3);
        check("Frames are pixel exact", ok);
        check("Shutter frame dropped, back in sync at once", same(l.frames.get(19), 21 % 3) && same(l.frames.get(20), 22 % 3));
        check("Shutter command sent", cam.cmds.contains("0136/43/0"));
        s.shutdown(); s.join(3000);
        check("Clean shutdown and release", l.error == null && cam.closed && !cam.alt);

        cam = new FakeCam(); l = new Log(); s = start(cam, l);
        s.setAutoShutter(false);
        while (l.auto < 0 && !l.ended) Thread.sleep(5);
        check("Auto shutter off is confirmed by reading back", l.auto == CameraSession.CONFIRMED && cam.autoFfc == 0);
        s.shutdown(); s.join(3000);
        check("Auto shutter is switched back on when closing", cam.autoFfc == 1 && cam.closed);
        cam = new FakeCam(); cam.autoFfc = 0; l = new Log(); s = start(cam, l); s.ensureAutoShutter();
        while (l.frames.size() < 5 && !l.ended) Thread.sleep(5);
        check("Camera left with auto shutter off is repaired", cam.autoFfc == 1 && l.auto < 0);
        s.shutdown(); s.join(3000);
        cam = new FakeCam(); cam.knowsAuto = false; l = new Log(); s = start(cam, l); s.setAutoShutter(false);
        while (l.frames.size() < 10 && !l.ended) Thread.sleep(5);
        check("Unknown command is reported and the stream goes on", l.auto == CameraSession.REJECTED && l.frames.size() >= 10);
        s.shutdown(); s.join(3000);

        cam = new FakeCam(); cam.stallAt = 5; l = new Log(); s = start(cam, l);
        while (l.frames.size() < 10 && !l.ended) Thread.sleep(20);
        check("Stall: stream restarts by itself", l.frames.size() >= 10 && cam.starts == 4);
        s.shutdown(); s.join(3000);

        cam = new FakeCam(); cam.dieAt = 5; l = new Log(); s = start(cam, l); s.join(15000);
        check("Unplugging is detected", L.s("USB connection lost", "USB-Verbindung verloren").equals(l.error) && cam.closed);

        Frame f = l.frames.get(0); Settings st = new Settings(); st.emissivity = 1; st.noiseFilter = 0; Analysis a = new Analysis();
        a.update(f, st, true);
        float want = f.thermal[1234] / 64f - 273.15f;
        check("°C = raw/64 - 273,15 at ε=1", Math.abs(a.celsius[1234] - want) < 0.001);
        st.emissivity = 0.9f; st.reflected = 20; a.update(f, st, false);
        double T = Math.pow((Math.pow(want + 273.15, 4) - 0.1 * Math.pow(293.15, 4)) / 0.9, 0.25) - 273.15;
        check("Emissivity according to Stefan-Boltzmann", Math.abs(a.celsius[1234] - T) < 0.001);
        // Noise filter: still scene with synthetic noise (sigma 6 LSB = 0.09 K), then a step
        Random rnd = new Random(1); int P = 100 * 256 + 100;
        double[] sd = new double[3]; int[] jumps = new int[3];
        for (int mode = 0; mode < 3; mode++) {
            st = new Settings(); st.emissivity = 1; st.noiseFilter = mode; a = new Analysis();
            double sum = 0, sq = 0; int lastHi = -1;
            for (int i = 0; i < 200; i++) {
                a.update(noisy(f, rnd, 0), st, true);
                if (i < 50) continue;
                sum += a.celsius[P]; sq += a.celsius[P] * a.celsius[P];
                if (lastHi >= 0 && a.hiI != lastHi) jumps[mode]++;
                lastHi = a.hiI;
            }
            sd[mode] = Math.sqrt(sq / 150 - sum * sum / 150 / 150);
            float before = a.celsius[P];
            a.update(noisy(f, rnd, 128), st, true);          // +2 K everywhere
            check("Filter " + mode + ": 2 K step visible at once (" + (a.celsius[P] - before) + ")", a.celsius[P] - before > 1.6);
        }
        System.out.printf("        Pixel noise off/normal/strong: %.0f / %.0f / %.0f mK, max marker jumps %d / %d / %d times in 150 frames%n",
                sd[0] * 1e3, sd[1] * 1e3, sd[2] * 1e3, jumps[0], jumps[1], jumps[2]);
        check("Noise at least 2.5x and 4x lower", sd[0] / sd[1] > 2.5 && sd[0] / sd[2] > 4);
        check("Max marker steady", jumps[1] <= 2 && jumps[2] <= 2 && jumps[0] > 50);

        // Low gain versus the two reference shots: 238.87 K -> 23.13 °C and 241.35 K -> 35.56 °C (without emissivity)
        st = new Settings(); st.emissivity = 1; a = new Analysis(); Frame g = new Frame(256, 192); g.low = true;
        Arrays.fill(g.thermal, (char) Math.round(238.87 * 64)); g.thermal[0] = (char) Math.round(241.35 * 64); a.update(g, st, true);
        check("Low gain conversion: " + a.lo + " / " + a.hi, Math.abs(a.lo - 23.13) < .5 && Math.abs(a.hi - 35.56) < .5);
        // Max hold: a spike in one frame stays, restart forgets it
        st = new Settings(); st.emissivity = 1; st.noiseFilter = 0; st.maxHold = true; a = new Analysis();
        a.update(f, st, true); float calm = a.celsius[P];
        a.update(noisy(f, rnd, 640), st, true); float spike = a.celsius[P];
        a.update(f, st, true);
        check("Max hold keeps a one-frame spike", spike - calm > 8 && a.celsius[P] == spike);
        a.resetHold(); a.update(f, st, true);
        check("Max hold restart", a.celsius[P] == calm);

        // Raw data inside the PNG
        Capture c = new Capture(); c.w = 256; c.h = 192; c.ir = f.ir; c.thermal = f.thermal; c.low = true; c.time = 1234567890123L;
        c.rotation = 270; c.emissivity = 0.93f; c.reflected = 21; c.lo = 18; c.hi = 33; c.minSpan = 5; c.palette = 3; c.markers = true; c.manual = true;
        c.spots = new int[][]{{255, 191}, {0, 0}}; c.regions = new int[][]{{10, 20, 30, 40}};
        java.awt.image.BufferedImage im = new java.awt.image.BufferedImage(768, 1120, 1);
        ByteArrayOutputStream bo = new ByteArrayOutputStream(); javax.imageio.ImageIO.write(im, "png", bo);
        byte[] png = c.intoPng(bo.toByteArray());
        Capture r = Capture.fromPng(png);
        check("Capture survives the PNG round trip", Arrays.equals(r.thermal, c.thermal) && Arrays.equals(r.ir, c.ir) && r.low && r.time == c.time
                && r.rotation == 270 && r.emissivity == 0.93f && r.palette == 3 && r.manual && Arrays.deepEquals(r.spots, c.spots)
                && Arrays.deepEquals(r.regions, c.regions) && Arrays.equals(r.encode(), c.encode()));
        check("PNG stays readable for other programs", javax.imageio.ImageIO.read(new ByteArrayInputStream(png)).getHeight() == 1120);
        System.out.println("        raw data adds " + (png.length - bo.size()) / 1024 + " KB");
        check("PNG without raw data", Capture.fromPng(bo.toByteArray()) == null && Capture.fromPng(new byte[3]) == null);
        Files.write(Paths.get("build/capture.png"), png);
        int odd = 0;                                         // damaged files must fail cleanly, never crash or hang
        for (int i = 0; i < 3000; i++) {
            byte[] bad = i % 3 == 0 ? Arrays.copyOf(png, rnd.nextInt(png.length)) : png.clone();
            for (int k = 0; k < 3 && bad.length > 0; k++) bad[Math.max(0, bad.length - 1 - rnd.nextInt(png.length - bo.size() + 40)) % bad.length] ^= 1 << rnd.nextInt(8);
            try { Capture.fromPng(bad); } catch (IOException e) { } catch (RuntimeException e) { odd++; e.printStackTrace(); }
        }
        check("Damaged files are rejected cleanly", odd == 0);
        st = new Settings();
        long t0 = System.nanoTime();
        for (int i = 0; i < 200; i++) a.update(f, st, true);
        System.out.printf("        Processing per frame: %.2f ms (PC)%n", (System.nanoTime() - t0) / 200e6);
        System.out.println(fails == 0 ? "\nall passed" : "\n" + fails + " failed");
        System.exit(fails);
    }
}
