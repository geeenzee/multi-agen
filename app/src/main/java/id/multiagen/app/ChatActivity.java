package id.multiagen.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import java.util.HashMap;
import java.util.Map;

/**
 * Multi Agen v1.0 — layar percakapan: satu WebView fullscreen untuk
 * satu akun. Diadaptasi dari SiteActivity AI G (dipangkas: tanpa
 * drawer, tanpa TopBar, tanpa Zee 3D, tanpa Drive/proxy/download).
 *
 * Subclass *2/*3 (Muse2Activity dst.) meng-override fixedProvider()
 * / fixedIndex() dan berjalan di proses sendiri (lihat manifest) —
 * itulah yang memisahkan sesi akun 2/3. ChatActivity sendiri dipakai
 * untuk akun 1 (proses utama) dengan provider/akun dari intent.
 *
 * Fitur di layar ini:
 * - Bar atas (v1.0.5, meniru aplikasi asli): tombol "← Accounts" di
 *   kiri, judul "nama akun · Provider" di tengah, tombol "Refresh"
 *   di kanan (muat ulang halaman + refresh kuota Muse). Tidak ada
 *   lagi tombol menu ⋮ — aksinya (salin/impor cookie, hapus sesi)
 *   pindah ke tab Saya di MainActivity; "Muat ulang halaman" pindah
 *   ke tombol Refresh di sini.
 * - WebView: JS + DOM storage, pilih file, mikrofon untuk voice call,
 *   banner offline tanpa reload otomatis.
 * - Pesan tertunda group chat: kalau ada (Store.takePendingMessage),
 *   setelah halaman selesai dimuat, pesan diisi + dikirim otomatis
 *   lewat SiteAdapter (best effort, hasilnya dicatat ke DebugLog).
 * - Sesi tidak pernah dihapus saat keluar aplikasi.
 */
public class ChatActivity extends AppCompatActivity {

    private static final int REQ_AUDIO = 1001;

    /** Subclass proses akun 2/3 meng-override ini; null = pakai intent. */
    protected String fixedProvider() { return null; }
    protected int fixedIndex() { return -1; }

    protected String providerId() {
        String f = fixedProvider();
        if (f != null) return f;
        String id = getIntent() != null
                ? getIntent().getStringExtra(AccountRouter.EXTRA_PROVIDER) : null;
        return id != null ? id : "muse";
    }

    protected int accountIndex() {
        int f = fixedIndex();
        if (f >= 0) return f;
        return getIntent() != null
                ? getIntent().getIntExtra(AccountRouter.EXTRA_ACCOUNT, 0) : 0;
    }

    protected String tabUrl() {
        Providers.Provider p = Providers.byId(this, providerId());
        return p != null ? p.url : "https://muse.ai";
    }

    protected String tabTitle() {
        return Store.getAccountName(this, providerId(), accountIndex());
    }

