package id.multiagen.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.webkit.CookieManager;

/**
 * Multi Agen v1.0 — impor / salin cookie akun (item 8 yang di-keep).
 *
 * Salin: membaca cookie domain login provider dari CookieManager
 * WebView proses ini, lalu menyalinnya ke clipboard sebagai teks
 * "nama=nilai; nama=nilai" (tanpa domain/path). Berguna untuk
 * memindahkan login ke perangkat lain secara manual.
 * Impor: menempel teks cookie yang sama kembali ke CookieManager.
 *
 * PERINGATAN: cookie = kunci login. Jangan pernah membagikannya ke
 * orang lain / menempelkannya di situs yang tidak dikenal. Fitur ini
 * hanya untuk perangkat sendiri. Cookie TIDAK PERNAH ditulis ke log.
 */
public final class CookieTools {

    private CookieTools() {}

    /** Domain login utama tiap provider (untuk baca/tulis cookie). */
    public static String[] loginHosts(String providerId) {
        switch (providerId) {
            case "muse":   return new String[]{"muse.ai"};
            case "flow":   return new String[]{"flow.google.com", "google.com"};
            case "gemini": return new String[]{"gemini.google.com", "google.com"};
            case "gpt":    return new String[]{"chatgpt.com"};
            default: {
                Providers.Provider p = Providers.builtinById(providerId);
                if (p != null) {
                    try { return new String[]{new java.net.URL(p.url).getHost()}; }
                    catch (Exception ignored) { return new String[]{}; }
                }
                return new String[]{};
            }
        }
    }

    /** Cookie login provider ini sebagai teks, atau "" kalau belum login. */
    public static String readCookies(String providerId) {
        try {
            CookieManager cm = CookieManager.getInstance();
            StringBuilder sb = new StringBuilder();
            for (String host : loginHosts(providerId)) {
                String c = cm.getCookie("https://" + host);
                if (c != null && !c.trim().isEmpty()) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(c.trim());
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** Salin cookie provider ke clipboard. Mengembalikan true kalau ada yang disalin. */
    public static boolean copyCookies(Context ctx, String providerId) {
        String cookies = readCookies(providerId);
        if (cookies.isEmpty()) return false;
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(ClipData.newPlainText("cookie-" + providerId, cookies));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Tempel teks cookie (format "nama=nilai; nama=nilai") ke WebView
     * provider ini. Mengembalikan jumlah cookie yang dipasang.
     */
    public static int importCookies(String providerId, String text) {
        if (text == null || text.trim().isEmpty()) return 0;
        String[] hosts = loginHosts(providerId);
        if (hosts.length == 0) return 0;
        int n = 0;
        try {
            CookieManager cm = CookieManager.getInstance();
            for (String pair : text.split(";")) {
                String p = pair.trim();
                if (p.isEmpty() || !p.contains("=")) continue;
                // pasang ke host pertama saja (host login utama)
                cm.setCookie("https://" + hosts[0], p);
                n++;
            }
            cm.flush();
        } catch (Exception ignored) {
        }
        return n;
    }
}
