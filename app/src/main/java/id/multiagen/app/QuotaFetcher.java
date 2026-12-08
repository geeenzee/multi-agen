package id.multiagen.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi Agen v1.0.2 — kuota Muse, port dari protocol_muse.rs
 * (fetch_account_status, map_muse_subscription_value,
 * parse_muse_subscription_response, discover_muse_sub_action_id,
 * post_muse_sub_action) di source Tauri v0.5.0.
 *
 * DUA JALUR (v1.0.1):
 *
 * A. UTAMA — fetch dari DALAM WebView yang sudah login
 *    (fetchViaWebView, dipakai tombol "⟳ Kuota" di ChatActivity).
 *    fetch() dijalankan dari halaman muse.ai sendiri, jadi cookie
 *    (termasuk HttpOnly) otomatis terkirim, User-Agent + TLS-nya
 *    Chromium, dan origin-nya benar. Inilah yang memperbaiki kegagalan
 *    v1.0: jalur HttpURLConnection (B) rawan diblokir Cloudflare
 *    (sidik TLS Java + User-Agent "Java/...") dan cookie dari
 *    CookieManager.getCookie() bisa tidak lengkap — dan v1.0 tidak
 *    mencatat tahap mana yang gagal, jadi tidak bisa didiagnosis.
 *    Berlaku untuk akun 1 (proses utama) maupun akun 2/3 (dari
 *    ChatActivity di prosesnya masing-masing). Timeout 25 dtk →
 *    fallback ke jalur B.
 *
 * B. FALLBACK — HttpURLConnection (dipakai MainActivity ⚡ + kalau
 *    jalur A gagal): CookieManager.flush() dulu, lalu
 *    1. POST https://muse.ai/api/auth/check dengan Cookie login.
 *       Lolos kalau JSON-nya ok == true.
 *    2. POST https://muse.ai/ dengan header next-action = action id
 *       server action "fetchSubscriptionAction", Accept text/x-component,
 *       body [{"includeAgreement":true}], Cookie yang sama.
 *    3. Parse respons RSC: cari rekursif node berisi
 *       subscription.usage (kedalaman <= 4, fallback <= 8, lalu
 *       fallback substring — lihat parseSubscriptionResponse).
 *       percentUsed -> "Terpakai X%", statusSubtitle / usageRowFooter
 *       -> teks reset (ditampilkan apa adanya), atau resetsAt (epoch)
 *       -> "Reset sekitar X hari lagi".
 *    4. Kalau action id kedaluwarsa, cari ulang otomatis dari
 *       /_next/static/*.js (SEMUA script, maks 40) + HTML itu sendiri.
 *
 * DIAGNOSIS (v1.0.1): setiap tahap dicatat ke DebugLog (menu Saya) —
 * cookie ada/tidak (+ panjangnya, JANGAN PERNAH isi cookie), kode HTTP
 * auth check, kode HTTP server action + panjang body, discovery
 * (berapa script dicek, ketemu/tidak), parse (ketemu/tidak). Pesan error
 * ke user menyebut TAHAP yang gagal, bukan pesan generik.
 *
 * v1.0.2 (bukti HP user 2026-12-08 04:41 WIB — toast jalur HTTP:
 * "Server action: tidak ada data kuota di jawaban server (body 27
 * karakter)"): auth check LOLOS, cookie ADA, tapi jawaban server action
 * hanya 27 karakter tanpa data kuota. Itu konsisten dengan action id
 * kedaluwarsa (Next.js mengembalikan chunk flight minimal tanpa data,
 * mis. satu baris RSC ~26 karakter + newline) atau objek error JSON
 * pendek — tapi v1.0.1 hanya mencatat PANJANG body, jadi tidak bisa
 * dibedakan. v1.0.2: (1) DebugLog + pesan error mencatat ISI body
 * (300 karakter pertama, newline diganti spasi — isi body kuota aman
 * di-log, BUKAN cookie); (2) body < 100 karakter = tersangka action id
 * kedaluwarsa → discovery + retry sekali; (3) jalur WebView TIDAK
 * langsung fallback ke HTTP lagi saat parse gagal — discovery dulu dari
 * script yang BENAR-BENAR dimuat halaman live (document.scripts +
 * script dari HTML '/' yang di-fetch di dalam WebView, jadi chunk
 * lazy-load ikut ter-cover), retry sekali dengan id baru, baru fallback;
 * (4) discovery mencatat nama action mirip "…Subscription…" + berapa
 * script berisi subscription+usage, supaya ketahuan kalau nama action
 * berubah. Catatan: action id live TIDAK bisa dicek dari VM ini
 * (egress proxy menolak muse.ai dengan 403) — verifikasi akhir hanya
 * bisa di HP user.
 *
 * BUKTI BARU (log debug HP user, 04:44 WIB — mengubah diagnosis):
 * - "WebView: jawaban bukan string": evaluateJavascript TIDAK meng-await
 *   Promise yang dikembalikan async IIFE — callback menerima objek
 *   Promise ({}), bukan string JSON. Jadi SELAMA INI jalur WebView
 *   v1.0.1 TIDAK PERNAH jalan: tiap ketuk ⟳ Kuota langsung jatuh ke
 *   jalur HTTP. v1.0.2: hasil fetch + discovery dikirim balik lewat
 *   @JavascriptInterface (window.AndroidQuota.onResult + token unik).
 * - "HTTP: server action 40e0249e… HTTP 409, body 27 karakter": action
 *   id default dari source v0.5.0 SUDAH KEDALUWARSA — server menolak
 *   dengan 409. Body 27 karakter itu hampir pasti pesan error pendek
 *   (mis. {"error":"..."}); isi persisnya kini di-log (bodyPreview).
 * - "Discovery: 40 script dicek" + "tidak menemukan action id baru":
 *   di 40 script dari HTML AWAL tidak ada "fetchSubscriptionAction"
 *   sama sekali — nama berubah/di-obfuscate, ATAU chunk-nya tidak ada
 *   di HTML awal (lazy chunk, hanya dimuat saat UI kuota/settings
 *   dirender), ATAU HTML HttpURLConnection adalah varian shell lain.
 *   v1.0.2: discovery WebView kini juga mengambil script dari halaman
 *   '/settings' + '/account' dan melacak script berisi "percentUsed".
 *   Kalau action id tetap tidak ditemukan di script yang bisa diakses,
 *   JANGAN mengarang — laporkan jujur (lihat BUILD-LOG.md).
 *
 * BUKTI BARU (log debug HP user, 19:04 WIB — v1.0.2 MASIH GAGAL):
 * - "HTTP: server action 40e0249e… HTTP 409, body 27 karakter, isi:
 *   Server Action unavailable." — ISI 27 KARAKTER SUDAH KETAHUAN:
 *   teks "Server Action unavailable." (26 karakter + newline). Server
 *   secara eksplisit menolak: action id default SUDAH MATI.
 * - "Discovery: HTML 154998 karakter" + "40 script dicek" +
 *   "'fetchSubscriptionAction' TIDAK ditemukan di 40 script; script
 *   berisi subscription+usage: 4; contoh: "onboarding","cvm_flow"],
 *   i=["activation_plans","activation_subscription_confirmation",
 *   "activation_vm_provisioning",...; nama mirip: [cvmSubscriptionExpired]"
 *   — nama fetchSubscriptionAction TIDAK ADA di HTML awal. 4 script
 *   subscription+usage itu isinya string aktivasi (bukan chunk kuota).
 * - "WebView: timeout 25 dtk — fallback jalur HTTP" — bridge v1.0.2
 *   TIDAK PERNAH callback. Penyebab paling mungkin: bridge dipasang
 *   per ketuk via addJavascriptInterface SETELAH halaman lama dimuat —
 *   objek inject WebView baru tersedia di konteks JS saat halaman itu
 *   DIMUAT, jadi window.AndroidQuota tetap undefined di halaman yang
 *   sedang berjalan.
 *
 * v1.0.3: (1) bridge STABIL dipasang SEKALI di ChatActivity.onCreate
 * SEBELUM loadUrl (installBridge), bukan per ketuk; (2) runner WebView
 * baru (runScript): hasil dikirim lewat bridge ATAU poll berkala dari
 * window['__ma_<token>'] (tidak butuh bridge sama sekali), probe
 * "bridge terlihat: ya/tidak", ping tahap, timeout JS sendiri
 * (AbortController 12 dtk) supaya fetch menggantung tidak diam;
 * (3) LANGKAH 0: scan HTML halaman (flight payload) untuk percentUsed
 * — kalau data kuota sudah dimuat halaman, tidak perlu server action;
 * (4) discovery mengumpulkan SEMUA kandidat createServerReference
 * (id + nama) dan MENCOBA kandidat bernama subscription/usage/quota
 * (maks 3) di dalam WebView maupun HTTP; (5) kalau semua gagal,
 * tampilkan kuota TERAKHIR tersimpan dengan label "terakhir dicek
 * <waktu>" (jujur, bukan mengarang) — lihat Store.formatFetchedAt.
 * Action id live tetap TIDAK bisa dicek dari VM (egress proxy menolak
 * muse.ai 403) — bukti akhir hanya dari log HP.
 *
 * RAPUH (jujur): endpoint ini TIDAK RESMI. Kalau Muse mengganti nama
 * action/field, kuota diam-diam jadi tidak ada (bukan crash) — sama
 * seperti di aplikasi aslinya.
 */
public final class QuotaFetcher {

    public static final String DEFAULT_ACTION_ID =
            "40e0249eeae158685b6a8d0c3b203f53dd4f2c7d63";