    private WebView webView;
    private boolean pageLoaded = false;
    private boolean pageFailed = false;
    private boolean networkAvailable = true;
    private TextView offlineBanner;
    private TextView titleView;
    /** v1.0.5: Refresh ditekan → halaman dimuat ulang, lalu kuota Muse di-refresh. */
    private boolean pendingQuotaRefresh = false;
    private ConnectivityManager.NetworkCallback networkCallback;
    private ValueCallback<android.net.Uri[]> fileChooserCallback;
    private PermissionRequest pendingPermissionRequest;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (fileChooserCallback == null) return;
                        android.net.Uri[] uris = null;
                        if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                            Intent data = result.getData();
                            if (data.getClipData() != null) {
                                int n = data.getClipData().getItemCount();
                                uris = new android.net.Uri[n];
                                for (int i = 0; i < n; i++) {
                                    uris[i] = data.getClipData().getItemAt(i).getUri();
                                }
                            } else if (data.getData() != null) {
                                uris = new android.net.Uri[]{data.getData()};
                            }
                        }
                        fileChooserCallback.onReceiveValue(uris);
                        fileChooserCallback = null;
                    });

    private final ActivityResultLauncher<String> audioPermissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (granted && pendingPermissionRequest != null) {
                            pendingPermissionRequest.grant(pendingPermissionRequest.getResources());
                        } else if (pendingPermissionRequest != null) {
                            pendingPermissionRequest.deny();
                            Toast.makeText(this,
                                    "Izin mikrofon ditolak — voice call tidak bisa pakai mic.",
                                    Toast.LENGTH_SHORT).show();
                        }
                        pendingPermissionRequest = null;
                    });

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // akun ini sekarang "ada" di daftar Messages/Contacts
        Store.markOpened(this, providerId(), accountIndex());

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);

        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackgroundColor(Color.BLACK);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- bar atas ----
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#111827"));
        bar.setPadding(dp(8), 0, dp(8), 0);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // v1.0.5: bar atas meniru aplikasi asli — "← Accounts" | judul | "Refresh".
        Button back = new Button(this);
        back.setText("← Accounts");
        back.setTextSize(13);
        back.setTextColor(Color.WHITE);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setAllCaps(false);
        back.setMinWidth(0);
        back.setMinimumWidth(0);
        back.setPadding(dp(10), 0, dp(10), 0);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        titleView = new TextView(this);
        titleView.setText(tabTitle() + " · " + providerShortName());
        titleView.setTextSize(15);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setTextColor(Color.WHITE);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(titleView, titleParams);

        // v1.0.5: satu tombol "Refresh" untuk semua provider (bukan "⟳ Kuota"
        // khusus Muse) — muat ulang halaman, lalu refresh kuota kalau Muse.
        Button refreshButton = new Button(this);
        refreshButton.setText("Refresh");
        refreshButton.setTextSize(13);
        refreshButton.setTextColor(Color.parseColor("#60A5FA"));
        refreshButton.setBackgroundColor(Color.TRANSPARENT);
        refreshButton.setAllCaps(false);
        refreshButton.setMinWidth(0);
        refreshButton.setMinimumWidth(0);
        refreshButton.setPadding(dp(10), 0, dp(10), 0);
        refreshButton.setOnClickListener(v -> refreshChat());
        bar.addView(refreshButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        content.addView(bar);

        FrameLayout webContainer = new FrameLayout(this);
        content.addView(webContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        webView = new WebView(this);
        // v1.0.3: bridge kuota dipasang SEBELUM halaman dimuat — dipasang
        // sesudah halaman dimuat, window.AndroidQuota tidak muncul di
        // halaman yang sedang berjalan (itulah kenapa ⟳ Kuota di v1.0.2
        // selalu timeout 25 dtk tanpa callback).
        QuotaFetcher.installBridge(webView, this);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setLoadsImagesAutomatically(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            settings.setSafeBrowsingEnabled(true);
        }
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(@NonNull WebView view,
                                                    @NonNull WebResourceRequest request) {
                return false; // navigasi tetap di dalam aplikasi
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                pageFailed = false;
                if (networkAvailable) hideOfflineBanner();
                maybeSendPendingMessage();
                // v1.0.5: Refresh ditekan → setelah halaman selesai dimuat,
                // refresh kuota Muse (jalur WebView butuh halaman yang sudah dimuat).
                if (pendingQuotaRefresh) {
                    pendingQuotaRefresh = false;
                    if ("muse".equals(providerId())) refreshQuota();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request.isForMainFrame()) {
                    pageFailed = true;
                    showOfflineBanner("Jaringan putus / halaman gagal dimuat — halaman tetap terbuka, akan dicoba lagi saat jaringan kembali.");
                }
            }

            @SuppressWarnings("deprecation")
            @Override
            public void onReceivedError(WebView view, int errorCode,
                                        String description, String failingUrl) {
                pageFailed = true;
                showOfflineBanner("Jaringan putus / halaman gagal dimuat — halaman tetap terbuka, akan dicoba lagi saat jaringan kembali.");
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                String[] resources = request.getResources();
                boolean wantsAudio = false;
                boolean wantsVideo = false;
                for (String r : resources) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) wantsAudio = true;
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) wantsVideo = true;
                }
                if (!wantsAudio && !wantsVideo) {
                    request.deny();
                    return;
                }
                if (wantsAudio && ContextCompat.checkSelfPermission(
                        ChatActivity.this, Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    pendingPermissionRequest = request;
                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
                    return;
                }
                request.grant(resources);
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingPermissionRequest == request) pendingPermissionRequest = null;
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<android.net.Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                if (fileChooserCallback != null) fileChooserCallback.onReceiveValue(null);
                fileChooserCallback = filePathCallback;
                Intent intent = fileChooserParams.createIntent();
                try {
                    fileChooserLauncher.launch(intent);
                } catch (Exception e) {
                    fileChooserCallback = null;
                    return false;
                }
                return true;
            }
        });
        // v1.0.6 — download dari WebView (DownloadManager untuk
        // https, blob reader untuk blob:). Video TETAP diputar
        // in-page di dalam WebView — TIDAK ADA ACTION_VIEW/pemutar
        // eksternal di sini (permintaan user 2026-12-09 03:15 WIB).
        DownloadHelper.attach(this, webView);
        webContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        offlineBanner = new TextView(this);
        offlineBanner.setText("Jaringan putus, menunggu...");
        offlineBanner.setTextColor(Color.WHITE);
        offlineBanner.setBackgroundColor(Color.parseColor("#7A1F1F"));
        offlineBanner.setPadding(dp(16), dp(10), dp(16), dp(10));
        offlineBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams bannerParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bannerParams.gravity = Gravity.TOP;
        webContainer.addView(offlineBanner, bannerParams);

        setContentView(root);
        loadInitialPage(savedInstanceState);

        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkRequest request = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                networkAvailable = true;
                runOnUiThread(() -> {
                    hideOfflineBanner();
                    Log.d("MultiAgen", "Jaringan kembali.");
                    if (pageFailed || !pageLoaded) {
                        pageFailed = false;
                        webView.reload();
                    }
                });
            }

            @Override
            public void onLost(@NonNull Network network) {
                networkAvailable = false;
                showOfflineBanner("Jaringan putus, menunggu... Halaman tetap terbuka, tidak dimuat ulang.");
            }
        };
        if (cm != null) cm.registerNetworkCallback(request, networkCallback);

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
        }
    }

    /**
     * v1.0.6 — PERBAIKAN ROUTING (bug laporan user 2026-12-09 03:21 WIB:
     * "aku pencet Flow malah kebuka Muse").
     *
     * Root cause: AccountRouter.openAccount() memakai
     * FLAG_ACTIVITY_REORDER_TO_FRONT untuk akun-1 semua provider.
     * ChatActivity.providerId() hanya membaca provider dari getIntent()
     * saat onCreate — dan ChatActivity TIDAK punya onNewIntent. Jadi
     * setelah chat Muse dibuka, ketuk Flow hanya membawa activity
     * lama ke depan; intent Flow yang baru diabaikan, getIntent()
     * tetap Muse, WebView tetap menampilkan Muse. Akun slot 2/3
     * kebal karena activity-nya hardcode fixedProvider().
     *
     * Perbaikan: saat intent baru datang, setIntent(intent) supaya
     * providerId()/accountIndex()/tabUrl() membaca provider baru,
     * lalu muat ulang WebView untuk provider itu + perbarui judul.
     * Logika muatnya sama seperti loadInitialPage (clear-on-open +
     * cookie-swap fallback) supaya sesi yang baru dihapus tetap
     * dihormati. Tidak membuat instance ganda (activity yang sama
     * dipakai ulang), tombol back tetap finish() ke Home.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Akun baru ini sekarang "ada" di daftar Pesan/Kontak.
        Store.markOpened(this, providerId(), accountIndex());
        pageLoaded = false;
        pageFailed = false;
        pendingQuotaRefresh = false;
        if (titleView != null) {
            titleView.setText(tabTitle() + " · " + providerShortName());
        }
        if (webView == null) return;
        final Runnable load = () -> webView.loadUrl(tabUrl());
        if (AccountSession.consumeClearOnOpen(this, providerId(), accountIndex())) {
            AccountSession.clearLiveSession(() -> runOnUiThread(() -> {
                Toast.makeText(this, "Sesi sudah dihapus — silakan login lagi.",
                        Toast.LENGTH_LONG).show();
                load.run();
            }));
            return;
        }
        if (AccountSession.isFallbackMode(this)) {
            int prev = intent.getIntExtra(AccountRouter.EXTRA_PREV_ACCOUNT, -1);
            AccountSession.switchSlotFallback(this, providerId(), prev, accountIndex(),
                    () -> runOnUiThread(load));
            return;
        }
        load.run();
    }

    private String providerShortName() {
        Providers.Provider p = Providers.byId(this, providerId());
        return p != null ? p.shortName : providerId();
    }

    private void showOfflineBanner(final String text) {
        runOnUiThread(() -> {
            offlineBanner.setText(text);
            offlineBanner.setVisibility(View.VISIBLE);
        });
    }

    private void hideOfflineBanner() {
        runOnUiThread(() -> offlineBanner.setVisibility(View.GONE));
    }

    /**
     * v1.0.5: tombol "Refresh" di bar atas (menggantikan "⟳ Kuota" dan
     * "Muat ulang halaman" dari menu ⋮ yang dihapus) — muat ulang
     * halaman; kalau providernya Muse, kuota ikut di-refresh setelah
     * halaman selesai dimuat (lihat onPageFinished).
     */
    private void refreshChat() {
        Toast.makeText(this, "Memuat ulang…", Toast.LENGTH_SHORT).show();
        pendingQuotaRefresh = "muse".equals(providerId());
        if (webView != null) webView.reload();
    }

    /**
     * Refresh kuota Muse (dipanggil dari Refresh setelah halaman
     * dimuat, dan saat akun dibuka).
     * v1.0.1: jalur UTAMA lewat fetch() di dalam WebView yang sudah login
     * (cookie HttpOnly ikut terkirim, UA/TLS Chromium) — berlaku untuk akun
     * 1 maupun akun 2/3 karena ini berjalan di proses akun itu sendiri.
     * Kalau WebView belum di muse.ai, QuotaFetcher fallback ke jalur HTTP.
     */
    private void refreshQuota() {
        if (!"muse".equals(providerId())) return;
        Toast.makeText(this, "Mengambil kuota Muse…", Toast.LENGTH_SHORT).show();
        if (webView != null) {
            QuotaFetcher.fetchViaWebView(webView, this, this::onQuotaResult);
        } else {
            QuotaFetcher.fetch(this, this::onQuotaResult);
        }
    }

    /** Hasil refresh kuota dari jalur WebView maupun HTTP — satu tempat. */
    private void onQuotaResult(QuotaFetcher.Result r) {
        if (r.status == QuotaFetcher.Status.OK) {
            Store.saveQuota(this, providerId(), accountIndex(), r.quota);
            String used = r.quota.used >= 0 ? "Terpakai " + r.quota.used + "%" : "Kuota diperbarui";
            Toast.makeText(this, used, Toast.LENGTH_LONG).show();
            DebugLog.log(this, "Kuota", "Muse " + tabTitle() + ": " + used);
        } else {
            // v1.0.3 (jujur): kalau fetch gagal tapi ada kuota tersimpan,
            // tampilkan data terakhir + kapan dicek — bukan mengarang angka.
            Store.Quota last = Store.getQuota(this, providerId(), accountIndex());
            if (last.used >= 0) {
                Toast.makeText(this, "Kuota gagal diperbarui — data terakhir (dicek "
                        + Store.formatFetchedAt(last.fetchedAt) + "): Terpakai "
                        + last.used + "%", Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, r.error, Toast.LENGTH_LONG).show();
            }
            DebugLog.log(this, "Kuota", "gagal: " + r.error);
        }
    }

    /** Pesan tertunda dari group chat: isi + kirim otomatis setelah halaman siap. */
    private void maybeSendPendingMessage() {
        final String pending = Store.takePendingMessage(this, providerId(), accountIndex());
        if (pending == null || pending.isEmpty() || webView == null) return;
        handler.postDelayed(() -> {
            if (webView == null) return;
            String js = SiteAdapter.sendScript(providerId(), jsString(pending));
            webView.evaluateJavascript(js, value -> {
                DebugLog.log(this, "Grup", "kirim tertunda ke " + tabTitle() + ": " + value);
                if (!"\"OK\"".equals(value)) {
                    Toast.makeText(this, "Pesan grup gagal dikirim otomatis (" + value
                                    + ") — ketik manual di kolom chat.",
                            Toast.LENGTH_LONG).show();
                }
            });
        }, 1500);
    }

    /** Escape teks menjadi literal string JavaScript yang aman. */
    public static String jsString(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    private void loadInitialPage(final Bundle savedInstanceState) {
        if (savedInstanceState != null) {
            Bundle b = savedInstanceState.getBundle("web");
            if (b != null) webView.restoreState(b);
            else webView.loadUrl(tabUrl());
            return;
        }
        final Runnable load = () -> webView.loadUrl(tabUrl());
        if (AccountSession.consumeClearOnOpen(this, providerId(), accountIndex())) {
            AccountSession.clearLiveSession(() -> runOnUiThread(() -> {
                Toast.makeText(this, "Sesi sudah dihapus — silakan login lagi.",
                        Toast.LENGTH_LONG).show();
                load.run();
            }));
            return;
        }
        if (AccountSession.isFallbackMode(this)) {
            int prev = getIntent() != null
                    ? getIntent().getIntExtra(AccountRouter.EXTRA_PREV_ACCOUNT, -1) : -1;
            AccountSession.switchSlotFallback(this, providerId(), prev, accountIndex(),
                    () -> runOnUiThread(load));
            return;
        }
        load.run();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            Bundle b = new Bundle();
            webView.saveState(b);
            outState.putBundle("web", b);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
        if (AccountSession.isFallbackMode(this)) {
            AccountSession.snapshotCookies(this, providerId(), accountIndex());
        }
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (titleView != null) {
            titleView.setText(tabTitle() + " · " + providerShortName());
        }
    }

    @Override
    protected void onDestroy() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null && networkCallback != null) {
            try { cm.unregisterNetworkCallback(networkCallback); } catch (Exception ignored) {}
        }
        if (webView != null) webView.destroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // v1.0.5: tombol back HP di layar chat kembali ke Home (Pesan),
        // konsisten dengan tombol "← Accounts" — tidak lagi mundur di
        // dalam halaman WebView.
        finish();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO && grantResults.length > 0
                && grantResults[0] != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Izin mikrofon ditolak — voice call tidak bisa pakai mic.",
                    Toast.LENGTH_SHORT).show();
        }
    }
}
