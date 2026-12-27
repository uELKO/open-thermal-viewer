package io.github.uelko.openthermalviewer;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.OrientationEventListener;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import io.github.uelko.openthermalviewer.core.L;
import io.github.uelko.openthermalviewer.core.CameraSession;
import io.github.uelko.openthermalviewer.core.Capture;
import io.github.uelko.openthermalviewer.core.Frame;
import io.github.uelko.openthermalviewer.core.Palettes;
import io.github.uelko.openthermalviewer.core.Protocol;
import io.github.uelko.openthermalviewer.core.Settings;
import io.github.uelko.openthermalviewer.core.UsbPort;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

public final class MainActivity extends Activity implements CameraSession.Listener, ThermalView.Callbacks,
        GalleryView.Callbacks {
    private static final String ACTION_PERMISSION = "io.github.uelko.openthermalviewer.USB_PERMISSION";
    private static final int FLAG_MUTABLE = 1 << 25, RECEIVER_NOT_EXPORTED = 4;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicReference<Frame> latest = new AtomicReference<Frame>();
    private final ArrayDeque<String> log = new ArrayDeque<String>();

    final Settings settings = new Settings();
    ThermalView view;

    private PanelView panel;
    private IconButton[] buttons;
    private IconButton freeze, shutter, photo, gallery, palette, reviewPalette;

    // Gallery and evaluation lie on top of the live view, which keeps running underneath
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbs = Executors.newSingleThreadExecutor();
    private GalleryView galleryView;
    private View reviewPage;
    private ThermalView review;
    private GalleryView.Item reviewed;
    private byte[] reviewFile, reviewState;              // file as read, evaluation as opened or last saved
    private OrientationEventListener tilt;
    private int turn;
    private UsbManager usb;
    private CameraSession session;
    private VideoRecorder video;
    private String videoName;
    private boolean streaming, asked;
    private String info = L.s("No camera connected", "Keine Kamera verbunden");

    // ---- Lifecycle ------------------------------------------------------

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        usb = (UsbManager) getSystemService(USB_SERVICE);
        load();

        view = new ThermalView(this);
        view.settings = settings;
        view.callbacks = this;
        freeze = button(IconButton.FREEZE, L.s("Hold", "Halten"), new View.OnClickListener() {
            @Override public void onClick(View v) { setFrozen(!view.isFrozen()); }
        });
        freeze.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                setMaxHold(!settings.maxHold);
                return true;
            }
        });
        gallery = button(IconButton.GALLERY, L.s("Gallery", "Galerie"), new View.OnClickListener() {
            @Override public void onClick(View v) { openGallery(); }
        });
        shutter = button(IconButton.SHUTTER, L.s("Shutter", "Abgleich"), new View.OnClickListener() {
            @Override public void onClick(View v) { if (session != null) session.send(Protocol.SHUTTER); }
        });
        photo = button(IconButton.PHOTO, photoLabel(), new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (video != null) stopVideo();
                else savePhoto();
            }
        });
        photo.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (video != null) stopVideo();
                else startVideo();
                return true;
            }
        });
        palette = button(IconButton.PALETTE, "Palette", new View.OnClickListener() {
            @Override public void onClick(View v) { openPalettes(); }
        });
        IconButton menu = button(IconButton.MENU, L.s("Options", "Optionen"), new View.OnClickListener() {
            @Override public void onClick(View v) { openOptions(0); }
        });

        // The layout always stays portrait; only texts and icons turn when the phone is held sideways.
        int match = LinearLayout.LayoutParams.MATCH_PARENT;
        review = new ThermalView(this);
        review.callbacks = this;
        reviewPalette = button(IconButton.PALETTE, "Palette", new View.OnClickListener() {
            @Override public void onClick(View v) { openPalettes(); }
        });
        IconButton[] tools = {
                button(IconButton.BACK, L.s("Back", "Zurück"), new View.OnClickListener() {
                    @Override public void onClick(View v) { leaveReview(); }
                }),
                button(IconButton.SAVE, L.s("Save", "Speichern"), new View.OnClickListener() {
                    @Override public void onClick(View v) { saveReview(null); }
                }),
                button(IconButton.SHARE, L.s("Share", "Teilen"), new View.OnClickListener() {
                    @Override public void onClick(View v) { shareReview(); }
                }),
                reviewPalette,
                button(IconButton.MENU, L.s("Options", "Optionen"), new View.OnClickListener() {
                    @Override public void onClick(View v) { openReviewOptions(0); }
                })};
        IconButton[] live = {freeze, shutter, photo, gallery, palette, menu};
        buttons = new IconButton[live.length + tools.length];
        System.arraycopy(live, 0, buttons, 0, live.length);
        System.arraycopy(tools, 0, buttons, live.length, tools.length);
        reviewPage = page(review, tools);
        reviewPage.setVisibility(View.GONE);
        galleryView = new GalleryView(this);
        galleryView.callbacks = this;
        panel = new PanelView(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ThermalView.BG);
        for (View v : new View[]{page(view, live), galleryView, reviewPage, panel}) {
            root.addView(v, new FrameLayout.LayoutParams(match, match));
        }
        setContentView(root);

        tilt = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int deg) {
                if (deg == ORIENTATION_UNKNOWN) return;  // lying flat: keep the last orientation
                int now = (360 - turn) % 360;
                int off = Math.abs(((deg - now) % 360 + 540) % 360 - 180);
                if (off > 55) setUi((360 - Math.round(deg / 90f) % 4 * 90) % 360);
            }
        };
        settingsChanged();
        updateButtons();

        IntentFilter f = new IntentFilter(ACTION_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        register(f);
    }

    /** The three-argument variant is mandatory from Android 14 on but missing in older SDKs. */
    private void register(IntentFilter f) {
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Context.class.getMethod("registerReceiver", BroadcastReceiver.class, IntentFilter.class, int.class)
                        .invoke(this, receiver, f, RECEIVER_NOT_EXPORTED);
                return;
            } catch (Exception e) {
                log("registerReceiver: " + e);
            }
        }
        registerReceiver(receiver, f);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d == null || d.getVendorId() != Protocol.VID) return;
                log("Camera unplugged");
                settings.lowGain = false;
                settings.autoShutter = true;
                asked = false;
                disconnect();
                settingsChanged();
                noCamera();
            } else {
                connect();
            }
        }
    };

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        connect();
    }

    @Override protected void onStart() {
        super.onStart();
        tilt.enable();
        connect();
    }

    @Override protected void onStop() {
        super.onStop();
        tilt.disable();
        save();
        disconnect();                                   // release the device while in the background
    }

    @Override protected void onDestroy() {
        unregisterReceiver(receiver);
        disk.shutdown();                                 // pending saves still finish
        thumbs.shutdownNow();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (panel.isOpen()) panel.close();
        else if (reviewing()) leaveReview();
        else if (galleryView.isOpen()) onCloseGallery();
        else super.onBackPressed();
    }

    private void setUi(int degrees) {
        turn = degrees;
        view.setUi(turn);
        review.setUi(turn);
        galleryView.setUi(turn);
        panel.setUi(turn);
        for (IconButton b : buttons) b.setUi(turn);
    }

    private LinearLayout page(View content, IconButton[] row) {
        int match = LinearLayout.LayoutParams.MATCH_PARENT;
        LinearLayout bar = new LinearLayout(this);
        for (IconButton x : row) bar.addView(x, new LinearLayout.LayoutParams(0, match, 1));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setBackgroundColor(ThermalView.BG);
        column.setClickable(true);                       // keep touches away from the page below
        column.addView(content, new LinearLayout.LayoutParams(match, 0, 1));
        column.addView(bar, new LinearLayout.LayoutParams(match,
                Math.round(76 * getResources().getDisplayMetrics().density)));
        return column;
    }

    private IconButton button(int icon, String label, View.OnClickListener l) {
        IconButton b = new IconButton(this, icon, label);
        b.setOnClickListener(l);
        return b;
    }

    // ---- Connection --------------------------------------------------------

    private UsbDevice findCamera() {
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (d.getVendorId() == Protocol.VID
                    && d.getProductId() == Protocol.PID_P3) return d;
        }
        return null;
    }

    private void connect() {
        if (session != null) return;
        final UsbDevice d = findCamera();
        if (d == null) {
            noCamera();
            return;
        }
        if (AndroidUsbPort.isVideoClass(d)
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            view.setMessage(L.s("Permission missing", "Berechtigung fehlt"),
                    L.s("Android requires the camera permission\nfor this USB device. Tap to grant it.", "Android verlangt für dieses USB-Gerät\ndie Kamera-Freigabe. Zum Erteilen tippen."));
            if (!asked) requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
            asked = true;
            return;
        }
        if (!usb.hasPermission(d)) {
            view.setMessage(L.s("Allow USB access", "USB-Zugriff erlauben"), L.s("Tap to ask again.", "Zum erneuten Anfragen tippen."));
            if (!asked) {
                Intent i = new Intent(ACTION_PERMISSION).setPackage(getPackageName());
                usb.requestPermission(d, PendingIntent.getBroadcast(this, 0, i,
                        Build.VERSION.SDK_INT >= 31 ? FLAG_MUTABLE : 0));
            }
            asked = true;
            return;
        }
        log(AndroidUsbPort.describe(d));
        latest.set(null);
        session = new CameraSession(new CameraSession.Opener() {
            @Override public UsbPort open() throws IOException { return new AndroidUsbPort(usb, d); }
        }, this, lastSession);
        lastSession = session;
        session.start();
    }

    private CameraSession lastSession;

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) {
            asked = false;                              // the USB prompt still follows
            connect();
        }
    }

    private void disconnect() {
        stopVideo();
        if (session != null) session.shutdown();
        session = null;
        streaming = false;
        updateButtons();
    }

    private void noCamera() {
        info = L.s("No camera connected", "Keine Kamera verbunden");
        view.setMessage(L.s("No camera", "Keine Kamera"), L.s("Plug the P3 into the USB-C port.\n", "P3 an den USB-C-Anschluss stecken.\n")
                + L.s("Some phones need OTG to be enabled\nin their settings.", "Bei manchen Handys muss OTG in den\nEinstellungen eingeschaltet sein."));
    }

    @Override public void onMessageTapped() {
        asked = false;
        connect();
    }

    // ---- Session callbacks (camera thread) -------------------------

    @Override public void onStatus(final CameraSession s, final String text) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (s == session) view.setMessage(text, null);
            }
        });
    }

    @Override public void onStreaming(final CameraSession s, final String i) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (s != session) return;
                info = i;
                streaming = true;
                // The camera keeps its range across app restarts, so set it explicitly.
                s.send(settings.lowGain ? Protocol.GAIN_LOW : Protocol.GAIN_HIGH);
                if (settings.autoShutter) s.ensureAutoShutter();
                else s.setAutoShutter(false);
                view.hold(500);
                view.resetRange();
                if (settings.maxHold) view.restartHold();
                view.setMessage(null, null);
                updateButtons();
            }
        });
    }

    @Override public void onFrame(final CameraSession s, Frame f) {
        // Only the newest frame counts; a pending one is replaced instead of queued.
        if (latest.getAndSet(f) == null) {
            ui.post(new Runnable() {
                @Override public void run() {
                    Frame g = latest.getAndSet(null);
                    if (g != null && s == session) view.setFrame(g);
                }
            });
        }
    }

    @Override public void onAutoShutter(final CameraSession s, final boolean on, final int result) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (s != session) return;
                if (result == CameraSession.REJECTED) {
                    settings.autoShutter = true;
                    panel.close();
                    settingsChanged();
                    toast(L.s("Camera does not support this", "Kamera unterstützt das nicht"));
                } else if (result == CameraSession.UNCLEAR) {
                    toast(L.s("Sent, but not confirmed by the camera", "Gesendet, aber von der Kamera nicht bestätigt"));
                } else {
                    toast(on ? L.s("Auto calibration on", "Auto-Abgleich an") : L.s("Auto calibration off", "Auto-Abgleich aus"));
                }
            }
        });
    }

    @Override public void onEnded(final CameraSession s, final String error) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (s != session) return;
                disconnect();
                if (findCamera() == null) noCamera();
                else view.setMessage(error == null ? L.s("Disconnected", "Getrennt") : error, L.s("Tap to reconnect.", "Zum Neuverbinden tippen."));
            }
        });
    }

    @Override public void log(String line) {
        synchronized (log) {
            log.add(new SimpleDateFormat("HH:mm:ss.SSS ", Locale.getDefault()).format(new Date()) + line);
            while (log.size() > 200) log.removeFirst();
        }
    }

    // ---- Controls ---------------------------------------------------------

    private void setFrozen(boolean on) {
        view.setFrozen(on);
        updateButtons();
    }

    private void updateButtons() {
        boolean has = view.hasFrame();
        freeze.setOn(view.isFrozen());
        freeze.setLabel(view.isFrozen() ? L.s("Resume", "Weiter") : L.s("Hold", "Halten"));
        freeze.setEnabled(streaming || has);
        shutter.setEnabled(streaming);
        photo.setEnabled(streaming || has);
        gallery.setEnabled(video == null);
        photo.setOn(video != null);
        photo.setLabel(video != null ? L.s("Stop", "Stopp") : photoLabel());
        if (streaming) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void settingsChanged() {
        palette.setPalette(settings.palette);
        List<String> w = new ArrayList<String>();
        if (settings.lowGain) w.add(L.s("550 °C range: estimated values", "550-°C-Bereich: Werte geschätzt"));
        if (!settings.autoShutter) w.add(L.s("Auto calibration off", "Auto-Abgleich aus"));
        view.setWarnings(w.toArray(new String[w.size()]));
        view.refresh(false);
    }

    private boolean reviewing() { return reviewed != null; }

    /** The view the palette, options and range controls act on. */
    private ThermalView active() { return reviewing() ? review : view; }

    private void changed() {
        if (!reviewing()) {
            settingsChanged();
            return;
        }
        reviewPalette.setPalette(review.settings.palette);
        review.refresh(false);
    }

    private void setMaxHold(boolean on) {
        view.setMaxHold(on);
        toast(on ? L.s("Max hold on, keep the camera still", "Max-Hold an, Kamera ruhig halten") : L.s("Max hold off", "Max-Hold aus"));
    }

    void setLowGain(boolean low) {
        if (session == null || !streaming) {
            toast(L.s("Connect the camera first", "Erst Kamera verbinden"));
            return;
        }
        settings.lowGain = low;
        session.send(low ? Protocol.GAIN_LOW : Protocol.GAIN_HIGH);
        session.send(Protocol.SHUTTER);
        view.hold(1500);                                // transitional frames fit neither range
        view.resetRange();
        settingsChanged();
    }

    // ---- Panels ----------------------------------------------------

    private final Runnable saveOnClose = new Runnable() {
        @Override public void run() { save(); }
    };

    private void openPalettes() {
        final Settings s = active().settings;
        panel.open(L.s("Colour palette", "Farbpalette"), 0.6f, saveOnClose).palettes(new int[]{s.palette}, new PanelView.Pick() {
            @Override public void set(int i) {
                s.palette = i;
                if (s.source == Settings.IR) s.source = Settings.THERMAL;
                changed();
            }
        });
    }

    @Override public void onRangeModeTapped() {
        active().setManual(!active().settings.manual);
    }

    @Override public void onRangeValueTapped(final boolean high) {
        final ThermalView v = active();
        v.setManual(true);
        final boolean f = v.settings.fahrenheit;
        float now = high ? v.settings.fixedHi : v.settings.fixedLo;
        keypad(high ? L.s("Upper limit", "Obere Grenze") : L.s("Lower limit", "Untere Grenze"), f ? now * 1.8f + 32 : now, "%.1f", f ? "°F" : "°C",
                saveOnClose, new PanelView.Value() {
                    @Override public void set(float t) { v.setLimit(high, f ? (t - 32) / 1.8f : t); }
                });
    }

    private void keypad(String title, float value, String format, String unit, Runnable after, PanelView.Value ok) {
        String s = String.format(Locale.getDefault(), format, value).replace('-', '−');
        panel.open(title, 0.8f, after).keypad(s, unit, ok);
    }

    /** Slider whose value can also be typed in; returns to the options afterwards. */
    private void slider(final String label, final float value, final float min, final float max, float step,
                        final String format, final String unit, final PanelView.Value target) {
        final PanelView.Value apply = new PanelView.Value() {
            @Override public void set(float v) {
                target.set(Math.max(min, Math.min(max, v)));
                changed();
            }
        };
        final float[] current = {value};
        panel.slider(label, value, min, max, step, format + (unit.isEmpty() ? "" : " " + unit), new PanelView.Value() {
            @Override public void set(float v) {
                current[0] = v;
                apply.set(v);
            }
        }, new Runnable() {
            @Override public void run() {
                final float at = panel.scrollPosition();
                keypad(label, current[0], format, unit, new Runnable() {
                    @Override public void run() {
                        if (reviewing()) openReviewOptions(at);
                        else openOptions(at);
                    }
                }, apply);
            }
        });
    }

    private void evaluationSliders(final Settings s) {
        slider(L.s("Minimum span in auto", "Mindestspanne bei Auto"), s.minSpan, 0, 30, 0.5f, "%.1f", "K", new PanelView.Value() {
            @Override public void set(float v) { s.minSpan = v; }
        });
        slider(L.s("Emissivity", "Emissionsgrad"), s.emissivity, 0.10f, 1.00f, 0.01f, "%.2f", "", new PanelView.Value() {
            @Override public void set(float v) { s.emissivity = v; }
        });
        slider(L.s("Reflected temperature", "Reflektierte Temperatur"), s.reflected, -40, 150, 1, "%.1f", "°C", new PanelView.Value() {
            @Override public void set(float v) { s.reflected = v; }
        });
    }

    private void openOptions(float scroll) {
        final Settings s = settings;
        panel.open(L.s("Options", "Optionen"), 0.6f, saveOnClose);
        evaluationSliders(s);
        panel.choice(L.s("Noise filter", "Rauschfilter"), new String[]{L.s("Off", "Aus"), "Normal", L.s("Strong", "Stark")}, new int[]{s.noiseFilter}, new PanelView.Pick() {
            @Override public void set(int i) {
                s.noiseFilter = i;
                settingsChanged();
            }
        });
        panel.toggle(L.s("Max hold", "Max-Hold"), s.maxHold, new PanelView.Toggle() {
            @Override public void set(boolean on) { setMaxHold(on); }
        });
        panel.toggle(L.s("Automatic calibration (shutter)", "Automatischer Abgleich (Shutter)"), s.autoShutter, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.autoShutter = on;
                if (session != null && streaming) session.setAutoShutter(on);
                settingsChanged();
            }
        });
        panel.choice(L.s("View", "Ansicht"), new String[]{L.s("Thermal", "Wärme"), L.s("Thermal + IR", "Wärme + IR"), L.s("IR only", "Nur IR")}, new int[]{s.source}, new PanelView.Pick() {
            @Override public void set(int i) {
                s.source = i;
                settingsChanged();
            }
        });
        panel.toggle(L.s("Max, min and centre in image", "Max, Min und Mitte im Bild"), s.markers, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.markers = on;
                settingsChanged();
            }
        });
        panel.toggle(L.s("Smooth auto range", "Auto-Bereich zeitlich glätten"), s.smooth, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.smooth = on;
                view.resetRange();
                settingsChanged();
            }
        });
        panel.toggle(L.s("Smooth image", "Bild glätten"), s.interpolate, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.interpolate = on;
                settingsChanged();
            }
        });
        panel.toggle(L.s("Save CSV with photo", "CSV zum Foto speichern"), s.csv, new PanelView.Toggle() {
            @Override public void set(boolean on) { s.csv = on; }
        });
        panel.toggle("Fahrenheit", s.fahrenheit, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.fahrenheit = on;
                settingsChanged();
            }
        });
        panel.choice(L.s("Camera mounting angle", "Einbaulage der Kamera"), new String[]{"0°", "90°", "180°", "270°"}, new int[]{s.rotation / 90},
                new PanelView.Pick() {
                    @Override public void set(int i) {
                        s.rotation = i * 90;
                        view.resetZoom();
                        settingsChanged();
                    }
                });
        final int[] gain = {settings.lowGain ? 1 : 0};
        panel.choice(L.s("Measuring range", "Messbereich"), new String[]{L.s("up to 150 °C", "bis 150 °C"), L.s("up to 550 °C (estimated)", "bis 550 °C (geschätzt)")}, gain, new PanelView.Pick() {
            @Override public void set(int i) {
                setLowGain(i == 1);
                gain[0] = settings.lowGain ? 1 : 0;
            }
        });
        panel.buttons(new String[]{L.s("Clear measurements", "Messungen löschen"), L.s("Diagnostics", "Diagnose")}, new PanelView.Pick() {
            @Override public void set(int i) {
                if (i == 1) {
                    showDiagnostics();
                    return;
                }
                view.clearMeasurements();
                panel.close();
            }
        });
        panel.scrollTo(scroll);
    }

    private static String photoLabel() { return L.s("Photo/Video", "Foto/Video"); }

    private static String fileName() {
        return "thermal_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
    }

    // ---- Video -------------------------------------------------------------

    private void startVideo() {
        if (!streaming || !view.hasFrame()) {
            toast(L.s("Connect the camera first", "Erst Kamera verbinden"));
            return;
        }
        setFrozen(false);
        final String name = fileName();
        videoName = name;
        int[] size = view.prepareVideo();
        try {
            video = new VideoRecorder(new File(getCacheDir(), name + ".mp4"), size[0], size[1], new VideoRecorder.Callback() {
                @Override public void onFinished(File file, String error) { videoFinished(file, name, error); }
            });
            view.setSink(video);
        } catch (Exception e) {
            log("Video: " + e);
            toast(L.s("Video recording failed", "Videoaufnahme fehlgeschlagen"));
            stopVideo();
            return;
        }
        videoClock.run();
        updateButtons();
    }

    private final Runnable videoClock = new Runnable() {
        @Override public void run() {
            if (video == null) return;
            int s = video.seconds();
            view.setRecording(String.format(Locale.US, "REC %d:%02d", s / 60, s % 60));
            ui.postDelayed(this, 250);
        }
    };

    private void stopVideo() {
        if (video == null) return;
        final VideoRecorder v = video;
        video = null;
        view.setSink(null);
        view.setRecording(null);
        ui.removeCallbacks(videoClock);
        v.stop();
        ui.postDelayed(new Runnable() {
            @Override public void run() { v.release(); }
        }, 6000);                                        // after the writer has drained the encoder
        updateButtons();
    }

    /** Writer thread: move the finished file into the gallery. */
    private void videoFinished(final File file, final String name, String error) {
        if (error == null) {
            try {
                Exporter.video(getContentResolver(), name + ".mp4", file);
            } catch (Exception e) {
                error = e.toString();
            }
        }
        if (!file.delete()) log("Video: temporary file remains");
        if (error != null) log("Video: " + error);
        final String err = error;
        ui.post(new Runnable() {
            @Override public void run() {
                if (err != null && video != null && name.equals(videoName)) stopVideo();       // encoder failed while recording
                toast(err == null ? L.s("Video saved", "Video gespeichert")
                        : L.s("Video recording failed", "Videoaufnahme fehlgeschlagen"));
            }
        });
    }

    private void savePhoto() {
        final Capture c = view.capture();
        if (c == null) return;
        final Bitmap b = view.snapshot();
        final String csv = settings.csv ? view.csv() : null;
        final String name = fileName();
        inBackground(new Job() {
            @Override public String run() throws Exception {
                Exporter.png(getContentResolver(), name + ".png", Exporter.encode(b, c));
                if (csv != null) Exporter.csv(getContentResolver(), name + ".csv", csv);
                return csv == null ? L.s("Image saved", "Bild gespeichert") : L.s("Image and CSV saved", "Bild und CSV gespeichert");
            }
        }, null);
    }

    private interface Job {
        /** @return message to show, or null */
        String run() throws Exception;
    }

    /** Runs file work off the UI thread; after runs on the UI thread, only on success. */
    private void inBackground(final Job job, final Runnable after) {
        disk.execute(new Runnable() {
            @Override public void run() {
                String msg;
                boolean ok = false;
                try {
                    msg = job.run();
                    ok = true;
                } catch (Exception e) {
                    log("Storage: " + e);
                    msg = L.s("Failed: ", "Fehlgeschlagen: ") + e.getMessage();
                }
                final String m = msg;
                final boolean good = ok;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (good && after != null) after.run();
                        if (m != null) toast(m);
                    }
                });
            }
        });
    }

    // ---- Gallery -------------------------------------------------------------

    private void openGallery() {
        galleryView.setVisibility(View.VISIBLE);
        galleryView.setLoading();
        loadGallery();
    }

    private void loadGallery() {
        final AtomicReference<List<GalleryView.Item>> found = new AtomicReference<List<GalleryView.Item>>();
        inBackground(new Job() {
            @Override public String run() {
                found.set(Exporter.list(getContentResolver()));
                return null;
            }
        }, new Runnable() {
            @Override public void run() { galleryView.setItems(found.get()); }
        });
    }

    @Override public void onCloseGallery() {
        galleryView.setVisibility(View.GONE);
    }

    @Override public void onThumbNeeded(final GalleryView.Item item) {
        thumbs.execute(new Runnable() {
            @Override public void run() {
                try {
                    final Bitmap b = Exporter.thumb(getContentResolver(), (Uri) item.id);
                    ui.post(new Runnable() {
                        @Override public void run() { galleryView.setThumb(item, b); }
                    });
                } catch (Exception e) {
                    log("Thumbnail " + item.name + ": " + e);
                }
            }
        });
    }

    @Override public void onOpen(final GalleryView.Item item) {
        if (item.video) {
            openElsewhere(item, "video/mp4");
            return;
        }
        final AtomicReference<Capture> found = new AtomicReference<Capture>();
        final AtomicReference<byte[]> file = new AtomicReference<byte[]>();
        inBackground(new Job() {
            @Override public String run() throws Exception {
                file.set(Exporter.read(getContentResolver(), (Uri) item.id));
                found.set(Capture.fromPng(file.get()));
                return null;
            }
        }, new Runnable() {
            @Override public void run() {
                if (reviewing() || !galleryView.isOpen()) return;
                if (found.get() == null) {               // taken before raw data was stored
                    openElsewhere(item, "image/png");
                    return;
                }
                reviewed = item;
                reviewFile = file.get();
                review.settings.fahrenheit = settings.fahrenheit;
                review.settings.interpolate = settings.interpolate;
                review.load(found.get());
                List<String> w = new ArrayList<String>();
                if (found.get().maxHold) w.add("MAX HOLD");
                if (found.get().low) w.add(L.s("550 °C range: estimated values", "550-°C-Bereich: Werte geschätzt"));
                review.setWarnings(w.toArray(new String[w.size()]));
                reviewState = review.capture().encode();
                reviewPalette.setPalette(review.settings.palette);
                reviewPage.setVisibility(View.VISIBLE);
            }
        });
    }

    private void openElsewhere(GalleryView.Item item, String type) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType((Uri) item.id, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) {
            toast(L.s("No app can open this file", "Keine App kann diese Datei öffnen"));
        }
    }

    // ---- Evaluating a saved photo ----------------------------------------------

    private boolean reviewDirty() {
        return !Arrays.equals(reviewState, review.capture().encode());
    }

    private void leaveReview() {
        if (!reviewDirty()) {
            closeReview();
            return;
        }
        panel.open(L.s("Save changes?", "Änderungen speichern?"), 0.6f, null)
                .buttons(new String[]{L.s("Discard", "Verwerfen"), L.s("Save", "Speichern")}, new PanelView.Pick() {
                    @Override public void set(int i) {
                        panel.close();
                        if (i == 0) closeReview();
                        else saveReview(new Runnable() {
                            @Override public void run() { closeReview(); }
                        });
                    }
                });
    }

    private void closeReview() {
        reviewed = null;
        reviewFile = reviewState = null;
        reviewPage.setVisibility(View.GONE);
    }

    /** Rewrites the photo with the current evaluation. The raw data in it never changes. */
    private void saveReview(final Runnable after) {
        final GalleryView.Item item = reviewed;
        final Capture c = review.capture();
        final Bitmap b = review.snapshot();
        final byte[] original = reviewFile;
        final AtomicReference<byte[]> written = new AtomicReference<byte[]>();
        inBackground(new Job() {
            @Override public String run() throws Exception {
                written.set(Exporter.encode(b, c));
                Exporter.replace(getContentResolver(), (Uri) item.id, written.get(), original);
                return after == null ? L.s("Saved", "Gespeichert") : null;
            }
        }, new Runnable() {
            @Override public void run() {
                galleryView.refreshThumb(item.id);
                if (item == reviewed) {
                    reviewFile = written.get();
                    reviewState = c.encode();
                }
                if (after != null) after.run();
            }
        });
    }

    private void shareReview() {
        final Uri u = (Uri) reviewed.id;
        Runnable share = new Runnable() {
            @Override public void run() {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null));
            }
        };
        if (reviewDirty()) saveReview(share);
        else share.run();
    }

    private void openReviewOptions(float scroll) {
        final Settings s = review.settings;
        panel.open(L.s("Evaluation", "Auswertung"), 0.6f, null);
        evaluationSliders(s);
        panel.choice(L.s("View", "Ansicht"), new String[]{L.s("Thermal", "Wärme"), L.s("Thermal + IR", "Wärme + IR"), L.s("IR only", "Nur IR")}, new int[]{s.source}, new PanelView.Pick() {
            @Override public void set(int i) {
                s.source = i;
                changed();
            }
        });
        panel.toggle(L.s("Max, min and centre in image", "Max, Min und Mitte im Bild"), s.markers, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.markers = on;
                changed();
            }
        });
        panel.toggle("Fahrenheit", s.fahrenheit, new PanelView.Toggle() {
            @Override public void set(boolean on) {
                s.fahrenheit = on;
                changed();
            }
        });
        panel.buttons(new String[]{L.s("Rotate image", "Bild drehen"), L.s("Save CSV", "CSV speichern")}, new PanelView.Pick() {
            @Override public void set(int i) {
                if (i == 0) {
                    review.turnPhoto();
                    return;
                }
                final String csv = review.csv(), name = reviewed.name.replace(".png", "") + ".csv";
                panel.close();
                inBackground(new Job() {
                    @Override public String run() throws Exception {
                        Exporter.csv(getContentResolver(), name, csv);
                        return L.s("CSV saved", "CSV gespeichert");
                    }
                }, null);
            }
        });
        panel.buttons(new String[]{L.s("Clear measurements", "Messungen löschen"), L.s("Delete photo", "Foto löschen")}, new PanelView.Pick() {
            @Override public void set(int i) {
                if (i == 1) {
                    confirmDelete();
                    return;
                }
                review.clearMeasurements();
                panel.close();
            }
        });
        panel.scrollTo(scroll);
    }

    private void confirmDelete() {
        final GalleryView.Item item = reviewed;
        panel.open(L.s("Delete this photo for good?", "Foto endgültig löschen?"), 0.6f, null)
                .buttons(new String[]{L.s("Cancel", "Abbrechen"), L.s("Delete", "Löschen")}, new PanelView.Pick() {
                    @Override public void set(int i) {
                        panel.close();
                        if (i == 0) return;
                        inBackground(new Job() {
                            @Override public String run() throws Exception {
                                if (getContentResolver().delete((Uri) item.id, null, null) < 1) {
                                    throw new IOException(L.s("not deleted", "nicht gelöscht"));
                                }
                                return L.s("Photo deleted", "Foto gelöscht");
                            }
                        }, new Runnable() {
                            @Override public void run() {
                                if (item == reviewed) closeReview();
                                loadGallery();
                            }
                        });
                    }
                });
    }

    void showDiagnostics() {
        final StringBuilder sb = new StringBuilder(info);
        if (lastSession != null) sb.append("\n").append(lastSession.counters());
        sb.append("\n").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append("\n");
        synchronized (log) {
            for (String l : log) sb.append("\n").append(l);
        }
        panel.open(L.s("Diagnostics", "Diagnose"), 0.8f, null).buttons(new String[]{L.s("Copy text", "Text kopieren")}, new PanelView.Pick() {
            @Override public void set(int i) {
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("Open Thermal Viewer", sb));
                panel.close();
                toast(L.s("Copied", "Kopiert"));
            }
        }).lines(sb.toString());
    }

    void toast(String s) {
        if (reviewing()) review.showToast(s);
        else if (galleryView.isOpen()) galleryView.showToast(s);
        else view.showToast(s);
    }

    // ---- Persisting settings -------------------------------------------

    private void load() {
        SharedPreferences p = getPreferences(MODE_PRIVATE);
        settings.palette = Math.min(p.getInt("palette2", 0), Palettes.COUNT - 1);
        settings.source = p.getInt("source", settings.source);
        settings.manual = p.getBoolean("manual", settings.manual);
        settings.smooth = p.getBoolean("smooth", settings.smooth);
        settings.minSpan = p.getFloat("minSpan", settings.minSpan);
        settings.fixedLo = p.getFloat("fixedLo", settings.fixedLo);
        settings.fixedHi = p.getFloat("fixedHi", settings.fixedHi);
        settings.emissivity = p.getFloat("emissivity", settings.emissivity);
        settings.reflected = p.getFloat("reflected", settings.reflected);
        settings.rotation = p.getInt("rotation", settings.rotation);
        settings.fahrenheit = p.getBoolean("fahrenheit", settings.fahrenheit);
        settings.interpolate = p.getBoolean("interpolate", settings.interpolate);
        settings.markers = p.getBoolean("markers", settings.markers);
        settings.noiseFilter = p.getInt("noiseFilter", settings.noiseFilter);
        settings.csv = p.getBoolean("csv", settings.csv);
    }

    private void save() {
        getPreferences(MODE_PRIVATE).edit()
                .putInt("palette2", settings.palette).putInt("source", settings.source)
                .putBoolean("manual", settings.manual).putBoolean("smooth", settings.smooth)
                .putFloat("minSpan", settings.minSpan)
                .putFloat("fixedLo", settings.fixedLo).putFloat("fixedHi", settings.fixedHi)
                .putFloat("emissivity", settings.emissivity).putFloat("reflected", settings.reflected)
                .putInt("rotation", settings.rotation).putBoolean("fahrenheit", settings.fahrenheit)
                .putBoolean("interpolate", settings.interpolate).putBoolean("markers", settings.markers)
                .putBoolean("csv", settings.csv).putInt("noiseFilter", settings.noiseFilter).apply();
    }
}