    private static final int WEBVIEW_TIMEOUT_MS = 25000;
    private static final int MAX_DISCOVERY_SCRIPTS = 40;

    public enum Status { OK, NEEDS_AUTH, ERROR }

    public static final class Result {
        public Status status = Status.ERROR;
        public String error = "";
        public Store.Quota quota = new Store.Quota();
    }

    public interface Callback {
        void onResult(Result r);
    }

    private QuotaFetcher() {}

    // =====================================================================
    // v1.0.3 — runner WebView: bridge stabil + poll (tanpa bridge)
    // =====================================================================

    /**
     * Penyebab timeout WebView v1.0.2 (bukti log HP 19:04 WIB: "WebView:
     * timeout 25 dtk" dua kali, callback tidak pernah datang): bridge
     * v1.0.2 dipasang per ketuk via addJavascriptInterface SETELAH halaman
     * lama dimuat. Objek yang di-inject Android WebView baru tersedia di
     * konteks JS halaman saat halaman itu DIMUAT — dipasang belakangan,
     * window.AndroidQuota tetap undefined di halaman yang sedang berjalan,
     * jadi .then() ke bridge tidak pernah sampai. v1.0.3: bridge dipasang
     * SEKALI di ChatActivity.onCreate SEBELUM loadUrl (installBridge),
     * plus jalur cadangan poll (hasil ditulis ke window['__ma_<token>'],
     * dibaca berkala via evaluateJavascript — ekspresi sinkron, tidak
     * butuh bridge sama sekali), plus ping tahap supaya timeout tidak
     * lagi diam.
     */
    private static final class ScriptPending {
        final Context ctx;
        final String tag;
        final String token;
        final Handler handler;
        final ScriptResult cb;
        volatile boolean done = false;
        volatile boolean bridgeSeen = false;
        volatile String lastStage = "";
        Runnable timeoutRunnable;

        ScriptPending(Context ctx, String tag, String token, Handler handler, ScriptResult cb) {
            this.ctx = ctx;
            this.tag = tag;
            this.token = token;
            this.handler = handler;
            this.cb = cb;
        }
    }

    private interface ScriptResult {
        /** json = hasil JSON (mentah) atau null kalau timeout/gagal total. */
        void onDone(String json, String via);
    }

    private static final ConcurrentHashMap<String, ScriptPending> PENDING =
            new ConcurrentHashMap<>();

    private static final class QuotaBridge {
        @JavascriptInterface
        public void onResult(String token, String json) {
            ScriptPending p = PENDING.get(token);
            if (p == null) return;
            p.handler.post(() -> finishScript(p, json, "bridge"));
        }

        @JavascriptInterface
        public void onPing(String token, String msg) {
            ScriptPending p = PENDING.get(token);
            if (p == null) return;
            p.lastStage = msg;
            p.handler.post(() -> DebugLog.log(p.ctx, "Kuota",
                    "WebView " + p.tag + ": tahap " + msg));
        }
    }

    private static final QuotaBridge BRIDGE = new QuotaBridge();

    /**
     * Pasang bridge SEKALI sebelum halaman dimuat — HARUS dipanggil dari
     * ChatActivity.onCreate sebelum loadUrl. Dipasang sesudah halaman
     * dimuat, window.AndroidQuota tidak muncul di halaman itu.
     */
    public static void installBridge(WebView webView, Context ctx) {
        if (webView == null) return;
        try {
            webView.addJavascriptInterface(BRIDGE, "AndroidQuota");
            DebugLog.log(ctx, "Kuota",
                    "WebView: bridge AndroidQuota dipasang SEBELUM halaman dimuat");
        } catch (Exception e) {
            DebugLog.log(ctx, "Kuota", "WebView: pasang bridge gagal: " + e);
        }
    }

    private static void finishScript(ScriptPending p, String json, String via) {
        if (p.done) return;
        p.done = true;
        if (p.timeoutRunnable != null) p.handler.removeCallbacks(p.timeoutRunnable);
        PENDING.remove(p.token);
        p.cb.onDone(json, via);
    }

    /** Decode nilai kembalian evaluateJavascript (string ter-encode JSON). */
    static String decodeJsString(String value) {
        if (value == null || "null".equals(value)) return null;
        try {
            Object d = new JSONTokener(value).nextValue();
            if (d instanceof String) return (String) d;
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Jalankan script JS di WebView dan kembalikan hasilnya sebagai JSON
     * string — lewat bridge (cepat) ATAU poll (cadangan, tanpa bridge).
     * asyncBody = isi fungsi async yang HARUS return JSON.stringify(...).
     * Di dalam body tersedia __maqPing('tahap') untuk log tahap.
     * Timeout: cb.onDone(null, "timeout") + log tahap terakhir.
     */
    private static void runScript(final WebView webView, final Context ctx, final String tag,
                                  final String asyncBody, final int timeoutMs,
                                  final ScriptResult cb) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(
                    () -> runScript(webView, ctx, tag, asyncBody, timeoutMs, cb));
            return;
        }
        if (webView == null) {
            DebugLog.log(ctx, "Kuota", "WebView " + tag + ": WebView null — batal");
            cb.onDone(null, "no-webview");
            return;
        }
        final String token = "t" + Math.abs(System.nanoTime());
        final Handler handler = new Handler(Looper.getMainLooper());
        final ScriptPending p = new ScriptPending(ctx, tag, token, handler, cb);
        PENDING.put(token, p);
        // Probe: apakah bridge terlihat di halaman yang sedang berjalan?
        // (Kalau "undefined", interface dipasang sesudah halaman dimuat —
        // itu bug v1.0.2 — dan yang bekerja hanya poll.)
        try {
            webView.evaluateJavascript("typeof window.AndroidQuota", value -> {
                boolean seen = value != null && value.contains("object");
                p.bridgeSeen = seen;
                DebugLog.log(ctx, "Kuota", "WebView " + tag
                        + ": bridge terlihat: " + (seen ? "ya" : "TIDAK (" + value + ")"));
            });
        } catch (Exception e) {
            DebugLog.log(ctx, "Kuota", "WebView " + tag + ": probe bridge gagal: " + e);
        }
        String js = "(function(){var T='" + token + "';"
                + "window['__ma_'+T]='';window['__maStage_'+T]='';"
                + "function __maqRep(s){window['__ma_'+T]=s;"
                + "try{if(window.AndroidQuota&&window.AndroidQuota.onResult)window.AndroidQuota.onResult(T,s);}catch(e){}}"
                + "function __maqPing(m){try{window['__maStage_'+T]=m;}catch(e){}"
                + "try{if(window.AndroidQuota&&window.AndroidQuota.onPing)window.AndroidQuota.onPing(T,m);}catch(e){}}"
                + "try{(async()=>{" + asyncBody + "})()"
                + ".then(function(r){__maqRep(r);})"
                + ".catch(function(e){__maqRep(JSON.stringify({error:String(e&&e.message?e.message:e)}));});}"
                + "catch(e){__maqRep(JSON.stringify({error:'js-sync:'+String(e&&e.message?e.message:e)}));}"
                + "})();";
        try {
            webView.evaluateJavascript(js, null);
        } catch (Exception e) {
            DebugLog.log(ctx, "Kuota", "WebView " + tag + ": evaluateJavascript gagal: " + e);
            finishScript(p, null, "eval-error");
            return;
        }
        p.timeoutRunnable = () -> {
            if (p.done) return;
            try {
                webView.evaluateJavascript("window['__maStage_" + token + "']||''", v -> {
                    String stage = decodeJsString(v);
                    DebugLog.log(ctx, "Kuota", "WebView " + tag + ": timeout "
                            + (timeoutMs / 1000) + " dtk — tahap terakhir: "
                            + (stage == null || stage.isEmpty() ? "(tidak ada)" : stage)
                            + ", bridge terlihat: " + (p.bridgeSeen ? "ya" : "tidak"));
                    finishScript(p, null, "timeout");
                });
            } catch (Exception e) {
                finishScript(p, null, "timeout");
            }
        };
        handler.postDelayed(p.timeoutRunnable, timeoutMs);
        // Poll cadangan: baca hasil dari window — tidak butuh bridge.
        final Runnable[] pollRef = new Runnable[1];
        Runnable poll = new Runnable() {
            @Override
            public void run() {
                if (p.done) return;
                try {
                    webView.evaluateJavascript("window['__ma_" + token + "']||''", value -> {
                        if (p.done) return;
                        String s = decodeJsString(value);
                        if (s != null && !s.isEmpty()) {
                            DebugLog.log(ctx, "Kuota", "WebView " + tag
                                    + ": hasil diterima via poll (bridge tidak callback)");
                            finishScript(p, s, "poll");
                        } else {
                            handler.postDelayed(pollRef[0], 700);
                        }
                    });
                } catch (Exception e) {
                    if (!p.done) handler.postDelayed(pollRef[0], 700);
                }
            }
        };
        pollRef[0] = poll;
        handler.postDelayed(poll, 700);
    }

    // ---- isi script JS (diperiksa node --check dari ekstraksi file ini) ----

    /**
     * Scan halaman (v1.0.4): kembalikan HTML mentah — ekstraksi
     * kandidat dilakukan di Java (extractScanCandidates) supaya tiap
     * field (percentUsed, label, subtext, resetsAt, topup) diambil
     * dari OBJEK YANG SAMA, bukan first-match di seluruh dokumen
     * (bug v1.0.3: angka 100% + footer "Dec 8" bisa tercampur dari
     * node yang berbeda — lihat BUILD-LOG.md v1.0.4).
     */
    private static final String JS_SCAN_BODY =
            "var __h='';try{__h=document.documentElement.outerHTML||'';}catch(__e){}"
            + "return JSON.stringify({html:__h});";

