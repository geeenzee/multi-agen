package id.multiagen.app;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.WebView;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Multi Agen v1.0.6 — download dari WebView (BARU).
 *
 * Dipangkas dari DownloadHelper AI G (v1.6.1–v1.7.7), hanya yang
 * dipakai Multi Agen:
 *
 * - Link https/http: DownloadManager ke folder publik
 *   Download / "Multi Agen", cookie + User-Agent WebView ikut
 *   diteruskan supaya download yang butuh login tetap jalan.
 *   Notifikasi sistem + toast hasil (sukses/gagal).
 * - Link blob: (lampiran chat Muse, mis. foto/video/file yang
 *   diunduh dari tombol download): DownloadManager TIDAK BISA
 *   menangani blob: URI sama sekali. Jadi blob dibaca lewat JS
 *   di halaman itu sendiri (fetch → FileReader → base64, per
 *   chunk) lalu ditulis app ke Download / "Multi Agen" lewat
 *   MediaStore (API 29+) atau file langsung (di bawah API 29).
 *   Batasan jujur: kalau halaman sudah me-revoke blob-nya sebelum
 *   dibaca, download gagal — ketuk lagi tombol download-nya.
 *
 * YANG SENGAJA TIDAK ADA (permintaan user 2026-12-09 03:15 WIB):
 * video TETAP diputar di dalam web — TIDAK ADA jalur "buka video
 * di pemutar" (openAfter / ACTION_VIEW) di file ini. Mengetuk
 * video di chat Muse memutarnya in-page seperti biasa; yang
 * masuk ke sini HANYALAH ketukan tombol download yang disengaja.
 */
public final class DownloadHelper {

    private static final String TAG = "MultiAgen Download";

    /** Subfolder publik tempat semua download Multi Agen disimpan. */
    public static final String DOWNLOAD_SUBDIR = "Multi Agen";

    /** Ukuran satu chunk base64 dari JS bridge (sama seperti AI G). */
    private static final int BLOB_CHUNK_CHARS = 512 * 1024;

    /** Kalau satu blob tidak selesai dalam waktu ini, anggap macet. */
    private static final long BLOB_TIMEOUT_MS = 90_000L;

    private DownloadHelper() {}

    /** Pasang DownloadListener ke sebuah WebView. Panggil sekali per WebView. */
    public static void attach(final Context context, final WebView webView) {
        webView.addJavascriptInterface(new BlobBridge(context), "MultiAgenBlob");
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (url != null && url.startsWith("blob:")) {
                startBlobDownload(context, webView, url, contentDisposition, mimeType);
                return;
            }
            try {
                String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                if (fileName == null || fileName.isEmpty()) fileName = "download";
                fileName = sanitizeFileName(fileName, mimeType);

                DownloadManager.Request request =
                        new DownloadManager.Request(Uri.parse(url));
                request.setTitle(fileName);
                request.setDescription("Multi Agen — mengunduh...");
                request.setMimeType(mimeType);
                request.setAllowedNetworkTypes(
                        DownloadManager.Request.NETWORK_WIFI
                                | DownloadManager.Request.NETWORK_MOBILE);
                request.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.allowScanningByMediaScanner();
                // Teruskan sesi login WebView supaya download yang
                // butuh login tetap jalan.
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null && !cookie.isEmpty()) {
                    request.addRequestHeader("Cookie", cookie);
                }
                if (userAgent != null && !userAgent.isEmpty()) {
                    request.addRequestHeader("User-Agent", userAgent);
                }
                request.setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS, DOWNLOAD_SUBDIR + "/" + fileName);

