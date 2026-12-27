package io.github.uelko.openthermalviewer;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.MediaStore;
import android.util.Size;

import io.github.uelko.openthermalviewer.core.Capture;
import io.github.uelko.openthermalviewer.core.L;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Saves through MediaStore (no storage permission needed from Android 10 on). */
final class Exporter {
    private Exporter() {}

    private static final String PHOTOS = "Pictures/OpenThermalViewer", VIDEOS = "Movies/OpenThermalViewer";

    /** The annotated picture with the raw data embedded. */
    static byte[] encode(Bitmap b, Capture c) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
        if (!b.compress(Bitmap.CompressFormat.PNG, 100, o)) throw new IOException(L.s("PNG failed", "PNG fehlgeschlagen"));
        return c.intoPng(o.toByteArray());
    }

    static void png(ContentResolver r, String name, byte[] png) throws IOException {
        Uri u = create(r, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "image/png", PHOTOS);
        boolean done = false;
        try {
            write(r, u, "w", png);
            done = true;
        } finally {
            if (!done) r.delete(u, null, null);
        }
    }

    /** Replaces a photo in place; puts the original back if writing fails. */
    static void replace(ContentResolver r, Uri u, byte[] png, byte[] original) throws IOException {
        try {
            write(r, u, "wt", png);
            if (!Arrays.equals(read(r, u), png)) throw new IOException(L.s("Verification failed", "Prüfung fehlgeschlagen"));
        } catch (IOException | RuntimeException e) {
            write(r, u, "wt", original);
            throw e;
        }
    }

    private static void write(ContentResolver r, Uri u, String mode, byte[] data) throws IOException {
        OutputStream o = r.openOutputStream(u, mode);
        if (o == null) throw new IOException(L.s("Could not open the file", "Datei konnte nicht geöffnet werden"));
        try {
            o.write(data);
        } finally {
            o.close();
        }
    }

    static byte[] read(ContentResolver r, Uri u) throws IOException {
        InputStream in = r.openInputStream(u);
        if (in == null) throw new IOException(L.s("Could not open the file", "Datei konnte nicht geöffnet werden"));
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } finally {
            in.close();
        }
    }

    /** Photos and videos of this app, newest first. */
    static List<GalleryView.Item> list(ContentResolver r) {
        final Map<GalleryView.Item, Long> age = new HashMap<GalleryView.Item, Long>();
        query(r, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, PHOTOS, false, age);
        query(r, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, VIDEOS, true, age);
        List<GalleryView.Item> items = new ArrayList<GalleryView.Item>(age.keySet());
        Collections.sort(items, new Comparator<GalleryView.Item>() {
            @Override public int compare(GalleryView.Item a, GalleryView.Item b) { return age.get(b).compareTo(age.get(a)); }
        });
        return items;
    }

    private static void query(ContentResolver r, Uri base, String dir, boolean video, Map<GalleryView.Item, Long> out) {
        Cursor c = r.query(base, new String[]{"_id", "_display_name", "date_added"}, "relative_path LIKE ?",
                new String[]{dir + "%"}, null);
        if (c == null) return;
        try {
            DateFormat f = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
            while (c.moveToNext()) {
                long added = c.getLong(2);
                out.put(new GalleryView.Item(ContentUris.withAppendedId(base, c.getLong(0)), c.getString(1),
                        f.format(new Date(added * 1000)), video), added);
            }
        } finally {
            c.close();
        }
    }

    /** loadThumbnail exists from API 29 on but is missing in the old SDK. */
    static Bitmap thumb(ContentResolver r, Uri u) throws Exception {
        return (Bitmap) ContentResolver.class.getMethod("loadThumbnail", Uri.class, Size.class, CancellationSignal.class)
                .invoke(r, u, new Size(320, 320), null);
    }

    static void csv(ContentResolver r, String name, String text) throws IOException {
        Uri u = create(r, Uri.parse("content://media/external/downloads"), name, "text/csv", "Download/OpenThermalViewer");
        OutputStream o = open(r, u);
        try {
            o.write(text.getBytes("UTF-8"));
        } finally {
            o.close();
        }
    }

    /** Copies a finished recording into the gallery. */
    static void video(ContentResolver r, String name, File file) throws IOException {
        Uri u = create(r, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, "video/mp4", VIDEOS);
        boolean done = false;
        try {
            InputStream in = new FileInputStream(file);
            try {
                OutputStream o = open(r, u);
                try {
                    byte[] b = new byte[1 << 16];
                    for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                } finally {
                    o.close();
                }
            } finally {
                in.close();
            }
            done = true;
        } finally {
            if (!done) r.delete(u, null, null);
        }
    }

    private static Uri create(ContentResolver r, Uri base, String name, String mime, String dir) throws IOException {
        ContentValues v = new ContentValues();
        v.put("_display_name", name);
        v.put("mime_type", mime);
        v.put("relative_path", dir);
        Uri u = r.insert(base, v);
        if (u == null) throw new IOException(L.s("Could not create the file", "Datei konnte nicht angelegt werden"));
        return u;
    }

    private static OutputStream open(ContentResolver r, Uri u) throws IOException {
        OutputStream o = r.openOutputStream(u);
        if (o == null) throw new IOException(L.s("Could not open the file", "Datei konnte nicht geöffnet werden"));
        return o;
    }
}
