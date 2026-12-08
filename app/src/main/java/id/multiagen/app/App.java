package id.multiagen.app;

import android.app.Application;
import android.os.Build;
import android.webkit.WebView;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Multi Agen v1.0 — Application.
 *
 * Satu tugas penting di sini: setDataDirectorySuffix() per proses
 * SEBELUM WebView / CookieManager disentuh proses itu. Suffix =
 * bagian setelah ":" pada nama proses, atau "main":
 *   proses utama -> "main"   (semua akun-1)
 *   :muse2      -> "muse2"  (Muse akun 2) — dst untuk :muse3,
 *                              :flow2, :flow3, :gemini2, :gemini3,
 *                              :gpt2, :gpt3.
 *
 * setDataDirectorySuffix hanya ada sejak API 28 (Android 9). Di
 * Android 7/8 dilewati — akun tambahan di HP lama memakai
 * cookie-swap fallback (AccountSession).
 */
public class App extends Application {

    private static boolean sSuffixApplied = false;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        applySuffix();
    }

    @Override
    public void onCreate() {
        applySuffix();
        super.onCreate();
    }

    private static synchronized void applySuffix() {
        if (sSuffixApplied) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            String proc = getProcessNameCompat();
            if (proc != null) {
                int colon = proc.lastIndexOf(':');
                String suffix = colon >= 0 ? proc.substring(colon + 1) : "main";
                if (suffix.isEmpty()) suffix = "main";
                try {
                    WebView.setDataDirectorySuffix(suffix);
                    sSuffixApplied = true;
                } catch (Exception ignored) {
                    // WebView sudah diinisialisasi: suffix tidak bisa
                    // dipasang lagi. AccountSession mendeteksi ini dan
                    // memakai cookie-swap fallback.
                }
            }
        }
    }

    private static String getProcessNameCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName();
        }
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
            String line = r.readLine();
            return line != null ? line.trim() : null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