                DownloadManager dm = (DownloadManager)
                        context.getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) {
                    Toast.makeText(context, "Download tidak tersedia di HP ini.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                final long downloadId = dm.enqueue(request);
                Toast.makeText(context,
                        "Mengunduh " + fileName + " ke Download/Multi Agen",
                        Toast.LENGTH_LONG).show();
                watchDownloadCompletion(context, dm, downloadId, fileName);
            } catch (Exception e) {
                Toast.makeText(context,
                        "Download gagal dimulai: " + e.getMessage(),
                        Toast.LENGTH_LONG).show();
            }
        });
    }

    // ------------------------------------------------------------------
    // DownloadManager: pantau hasil (sukses/gagal) lewat broadcast.
    // ------------------------------------------------------------------

    private static void watchDownloadCompletion(final Context context,
                                                final DownloadManager dm,
                                                final long downloadId,
                                                final String fileName) {
        final Context appCtx = context.getApplicationContext();
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id != downloadId) return;
                try { appCtx.unregisterReceiver(this); } catch (Exception ignored) {}
                Cursor c = null;
                try {
                    c = dm.query(new DownloadManager.Query().setFilterById(downloadId));
                    if (c != null && c.moveToFirst()) {
                        int status = c.getInt(c.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_STATUS));
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            Toast.makeText(appCtx,
                                    "Selesai: " + fileName + " (Download/Multi Agen)",
                                    Toast.LENGTH_LONG).show();
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            int reason = c.getInt(c.getColumnIndexOrThrow(
                                    DownloadManager.COLUMN_REASON));
                            Toast.makeText(appCtx,
                                    "Download gagal: " + fileName + " ("
                                            + downloadFailReason(reason) + ")",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.close();
                }
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(receiver,
                        new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                        Context.RECEIVER_NOT_EXPORTED);
            } else {
                appCtx.registerReceiver(receiver,
                        new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE));
            }
        } catch (Exception e) {
            Log.d(TAG, "watchDownloadCompletion gagal: " + e);
        }
    }

    private static String downloadFailReason(int reason) {
        switch (reason) {
            case DownloadManager.ERROR_INSUFFICIENT_SPACE: return "memori penuh";
            case DownloadManager.ERROR_HTTP_DATA_ERROR: return "data rusak";
            case DownloadManager.ERROR_UNHANDLED_HTTP_CODE: return "server menolak";
            case DownloadManager.ERROR_TOO_MANY_REDIRECTS: return "terlalu banyak redirect";
            case DownloadManager.ERROR_FILE_ERROR: return "gagal menulis file";
            case DownloadManager.ERROR_DEVICE_NOT_FOUND: return "penyimpanan tidak ada";
            case DownloadManager.ERROR_CANNOT_RESUME: return "tidak bisa dilanjutkan";
            default: return "alasan " + reason;
        }
    }

    // ------------------------------------------------------------------
    // Download blob: (fetch di halaman → base64 per chunk → tulis file).
    // ------------------------------------------------------------------

    private static void startBlobDownload(Context context, WebView webView,
                                          String blobUrl, String contentDisposition,
                                          String mimeType) {
        String fileName = URLUtil.guessFileName(blobUrl, contentDisposition, mimeType);
        if (fileName == null || fileName.isEmpty()) fileName = "download";
        fileName = sanitizeFileName(fileName, mimeType);
        runBlobReader(context, webView, blobUrl, fileName, mimeType);
    }

    private static void runBlobReader(Context context, WebView webView,
                                      String blobUrl, String fileName, String mimeType) {
        try {
            final String id = java.util.UUID.randomUUID().toString();
            // JSONObject.quote() = literal string JS yang aman.
            // Urutan baca: (1) cari nama asli file dari halaman
            // (<a download="nama-asli"> atau teks nama file di kartu
            // lampiran), (2) fetch(blobUrl) → blob → FileReader →
            // base64 per chunk ke bridge. Kalau fetch gagal (blob
            // sudah di-revoke halaman), bridge error() memberi tahu
            // user untuk mengetuk lagi tombol download-nya.
            String js = "(function(){"
                    + "var id=" + JSONObject.quote(id) + ";"
                    + "var blobUrl=" + JSONObject.quote(blobUrl) + ";"
                    + "var fileName=" + JSONObject.quote(fileName) + ";"
                    + "var mime=" + JSONObject.quote(mimeType == null ? "" : mimeType) + ";"
                    + "function findRealName(){"
                    + "try{var as=document.querySelectorAll('a[download]');"
                    + "for(var i=0;i<as.length;i++){"
                    + "if(as[i].href===blobUrl&&as[i].getAttribute('download'))"
                    + "return as[i].getAttribute('download');}}catch(e){}"
                    + "try{var re=/[\\w\\-.]+\\.(apk|pdf|jpe?g|png|webp|gif|mp4|mov|zip|docx?|xlsx?|pptx?|txt|mp3|glb)\\b/gi;"
                    + "var dlg=document.querySelector('[role=\"dialog\"]');"
                    + "var txt=((dlg||document.body).innerText||'');"
                    + "var m=txt.match(re);"
                    + "if(m&&m.length)return m[m.length-1].trim();}catch(e){}"
                    + "try{var as2=document.querySelectorAll('a[download]');"
                    + "for(var j=as2.length-1;j>=0;j--){"
                    + "var d=as2[j].getAttribute('download')||'';"
                    + "if(/\\.(apk|pdf|jpe?g|png|webp|gif|mp4|mov|zip|docx?|xlsx?|pptx?|txt|mp3|glb)$/i.test(d))return d;}}catch(e){}"
                    + "return null;}"
                    + "try{var rn=findRealName();if(rn)fileName=rn;}catch(e){}"
                    + "try{window.MultiAgenBlob.started(id,blobUrl,fileName,mime);}catch(e){}"
                    + "function readBlob(blob){"
                    + "var reader=new FileReader();"
                    + "reader.onload=function(){"
                    + "var b64=String(reader.result).split(',')[1]||'';"
                    + "var CH=" + BLOB_CHUNK_CHARS + ";"
                    + "var total=Math.ceil(b64.length/CH);"
                    + "var mt=(blob&&blob.type)?blob.type:mime;"
                    + "window.MultiAgenBlob.start(id,fileName,mt,total);"
                    + "for(var i=0;i<total;i++){"
                    + "window.MultiAgenBlob.chunk(id,i,b64.substring(i*CH,(i+1)*CH));}"
                    + "window.MultiAgenBlob.finish(id);};"
                    + "reader.onerror=function(){"
                    + "window.MultiAgenBlob.error(id,'FileReader gagal membaca file');};"
                    + "reader.readAsDataURL(blob);}"
                    + "fetch(blobUrl).then(function(r){"
                    + "if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                    + ".then(function(blob){readBlob(blob);})"
                    + ".catch(function(e){"
                    + "window.MultiAgenBlob.error(id,"
                    + "'File tidak bisa diambil dari halaman — mungkin sudah kedaluwarsa. Coba ketuk lagi tombol download-nya');});"
                    + "})();";
            webView.evaluateJavascript(js, null);
            // Tanpa toast di sini: nama asli file baru ketahuan setelah
            // halaman menjawab; bridge yang memberi toast "Mengunduh
            // <nama asli>" dari start().
        } catch (Exception e) {
            Toast.makeText(context,
                    "Download gagal dimulai: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static String sanitizeFileName(String fileName, String mimeType) {
        fileName = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
        // blob: URL tidak punya nama file, jadi guessFileName sering
        // mengembalikan "download" polos — beri ekstensi dari MIME
        // type (mis. APK -> .apk). TIDAK untuk octet-stream (ekstensi
        // petanya ".bin" — justru itu yang dulu menyembunyikan APK
        // dari installer).
        if (fileName.indexOf('.') < 0 && mimeType != null && !mimeType.isEmpty()
                && !"application/octet-stream".equalsIgnoreCase(mimeType)) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
            if (ext != null && !ext.isEmpty()) fileName = fileName + "." + ext;
        }
        return fileName;
    }

    /** Satu download blob yang sedang berjalan. Ditulis per chunk. */
    private static final class BlobSession {
        String fileName;
        final Uri mediaStoreUri; // API 29+ saja, null di bawah API 29
        File file; // di bawah API 29 saja, null di API 29+
        final OutputStream out;
        int receivedChunks;
        int expectedChunks;
        final Handler handler = new Handler(Looper.getMainLooper());
        Runnable watchdog;

        BlobSession(String fileName, Uri mediaStoreUri, File file, OutputStream out) {
            this.fileName = fileName;
            this.mediaStoreUri = mediaStoreUri;
            this.file = file;
            this.out = out;
        }
    }

    private static final class BlobBridge {
        private final Context appContext;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        private final Map<String, BlobSession> sessions = new HashMap<>();

        BlobBridge(Context context) {
            this.appContext = context.getApplicationContext();
        }

        /** JS memberi tahu pembacaan dimulai — toast langsung + watchdog 90 detik. */
        @JavascriptInterface
        public void started(final String id, final String blobUrl,
                            final String fileName, final String mime) {
            mainHandler.post(() -> {
                BlobSession s = sessions.get(id);
                if (s != null) return;
                // Placeholder supaya watchdog bisa jalan sebelum start().
                sessions.put(id, null);
                armWatchdog(id);
            });
        }

        /** JS mulai mengirim chunk: buka file tujuan. */
        @JavascriptInterface
        public void start(final String id, final String fileName,
                          final String mimeType, final int totalChunks) {
            mainHandler.post(() -> {
                try {
                    BlobSession s = openSession(fileName, mimeType);
                    if (s == null) {
                        errorOnUi(id, "Tidak bisa membuat file di Download/Multi Agen");
                        return;
                    }
                    s.expectedChunks = totalChunks;
                    sessions.put(id, s);
                    armWatchdog(id);
                    Toast.makeText(appContext,
                            "Mengunduh " + s.fileName + "…", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    errorOnUi(id, "Gagal memulai download: " + e.getMessage());
                }
            });
        }

        @JavascriptInterface
        public void chunk(final String id, final int index, final String base64) {
            mainHandler.post(() -> {
                BlobSession s = sessions.get(id);
                if (s == null || base64 == null) return;
                try {
                    byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                    s.out.write(bytes);
                    s.receivedChunks++;
                    armWatchdog(id); // baca masih hidup — reset watchdog
                } catch (Exception e) {
                    failSession(id, "Gagal menulis file: " + e.getMessage());
                }
            });
        }

        @JavascriptInterface
        public void finish(final String id) {
            mainHandler.post(() -> {
                BlobSession s = sessions.remove(id);
                if (s == null) return;
                disarmWatchdog(s);
                try { s.out.flush(); s.out.close(); } catch (Exception ignored) {}
                Toast.makeText(appContext,
                        "Tersimpan: " + s.fileName + " (Download/Multi Agen)",
                        Toast.LENGTH_LONG).show();
            });
        }

        @JavascriptInterface
        public void error(final String id, final String message) {
            mainHandler.post(() -> errorOnUi(id, message));
        }

        /** Buka file tujuan: MediaStore (API 29+) atau file langsung (di bawah 29). */
        private BlobSession openSession(String fileName, String mimeType) throws Exception {
            fileName = sanitizeFileName(fileName, mimeType);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver cr = appContext.getContentResolver();
                String unique = uniqueDisplayName(cr, fileName);
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, unique);
                values.put(MediaStore.Downloads.MIME_TYPE,
                        mimeType == null || mimeType.isEmpty()
                                ? "application/octet-stream" : mimeType);
                values.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return null;
                OutputStream out = cr.openOutputStream(uri);
                if (out == null) {
                    try { cr.delete(uri, null, null); } catch (Exception ignored) {}
                    return null;
                }
                return new BlobSession(unique, uri, null, out);
            }
            // Di bawah API 29: tulis file langsung (butuh izin
            // WRITE_EXTERNAL_STORAGE — dideklarasi maxSdkVersion 28).
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), DOWNLOAD_SUBDIR);
            if (!dir.mkdirs() && !dir.isDirectory()) return null;
            File f = uniqueFile(dir, fileName);
            return new BlobSession(f.getName(), null, f, new FileOutputStream(f));
        }

        /** Nama yang belum dipakai di folder Download/Multi Agen (MediaStore). */
        private String uniqueDisplayName(ContentResolver cr, String fileName) {
            String stem = fileName;
            String ext = "";
            int dot = fileName.lastIndexOf('.');
            if (dot > 0) { stem = fileName.substring(0, dot); ext = fileName.substring(dot); }
            String candidate = fileName;
            for (int i = 1; i < 100; i++) {
                if (!displayNameExists(cr, candidate)) return candidate;
                candidate = stem + "-" + i + ext;
            }
            return stem + "-" + System.currentTimeMillis() + ext;
        }

        private boolean displayNameExists(ContentResolver cr, String name) {
            Cursor c = null;
            try {
                c = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Downloads._ID},
                        MediaStore.Downloads.DISPLAY_NAME + "=? AND "
                                + MediaStore.Downloads.RELATIVE_PATH + "=?",
                        new String[]{name,
                                Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_SUBDIR + "/"},
                        null);
                return c != null && c.moveToFirst();
            } catch (Exception ignored) {
                return false;
            } finally {
                if (c != null) c.close();
            }
        }

        private File uniqueFile(File dir, String fileName) {
            File f = new File(dir, fileName);
            if (!f.exists()) return f;
            String stem = fileName;
            String ext = "";
            int dot = fileName.lastIndexOf('.');
            if (dot > 0) { stem = fileName.substring(0, dot); ext = fileName.substring(dot); }
            for (int i = 1; i < 100; i++) {
                f = new File(dir, stem + "-" + i + ext);
                if (!f.exists()) return f;
            }
            return new File(dir, stem + "-" + System.currentTimeMillis() + ext);
        }

        private void armWatchdog(final String id) {
            BlobSession s = sessions.get(id);
            if (s != null && s.watchdog != null) s.handler.removeCallbacks(s.watchdog);
            final Runnable w = () -> failSession(id, "Download macet — coba ketuk lagi tombol download-nya");
            if (s != null) {
                s.watchdog = w;
                s.handler.postDelayed(w, BLOB_TIMEOUT_MS);
            } else {
                // Belum ada sesi (baru started): watchdog tanpa sesi —
                // hapus placeholder kalau start() tidak kunjung datang.
                mainHandler.postDelayed(() -> {
                    if (sessions.containsKey(id) && sessions.get(id) == null) {
                        sessions.remove(id);
                    }
                }, BLOB_TIMEOUT_MS);
            }
        }

        private void disarmWatchdog(BlobSession s) {
            if (s.watchdog != null) s.handler.removeCallbacks(s.watchdog);
        }

        private void failSession(String id, String message) {
            BlobSession s = sessions.remove(id);
            if (s != null) {
                disarmWatchdog(s);
                try { s.out.close(); } catch (Exception ignored) {}
                // Hapus file setengah jadi.
                try {
                    if (s.mediaStoreUri != null) {
                        appContext.getContentResolver().delete(s.mediaStoreUri, null, null);
                    } else if (s.file != null) {
                        //noinspection ResultOfMethodCallIgnored
                        s.file.delete();
                    }
                } catch (Exception ignored) {}
            }
            Toast.makeText(appContext, message, Toast.LENGTH_LONG).show();
        }

        private void errorOnUi(String id, String message) {
            BlobSession s = sessions.remove(id);
            if (s != null) {
                disarmWatchdog(s);
                try { s.out.close(); } catch (Exception ignored) {}
                try {
                    if (s.mediaStoreUri != null) {
                        appContext.getContentResolver().delete(s.mediaStoreUri, null, null);
                    } else if (s.file != null) {
                        //noinspection ResultOfMethodCallIgnored
                        s.file.delete();
                    }
                } catch (Exception ignored) {}
            }
            Toast.makeText(appContext, message, Toast.LENGTH_LONG).show();
        }
    }
}
