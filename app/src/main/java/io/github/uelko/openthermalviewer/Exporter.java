package io.github.uelko.openthermalviewer;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.MediaStore;

import io.github.uelko.openthermalviewer.core.L;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Saves through MediaStore (no storage permission needed from Android 10 on). */
final class Exporter {
    private Exporter() {}

    static void png(ContentResolver r, String name, Bitmap b) throws IOException {
        Uri u = create(r, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "image/png", "Pictures/OpenThermalViewer");
        OutputStream o = open(r, u);
        try {
            if (!b.compress(Bitmap.CompressFormat.PNG, 100, o)) throw new IOException(L.s("PNG failed", "PNG fehlgeschlagen"));
        } finally {
            o.close();
        }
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
        Uri u = create(r, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, "video/mp4", "Movies/OpenThermalViewer");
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