    /** Fetch server action dari dalam halaman (aid diganti __AID__). */
    private static final String JS_QUOTA_BODY =
            "__maqPing('start');"
            + "var __ctrl=new AbortController();"
            + "var __to=setTimeout(function(){__ctrl.abort();},12000);"
            + "try{"
            + "var __a=await fetch('/api/auth/check',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}',credentials:'include',signal:__ctrl.signal});"
            + "var __at=await __a.text();__maqPing('auth:'+__a.status);"
            + "var __r=await fetch('/',{method:'POST',headers:{'Content-Type':'text/plain;charset=UTF-8','Accept':'text/x-component','Next-Action':'__AID__'},body:'[{\"includeAgreement\":true}]',credentials:'include',signal:__ctrl.signal});"
            + "var __t=await __r.text();__maqPing('action:'+__r.status);"
            + "clearTimeout(__to);"
            + "return JSON.stringify({authStatus:__a.status,authBody:__at.slice(0,200),actionStatus:__r.status,body:__t});"
            + "}catch(__e){clearTimeout(__to);__maqPing('error:'+String(__e&&__e.message?__e.message:__e));"
            + "return JSON.stringify({error:String(__e&&__e.message?__e.message:__e)});}";

    /** Discovery dari script halaman live + coba kandidat createServerReference. */
    private static final String JS_DISCOVERY_BODY =
            "__maqPing('disc-start');"
            + "var __list=[];"
            + "for(var __s of document.scripts){if(__s.src)__list.push(__s.src);}"
            + "for(var __pg of ['/','/settings','/account']){"
            + "try{var __h=await (await fetch(__pg,{credentials:'include'})).text();"
            + "var __mm=__h.match(/\\/_next\\/static\\/[^\"' ]+\\.js/g)||[];"
            + "for(var __p of __mm){var __u=new URL(__p,location.origin).href;if(__list.indexOf(__u)<0)__list.push(__u);}"
            + "}catch(__e){}}"
            + "__maqPing('disc-scripts:'+__list.length);"
            + "var __foundId=null,__snippet='',__subHits=0,__subSnippet='',__similar={},__similarList=[];"
            + "var __pctScript='',__pctSnippet='';"
            + "var __cands=[],__seenCand={};"
            + "function __addCand(__id,__name){if(!__id||!__name)return;"
            + "var __k=__id+'|'+__name;if(__seenCand[__k])return;__seenCand[__k]=1;"
            + "if(__cands.length<10)__cands.push({id:__id.toLowerCase(),name:__name});}"
            + "for(var __u2 of __list){"
            + "var __t='';try{__t=await (await fetch(__u2,{credentials:'include'})).text();}catch(__e){continue;}"
            + "var __idx=__t.indexOf('fetchSubscriptionAction');"
            + "if(__idx>=0){var __w=__t.slice(Math.max(0,__idx-400),__idx+200);"
            + "if(!__snippet)__snippet=__w.slice(0,300);"
            + "var __re=/\"([0-9a-fA-F]{32,64})\"/g,__mm2,__last=null;"
            + "while((__mm2=__re.exec(__w))!==null){__last=__mm2[1];}"
            + "if(__last){__foundId=__last.toLowerCase();break;}}"
            + "var __cr=/createServerReference\\)\\(\"([0-9a-fA-F]{32,64})\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"([^\"]+)\"\\)/g,__cm;"
            + "while((__cm=__cr.exec(__t))!==null){__addCand(__cm[1],__cm[2]);}"
            + "if(!__pctScript&&__t.indexOf('percentUsed')>=0){__pctScript=__u2;"
            + "var __pi=__t.indexOf('percentUsed');__pctSnippet=__t.slice(Math.max(0,__pi-80),__pi+160);}"
            + "if(__t.indexOf('subscription')>=0&&__t.indexOf('usage')>=0){__subHits++;"
            + "if(!__subSnippet){var __si=__t.indexOf('subscription');__subSnippet=__t.slice(Math.max(0,__si-60),__si+140);}}"
            + "var __sm=__t.match(/[A-Za-z_$][A-Za-z0-9_$]*Subscription[A-Za-z0-9_$]*/g)||[];"
            + "for(var __n of __sm){if(!__similar[__n]&&__similarList.length<8){__similar[__n]=1;__similarList.push(__n);}}"
            + "}"
            + "var __trials=[],__trialOk=null;"
            + "for(var __c of __cands){"
            + "if(!/subscription|usage|quota/i.test(__c.name))continue;"
            + "if(__trials.length>=3)break;"
            + "try{var __rr=await fetch('/',{method:'POST',headers:{'Content-Type':'text/plain;charset=UTF-8','Accept':'text/x-component','Next-Action':__c.id},body:'[{\"includeAgreement\":true}]',credentials:'include'});"
            + "var __tt2=await __rr.text();"
            + "__maqPing('trial:'+__c.name+':'+__rr.status+':'+__tt2.length);"
            + "__trials.push({name:__c.name,id:__c.id,status:__rr.status,bodyLen:__tt2.length,bodyPreview:__tt2.slice(0,200)});"
            + "if(__rr.status>=200&&__rr.status<300&&__tt2.indexOf('percentUsed')>=0){__trialOk={name:__c.name,id:__c.id,body:__tt2.slice(0,2000)};break;}"
            + "}catch(__e){__maqPing('trial-error:'+__c.name);__trials.push({name:__c.name,id:__c.id,error:String(__e&&__e.message?__e.message:__e)});}"
            + "}"
            + "return JSON.stringify({scripts:__list.length,foundId:__foundId,snippet:__snippet,candidates:__cands,subHits:__subHits,subSnippet:__subSnippet,similar:__similarList,pctScript:__pctScript,pctSnippet:__pctSnippet,trials:__trials,trialOk:__trialOk});";

    // ---- scan HTML v1.0.4: kandidat per node (bukan first-match) ----

    /** Satu kemunculan percentUsed beserta field dari OBJEK YANG SAMA. */
    static final class ScanCandidate {
        int used = -1;
        String label = "";
        String subtext = "";
        String snippet = "";
        int score = 0;
        Store.Quota quota;
    }

    /** Indeks kemunculan "percentUsed" / "percent_used" berikutnya, atau -1. */
    private static int indexOfPercentUsed(String s, int from) {
        int a = s.indexOf("\"percentUsed\"", from);
        int b = s.indexOf("\"percent_used\"", from);
        if (a < 0) return b;
        if (b < 0) return a;
        return Math.min(a, b);
    }

    /**
     * Span [start, end) objek {...} terdalam yang memuat posisi pos,
     * atau null. Mencari '{' ke belakang (maks 6000 karakter) dan
     * memeriksa tiap kandidat dengan extractBalancedObject (hormati
     * string + escape) — '{' yang tutupnya sebelum pos bukan pembungkus.
     */
    static int[] enclosingObject(String s, int pos) {
        if (s == null || pos <= 0 || pos > s.length()) return null;
        int limit = Math.max(0, pos - 6000);
        for (int start = pos - 1; start >= limit; start--) {
            if (s.charAt(start) != '{') continue;
            String obj = extractBalancedObject(s, start);
            if (obj != null && start + obj.length() > pos) {
                return new int[]{start, start + obj.length()};
            }
        }
        return null;
    }

    /** Salin field dari src ke dst hanya kalau dst belum punya field itu. */
    private static void copyJsonFields(JSONObject dst, JSONObject src, String... keys) {
        if (dst == null || src == null) return;
        for (String k : keys) {
            if (dst.has(k)) continue;
            Object v = src.opt(k);
            if (v != null) {
                try { dst.put(k, v); } catch (Exception ignored) { }
            }
        }
    }

    private static final String[] SCAN_LABEL_KEYS = {
            "usageRowLabel", "usage_row_label",
            "usageRowValueLabel", "usage_row_value_label",
            "statusSubtitle", "status_subtitle",
            "usageRowFooter", "usage_row_footer",
            "subscriptionType", "subscription_type",
            "topupRowValueLabel", "topup_row_value_label",
            "topupBalance", "topup_balance", "topupTotal", "topup_total", "tier"};

    /**
     * Bangun satu kandidat dari objek "usage" (yang memuat percentUsed)
     * + objek induknya (yang memuat label/footer/topup). Field label
     * diambil dari objek usage dulu, lalu induk — TIDAK PERNAH dari
     * dokumen secara global. Logika label/nilai/subtext/topup memakai
     * mapSubscriptionValue yang sama dengan jalur server action.
     */
    private static ScanCandidate buildScanCandidate(JSONObject usage, JSONObject parent,
                                                    String flat, int pos) {
        double rawPct = optDoubleFlex(usage, "percentUsed", "percent_used");
        if (Double.isNaN(rawPct) || !Double.isFinite(rawPct)) return null;
        JSONObject synth = new JSONObject();
        copyJsonFields(synth, usage, SCAN_LABEL_KEYS);
        copyJsonFields(synth, parent, SCAN_LABEL_KEYS);
        try { synth.put("usage", usage); } catch (Exception ignored) { return null; }
        Store.Quota q = mapSubscriptionValue(synth);
        if (q == null) return null;
        ScanCandidate c = new ScanCandidate();
        c.quota = q;
        c.used = q.used;
        c.label = q.label != null ? q.label : "";
        c.subtext = q.subtext != null ? q.subtext : "";
        int start = Math.max(0, pos - 120);
        int end = Math.min(flat.length(), pos + 200);
        c.snippet = flat.substring(start, end).replace('\n', ' ').replace('\r', ' ');
        // Skor: baris mingguan (yang ditampilkan aplikasi asli) menang;
        // struktur subscription.usage yang benar juga dinilai lebih tinggi.
        int score = 0;
        if (c.subtext.toLowerCase(Locale.US).contains("weekly")) score += 10;
        if (parent != null && parent.has("usage")) score += 5;
        if (!c.label.isEmpty()) score += 3;
        if (usage.has("resetsAt") || usage.has("resets_at")) score += 2;
        if (usage.has("state")) score += 1;
        c.score = score;
        return c;
    }

    /**
     * Cari SEMUA kemunculan "percentUsed" di HTML, dan untuk tiap
     * kemunculan ambil field dari objek JSON yang memuatnya (objek
     * "usage" + objek induknya). v1.0.3 mengambil first-match tiap
     * field di SELURUH dokumen — angka dari satu node bisa tercampur
     * dengan footer dari node lain (itulah anomali 100% vs 40%).
     */
    static List<ScanCandidate> extractScanCandidates(String html) {
        List<ScanCandidate> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;
        String flat = html.replace("\\\"", "\"");
        int from = 0;
        while (true) {
            int p = indexOfPercentUsed(flat, from);
            if (p < 0) break;
            from = p + 12;
            try {
                int[] usageSpan = enclosingObject(flat, p);
                if (usageSpan == null) continue;
                JSONObject usage = new JSONObject(
                        flat.substring(usageSpan[0], usageSpan[1]));
                if (!usage.has("percentUsed") && !usage.has("percent_used")) continue;
                int[] parentSpan = enclosingObject(flat, usageSpan[0] - 1);
                JSONObject parent = null;
                if (parentSpan != null) {
                    try { parent = new JSONObject(flat.substring(parentSpan[0], parentSpan[1])); }
                    catch (Exception ignored) { }
                }
                ScanCandidate c = buildScanCandidate(usage, parent, flat, p);
                if (c != null) out.add(c);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** Pilih kandidat terbaik (skor tertinggi; seri → yang pertama di dokumen). */
    static Store.Quota chooseScanQuota(List<ScanCandidate> cands) {
        if (cands == null || cands.isEmpty()) return null;
        ScanCandidate best = null;
        for (ScanCandidate c : cands) {
            if (c == null || c.quota == null) continue;
            if (best == null || c.score > best.score) best = c;
        }
        return best != null ? best.quota : null;
    }

    /**
     * LANGKAH 0 (v1.0.4): kuota dari HTML halaman — node-aware.
     * Mencatat SEMUA kandidat ke log (angka + label + subtext + skor)
     * supaya kalau ada dua baris usage yang berbeda, ketahuan mana
     * yang dipilih dan kenapa. Mengembalikan null kalau tidak ada.
     */
    static Store.Quota parsePageHtml(Context ctx, String html) {
        List<ScanCandidate> cands = extractScanCandidates(html);
        if (cands.isEmpty()) {
            DebugLog.log(ctx, "Kuota", "Scan HTML: tidak ada percentUsed di halaman");
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cands.size(); i++) {
            ScanCandidate c = cands.get(i);
            if (i > 0) sb.append(" | ");
            sb.append("#").append(i + 1).append(": Terpakai ").append(c.used).append("%");
            if (c.label != null && !c.label.isEmpty()) sb.append(" [").append(c.label).append("]");
            if (c.subtext != null && !c.subtext.isEmpty()) sb.append(" (").append(c.subtext).append(")");
            sb.append(" skor ").append(c.score);
        }
        DebugLog.log(ctx, "Kuota", "Scan HTML: " + cands.size() + " kandidat percentUsed — " + sb);
        Store.Quota q = chooseScanQuota(cands);
        if (q != null) {
            DebugLog.log(ctx, "Kuota", "Scan HTML: dipilih Terpakai " + q.used + "%"
                    + (q.subtext != null && !q.subtext.isEmpty() ? " — " + q.subtext : ""));
        }
        return q;
    }


    /** Kandidat server action: pasangan (action id, nama) dari createServerReference. */
    static final class Candidate {
        final String id;
        final String name;

        Candidate(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    /**
     * Semua pasangan (id, nama) createServerReference di sebuah script.
     * Pola Next.js: createServerReference)("HEX","x","namaAction").
     * Fallback longgar: hex pertama + nama berhuruf terakhir di jendela
     * 600 karakter sesudah tiap createServerReference.
     */
    static List<Candidate> extractServerReferenceCandidates(String js) {
        List<Candidate> out = new ArrayList<>();
        if (js == null) return out;
        java.util.Set<String> seen = new java.util.HashSet<>();
        Matcher m = Pattern.compile(
                "createServerReference\\)\\(\\s*\"([0-9a-fA-F]{32,64})\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"([^\"]+)\"\\)")
                .matcher(js);
        while (m.find()) {
            String key = m.group(1).toLowerCase() + "|" + m.group(2);
            if (seen.add(key)) out.add(new Candidate(m.group(1).toLowerCase(), m.group(2)));
        }
        if (!out.isEmpty()) return out;
        int pos = 0;
        while (true) {
            int idx = js.indexOf("createServerReference", pos);
            if (idx < 0) break;
            String w = js.substring(idx, Math.min(js.length(), idx + 600));
            Matcher hm = Pattern.compile("\"([0-9a-fA-F]{32,64})\"").matcher(w);
            if (hm.find()) {
                String id = hm.group(1).toLowerCase();
                String rest = w.substring(hm.end());
                Matcher nm = Pattern.compile("\"([A-Za-z_$][A-Za-z0-9_$]{3,})\"").matcher(rest);
                String name = null;
                while (nm.find()) name = nm.group(1);
                if (name != null) {
                    String key = id + "|" + name;
                    if (seen.add(key)) out.add(new Candidate(id, name));
                }
            }
            pos = idx + "createServerReference".length();
        }
        return out;
    }

    // =====================================================================
    // JALUR A — fetch dari dalam WebView yang sudah login (UTAMA, v1.0.1)
    // =====================================================================

    /**
     * Ambil kuota lewat fetch() di dalam halaman muse.ai yang sudah login.
     * Harus dipanggil dari UI thread (evaluateJavascript). Kalau WebView
     * tidak sedang di muse.ai, atau fetch gagal / timeout, otomatis
     * fallback ke jalur HttpURLConnection (fetch()).
     */
    public static void fetchViaWebView(final WebView webView, final Context ctx,
                                       final Callback cb) {
        fetchViaWebViewInternal(webView, ctx, cb, false);
    }

    /**
     * Jalur A (v1.0.3): LANGKAH 0 scan HTML halaman (flight payload) —
     * kalau data kuota sudah dimuat halaman, tidak perlu server action.
     * LANGKAH 1 server action lewat runScript (bridge stabil atau poll).
     * Kalau parse gagal / body pendek / HTTP action tidak 2xx, discovery
     * dari script halaman live + retry SEKALI dengan action id baru
     * SEBELUM fallback ke jalur HTTP.
     */
    private static void fetchViaWebViewInternal(final WebView webView, final Context ctx,
                                                final Callback cb, final boolean alreadyRetried) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(
                    () -> fetchViaWebViewInternal(webView, ctx, cb, alreadyRetried));
            return;
        }
        final String url = webView != null ? webView.getUrl() : null;
        if (webView == null || url == null || !url.contains("muse.ai")) {
            DebugLog.log(ctx, "Kuota", "WebView belum di muse.ai ("
                    + (url == null ? "null" : url)
                    + ") — pakai jalur HTTP");
            fetch(ctx, cb);
            return;
        }
        DebugLog.log(ctx, "Kuota", "WebView: scan HTML halaman untuk data kuota…");
        runScript(webView, ctx, "scan", JS_SCAN_BODY, 8000, (json, via) -> {
            if (json != null) {
                // v1.0.4: JS hanya mengembalikan HTML mentah; ekstraksi
                // node-aware dilakukan di Java (parsePageHtml).
                String html = null;
                try {
                    String raw = json;
                    if (raw.startsWith("\"")) {
                        Object decoded = new JSONTokener(raw).nextValue();
                        if (decoded instanceof String) raw = (String) decoded;
                    }
                    JSONObject o = new JSONObject(raw);
                    html = o.optString("html", null);
                } catch (Exception ignored) {
                }
                Store.Quota q = html != null ? parsePageHtml(ctx, html) : null;
                if (q != null) {
                    DebugLog.log(ctx, "Kuota", "WebView: OK dari HTML halaman (tanpa server action), Terpakai " + q.used + "%");
                    Result r = new Result();
                    r.status = Status.OK;
                    r.quota = q;
                    cb.onResult(r);
                    return;
                }
            } else {
                DebugLog.log(ctx, "Kuota", "WebView scan: tidak ada hasil (" + via
                        + ") — lanjut ke server action");
            }
            runQuotaFetch(webView, ctx, cb, alreadyRetried);
        });
    }

    /** LANGKAH 1 (v1.0.3): server action lewat runScript (bridge atau poll). */
    private static void runQuotaFetch(final WebView webView, final Context ctx,
                                      final Callback cb, final boolean alreadyRetried) {
        String actionId = Store.getMuseActionId(ctx);
        if (actionId.isEmpty()) actionId = DEFAULT_ACTION_ID;
        final String aid = actionId;
        String body = JS_QUOTA_BODY.replace("__AID__", aid);
        runScript(webView, ctx, "kuota", body, WEBVIEW_TIMEOUT_MS, (json, via) -> {
            if (json == null) {
                DebugLog.log(ctx, "Kuota", "WebView kuota: tidak ada hasil (" + via
                        + ") — fallback jalur HTTP");
                fetch(ctx, cb);
                return;
            }
            DebugLog.log(ctx, "Kuota", "WebView kuota: hasil diterima via " + via);
            handleWebViewResult(ctx, webView, json, aid, alreadyRetried, cb);
        });
    }

    private static void handleWebViewResult(Context ctx, final WebView webView, String value,
                                            String actionId, final boolean alreadyRetried,
                                            Callback cb) {
        Result r = new Result();
        try {
            if (value == null || "null".equals(value)) {
                DebugLog.log(ctx, "Kuota", "WebView: jawaban kosong — fallback jalur HTTP");
                fetch(ctx, cb);
                return;
            }
            // Bridge (v1.0.2) mengirim JSON mentah ("{..."); evaluateJavascript
            // lama mengirim string ter-encode JSON ("\"{...}\""). Terima keduanya.
            String raw = value;
            if (value.startsWith("\"")) {
                Object decoded = new JSONTokener(value).nextValue();
                if (!(decoded instanceof String)) {
                    DebugLog.log(ctx, "Kuota", "WebView: jawaban bukan string (Promise tidak di-await?) — fallback jalur HTTP");
                    fetch(ctx, cb);
                    return;
                }
                raw = (String) decoded;
            }
            JSONObject outer = new JSONObject(raw);
            if (outer.has("error")) {
                DebugLog.log(ctx, "Kuota", "WebView: fetch error: " + outer.optString("error")
                        + " — fallback jalur HTTP");
                fetch(ctx, cb);
                return;
            }
            int authCode = outer.optInt("authStatus", 0);
            int actionCode = outer.optInt("actionStatus", 0);
            String body = outer.optString("body", "");
            DebugLog.log(ctx, "Kuota", "WebView: auth HTTP " + authCode
                    + ", server action HTTP " + actionCode
                    + ", body " + body.length() + " karakter, isi: " + bodyPreview(body));
            if (authCode == 401 || authCode == 403) {
                r.status = Status.NEEDS_AUTH;
                r.error = "Sesi Muse kedaluwarsa (auth check: HTTP " + authCode
                        + ") — login lagi di percakapan.";
                cb.onResult(r);
                return;
            }
            if (authCode < 200 || authCode >= 300) {
                DebugLog.log(ctx, "Kuota", "WebView: auth HTTP " + authCode
                        + " — fallback jalur HTTP");
                fetch(ctx, cb);
                return;
            }
            if (actionCode < 200 || actionCode >= 300) {
                DebugLog.log(ctx, "Kuota", "WebView: server action HTTP " + actionCode
                        + ", isi: " + bodyPreview(body));
                if (!alreadyRetried) {
                    tryWebViewDiscoveryThenRetry(webView, ctx, actionId, cb);
                } else {
                    fetch(ctx, cb);
                }
                return;
            }
            Store.Quota q = parseSubscriptionResponse(body);
            boolean shortBody = body.trim().length() < 100;
            if (q == null) {
                DebugLog.log(ctx, "Kuota", "WebView: parse gagal (body "
                        + body.length() + " karakter"
                        + (shortBody ? " — BODY PENDEK, action id kemungkinan kedaluwarsa" : "")
                        + ", action id " + actionId.substring(0, 8) + "…, isi: "
                        + bodyPreview(body) + ")");
                if (!alreadyRetried) {
                    // v1.0.2: discovery dari script halaman live + retry SEKALI
                    // dengan action id baru SEBELUM fallback ke HTTP.
                    tryWebViewDiscoveryThenRetry(webView, ctx, actionId, cb);
                } else {
                    DebugLog.log(ctx, "Kuota", "WebView: retry dengan action id baru "
                            + "juga gagal — fallback jalur HTTP");
                    fetch(ctx, cb);
                }
                return;
            }
            DebugLog.log(ctx, "Kuota", "WebView: OK, Terpakai " + q.used + "%");
            r.status = Status.OK;
            r.quota = q;
            cb.onResult(r);
        } catch (Exception e) {
            DebugLog.log(ctx, "Kuota", "WebView: hasil tidak bisa dibaca: " + e
                    + " — fallback jalur HTTP");
            fetch(ctx, cb);
        }
    }

    /**
     * 300 karakter pertama body, newline diganti spasi supaya log tetap
     * 1 baris. Aman di-log: ini ISI jawaban server action (data
     * subscription / pesan error), BUKAN cookie. Dipakai v1.0.2 karena
     * v1.0.1 hanya mencatat panjang body ("27 karakter") tanpa isinya.
     */
    static String bodyPreview(String body) {
        if (body == null) return "(null)";
        String s = body.replace('\r', ' ').replace('\n', ' ').trim();
        if (s.isEmpty()) return "(kosong)";
        if (s.length() > 300) s = s.substring(0, 300) + "…";
        return s;
    }

    /**
     * Discovery action id dari script yang BENAR-BENAR dimuat halaman
     * live (v1.0.3, lewat runScript — bridge stabil atau poll). Kalau
     * ketemu id baru yang beda, simpan + retry fetch SEKALI; kalau
     * tidak, fallback ke jalur HTTP. Timeout 45 dtk (fetch banyak script
     * bisa lama).
     */
    private static void tryWebViewDiscoveryThenRetry(final WebView webView, final Context ctx,
                                                     final String oldId, final Callback cb) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(
                    () -> tryWebViewDiscoveryThenRetry(webView, ctx, oldId, cb));
            return;
        }
        if (webView == null) {
            DebugLog.log(ctx, "Kuota", "WebView discovery: WebView null — fallback jalur HTTP");
            fetch(ctx, cb);
            return;
        }
        DebugLog.log(ctx, "Kuota", "WebView discovery: cari action id baru dari script halaman live…");
        runScript(webView, ctx, "discovery", JS_DISCOVERY_BODY, 45000, (json, via) -> {
            if (json == null) {
                DebugLog.log(ctx, "Kuota", "WebView discovery: tidak ada hasil (" + via
                        + ") — fallback jalur HTTP");
                fetch(ctx, cb);
                return;
            }
            handleDiscoveryResult(ctx, webView, json, oldId, cb);
        });
    }

    /** Hasil discovery WebView (JSON mentah dari bridge): log + retry / fallback. */
    private static void handleDiscoveryResult(Context ctx, final WebView webView, String json,
                                              String oldId, Callback cb) {
        String fresh = null;
        try {
            if (json != null && !"null".equals(json)) {
                String raw = json;
                if (json.startsWith("\"")) {
                    Object decoded = new JSONTokener(json).nextValue();
                    if (decoded instanceof String) raw = (String) decoded;
                }
                JSONObject o = new JSONObject(raw);
                if (o.has("error")) {
                    DebugLog.log(ctx, "Kuota", "WebView discovery error: " + o.optString("error"));
                } else {
                    fresh = o.optString("foundId", null);
                    if (fresh != null && fresh.isEmpty()) fresh = null;
                    JSONArray cands = o.optJSONArray("candidates");
                    StringBuilder candLog = new StringBuilder();
                    if (cands != null) {
                        for (int i = 0; i < cands.length(); i++) {
                            JSONObject c = cands.optJSONObject(i);
                            if (c == null) continue;
                            String id = c.optString("id", "");
                            String name = c.optString("name", "");
                            if (id.isEmpty() || name.isEmpty()) continue;
                            if (candLog.length() > 0) candLog.append(", ");
                            candLog.append(name).append(" (")
                                    .append(id.substring(0, Math.min(8, id.length()))).append("…)");
                        }
                    }
                    DebugLog.log(ctx, "Kuota", "WebView discovery: "
                            + o.optInt("scripts", 0) + " script dicek, "
                            + "action id baru: "
                            + (fresh == null ? "TIDAK ketemu" : fresh.substring(0, 8) + "…")
                            + ", kandidat createServerReference: "
                            + (candLog.length() == 0 ? "tidak ada" : candLog)
                            + ", script berisi subscription+usage: " + o.optInt("subHits", 0)
                            + ", nama mirip: " + o.optJSONArray("similar"));
                    String snip = o.optString("snippet", "");
                    if (!snip.isEmpty()) {
                        DebugLog.log(ctx, "Kuota", "WebView discovery cuplikan: "
                                + snip.replace('\n', ' '));
                    }
                    String subSnip = o.optString("subSnippet", "");
                    if (fresh == null && !subSnip.isEmpty()) {
                        DebugLog.log(ctx, "Kuota", "WebView discovery cuplikan subscription: "
                                + subSnip.replace('\n', ' '));
                    }
                    String pctScript = o.optString("pctScript", "");
                    if (!pctScript.isEmpty()) {
                        DebugLog.log(ctx, "Kuota", "WebView discovery: script berisi percentUsed: "
                                + pctScript + " — cuplikan: "
                                + o.optString("pctSnippet", "").replace('\n', ' '));
                    } else if (fresh == null) {
                        DebugLog.log(ctx, "Kuota", "WebView discovery: TIDAK ADA script berisi "
                                + "'percentUsed' di halaman live — logika kuota mungkin "
                                + "tidak ada di chunk yang dimuat halaman ini");
                    }
                    // v1.0.3: percobaan kandidat — kalau satu kandidat
                    // mengembalikan body berisi percentUsed, kuota langsung
                    // jadi tanpa fetch ulang.
                    JSONObject trialOk = o.optJSONObject("trialOk");
                    if (trialOk != null) {
                        String tBody = trialOk.optString("body", "");
                        Store.Quota q = parseSubscriptionResponse(tBody);
                        if (q != null) {
                            String tid = trialOk.optString("id", "");
                            if (!tid.isEmpty()) Store.saveMuseActionId(ctx, tid);
                            DebugLog.log(ctx, "Kuota", "WebView discovery: kandidat "
                                    + trialOk.optString("name", "?") + " BERHASIL — Terpakai " + q.used + "%");
                            Result r = new Result();
                            r.status = Status.OK;
                            r.quota = q;
                            cb.onResult(r);
                            return;
                        }
                    }
                    JSONArray trials = o.optJSONArray("trials");
                    if (trials != null) {
                        for (int i = 0; i < trials.length(); i++) {
                            JSONObject t = trials.optJSONObject(i);
                            if (t == null) continue;
                            if (t.has("error")) {
                                DebugLog.log(ctx, "Kuota", "WebView discovery percobaan "
                                        + t.optString("name", "?") + ": error "
                                        + t.optString("error", ""));
                                continue;
                            }
                            DebugLog.log(ctx, "Kuota", "WebView discovery percobaan "
                                    + t.optString("name", "?") + ": HTTP "
                                    + t.optInt("status", -1) + ", body "
                                    + t.optInt("bodyLen", -1) + " karakter, isi: "
                                    + bodyPreview(t.optString("bodyPreview", "")));
                        }
                    }
                }
            }
        } catch (Exception e) {
            DebugLog.log(ctx, "Kuota", "WebView discovery: hasil tidak bisa dibaca: " + e);
        }
        if (fresh != null && !fresh.equals(oldId)) {
            Store.saveMuseActionId(ctx, fresh);
            DebugLog.log(ctx, "Kuota", "WebView: retry sekali dengan action id baru ("
                    + fresh.substring(0, 8) + "…)");
            fetchViaWebViewInternal(webView, ctx, cb, true);
        } else {
            DebugLog.log(ctx, "Kuota", "WebView discovery: tidak ada action id baru "
                    + "— fallback jalur HTTP");
            fetch(ctx, cb);
        }
    }

    // =====================================================================
    // JALUR B — HttpURLConnection (fallback)
    // =====================================================================

    /** Ambil kuota Muse untuk akun yang login di WebView proses ini. */
    public static void fetch(final Context ctx, final Callback cb) {
        try {
            // Pastikan cookie WebView sudah ditulis ke penyimpanan sebelum dibaca.
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Result r = fetchSync(ctx);
            ui.post(() -> cb.onResult(r));
        }).start();
    }

    private static Result fetchSync(Context ctx) {
        Result r = new Result();
        String cookie = null;
        try {
            CookieManager.getInstance().flush();
            cookie = CookieManager.getInstance().getCookie("https://muse.ai");
        } catch (Exception e) {
            r.status = Status.ERROR;
            r.error = "Tidak bisa membaca cookie (tahap cookie): " + e.getMessage();
            DebugLog.log(ctx, "Kuota", "HTTP: baca cookie gagal: " + e);
            return r;
        }
        if (cookie == null || cookie.trim().isEmpty()) {
            r.status = Status.NEEDS_AUTH;
            r.error = "Cookie kosong (tahap cookie) — buka percakapan Muse, "
                    + "pastikan sudah login, lalu ketuk ⟳ Kuota di dalam chat.";
            DebugLog.log(ctx, "Kuota", "HTTP: cookie kosong");
            return r;
        }
        DebugLog.log(ctx, "Kuota", "HTTP: cookie ada, panjang " + cookie.length() + " karakter");
        try {
            // 1. auth check
            HttpResp authResp = postJson("https://muse.ai/api/auth/check", cookie, "{}");
            int authCode = authResp != null ? authResp.code : -1;
            String authBody = authResp != null ? authResp.body : null;
            DebugLog.log(ctx, "Kuota", "HTTP: auth check HTTP " + authCode
                    + ", body " + (authBody == null ? 0 : authBody.length()) + " karakter");
            if (authBody == null) {
                r.status = Status.ERROR;
                r.error = "Auth check: HTTP " + authCode
                        + " — tidak bisa menghubungi muse.ai (cek jaringan).";
                return r;
            }
            JSONObject auth = new JSONObject(authBody);
            if (!auth.optBoolean("ok", false)) {
                r.status = Status.NEEDS_AUTH;
                r.error = "Sesi Muse kedaluwarsa (auth check: ok=false) — login lagi di percakapan.";
                return r;
            }
            // 1b. (v1.0.3) scan HTML halaman: kalau flight payload sudah
            // berisi data kuota, tidak perlu server action. HTML ini
            // dipakai ulang oleh discovery di bawah (tidak fetch 2x).
            HttpResp homeResp = get("https://muse.ai/", cookie);
            String homeHtml = homeResp != null ? homeResp.body : null;
            if (homeHtml != null) {
                DebugLog.log(ctx, "Kuota", "HTTP: HTML halaman " + homeHtml.length()
                        + " karakter, percentUsed di HTML: "
                        + (homeHtml.contains("percentUsed") ? "YA" : "tidak"));
                // v1.0.4: scan HTML node-aware (bukan parseSubscriptionResponse
                // yang bisa salah ambil dari HTML mentah).
                Store.Quota hq = parsePageHtml(ctx, homeHtml);
                if (hq != null) {
                    DebugLog.log(ctx, "Kuota", "HTTP: OK dari HTML halaman (tanpa server action), Terpakai " + hq.used + "%");
                    r.status = Status.OK;
                    r.quota = hq;
                    return r;
                }
            }
            // 2. subscription action (coba action id tersimpan, lalu default)
            String actionId = Store.getMuseActionId(ctx);
            if (actionId.isEmpty()) actionId = DEFAULT_ACTION_ID;
            HttpResp subResp = postSubAction(cookie, actionId);
            String body = subResp != null ? subResp.body : null;
            DebugLog.log(ctx, "Kuota", "HTTP: server action " + actionId.substring(0, 8)
                    + "… HTTP " + (subResp != null ? subResp.code : -1)
                    + ", body " + (body == null ? 0 : body.length()) + " karakter, isi: "
                    + bodyPreview(body));
            if (body != null && body.trim().length() < 100) {
                DebugLog.log(ctx, "Kuota", "HTTP: BODY PENDEK (<100 karakter) — "
                        + "action id kemungkinan kedaluwarsa, jalankan discovery + retry");
            }
            Store.Quota q = body != null ? parseSubscriptionResponse(body) : null;
            if (q == null) {
                // 3. discovery: cari action id baru + kandidat createServerReference
                DiscoveryResult disc = discoverAll(ctx, cookie, homeHtml);
                String fresh = disc != null ? disc.foundId : null;
                if (fresh != null && !fresh.equals(actionId)) {
                    Store.saveMuseActionId(ctx, fresh);
                    DebugLog.log(ctx, "Kuota", "HTTP: action id baru ditemukan ("
                            + fresh.substring(0, 8) + "…), mencoba ulang");
                    subResp = postSubAction(cookie, fresh);
                    body = subResp != null ? subResp.body : null;
                    DebugLog.log(ctx, "Kuota", "HTTP: server action baru HTTP "
                            + (subResp != null ? subResp.code : -1)
                            + ", body " + (body == null ? 0 : body.length()) + " karakter, isi: "
                            + bodyPreview(body));
                    if (body != null) q = parseSubscriptionResponse(body);
                }
                if (q == null && disc != null && !disc.candidates.isEmpty()) {
                    // 3b. (v1.0.3) coba kandidat bernama subscription/usage/quota
                    q = tryCandidatesHttp(ctx, cookie, disc.candidates);
                }
                if (q == null) {
                    DebugLog.log(ctx, "Kuota", "HTTP: discovery tidak menemukan action id baru yang bisa dipakai");
                }
            }
            if (q == null) {
                r.status = Status.ERROR;
                r.error = "Server action: tidak ada data kuota di jawaban server "
                        + "(body " + (body == null ? 0 : body.length()) + " karakter, isi: "
                        + bodyPreview(body) + ") — "
                        + "buka chat Muse lalu ketuk ⟳ Kuota di dalam chat.";
                DebugLog.log(ctx, "Kuota", "HTTP: parse gagal, body "
                        + (body == null ? 0 : body.length()) + " karakter, isi: "
                        + bodyPreview(body));
                return r;
            }
            DebugLog.log(ctx, "Kuota", "HTTP: OK, Terpakai " + q.used + "%");
            r.status = Status.OK;
            r.quota = q;
            return r;
        } catch (Exception e) {
            r.status = Status.ERROR;
            r.error = "Gagal ambil kuota (tahap HTTP): " + e.getMessage();
            DebugLog.log(ctx, "Kuota", "HTTP: fetch gagal: " + e);
            return r;
        }
    }

    // ---- HTTP dasar (HttpURLConnection, tanpa library tambahan) ----

    /** Kode HTTP + body (body error pun disimpan, untuk diagnosis). */
    private static final class HttpResp {
        final int code;
        final String body;
        HttpResp(int code, String body) { this.code = code; this.body = body; }
    }

    private static HttpURLConnection open(String urlStr, String cookie) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Cookie", cookie);
        c.setRequestProperty("Origin", "https://muse.ai");
        c.setRequestProperty("Referer", "https://muse.ai/");
        c.setRequestProperty("Accept", "application/json");
        // User-Agent browser (v1.0 tidak menyetel ini → "Java/..." — sidik bot).
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36");
        c.setRequestProperty("sec-ch-ua", "\"Chromium\";v=\"136\", \"Google Chrome\";v=\"136\", \"Not.A/Brand\";v=\"99\"");
        c.setRequestProperty("sec-ch-ua-mobile", "?0");
        c.setRequestProperty("sec-ch-ua-platform", "\"Linux\"");
        c.setRequestProperty("sec-fetch-site", "same-origin");
        c.setRequestProperty("sec-fetch-mode", "cors");
        c.setRequestProperty("sec-fetch-dest", "empty");
        return c;
    }

    private static HttpResp readResp(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode();
        InputStream in = (code >= 200 && code < 300) ? c.getInputStream() : c.getErrorStream();
        if (in == null) return new HttpResp(code, null);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return new HttpResp(code, sb.toString());
        }
    }

    private static HttpResp postJson(String urlStr, String cookie, String json) throws Exception {
        HttpURLConnection c = open(urlStr, cookie);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        return readResp(c);
    }

    private static HttpResp postSubAction(String cookie, String actionId) throws Exception {
        HttpURLConnection c = open("https://muse.ai/", cookie);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Accept", "text/x-component");
        c.setRequestProperty("Content-Type", "text/plain;charset=UTF-8");
        c.setRequestProperty("next-action", actionId);
        try (OutputStream os = c.getOutputStream()) {
            os.write("[{\"includeAgreement\":true}]".getBytes(StandardCharsets.UTF_8));
        }
        return readResp(c);
    }

    private static HttpResp get(String urlStr, String cookie) throws Exception {
        HttpURLConnection c = open(urlStr, cookie);
        c.setRequestMethod("GET");
        return readResp(c);
    }

    // ---- discovery action id ----

    /** Hasil discovery HTTP: id fetchSubscriptionAction + semua kandidat createServerReference. */
    private static final class DiscoveryResult {
        String foundId;
        final List<Candidate> candidates = new ArrayList<>();
    }

    private static String discoverActionId(Context ctx, String cookie) {
        DiscoveryResult r = discoverAll(ctx, cookie, null);
        return r == null ? null : r.foundId;
    }

    /** Coba kandidat server action (nama terkait subscription/usage/quota, maks 3). */
    private static Store.Quota tryCandidatesHttp(Context ctx, String cookie, List<Candidate> candidates) {
        int tried = 0;
        for (Candidate c : candidates) {
            if (!c.name.toLowerCase().matches(".*(subscription|usage|quota).*")) continue;
            if (tried >= 3) break;
            tried++;
            try {
                HttpResp resp = postSubAction(cookie, c.id);
                String b = resp != null ? resp.body : null;
                DebugLog.log(ctx, "Kuota", "HTTP: coba kandidat " + c.name + " ("
                        + c.id.substring(0, 8) + "…): HTTP " + (resp != null ? resp.code : -1)
                        + ", body " + (b == null ? 0 : b.length()) + " karakter, isi: " + bodyPreview(b));
                Store.Quota q = b != null ? parseSubscriptionResponse(b) : null;
                if (q != null) {
                    Store.saveMuseActionId(ctx, c.id);
                    DebugLog.log(ctx, "Kuota", "HTTP: kandidat " + c.name + " BERHASIL");
                    return q;
                }
            } catch (Exception e) {
                DebugLog.log(ctx, "Kuota", "HTTP: coba kandidat " + c.name + " gagal: " + e);
            }
        }
        if (tried == 0) {
            DebugLog.log(ctx, "Kuota", "HTTP: tidak ada kandidat bernama subscription/usage/quota untuk dicoba");
        }
        return null;
    }

    private static boolean containsCandidate(List<Candidate> list, Candidate c) {
        for (Candidate x : list) {
            if (x.id.equals(c.id) && x.name.equals(c.name)) return true;
        }
        return false;
    }

    private static DiscoveryResult discoverAll(Context ctx, String cookie, String html) {
        DiscoveryResult out = new DiscoveryResult();
        try {
            if (html == null) {
                HttpResp resp = get("https://muse.ai/", cookie);
                html = resp != null ? resp.body : null;
                if (html == null) {
                    DebugLog.log(ctx, "Kuota", "Discovery: GET / gagal (HTTP "
                            + (resp != null ? resp.code : -1) + ")");
                    return out;
                }
            }
            DebugLog.log(ctx, "Kuota", "Discovery: HTML " + html.length() + " karakter");
            // Cari juga langsung di HTML (script inline / payload RSC).
            String fromHtml = extractActionIdFromScript(html);
            if (fromHtml != null) {
                DebugLog.log(ctx, "Kuota", "Discovery: action id ketemu di HTML");
                out.foundId = fromHtml;
                return out;
            }
            for (Candidate c : extractServerReferenceCandidates(html)) {
                if (!containsCandidate(out.candidates, c)) out.candidates.add(c);
            }
            List<String> paths = new ArrayList<>();
            int from = 0;
            while (paths.size() < MAX_DISCOVERY_SCRIPTS) {
                int idx = html.indexOf("/_next/static/", from);
                if (idx < 0) break;
                String sub = html.substring(idx);
                int end = -1;
                for (int i = 0; i < sub.length(); i++) {
                    char ch = sub.charAt(i);
                    if (ch == '"' || ch == '\'') { end = i; break; }
                }
                if (end < 0) break;
                String path = sub.substring(0, end);
                if (path.endsWith(".js") && !paths.contains(path)) paths.add(path);
                from = idx + end;
            }
            DebugLog.log(ctx, "Kuota", "Discovery: " + paths.size() + " script dicek");
            boolean needleSeen = false;
            List<String> similar = new ArrayList<>();
            int subHits = 0;
            String subSnippet = "";
            for (String path : paths) {
                HttpResp jsResp = get("https://muse.ai" + path, cookie);
                String js = jsResp != null ? jsResp.body : null;
                if (js == null) continue;
                if (js.contains("fetchSubscriptionAction")) needleSeen = true;
                if (js.contains("subscription") && js.contains("usage")) {
                    subHits++;
                    if (subSnippet.isEmpty()) {
                        int i = js.indexOf("subscription");
                        subSnippet = js.substring(Math.max(0, i - 60),
                                Math.min(js.length(), i + 140)).replace('\n', ' ');
                    }
                }
                for (String n : findSimilarActionNames(js)) {
                    if (!similar.contains(n) && similar.size() < 8) similar.add(n);
                }
                for (Candidate c : extractServerReferenceCandidates(js)) {
                    if (!containsCandidate(out.candidates, c)) out.candidates.add(c);
                }
                String id = extractActionIdFromScript(js);
                if (id != null) {
                    out.foundId = id;
                    return out;
                }
            }
            // v1.0.2: kalau nama action tidak ada sama sekali, catat buktinya
            // (bukan diam-diam null) — dari log ketahuan apakah nama berubah.
            // v1.0.3: tambahkan daftar kandidat createServerReference.
            StringBuilder candLog = new StringBuilder();
            for (Candidate c : out.candidates) {
                if (candLog.length() > 0) candLog.append(", ");
                candLog.append(c.name).append(" (").append(c.id.substring(0, 8)).append("…)");
                if (candLog.length() > 600) break;
            }
            DebugLog.log(ctx, "Kuota", "Discovery: 'fetchSubscriptionAction' "
                    + (needleSeen ? "ADA di script tapi tidak ada hex di dekatnya"
                    : "TIDAK ditemukan di " + paths.size() + " script")
                    + "; script berisi subscription+usage: " + subHits
                    + (subSnippet.isEmpty() ? "" : "; contoh: " + subSnippet)
                    + "; nama mirip: " + similar
                    + "; kandidat createServerReference: "
                    + (candLog.length() == 0 ? "tidak ada" : candLog));
        } catch (Exception e) {
            DebugLog.log(ctx, "Kuota", "Discovery: gagal: " + e);
        }
        return out;
    }

    /**
     * Nama-nama mirip "…Subscription…" di sebuah script — bukti kalau nama
     * action server berubah (v1.0.2). Contoh: fetchSubscriptionStatus,
     * getSubscriptionUsage.
     */
    static List<String> findSimilarActionNames(String js) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[A-Za-z_$][A-Za-z0-9_$]*Subscription[A-Za-z0-9_$]*")
                .matcher(js);
        while (m.find()) {
            String n = m.group();
            if (!out.contains(n)) out.add(n);
        }
        return out;
    }

    /**
     * Cari action id di sekitar SEMUA kemunculan "fetchSubscriptionAction".
     * Jendela 400 karakter sebelum + 200 sesudah (v1.0: hanya 220 sebelum,
     * kemunculan pertama saja). Pola di build yang sudah terbukti:
     * createServerReference)("40e0…","x","fetchSubscriptionAction").
     */
    static String extractActionIdFromScript(String js) {
        final String needle = "fetchSubscriptionAction";
        int searchFrom = 0;
        while (true) {
            int pos = js.indexOf(needle, searchFrom);
            if (pos < 0) return null;
            int start = Math.max(0, pos - 400);
            int end = Math.min(js.length(), pos + needle.length() + 200);
            String window = js.substring(start, end);
            int ref = window.lastIndexOf("createServerReference");
            String tail = ref >= 0 ? window.substring(ref) : window;
            // cari string hex 32-64 karakter, dari belakang
            String[] parts = tail.split("\"");
            for (int i = parts.length - 1; i >= 0; i--) {
                String p = parts[i];
                if (p.length() >= 32 && p.length() <= 64 && p.matches("[0-9a-fA-F]+")) {
                    return p.toLowerCase();
                }
            }
            searchFrom = pos + needle.length();
        }
    }

    // ---- parse respons subscription (port map_muse_subscription_value) ----

    /**
     * Parse respons RSC, 3 lapis fallback:
     * 1. per baris, cari rekursif kedalaman <= 4 (sama seperti Rust);
     * 2. kalau tidak ketemu, ulangi kedalaman <= 8 (respons asli bisa
     *    lebih bersarang dari harness sintetis v1.0);
     * 3. cari substring "subscription" (termasuk versi ter-escape
     *    \"subscription\" di dalam payload flight) di seluruh body,
     *    potong objek JSON seimbangnya, lalu parse.
     * Tangani juga prefix baris RSC ("0:", "1:", "self.__next_f.push(...").
     */
    static Store.Quota parseSubscriptionResponse(String body) {
        if (body == null || body.isEmpty()) return null;
        for (int maxDepth : new int[]{4, 8}) {
            for (String line : body.split("\n")) {
                String t = line.trim();
                int start = -1;
                for (int i = 0; i < t.length(); i++) {
                    char ch = t.charAt(i);
                    if (ch == '{' || ch == '[') { start = i; break; }
                }
                if (start < 0) continue;
                try {
                    JSONObject v = new JSONObject(t.substring(start));
                    Store.Quota q = findInValue(v, 0, maxDepth);
                    if (q != null) return q;
                } catch (Exception ignored) {
                }
                try {
                    JSONArray v = new JSONArray(t.substring(start));
                    Store.Quota q = findInArray(v, 0, maxDepth);
                    if (q != null) return q;
                } catch (Exception ignored) {
                }
            }
        }
        return parseFromSubscriptionText(body);
    }

    /** Fallback 3: potong objek "subscription" dari teks mentah (bisa ter-escape). */
    static Store.Quota parseFromSubscriptionText(String body) {
        try {
            String flat = body.replace("\\\"", "\"");
            int idx = flat.indexOf("\"subscription\"");
            if (idx < 0) return null;
            int colon = flat.indexOf(':', idx);
            if (colon < 0) return null;
            int brace = flat.indexOf('{', colon);
            if (brace < 0) return null;
            String objJson = extractBalancedObject(flat, brace);
            if (objJson == null) return null;
            JSONObject wrapper = new JSONObject();
            wrapper.put("subscription", new JSONObject(objJson));
            return findInValue(wrapper, 0, 8);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Ambil objek JSON seimbang mulai dari '{' (hormati string + escape). */
    static String extractBalancedObject(String s, int openIdx) {
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        for (int i = openIdx; i < s.length(); i++) {
            char c = s.charAt(i);
            if (esc) { esc = false; continue; }
            if (c == '\\') { if (inStr) esc = true; continue; }
            if (c == '"') { inStr = !inStr; continue; }
            if (inStr) continue;
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return s.substring(openIdx, i + 1);
            }
        }
        return null;
    }

    private static Store.Quota findInArray(JSONArray arr, int depth, int maxDepth) {
        if (depth > maxDepth) return null;
        for (int i = 0; i < arr.length(); i++) {
            try {
                Object o = arr.get(i);
                Store.Quota q = null;
                if (o instanceof JSONObject) q = findInValue((JSONObject) o, depth + 1, maxDepth);
                else if (o instanceof JSONArray) q = findInArray((JSONArray) o, depth + 1, maxDepth);
                if (q != null) return q;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static Store.Quota findInValue(JSONObject val, int depth, int maxDepth) {
        if (depth > maxDepth) return null;
        Store.Quota q = mapSubscriptionValue(val);
        if (q != null) return q;
        Iterator<String> keys = val.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            try {
                Object o = val.get(k);
                Store.Quota found = null;
                if (o instanceof JSONObject) found = findInValue((JSONObject) o, depth + 1, maxDepth);
                else if (o instanceof JSONArray) found = findInArray((JSONArray) o, depth + 1, maxDepth);
                if (found != null) return found;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String optStr(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, null);
            if (v != null) {
                v = v.trim();
                if (!v.isEmpty()) return v;
            }
        }
        return null;
    }

    /** Angka boleh berupa Number atau String ("39", "39.0"). */
    private static double optDoubleFlex(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v instanceof String) {
                try { return Double.parseDouble(((String) v).trim()); }
                catch (Exception ignored) { }
            }
        }
        return Double.NaN;
    }

    private static Store.Quota mapSubscriptionValue(JSONObject node) {
        try {
            JSONObject s = node;
            if (node.has("subscription")) {
                JSONObject sub = node.optJSONObject("subscription");
                if (sub != null && sub.has("usage")) s = sub;
                else return null;
            }
            JSONObject u = s.optJSONObject("usage");
            if (u == null) return null;
            boolean hasKeys = u.has("state") || u.has("percentUsed") || u.has("percent_used")
                    || u.has("quotaStatus") || u.has("quota_status");
            if (!hasKeys) return null;

            String subType = optStr(s, "subscriptionType", "subscription_type");
            String tierName = null;
            JSONObject tier = s.optJSONObject("tier");
            if (tier != null) tierName = optStr(tier, "name");
            String planLabel = optStr(s, "usageRowLabel", "usage_row_label");
            if (planLabel == null) planLabel = tierName;
            if (planLabel == null) {
                if ("PAID".equals(subType)) planLabel = "Paket berbayar";
                else if ("COMPLIMENTARY".equals(subType)) planLabel = "Paket hadiah";
                else if ("FREE".equals(subType)) planLabel = "Free plan";
                else planLabel = "Paket dasar";
            }

            String state = optStr(u, "state");
            String qStatus = optStr(u, "quotaStatus", "quota_status");
            double rawPct = optDoubleFlex(u, "percentUsed", "percent_used");
            Integer used = null;
            if (!"UNLIMITED".equals(state)) {
                if (!Double.isNaN(rawPct) && Double.isFinite(rawPct)) {
                    used = (int) Math.round(Math.max(0, Math.min(100, rawPct)));
                } else if ("DEPLETED".equals(qStatus)) {
                    used = 100;
                }
            }

            String planValue = optStr(s, "usageRowValueLabel", "usage_row_value_label");
            if (planValue == null) {
                if ("UNLIMITED".equals(state)) planValue = "Kuota tanpa batas";
                else if (used != null) planValue = "Terpakai " + used + "%";
                else if ("DEPLETED".equals(qStatus)) planValue = "Sudah habis";
                else if ("LOW".equals(qStatus)) planValue = "Kuota hampir habis";
                else planValue = "Kuota cukup";
            }

            String subtext = optStr(s, "statusSubtitle", "status_subtitle",
                    "usageRowFooter", "usage_row_footer");
            if (subtext == null) {
                double ts = optDoubleFlex(u, "resetsAt", "resets_at");
                if (!Double.isNaN(ts)) subtext = formatResetEpoch(ts);
            }

            Store.Quota q = new Store.Quota();
            q.used = used != null ? used : -1;
            q.label = planLabel;
            q.value = planValue;
            q.subtext = subtext != null ? subtext : "";
            // top-up (token tambahan, tidak pernah kedaluwarsa)
            String topupVal = optStr(s, "topupRowValueLabel", "topup_row_value_label");
            double topupBal = optDoubleFlex(s, "topupBalance", "topup_balance");
            double topupTot = optDoubleFlex(s, "topupTotal", "topup_total");
            if (topupVal != null || (!Double.isNaN(topupTot) && topupTot > 0)) {
                Integer extraUsed = null;
                if (!Double.isNaN(topupTot) && topupTot > 0 && !Double.isNaN(topupBal)) {
                    extraUsed = (int) Math.round(
                            Math.max(0, Math.min(100, ((topupTot - topupBal) / topupTot) * 100)));
                }
                q.extraUsed = extraUsed != null ? extraUsed : -1;
                // extraValue = sisa saldo top-up ("31B token tersisa"),
                // BUKAN persen terpakai (itu sudah di extraUsed).
                if (topupVal != null) q.extraValue = topupVal;
                else if (!Double.isNaN(topupBal)) q.extraValue = formatTokens(topupBal) + " token tersisa";
                else q.extraValue = "";
            }
            return q;
        } catch (Exception e) {
            return null;
        }
    }

    /** 31_000_000_000 -> "31B", 1_500_000 -> "1,5 jt", 2500 -> "2,5 rb". */
    private static String formatTokens(double v) {
        if (v >= 1_000_000_000) return trim1(v / 1_000_000_000) + "B";
        if (v >= 1_000_000) return trim1(v / 1_000_000) + " jt";
        if (v >= 1_000) return trim1(v / 1_000) + " rb";
        return String.valueOf((long) v);
    }

    private static String trim1(double v) {
        String s = String.format(java.util.Locale.US, "%.1f", v).replace(".0", "");
        return s.replace('.', ',');
    }

    /** resetsAt (epoch detik/ms) -> teks Indonesia. Dipakai HANYA kalau server tidak memberi teks reset. */
    private static String formatResetEpoch(double rawTs) {
        if (rawTs <= 1_000_000_000) return null;
        long secs = rawTs > 100_000_000_000L ? Math.round(rawTs / 1000.0) : Math.round(rawTs);
        long now = System.currentTimeMillis() / 1000;
        long diff = secs - now;
        if (diff <= 60) return "Segera reset";
        long mins = (diff + 59) / 60;
        if (mins < 60) return "Reset sekitar " + mins + " menit lagi";
        long hours = mins / 60;
        if (hours < 24) return "Reset sekitar " + hours + " jam lagi";
        long days = (hours + 11) / 24;
        return "Reset sekitar " + days + " hari lagi";
    }
}
