package io.github.uelko.openthermalviewer;

import android.graphics.Canvas;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.view.Surface;

import io.github.uelko.openthermalviewer.core.L;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Encodes canvases to an H.264 MP4 file. Drawing happens on the caller's thread through the encoder's
 * input surface, encoding output is written on a background thread.
 */
final class VideoRecorder implements ThermalView.FrameSink {
    interface Callback {
        /** Called on the writer thread. error == null: file is complete. */
        void onFinished(File file, String error);
    }

    private static final int DRAIN_TIMEOUT_MS = 5000;

    private final File file;
    private final Callback callback;
    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final Surface surface;
    private final long started = System.nanoTime();
    private volatile long stopAt;                        // 0: still recording

    VideoRecorder(File file, int width, int height, Callback callback) throws IOException {
        this.file = file;
        this.callback = callback;
        MediaFormat f = MediaFormat.createVideoFormat("video/avc", width, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, 6000000);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 25);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec c = MediaCodec.createEncoderByType("video/avc");
        Surface s = null;
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            s = c.createInputSurface();
            c.start();
            muxer = new MediaMuxer(file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (IOException | RuntimeException e) {
            if (s != null) s.release();
            c.release();
            throw e;
        }
        codec = c;
        surface = s;
        new Thread(new Runnable() {
            @Override public void run() { write(); }
        }, "video").start();
    }

    int seconds() {
        return (int) ((System.nanoTime() - started) / 1000000000L);
    }

    @Override public Canvas lock() {
        try {
            return stopAt != 0 ? null : surface.lockHardwareCanvas();
        } catch (RuntimeException e) {                   // surface died with the encoder, the writer reports it
            return null;
        }
    }

    @Override public void post(Canvas c) {
        try {
            surface.unlockCanvasAndPost(c);
        } catch (RuntimeException ignored) { }
    }

    /** Ends the video; the callback follows once the file is written. */
    void stop() {
        if (stopAt != 0) return;
        stopAt = System.nanoTime();
        try {
            codec.signalEndOfInputStream();
        } catch (IllegalStateException ignored) { }      // encoder already failed, the writer reports it
    }

    private void write() {
        String error = null;
        boolean muxing = false;
        int track = -1, samples = 0;
        long first = -1, last = -1;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (true) {
                int i = codec.dequeueOutputBuffer(info, 100000);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxing = true;
                } else if (i >= 0) {
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (muxing && !config && info.size > 0) {
                        if (first < 0) first = info.presentationTimeUs;
                        long t = Math.max(last + 1, info.presentationTimeUs - first);   // strictly increasing
                        last = t;
                        info.presentationTimeUs = t;
                        ByteBuffer b = codec.getOutputBuffer(i);
                        b.position(info.offset);
                        b.limit(info.offset + info.size);
                        muxer.writeSampleData(track, b, info);
                        samples++;
                    }
                    codec.releaseOutputBuffer(i, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
                if (stopAt != 0 && System.nanoTime() - stopAt > DRAIN_TIMEOUT_MS * 1000000L) break;
            }
        } catch (RuntimeException e) {
            error = e.toString();
        }
        stopAt = stopAt == 0 ? System.nanoTime() : stopAt;
        try {
            if (muxing) muxer.stop();
        } catch (RuntimeException e) {
            if (error == null) error = e.toString();
        }
        muxer.release();
        try { codec.stop(); } catch (IllegalStateException ignored) { }
        codec.release();
        if (error == null && samples == 0) error = L.s("no frames", "keine Bilder");
        callback.onFinished(file, error);
    }

    /** Call on the drawing thread after the callback. */
    void release() {
        surface.release();
    }
}
