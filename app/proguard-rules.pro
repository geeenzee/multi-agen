# Multi Agen v1.0 — tidak ada aturan ProGuard khusus.
# v1.0.3: bridge @JavascriptInterface kuota (QuotaFetcher$QuotaBridge)
# harus dipertahankan R8 — tanpanya window.AndroidQuota hilang di build
# release dan jalur WebView selalu timeout.
-keepclassmembers class id.multiagen.app.QuotaFetcher$QuotaBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class id.multiagen.app.QuotaFetcher$QuotaBridge { *; }
