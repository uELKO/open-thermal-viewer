package io.github.uelko.openthermalviewer.core;

public final class Settings {
    public static final int THERMAL = 0, BLEND = 1, IR = 2;

    public static final int OFF = 0, NORMAL = 1, STRONG = 2;

    public int palette = 0;
    public int source = THERMAL;
    public boolean manual = false;                  // colour range set by hand
    public boolean smooth = true;                   // smooth the auto range over time
    public float fixedLo = 20, fixedHi = 40;
    public float minSpan = 5;                       // smallest auto span in K, against colourful noise
    public float emissivity = 0.95f, reflected = 25;
    public int rotation = 270;                      // mounting angle of the camera relative to the phone
    public boolean fahrenheit = false;
    public boolean interpolate = true;
    public boolean markers = true;
    public boolean csv = true;
    public int noiseFilter = NORMAL;
    public boolean lowGain = false;                 // 550 °C range; only valid while the camera is plugged in
    public boolean autoShutter = true;              // deliberately not persisted: readings drift while off
    public boolean maxHold = false;                 // show the hottest value seen per pixel; not persisted
}
