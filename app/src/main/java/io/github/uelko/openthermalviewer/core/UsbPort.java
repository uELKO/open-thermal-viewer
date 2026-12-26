package io.github.uelko.openthermalviewer.core;

import java.io.IOException;

/** Narrow USB interface that keeps CameraSession testable without Android. */
public interface UsbPort {
    /** @return bytes transferred, or &lt;0 on error */
    int control(int requestType, int request, int value, int index, byte[] data, int len, int timeoutMs);

    /** Bulk IN on endpoint 0x81. @return bytes, or &lt;0 on error/timeout */
    int bulkIn(byte[] buf, int len, int timeoutMs);

    /** Interface 1 to alternate setting 1 (streaming) or 0 (idle). */
    void setStreamAlt(boolean on) throws IOException;

    void close();
}
