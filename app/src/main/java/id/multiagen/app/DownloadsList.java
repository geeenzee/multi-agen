package id.multiagen.app;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Multi Agen v1.0.6 — daftar Unduhan (dipangkas dari DownloadsList
 * AI G v1.6.6–v1.6.8).
 *
 * Hanya folder Download / "Multi Agen" yang didaftar — bukan seluruh
 * folder Download. API 29+: query MediaStore.Downloads berdasarkan
 * RELATIVE_PATH (di sanalah tulisan DownloadManager + blob bridge
 * mendarat). Di bawah API 29: list file di folder publik langsung.
 *
 * Buka file: URI konten (MediaStore di API 29+, FileProvider di
 * bawahnya) + MIME type — APK dibuka installer sistem, file lain
 * dibuka aplikasi yang cocok. Hapus file: ContentResolver.delete
 * (API 29+) atau File.delete (di bawahnya).
 */
public final class DownloadsList {

    private DownloadsList() {}

    /** Satu file unduhan, seperti yang tampil di daftar. */
    public static final class Item {
        public final String name;
        public final long sizeBytes;
        public final long dateMillis;
        public final String mimeType;
        /** Content URI yang bisa dibuka sistem (MediaStore / FileProvider). */
        public final Uri uri;
        /** File mentah (hanya di bawah API 29, untuk hapus langsung). */
        public final File file;

        Item(String name, long sizeBytes, long dateMillis,
             String mimeType, Uri uri, File file) {
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.dateMillis = dateMillis;
            this.mimeType = mimeType;
            this.uri = uri;
            this.file = file;
        }

        public boolean isApk() {
            String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
            return n.endsWith(".apk")
                    || "application/vnd.android.package-archive".equals(mimeType);
        }
    }

    /** Daftar terbaru dulu. Tidak pernah null. */
    public static List<Item> list(Context context) {
        List<Item> out = new ArrayList<>();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                listViaMediaStore(context, out);
            } else {
                listViaDirectory(out);
            }
        } catch (Exception ignored) {
        }
        Collections.sort(out, (a, b) -> Long.compare(b.dateMillis, a.dateMillis));
        return out;
    }

    private static void listViaMediaStore(Context context, List<Item> out) {
        String[] projection = {
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_MODIFIED,
                MediaStore.Downloads.MIME_TYPE,
        };
        // DownloadManager + blob bridge menulis dengan RELATIVE_PATH
        // "Download/Multi Agen/" (dengan trailing slash).
        String selection = MediaStore.Downloads.RELATIVE_PATH + " = ?";
        String[] args = {Environment.DIRECTORY_DOWNLOADS + "/"
                + DownloadHelper.DOWNLOAD_SUBDIR + "/"};
        Cursor c = null;
        try {
            c = context.getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection, selection, args,
                    MediaStore.Downloads.DATE_MODIFIED + " DESC");
            if (c == null) return;
            int idCol = c.getColumnIndexOrThrow(MediaStore.Downloads._ID);
            int nameCol = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME);
            int sizeCol = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE);
            int dateCol = c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED);
            int mimeCol = c.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE);
            while (c.moveToNext()) {
                long id = c.getLong(idCol);
                String name = c.getString(nameCol);
                if (name == null || name.isEmpty()) continue;
                long size = c.isNull(sizeCol) ? 0 : c.getLong(sizeCol);
                long date = c.isNull(dateCol) ? 0 : c.getLong(dateCol) * 1000L;
                String mime = c.getString(mimeCol);
                Uri uri = Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
                out.add(new Item(name, size, date, mime, uri, null));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static void listViaDirectory(List<Item> out) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), DownloadHelper.DOWNLOAD_SUBDIR);
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.isFile()) continue;
            out.add(new Item(f.getName(), f.length(), f.lastModified(),
                    mimeForName(f.getName()), null, f));
        }
    }

    /** Buka file dengan aplikasi sistem yang cocok (installer untuk APK). */
    public static void openFile(final Activity activity, final Item item) {
        try {
            Uri uri = item.uri;
            if (uri == null && item.file != null) {
                uri = FileProvider.getUriForFile(activity,
                        activity.getPackageName() + ".fileprovider", item.file);
            }
            if (uri == null) {
                Toast.makeText(activity, "File tidak bisa dibuka.",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            String mime = item.mimeType;
            if (mime == null || mime.isEmpty() || "*/*".equals(mime)) {
                mime = mimeForName(item.name);
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (item.isApk()) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "Tidak ada aplikasi untuk membuka file ini.",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Hapus file unduhan ini. Mengembalikan true kalau berhasil. */
    public static boolean deleteFile(Context context, Item item) {
        try {
            if (item.uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver cr = context.getContentResolver();
                return cr.delete(item.uri, null, null) > 0;
            }
            if (item.file != null) {
                //noinspection ResultOfMethodCallIgnored
                return item.file.delete();
            }
            if (item.uri != null) {
                return context.getContentResolver().delete(item.uri, null, null) > 0;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static String mimeForName(String name) {
        if (name == null) return "*/*";
        int dot = name.lastIndexOf('.');
        if (dot < 0) return "*/*";
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if ("apk".equals(ext)) return "application/vnd.android.package-archive";
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mime != null ? mime : "*/*";
    }

    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    public static String formatDate(long millis) {
        if (millis <= 0) return "";
        try {
            return new SimpleDateFormat("d MMM yyyy HH:mm", new Locale("id", "ID"))
                    .format(new Date(millis));
        } catch (Exception e) {
            return "";
        }
    }
}
