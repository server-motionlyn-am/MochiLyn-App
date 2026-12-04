package mochilynapp.com;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Locale;

/** Menyimpan hasil unduhan ke Storage/MochiLynD (atau Download/MochiLynD kalau izin semua file belum diberikan). */
final class FileSaver {
    static final String FOLDER = "MochiLynD";

    static final class Target {
        final OutputStream out;
        final String label;
        final File file;
        final Uri uri;
        final String mime;

        Target(OutputStream out, String label, File file, Uri uri, String mime) {
            this.out = out;
            this.label = label;
            this.file = file;
            this.uri = uri;
            this.mime = mime;
        }
    }

    private FileSaver() {}

    static boolean hasDirectAccess(Context c) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    static Target open(Context c, String rawName, String mimeIn) throws IOException {
        String mime = (mimeIn == null || mimeIn.isEmpty()) ? "application/octet-stream" : mimeIn;
        String name = cleanName(rawName, mime);

        // 1) Langsung ke Storage/MochiLynD
        if (hasDirectAccess(c)) {
            try {
                File dir = new File(Environment.getExternalStorageDirectory(), FOLDER);
                if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                    throw new IOException("Tidak bisa membuat folder " + FOLDER);
                }
                File f = unique(dir, name);
                return new Target(new FileOutputStream(f), "Storage/" + FOLDER + "/" + f.getName(), f, null, mime);
            } catch (IOException | SecurityException e) {
                // lanjut ke cadangan
            }
        }

        // 2) Cadangan Android 10+: Download/MochiLynD lewat MediaStore (tanpa izin tambahan)
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = c.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("Gagal membuat file di Download");
            OutputStream out = cr.openOutputStream(uri);
            if (out == null) throw new IOException("Gagal membuka file di Download");
            return new Target(out, "Download/" + FOLDER + "/" + name, null, uri, mime);
        }

        // 3) Cadangan terakhir (Android 9 ke bawah tanpa izin): folder milik aplikasi
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        File dir = new File(base, FOLDER);
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) throw new IOException("Tidak bisa membuat folder");
        File f = unique(dir, name);
        return new Target(new FileOutputStream(f), f.getAbsolutePath(), f, null, mime);
    }

    static void finish(Context c, Target t) throws IOException {
        t.out.flush();
        t.out.close();
        if (t.file != null) {
            MediaScannerConnection.scanFile(c, new String[]{t.file.getAbsolutePath()}, new String[]{t.mime}, null);
        } else if (t.uri != null && Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            c.getContentResolver().update(t.uri, v, null, null);
        }
    }

    static void discard(Context c, Target t) {
        try {
            t.out.close();
        } catch (IOException ignored) {
        }
        if (t.file != null) {
            //noinspection ResultOfMethodCallIgnored
            t.file.delete();
        } else if (t.uri != null) {
            try {
                c.getContentResolver().delete(t.uri, null, null);
            } catch (Exception ignored) {
            }
        }
    }

    static String cleanName(String raw, String mime) {
        String n = raw == null ? "" : raw.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (n.isEmpty()) n = "MochiLyn-" + System.currentTimeMillis();

        int dot = n.lastIndexOf('.');
        String ext = (dot > 0 && n.length() - dot <= 8) ? n.substring(dot) : "";
        String base = dot > 0 && !ext.isEmpty() ? n.substring(0, dot) : n;
        if (base.length() > 100) base = base.substring(0, 100);

        if (ext.isEmpty()) {
            String e = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.toLowerCase(Locale.ROOT));
            if (e != null && !e.isEmpty()) ext = "." + e;
        }
        return base + ext;
    }

    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }
}
