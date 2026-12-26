package io.github.uelko.openthermalviewer.core;

import java.io.IOException;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * One connection to the camera, from open to close, on exactly one thread.
 * Commands are issued between two frames so that control and bulk transfers
 * never overlap. All listener calls come from this thread.
 */
public final class CameraSession extends Thread {
    public interface Opener {
        UsbPort open() throws IOException;
    }

    public interface Listener {
        void onStatus(CameraSession s, String text);
        void onStreaming(CameraSession s, String info);
        void onFrame(CameraSession s, Frame f);
        /** error == null: ended normally */
        void onEnded(CameraSession s, String error);
        void log(String line);
    }

    private static final int CHUNK = 16384;
    private static final int STALL_MS = 4000;
    private static final int MAX_RESTARTS = 3;

    private final Opener opener;
    private final Listener out;
    private final Thread previous;
    private final ConcurrentLinkedQueue<int[]> commands = new ConcurrentLinkedQueue<int[]>();
    private volatile boolean running = true;
    private volatile FrameAssembler asm;
    private UsbPort port;

    public CameraSession(Opener opener, Listener out, Thread previous) {
        super("camera");
        this.opener = opener;
        this.out = out;
        this.previous = previous;
    }

    public void send(int[] cmd) {
        commands.add(cmd);
    }

    public void shutdown() {
        running = false;
        interrupt();
    }

    public String counters() {
        FrameAssembler a = asm;
        return a == null ? "" : a.frames + " frames, " + a.dropped + " dropped, " + a.resyncs + " resyncs";
    }

    @Override public void run() {
        String error = null;
        try {
            if (previous != null) previous.join(3000);   // the old session must release the device first
            out.onStatus(this, L.s("Opening camera …", "Öffne Kamera …"));
            port = opener.open();
            asm = new FrameAssembler(256, 192);

            String info = "P3"
                    + L.s("\nModel: ", "\nModell: ") + readText(Protocol.READ_NAME)
                    + "\nFirmware: " + readText(Protocol.READ_VERSION)
                    + "\nHardware: " + readText(Protocol.READ_HW_VERSION)
                    + L.s("\nSerial number: ", "\nSeriennummer: ") + readText(Protocol.READ_SERIAL);
            startStream();
            out.onStreaming(this, info);
            pump();
        } catch (InterruptedException e) {
            // normal shutdown
        } catch (IOException e) {
            if (running) error = e.getMessage();
        } catch (RuntimeException e) {
            if (running) error = e.toString();
        } finally {
            if (port != null) {
                try { port.setStreamAlt(false); } catch (IOException ignored) { }
                port.close();
            }
            out.log("Ended: " + (error == null ? "normally" : error) + " (" + counters() + ")");
            out.onEnded(this, error);
        }
    }

    // The pauses are mandatory: without them the camera acknowledges everything and sends nothing.
    private void startStream() throws IOException, InterruptedException {
        out.onStatus(this, L.s("Starting sensor …", "Starte Sensor …"));
        byte[] r = read(Protocol.START_STREAM);
        out.log("start_stream #1: " + hex(r));
        Thread.sleep(1000);
        port.setStreamAlt(true);
        int ee = port.control(0x40, 0xEE, 0, 1, null, 0, 1000);
        out.log("0xEE: " + ee);
        Thread.sleep(2000);
        port.bulkIn(new byte[CHUNK], CHUNK, 100);        // prime the pipe, may fail
        r = read(Protocol.START_STREAM);
        out.log("start_stream #2: " + hex(r));
        asm.reset();
    }

    private void pump() throws IOException, InterruptedException {
        byte[] chunk = new byte[CHUNK];
        long lastFrame = now();
        int fastFails = 0, restarts = 0;
        while (running) {
            long t0 = now();
            int n = port.bulkIn(chunk, CHUNK, 500);
            if (n < 0) {
                if (now() - t0 < 100) {                   // a real error, not a timeout
                    fastFails++;
                    if (fastFails == 5) {                 // endpoint may be halted
                        out.log("Bulk error, CLEAR_HALT: "
                                + port.control(0x02, 0x01, 0, 0x81, null, 0, 500));
                        asm.reset();
                    }
                    if (fastFails >= 30) throw new IOException(L.s("USB connection lost", "USB-Verbindung verloren"));
                    Thread.sleep(20);
                }
            } else {
                fastFails = 0;
                Frame f = asm.feed(chunk, n);
                if (f != null) {
                    lastFrame = now();
                    restarts = 0;
                    out.onFrame(this, f);
                    int[] cmd;
                    while ((cmd = commands.poll()) != null) write(cmd);
                }
            }
            if (now() - lastFrame > STALL_MS) {
                if (++restarts > MAX_RESTARTS) throw new IOException(L.s("Camera sends no frames", "Kamera sendet keine Bilder"));
                out.log("No frames, restart " + restarts + " (" + counters() + ")");
                port.setStreamAlt(false);
                startStream();
                out.onStatus(this, null);
                lastFrame = now();
            }
        }
    }

    private void write(int[] cmd) throws IOException {
        byte[] b = Protocol.build(cmd);
        int n = port.control(0x41, 0x20, 0, 0, b, b.length, 1000);
        if (n != b.length) throw new IOException("Command " + hex(b) + " rejected (" + n + ")");
        status();
    }

    private byte[] read(int[] cmd) throws IOException {
        write(cmd);
        byte[] r = new byte[cmd[3]];
        int n = port.control(0xC1, 0x21, 0, 0, r, r.length, 1000);
        status();
        if (n < 0) throw new IOException(L.s("No response to command 0x", "Keine Antwort auf Kommando 0x") + Integer.toHexString(cmd[0]));
        return r;
    }

    private void status() {
        port.control(0xC1, 0x22, 0, 0, new byte[1], 1, 1000);
    }

    private String readText(int[] cmd) {
        try {
            byte[] r = read(cmd);
            StringBuilder sb = new StringBuilder();
            for (byte b : r) {
                if (b == 0) break;
                if (b >= 32 && b < 127) sb.append((char) b);
            }
            return sb.toString().trim();
        } catch (IOException e) {
            out.log(e.getMessage());
            return "?";
        }
    }

    private static long now() {
        return System.nanoTime() / 1000000L;
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
        return sb.toString();
    }
}
