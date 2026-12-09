package id.multiagen.app;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import android.webkit.CookieManager;
import android.webkit.WebStorage;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * AI G v1.5.1 — per-account WebView session handling.
 *
 * Two real bugs fixed here (proven on the user's Android 16 phone):
 *
 * 1. POLLUTED ACCOUNT-2/3 SESSIONS. The :muse2 WebView opened a fresh
 *    page and then rendered account 1's ("Zee") chats, even though the
 *    user entered a different Muse account ("Gen") for that slot and
 *    the data-directory suffix code is correct on API 36. The
 *    :muse2 data directory therefore already holds account 1's
 *    session (logged in with the wrong account inside Gen's window
 *    at some point), and v1.5 gave the user no way to wipe one
 *    account's session without touching the others. Fix:
 *    - a one-time upgrade migration (migrateV151) that deletes the
 *      WebView data directories of ALL account-2/3 slots (never the
 *      "main" directory that holds every account-1 session), so each
 *      of those slots opens a FRESH login page once after updating
 *      and the user logs in with the right account there;
 *    - a per-account "Keluar / hapus sesi" action (see
 *      WorkspaceDrawer.Host.onLogoutAccount) backed by
 *      clearOnOpen flags + data-dir deletion, so any slot can be
 *      wiped and re-logged-in later without touching other slots.
 *
 * 2. SUFFIX NOT GUARANTEED. WebView.setDataDirectorySuffix() only
 *    works if it runs before ANY WebView is initialised in the
 *    process; Application.onCreate() is too late if a
 *    ContentProvider (or anything else) touches WebView first, and
 *    on Android 7/8 (API < 28) the call does not exist at all, so
 *    every account silently shares one cookie jar there. Fix:
 *    - the suffix is now applied in attachBaseContext() (earliest
 *      app code in the process) as well as onCreate(), once only;
 *    - suffixEffective() checks on disk whether the suffixed data
 *      directory really exists after a WebView was created;
 *    - when it is NOT effective, the app falls back to a cookie
 *      SWAP: each (site, account) slot keeps its cookies in a small
 *      file (always read fresh from disk — see below), and switching
 *      slots snapshots the outgoing slot's cookies, clears the
 *      shared jar, and restores the incoming slot's cookies, so the
 *      incoming slot opens its own session (or a fresh login page
 *      when it has none). Auth cookies are what carry Muse / Google
 *      logins; a site that kept its login ONLY in localStorage would
 *      still leak across slots in fallback mode (documented limit).
 *
 * CROSS-PROCESS NOTE. Android SharedPreferences are cached per
 * process and never refresh, so account state kept only in prefs
 * goes stale in the other processes (that is what made the drawer
 * keep showing "Zee — Aktif" after tapping Gen, and made
 * MainActivity.onNewIntent re-open the wrong account). The small
 * files used here (account state in WorkspaceStore, cookie
 * snapshots here) are read fresh from disk on every access, so all
 * processes always see the same truth.
 */
public final class AccountSession {

    private static final String TAG = "MultiAgen_Session";

    /** Suffixes of every account-2/3 process (account 1 is "main" and is never wiped). */
    public static final String[] ACCOUNT_23_SUFFIXES = {
            "muse2", "muse3", "flow2", "flow3", "gemini2", "gemini3",
            "gpt2", "gpt3"
    };

    private AccountSession() {}

    // ---- process / suffix ----

    /** Data-directory suffix of THIS process: "main", or e.g. "muse2". */
    public static String processSuffix(Context ctx) {
        try {
            String proc = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                proc = android.app.Application.getProcessName();
            }
            if (proc == null) proc = readProcCmdline();
            if (proc != null) {
                int colon = proc.lastIndexOf(':');
                if (colon >= 0 && colon + 1 < proc.length()) return proc.substring(colon + 1);
            }
        } catch (Exception ignored) {
        }
        return "main";
    }

    private static String readProcCmdline() {
        try (BufferedReader r = new BufferedReader(
                new java.io.FileReader("/proc/self/cmdline"))) {
            String line = r.readLine();
            return line != null ? line.trim() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Directory WebView uses for this suffix ("app_webview" for "main"). */
    public static File webViewDataDir(Context ctx, String suffix) {
        String name = "main".equals(suffix) ? "app_webview" : "app_webview_" + suffix;
        return new File(ctx.getApplicationInfo().dataDir, name);
    }

    /**
     * True when the suffix really took effect in this process: after a
     * WebView was created, its suffixed data directory must exist.
     * Call only AFTER a WebView exists in this process.
     */
    public static boolean suffixEffective(Context ctx, String suffix) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false;
        try {
            return webViewDataDir(ctx, suffix).isDirectory();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** True when this process must use the cookie-swap fallback (suffix missing / ineffective). */
    public static boolean isFallbackMode(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return true;
        // Before any WebView exists we cannot prove the suffix; assume
        // fallback (the safe direction — the swap then just no-ops on a
        // fresh jar) until a WebView has been created and checked.
        return !suffixEffective(ctx, processSuffix(ctx));
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteRecursively(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** Delete one account slot's WebView data directory (suffix mode; best effort). */
    public static void deleteAccountDataDir(Context ctx, String siteId, int accountIndex) {
        if (accountIndex <= 0) return; // never delete the "main" dir (all account-1 sites)
        deleteRecursively(webViewDataDir(ctx, AccountRouter.processSuffixFor(siteId, accountIndex)));
        deleteSnapshotFile(ctx, siteId, accountIndex);
    }

    /**
     * v1.0.6 — HAPUS AKUN (bukan cuma hapus sesi), paritas AI G
     * v1.7.14. Menghapus slot akun dari Pesan + Kontak: sesi, nama,
     * avatar, kuota ikut hilang; slot di atasnya geser turun satu
     * supaya tidak ada lubang dan tidak ada akun yang tertukar;
     * member grup ikut diperbaiki. Beda dengan deleteAccountDataDir
     * (logout saja, slot tetap ada — dipakai dialog "Hapus sesi" di
     * Saya).
     *
     * Urutan penting: (1) hapus data slot yang dihapus dulu (supaya
     * jalur tujuan pergeseran kosong), (2) geser slot di atasnya
     * naik (ascending), (3) baru kurangi count + betulkan active.
     */
    public static void deleteAccount(Context ctx, String siteId, int index) {
        int count = Store.getAccountCount(ctx, siteId);
        if (index < 0 || index >= count) return;
        int active = Store.getActiveAccount(ctx, siteId);
        // 1. Hapus data slot yang dihapus.
        wipeSlot(ctx, siteId, index);
        AvatarStore.deleteAvatar(ctx, siteId, index);
        Store.clearQuota(ctx, siteId, index);
        // 2. Geser slot di atasnya turun satu (sesi, snapshot, flag,
        // kuota, avatar ikut akunnya; nama ikut lewat hapus array).
        for (int i = index + 1; i < count; i++) moveSlot(ctx, siteId, i, i - 1);
        // 3. Kurangi count (hapus entri array → nama geser); geser
        // kunci opened/pending; perbaiki member grup; active ikut.
        Store.deleteAccount(ctx, siteId, index);
        Store.shiftKeysAfterDelete(ctx, siteId, index);
        Store.fixMembersForDeletedAccount(ctx, siteId, index);
        int newActive = active > index ? active - 1 : Math.min(active, count - 2);
        Store.setActiveAccount(ctx, siteId, Math.max(0, newActive));
        Log.i(TAG, "akun dihapus: " + siteId + ":" + index
                + " (count " + count + " -> " + (count - 1) + ")");
    }

    /**
     * Hapus data sesi satu slot (tanpa mengubah count). Index 0
     * TIDAK PERNAH menghapus dir "main" (dipakai bersama semua
     * akun-1) — pakai flag clear-on-open supaya dibersihkan saat
     * situs itu dibuka lagi.
     */
    private static void wipeSlot(Context ctx, String siteId, int index) {
        if (index <= 0) {
            setClearOnOpen(ctx, siteId, 0);
            deleteSnapshotFile(ctx, siteId, 0);
        } else {
            deleteAccountDataDir(ctx, siteId, index); // dir WebView + snapshot
            // Flag lama slot ini jangan sampai kena akun yang geser ke slot ini.
            //noinspection ResultOfMethodCallIgnored
            clearFlagFile(ctx, siteId, index).delete();
        }
    }

    /**
     * Pindahkan SEMUA data slot `from` ke slot `to` (to = from - 1
     * saat hapus akun): sesi WebView, snapshot cookie, flag
     * clear-on-open, kuota, avatar. Kalau sesi tidak bisa dipindah
     * (mis. dir tujuan masih dipakai proses lain), sesi akun itu
     * dihapus saja — akun login lagi, tapi TIDAK BOLEH ada sesi yang
     * nyasar ke slot yang salah.
     */
    private static void moveSlot(Context ctx, String siteId, int from, int to) {
        boolean sessionLost = (to <= 0);
        if (to > 0) {
            File srcDir = webViewDataDir(ctx, AccountRouter.processSuffixFor(siteId, from));
            File dstDir = webViewDataDir(ctx, AccountRouter.processSuffixFor(siteId, to));
            boolean moved = false;
            try {
                moved = !srcDir.exists() || srcDir.renameTo(dstDir);
            } catch (Exception ignored) {
            }
            if (!moved) {
                deleteRecursively(srcDir);
                sessionLost = true;
            }
            // Snapshot cookie ikut akunnya.
            moveFile(snapshotFile(ctx, siteId, from), snapshotFile(ctx, siteId, to));
        } else {
            // Pindah ke slot 0: sesi TIDAK BISA masuk dir "main"
            // (dipakai bersama semua akun-1) — akun ini login lagi.
            // Flag clear-on-open memastikan sesi akun-1 lama tidak
            // bocor ke akun ini saat dibuka.
            deleteRecursively(webViewDataDir(ctx, AccountRouter.processSuffixFor(siteId, from)));
            deleteSnapshotFile(ctx, siteId, from);
            setClearOnOpen(ctx, siteId, 0);
        }
        // Flag clear-on-open ikut akunnya.
        moveFile(clearFlagFile(ctx, siteId, from), clearFlagFile(ctx, siteId, to));
        // Kuota ikut akunnya. Kuota yang sesinya hilang dianggap
        // basi — dihapus, bukan dipindah. Avatar ikut akunnya.
        if (sessionLost) Store.clearQuota(ctx, siteId, to);
        else Store.moveQuota(ctx, siteId, from, to);
        moveFile(AvatarStore.avatarFile(ctx, siteId, from),
                AvatarStore.avatarFile(ctx, siteId, to));
    }

    /** Pindahkan satu file kecil (rename; kalau gagal, salin lalu hapus sumber). */
    private static void moveFile(File src, File dst) {
        try {
            if (src == null || !src.exists()) return;
            if (dst != null && dst.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dst.delete();
            }
            if (src.renameTo(dst)) return;
            // Fallback: salin byte per byte (file-file ini kecil).
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            //noinspection ResultOfMethodCallIgnored
            src.delete();
        } catch (Exception ignored) {
        }
    }

    // ---- clear-on-open flags (per-account logout of a slot that is not open now) ----

    private static File clearFlagFile(Context ctx, String siteId, int index) {
        return new File(ctx.getFilesDir(), "ma_clear_" + siteId + "_" + index);
    }

    public static void setClearOnOpen(Context ctx, String siteId, int index) {
        try (FileOutputStream out = new FileOutputStream(clearFlagFile(ctx, siteId, index))) {
            out.write("1".getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    /** Returns true once if the flag was set (and clears it). */
    public static boolean consumeClearOnOpen(Context ctx, String siteId, int index) {
        File f = clearFlagFile(ctx, siteId, index);
        if (!f.exists()) return false;
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        return true;
    }

    // ---- cookie snapshots (fallback mode only) ----

    /** Auth-cookie domains snapshotted per site (site host itself is always included). */
    public static String[] domainsFor(String siteId) {
        switch (siteId) {
            case "muse":   return new String[]{"muse.ai", "facebook.com", "meta.com"};
            case "flow":   return new String[]{"flow.google.com", "google.com", "accounts.google.com"};
            case "gemini": return new String[]{"gemini.google.com", "google.com", "accounts.google.com"};
            case "gpt":    return new String[]{"chatgpt.com", "chat.openai.com", "auth.openai.com", "openai.com"};
            default:       return new String[]{};
        }
    }

    /**
     * Union of every site's auth domains. The fallback jar holds ALL
     * sites' account-1 sessions at once, so a snapshot must cover the
     * whole jar — snapshotting only the current site would wipe the
     * other sites' logins on every switch.
     */
    public static String[] allDomains(Context ctx) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String siteId : new String[]{"muse", "flow", "gemini", "gpt"}) {
            for (String d : domainsFor(siteId)) out.add(d);
        }
        try {
            for (String h : Store.getCustomHosts(ctx)) out.add(h);
        } catch (Exception ignored) {}
        return out.toArray(new String[0]);
    }

    private static File snapshotFile(Context ctx, String siteId, int index) {
        return new File(ctx.getFilesDir(), "ma_sess_" + siteId + "_" + index + ".txt");
    }

    private static void deleteSnapshotFile(Context ctx, String siteId, int index) {
        //noinspection ResultOfMethodCallIgnored
        snapshotFile(ctx, siteId, index).delete();
    }

    /** Save this process's current cookies for (site, account) into its snapshot file. */
    public static void snapshotCookies(Context ctx, String siteId, int index) {
        try {
            CookieManager cm = CookieManager.getInstance();
            StringBuilder sb = new StringBuilder();
            // Whole-jar snapshot (see allDomains): the jar holds every
            // site's session, not just this site's.
            for (String domain : allDomains(ctx)) {
                String cookies = null;
                try { cookies = cm.getCookie("https://" + domain); } catch (Exception ignored) {}
                if (cookies != null && !cookies.trim().isEmpty()) {
                    sb.append(domain).append('\t').append(cookies.trim()).append('\n');
                }
            }
            File f = snapshotFile(ctx, siteId, index);
            if (sb.length() == 0) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                return;
            }
            try (OutputStreamWriter w = new OutputStreamWriter(
                    new FileOutputStream(f), StandardCharsets.UTF_8)) {
                w.write(sb.toString());
            }
            CookieManager.getInstance().flush();
        } catch (Exception e) {
            Log.w(TAG, "snapshotCookies failed: " + e);
        }
    }

    /** Restore a slot's snapshot into this process's live cookie jar. Returns true if one existed. */
    public static boolean restoreCookies(Context ctx, String siteId, int index) {
        File f = snapshotFile(ctx, siteId, index);
        if (!f.exists()) return false;
        boolean any = false;
        try {
            CookieManager cm = CookieManager.getInstance();
            List<String> lines = readLines(f);
            for (String line : lines) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String domain = line.substring(0, tab);
                String cookies = line.substring(tab + 1);
                for (String pair : cookies.split(";")) {
                    String p = pair.trim();
                    if (!p.isEmpty() && p.contains("=")) {
                        cm.setCookie("https://" + domain, p);
                        any = true;
                    }
                }
            }
            cm.flush();
        } catch (Exception e) {
            Log.w(TAG, "restoreCookies failed: " + e);
        }
        return any;
    }

    private static List<String> readLines(File f) throws Exception {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.trim().isEmpty()) out.add(line);
            }
        }
        return out;
    }

    /** Clear the live WebView session of THIS process (cookies + storage). */
    public static void clearLiveSession(final Runnable after) {
        try {
            CookieManager.getInstance().removeAllCookies(ignored -> {
                try { WebStorage.getInstance().deleteAllData(); } catch (Exception ignored2) {}
                try { CookieManager.getInstance().flush(); } catch (Exception ignored3) {}
                if (after != null) after.run();
            });
        } catch (Exception e) {
            Log.w(TAG, "clearLiveSession failed: " + e);
            if (after != null) after.run();
        }
    }

    /**
     * Fallback-mode slot switch, run BEFORE the incoming slot's page
     * loads: snapshot the outgoing slot's cookies, clear the shared
     * jar, restore the incoming slot's snapshot (if any). When the
     * incoming slot has no snapshot the jar stays empty, so the site
     * opens a FRESH login page. Calls back on the UI thread when the
     * (async) cookie clear is done; callers must load/reload the page
     * inside the callback.
     */
    public static void switchSlotFallback(final Context ctx, final String siteId,
                                          final int prevIndex, final int newIndex,
                                          final Runnable after) {
        if (prevIndex == newIndex) {
            if (after != null) after.run();
            return;
        }
        try {
            if (prevIndex >= 0) snapshotCookies(ctx, siteId, prevIndex);
            CookieManager.getInstance().removeAllCookies(ignored -> {
                try {
                    restoreCookies(ctx, siteId, newIndex);
                    CookieManager.getInstance().flush();
                } catch (Exception ignored2) {}
                if (after != null) after.run();
            });
        } catch (Exception e) {
            Log.w(TAG, "switchSlotFallback failed: " + e);
            if (after != null) after.run();
        }
    }
}
