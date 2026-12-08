package id.multiagen.app;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * Multi Agen v1.0 — routing (provider, akun) -> activity chat yang
 * memegang sesi terpisah akun itu. Diadaptasi dari AI G
 * (AccountRouter), disederhanakan: hanya 4 provider bawaan yang
 * punya activity proses sendiri (muse/flow/gemini/gpt, slot 2 dan 3).
 * Provider custom maksimal 1 akun, jadi tidak butuh routing proses.
 *
 * Isolasi nyata: akun 1 (index 0) di proses utama (MainActivity /
 * ChatActivity); akun 2 (index 1) dan akun 3 (index 2) masing-masing
 * di proses Android sendiri (":muse2", ":flow3", ...) dengan suffix
 * direktori data WebView sendiri (lihat App) — login di Muse AI 2
 * tidak pernah menyentuh cookie Muse AI 1.
 *
 * Batas (jujur, seperti AI G): setDataDirectorySuffix hanya ada sejak
 * API 28 (Android 9). Di Android 7/8 suffix dilewati, jadi akun
 * tambahan di HP lama jatuh ke cookie-swap fallback (AccountSession)
 * — sesi tetap terpisah lewat snapshot cookie, kecuali login yang
 * hanya tersimpan di localStorage.
 */
public final class AccountRouter {

    private AccountRouter() {}

    public static final String EXTRA_PROVIDER = "id.multiagen.app.EXTRA_PROVIDER";
    public static final String EXTRA_ACCOUNT = "id.multiagen.app.EXTRA_ACCOUNT";
    public static final String EXTRA_PREV_ACCOUNT = "id.multiagen.app.EXTRA_PREV_ACCOUNT";
    public static final String EXTRA_GROUP_PENDING = "id.multiagen.app.EXTRA_GROUP_PENDING";

    /** Suffix proses untuk (provider, akun): "main" untuk akun 1, kalau tidak "<provider><n>". */
    public static String processSuffixFor(String providerId, int index) {
        if (index <= 0) return "main";
        return providerId + (index + 1);
    }

    /** Activity yang menampung (providerId, index) untuk index 1/2; null untuk index 0 / custom. */
    public static Class<?> accountActivityClass(String providerId, int index) {
        if (index <= 0) return null;
        String suffix = index == 1 ? "2" : "3";
        String cls;
        switch (providerId) {
            case "muse":   cls = "Muse" + suffix + "Activity"; break;
            case "flow":   cls = "Flow" + suffix + "Activity"; break;
            case "gemini": cls = "Gemini" + suffix + "Activity"; break;
            case "gpt":    cls = "Gpt" + suffix + "Activity"; break;
            default: return null;
        }
        try {
            return Class.forName("id.multiagen.app." + cls);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    /** Buka percakapan akun; jadikan akun itu akun aktif providernya. */
    public static void openAccount(Context ctx, String providerId, int index) {
        int prev = Store.getActiveAccount(ctx, providerId);
        Store.setActiveAccount(ctx, providerId, index);
        if (index <= 0) {
            Intent i = new Intent(ctx, ChatActivity.class);
            i.putExtra(EXTRA_PROVIDER, providerId);
            i.putExtra(EXTRA_ACCOUNT, index);
            i.putExtra(EXTRA_PREV_ACCOUNT, prev);
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            ctx.startActivity(i);
            return;
        }
        Class<?> cls = accountActivityClass(providerId, index);
        if (cls == null) {
            // Provider custom / tidak ada activity proses: buka di proses
            // utama dan biarkan user ganti akun lewat menu situsnya.
            Intent i = new Intent(ctx, ChatActivity.class);
            i.putExtra(EXTRA_PROVIDER, providerId);
            i.putExtra(EXTRA_ACCOUNT, index);
            i.putExtra(EXTRA_PREV_ACCOUNT, prev);
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            ctx.startActivity(i);
            Toast.makeText(ctx, "Akun ini tidak bisa dipisah prosesnya — "
                            + "ganti akun lewat menu akun di halaman situsnya.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent i = new Intent(ctx, cls);
        i.putExtra(EXTRA_PREV_ACCOUNT, prev);
        i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        ctx.startActivity(i);
    }

    /** Buka akun yang sedang aktif untuk provider itu. */
    public static void openActiveAccount(Context ctx, String providerId) {
        openAccount(ctx, providerId, Store.getActiveAccount(ctx, providerId));
    }
}
