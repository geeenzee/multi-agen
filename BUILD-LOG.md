# BUILD-LOG — Multi Agen v1.0.0 (native ringan)

Aplikasi: **Multi Agen** — package `id.multiagen.app`, versionCode 1, versionName 1.0.0,
minSdk 24, targetSdk/compileSdk 36. Basis: fork/adaptasi AI G
(`~/workspace/muse-web-wrapper/`, Java + WebView) — BUKAN dari nol, BUKAN Tauri.
Proyek: `~/workspace/multi-agent-native/` (AI G asli tidak disentuh).

## Build

Perintah (sama seperti AI G, BUILD-NOTES.md):
```
cd ~/workspace/multi-agent-native
JAVA_HOME=/home/hatch/jdk17 \
JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true -Djava.net.preferIPv6Addresses=false" \
/home/hatch/gradle-8.9/bin/gradle --no-daemon assembleDebug   # / assembleRelease
```
Gradle 8.9, JDK 17 (`~/jdk17`), SDK `~/Android/Sdk` (build-tools 36.0.0).
Satu-satunya dependency: `androidx.appcompat:appcompat:1.7.0`.
Signing: **debug saja** (`debug.keystore` proyek, password standar "android") —
release build juga memakai debug signing; TIDAK ada keystore release.

## Hasil

### Debug — BERHASIL 2026-12-08 ~09:31 WIB (build ke-2, 1m 23s)
- `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk` — **3,1 MB**
  SHA-256: `1569d2fa4a80e25426a0209761ac02aa8e34c817dfbf1c747d89838d4acdf9ab`
- `app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk` — **3,1 MB**
- Build pertama GAGAL (11 error compile di Store.java: `JSONObject.put()`
  melempar JSONException checked di luar blok try) — diperbaiki dengan helper
  `putQuiet()`, build ke-2 sukses.
- Manifest terverifikasi via `aapt2 dump badging`: package `id.multiagen.app`,
  versionCode 1, versionName 1.0.0, minSdk 24, targetSdk 36, label "Multi Agen",
  permission INTERNET, RECORD_AUDIO, CAMERA, MODIFY_AUDIO_SETTINGS,
  ACCESS_NETWORK_STATE, WAKE_LOCK.

### Release (R8/minify + shrinkResources, debug signing) — BERHASIL 2026-12-08 ~09:33 WIB
- `app/build/outputs/apk/release/app-arm64-v8a-release.apk` — **653 KB**
  SHA-256: `a35d539a360b6aeccc1b46f0478476eede5e24ce93c36289885da149080f8edb`
- `app/build/outputs/apk/release/app-armeabi-v7a-release.apk` — **653 KB**
  SHA-256: `a35d539a360b6aeccc1b46f0478476eede5e24ce93c36289885da149080f8edb`
  (kedua ABI hash-nya sama — tidak ada native lib, hanya dex + resource)
- Target ukuran 6–7 MB (mentok ~8 MB): **TERLAMPAUI ke bawah** — jauh lebih
  kecil dari target karena hanya ada 1 dependency dan tanpa aset Zee/proxy/Drive.
- Manifest release terverifikasi: package/version/minSdk/target sama seperti debug.
  Isi APK: 1x classes.dex (654 KB), `apksigner verify` lolos, signer
  CN=Android Debug (debug signing, sesuai spek).

## v1.0.1 — perbaikan kuota Muse (GAGAL di HP, laporan user 2026-12-08 ~04:10 WIB)

### Diagnosis (dari bukti kode — tidak ada log HP dari user, jadi penyebab pasti belum bisa dipastikan)

v1.0 gagal secara diam-diam: `QuotaFetcher.readBody()` membuang kode HTTP
(401/403/non-2xx → `null` tanpa mencatat kodenya), dan hampir tidak ada
baris DebugLog di `fetchSync()` — jadi dari HP tidak bisa dibedakan apakah
gagal di cookie, auth check, server action, discovery, atau parse. Pesan
error ke user pun generik ("Kuota tidak ditemukan..."). Itu cacat diagnosis
utama yang diperbaiki di v1.0.1: setiap tahap sekarang dicatat + disebut
di pesan error.

Penyebab paling mungkin, urut:
1. **Jalur HttpURLConnection diblokir / cookie tidak lengkap.** Permintaan
   dikirim dengan TLS + User-Agent Java (`HttpURLConnection` tidak menyetel
   User-Agent → `Java/<versi>`), header `sec-ch-ua-*` macOS yang tidak
   konsisten dengan UA itu, dan cookie diambil lewat
   `CookieManager.getCookie()` — cookie sesi Muse (HttpOnly/Secure, mungkin
   di domain turunan) bisa tidak ikut terkirim utuh, atau Cloudflare
   menolak sidik TLS Java. Aplikasi asli (Tauri/reqwest, Rust TLS) dan
   WebView (Chromium) tidak kena masalah ini. Bukti kode: `open()` tidak
   menyetel User-Agent sama sekali; tidak ada `flush()` sebelum baca cookie.
2. **Action id default kedaluwarsa + discovery rapuh.** Discovery v1.0 hanya
   memeriksa 12 script pertama, jendela pencarian hanya 220 karakter sebelum
   `fetchSubscriptionAction`, dan tidak pernah mencari di HTML itu sendiri.
   Kalau HTML yang didapat `HttpURLConnection` adalah halaman challenge/
   login tanpa script yang dicari, discovery diam-diam gagal.
3. **Respons RSC asli bisa lebih dalam / berbeda bentuk dari harness sintetis.**
   Parser v1.0 berhenti di kedalaman 4 (sama seperti Rust — tapi harness v1.0
   hanya menguji bentuk yang diasumsikan), dan tidak menangani data
   subscription yang terbungkus sebagai string JSON ter-escape di dalam
   payload flight (`self.__next_f.push(...)` / `\"subscription\"`).
4. **Proses yang salah untuk akun 2/3.** Kuota dari MainActivity hanya bisa
   membaca cookie akun 1 (proses utama); ⚡ akun 2/3 sudah diarahkan buka
   chat, tapi tidak ada jalur WebView di sana sebelumnya.

### Perbaikan v1.0.1

- **Jalur UTAMA baru: fetch server action dari DALAM WebView yang sudah login**
  (`QuotaFetcher.fetchViaWebView`, dipakai tombol ⟳ Kuota di ChatActivity):
  `fetch()` dipanggil dari halaman muse.ai sendiri → cookie (termasuk
  HttpOnly) otomatis terkirim, UA + TLS Chromium, origin benar. Hasil
  dikembalikan via `evaluateJavascript`, di-parse dengan parser yang sama.
  Timeout 25 dtk → fallback ke jalur HTTP. Berlaku untuk akun 1 (proses
  utama) dan akun 2/3 (dari ChatActivity prosesnya masing-masing).
- **Jalur HTTP tetap ada sebagai fallback** (dipakai MainActivity ⚡ + kalau
  WebView gagal), dengan perbaikan: `CookieManager.flush()` sebelum baca
  cookie; log tiap tahap (cookie ada/tidak + panjangnya — JANGAN isi cookie,
  kode HTTP auth check, kode HTTP server action + panjang body, discovery,
  parse); pesan error menyebut tahap yang gagal.
- **Discovery diperkuat:** periksa SEMUA script `/_next/static/*.js` (maks 40,
  dulu 12); cari juga di HTML itu sendiri; jendela pencarian 400 karakter
  sebelum + 200 sesudah `fetchSubscriptionAction`, semua kemunculan, bukan
  hanya yang pertama.
- **Parse diperkuat:** fallback kedalaman 8 kalau kedalaman 4 tidak ketemu;
  fallback substring — cari `"subscription"` (termasuk versi ter-escape
  `\"subscription\"`) di seluruh body, potong objek JSON seimbang dari sana;
  angka (`percentUsed`, `resetsAt`, top-up) juga diterima dalam bentuk string.
- Versi naik ke 1.0.1 (versionCode 2).

### Hasil build v1.0.1 + tes harness (2026-12-08 ~11:19 WIB)

- Release (R8/minify, debug signing) — BERHASIL, 5m 1s:
  `app/build/outputs/apk/release/app-arm64-v8a-release.apk` — **655 KB**,
  SHA-256 `4dcbdc9d37b06579e8fc9daa77332c230adcdaca27faff709ca01ba2044f04f3`,
  package `id.multiagen.app`, versionCode 2, versionName 1.0.1, minSdk 24,
  targetSdk 36, label "Multi Agen". `apksigner verify`: v2 scheme true,
  1 signer (debug). armeabi-v7a juga 655 KB.
- Harness parser (kode ASLI QuotaFetcher + Store + Providers, dikompilasi
  dengan javac + org.json asli dari cache Gradle, `/tmp/quota-harness/`):
  **12/12 lolos** — (1) RSC sintetis v1.0 tetap lolos (used 39, Free plan,
  subtext server, Extra 0% · 31B); (2) bersarang depth 6 — v1.0 GAGAL
  (depth 4), v1.0.1 lolos; (3) string JSON ter-escape — v1.0 GAGAL, v1.0.1
  lolos (fallback substring); (4) percentUsed string "63"; (5) tanpa data
  → null; (6) UNLIMITED; (7) resetsAt epoch → "Reset sekitar 6 hari lagi";
  (8) `self.__next_f.push` ter-escape; (9) discovery pola Rust;
  (10) discovery id 300 karakter sebelum nama — v1.0 GAGAL (jendela 220),
  v1.0.1 lolos; (11) discovery kemunculan ke-2; (12) balanced object dengan
  kurung kurawal di dalam string.
- Yang BELUM bisa dibuktikan tanpa cookie login user: apakah jalur WebView
  benar-benar mendapat respons kuota dari server Muse di HP (butuh sesi
  login asli — tidak ada di VM ini). Jalur WebView adalah jalur yang sama
  persis dengan yang dipakai aplikasi asli di WebView-nya (fetch dari
  origin muse.ai), jadi peluangnya jauh lebih besar daripada jalur HTTP
  v1.0 — tapi tetap harus dites di HP.

### Tes tercepat di HP (v1.0.1)

1. Install APK v1.0.1 menimpa v1.0.0 (package sama).
2. Buka akun Muse → di dalam chat, ketuk **⟳ Kuota** (jalur WebView baru).
   Kalau berhasil: toast "Terpakai X%" + kartu akun di Messages menampilkan
   bar + teks reset.
3. Kalau masih gagal: buka tab **Saya → Log debug**, salin baris-baris
   `[Kuota]` dan kirim ke asisten. Baris itu menyebut tahap persisnya,
   mis. "WebView: auth HTTP 401", "HTTP: cookie kosong",
   "Server action: tidak ada data kuota (body N karakter)" — dari situ
   langsung ketahuan tahap mana yang gagal, tanpa tebak-tebakan.
4. Tes juga ⚡ dari Messages (jalur HTTP fallback) — boleh gagal di sana
   selama ⟳ Kuota di chat berhasil; laporkan keduanya.
5. Akun Muse ke-2: buka chat akun 2 → ⟳ Kuota di sana (prosesnya sendiri).

## v1.0.2 — kuota Muse MASIH GAGAL di HP (bukti baru: toast + log debug user)

### Bukti baru dari HP user

**Toast (screenshot 2026-12-08 04:41 WIB):** "Server action: tidak ada data
kuota di jawaban server (body 27 karakter)" — dari jalur HTTP fallback.

**Log debug (screenshot 2026-12-08 04:44 WIB, v1.0.1, dua percobaan 04:39 +
04:40, isinya sama):**
- "HTTP: cookie kosong" (04:36, sebelum login / auto-fetch Messages — abaikan).
- **"WebView: jawaban bukan string — fallback jalur HTTP"** ← jalur WebView
  v1.0.1 TIDAK PERNAH jalan.
- "HTTP: cookie ada, panjang 2625 karakter" — cookie OK.
- "HTTP: auth check HTTP 200, body 342 karakter" — auth OK.
- **"HTTP: server action 40e0249e… HTTP 409, body 27 karakter"** — action id
  default SUDAH KEDALUWARSA, server menolak dengan 409.
- "Discovery: HTML 172651 karakter" + "Discovery: 40 script dicek" +
  "HTTP: discovery tidak menemukan action id baru" — discovery HTTP GAGAL
  TOTAL: di 40 script dari HTML awal TIDAK ADA "fetchSubscriptionAction".
- Layar Saya masih menulis "Multi Agen v1.0.0" padahal kode v1.0.1 — label
  versi di UI hardcode.

### Diagnosis v1.0.2 (apa arti bukti itu)

1. **WebView rusak karena Promise (penyebab #1, baru ketahuan dari log).**
   `evaluateJavascript` TIDAK meng-await Promise yang dikembalikan async
   IIFE `(async()=>{...})()` — callback menerima objek Promise (`{}`),
   bukan string hasil `JSON.stringify`. Buktinya: log "jawaban bukan
   string". Artinya SEMUA ketuk ⟳ Kuota di v1.0.1 langsung jatuh ke jalur
   HTTP — jalur yang "diperbaiki" v1.0.1 itu tidak pernah sekalipun
   dieksekusi di HP. Ini menjelaskan kenapa v1.0.1 gagal persis seperti
   v1.0.0.
2. **Action id default kedaluwarsa (terbukti, bukan dugaan).** Server
   mengembalikan HTTP **409** untuk action id `40e0249e…` dari source
   v0.5.0. Body 27 karakter itu hampir pasti pesan error pendek (mis.
   `{"error":"..."}` — 26 karakter + newline = 27; atau satu baris RSC
   minimal `0:["$","$L1",null,{"x":1}]` + newline = 27 — harness tes 13
   membuktikan keduanya berpanjang tepat 27 dan parse → null). Isi
   persisnya kini di-log (lihat perbaikan di bawah), jadi percobaan
   berikutnya tidak perlu menebak lagi.
3. **Discovery HTTP gagal total — nama tidak ada di HTML awal.** Tiga
   kemungkinan: (a) nama action berubah / di-obfuscate di build Muse
   sekarang; (b) chunk yang berisi action itu lazy-load — hanya dimuat
   saat UI kuota/settings dirender, tidak ada di HTML awal; (c) HTML
   yang didapat `HttpURLConnection` adalah varian shell yang berbeda.
   Karena itu discovery v1.0.2 pindah ke script yang BENAR-BENAR dimuat
   halaman live (document.scripts di WebView) + halaman '/settings' dan
   '/account'.
4. **Action id live TIDAK bisa dicek dari VM ini.** Egress proxy VM
   menolak `muse.ai` dengan 403 (CONNECT tunnel failed) — curl langsung
   maupun via proxy sama-sama gagal. Jadi tidak ada cara menguji action
   id baru dari VM; verifikasi akhir hanya bisa di HP user.

### Perbaikan v1.0.2

- **WebView lewat bridge, bukan nilai kembalian evaluateJavascript.**
  Hasil fetch + discovery dikirim balik lewat `@JavascriptInterface`
  (`window.AndroidQuota.onResult(token, json)` + token unik per panggilan;
  bridge dipasang per panggilan via `addJavascriptInterface`). `Promise`
  di-`.then()`-kan ke bridge. `handleWebViewResult` / `handleDiscoveryResult`
  menerima JSON mentah dari bridge (juga tetap menerima string ter-encode
  JSON dari jalur lama). Kedua snippet JS diekstrak dari file Java asli
  dan lolos `node --check`.
- **Discovery WebView sebelum fallback HTTP (dulu: langsung fallback).**
  Kalau parse gagal / body pendek / HTTP action tidak 2xx, discovery
  dulu dari script halaman live (document.scripts + script dari HTML
  '/', '/settings', '/account' yang di-fetch di dalam WebView), retry
  SEKALI dengan id baru, baru fallback ke HTTP. Juga melacak script
  pertama berisi "percentUsed" (chunk kuota bisa dikenali dari field itu
  meski nama action berubah) — URL + cuplikannya di-log.
- **Isi body kini di-log (bukan cuma panjangnya).** `bodyPreview()`: 300
  karakter pertama, newline diganti spasi, di DebugLog + di pesan error
  ke user ("isi: `...`"). Body < 100 karakter = tersangka action id
  kedaluwarsa → discovery + retry. Isi body kuota aman di-log — BUKAN
  cookie (cookie TIDAK PERNAH di-log).
- **Discovery HTTP mencatat bukti kalau nama tidak ada:** nama mirip
  "…Subscription…" (helper `findSimilarActionNames`), jumlah script
  berisi subscription+usage + cuplikannya, dan apakah
  "fetchSubscriptionAction" ada di script tapi tanpa hex di dekatnya.
- **Label versi di tab Saya tidak hardcode lagi** — diambil dari
  PackageManager (`versionName` dari manifest). v1.0.1 tampil "v1.0.0"
  karena hardcode di `MainActivity.renderMe()`.
- Versi naik ke 1.0.2 (versionCode 3). AI G dan Tauri tidak disentuh.

### Hasil build v1.0.2 + tes harness (2026-12-08 ~11:51 WIB)

- Release (R8/minify, debug signing) — BERHASIL, 1m 51s:
  `app/build/outputs/apk/release/app-arm64-v8a-release.apk` — **659 KB**,
  SHA-256 `74d885e56bb62fc013288e4724200b6bdbb68724e3a8aadc595960ca63672d37`,
  package `id.multiagen.app`, versionCode 3, versionName 1.0.2, minSdk 24,
  targetSdk 36, label "Multi Agen". `apksigner verify`: v2 scheme true,
  1 signer (debug). (Build v1.0.2 pertama, sebelum perbaikan Promise,
  sempat jadi: 658 KB, SHA `692030bd…` — diganti build ini.)
- Harness parser (kode ASLI QuotaFetcher + Store + Providers, javac +
  org.json asli, `/tmp/quota-harness/`): **17/17 lolos** (12 lama + 5 baru
  v1.0.2): (13) body 27 karakter persis seperti bukti HP — panjang 27,
  parse → null, preview berisi isinya; (13b) preview menampilkan isi;
  (14) body error JSON pendek 27 karakter → null; (15) bodyPreview potong
  300 + tanpa newline; (16) findSimilarActionNames menemukan 3 nama.
- Sintaks JS bridge: kedua snippet diekstrak dari file Java asli dan lolos
  `node --check` (token diganti dummy).
- Yang BELUM bisa dibuktikan (jujur): apakah action id baru bisa ditemukan
  di script halaman live di HP — discovery WebView baru pertama kali jalan
  di v1.0.2 (di v1.0.1 jalur WebView tidak pernah jalan karena bug Promise).
  Kalau log v1.0.2 menunjukkan "fetchSubscriptionAction TIDAK ketemu" +
  "TIDAK ADA script berisi 'percentUsed'" di halaman live, berarti logika
  kuota tidak ada di chunk yang dimuat halaman itu — JANGAN mengarang
  action id. Jalan alternatif berikutnya (belum ada buktinya): baca kuota
  dari data yang sudah dimuat halaman web Muse itu sendiri (flight data /
  state di halaman) — perlu bukti dari log dulu.

### Tes tercepat di HP (v1.0.2)

1. Install APK v1.0.2 menimpa v1.0.1 (package sama). Cek tab Saya: harus
   tertulis "Multi Agen 1.0.2" (bukan 1.0.0).
2. Buka akun Muse → di dalam chat, ketuk **⟳ Kuota**. Kalau berhasil: toast
   "Terpakai X%" + kartu akun menampilkan bar + teks reset.
3. **Kalau masih gagal — ini yang paling penting:** buka tab **Saya → Log
   debug**, salin SELURUH baris `[Kuota]` dan kirim ke asisten. Yang
   dicari di log (sekarang isinya lengkap):
   - "WebView: auth HTTP …, server action HTTP …, body N karakter, isi: …"
     → isi body 27 karakter itu APA (error "action not found"? atau RSC?).
   - "WebView discovery: N script dicek, action id baru: …" → ketemu id
     baru atau TIDAK; "script berisi percentUsed: …" → chunk kuota ada di
     halaman live atau tidak; "nama mirip: […]" → nama action berubah jadi
     apa.
   - "Discovery: 'fetchSubscriptionAction' TIDAK ditemukan…" (jalur HTTP)
     → bukti nama tidak ada di HTML awal.
   Dari 3 baris itu langsung ketahuan: action id baru ketemu (tinggal
   retry) ATAU nama action berubah (perlu nama baru) ATAU logika kuota
   tidak ada di chunk halaman live (perlu jalan alternatif).
4. Tes juga ⚡ dari Messages (jalur HTTP fallback) — laporkan keduanya.
5. Akun Muse ke-2: buka chat akun 2 → ⟳ Kuota di sana.

## v1.0.3 — kuota Muse MASIH GAGAL di HP (bukti baru: isi body + log debug user)

### Bukti baru dari HP user

**Log debug (screenshot 2026-12-08 19:04 WIB, v1.0.2, dua percobaan 19:04:12
dan 19:04:24, isinya sama):**
- "HTTP: auth check HTTP 200, body 338 karakter" — auth OK.
- "HTTP: cookie ada, panjang 2921 karakter" — cookie OK.
- **"HTTP: server action 40e0249e… HTTP 409, body 27 karakter, isi: Server
  Action unavailable."** — ISI 27 KARAKTER SUDAH KETAHUAN: teks "Server
  Action unavailable." (26 karakter + newline). Server secara eksplisit
  menolak: action id default SUDAH MATI, bukan sekadar kedaluwarsa.
- "Discovery: HTML 154998 karakter" + "Discovery: 40 script dicek" +
  "Discovery: 'fetchSubscriptionAction' TIDAK ditemukan di 40 script;
  script berisi subscription+usage: 4; contoh: "onboarding","cvm_flow"],
  i=["activation_plans","activation_subscription_confirmation",
  "activation_vm_provisioning","activation_info_sheet",
  "cvm_cancellation_downgrade_source","cvm_subscription_balanc;
  nama mirip: [cvmSubscriptionExpired]" — nama fetchSubscriptionAction
  TIDAK ADA di HTML awal. 4 script subscription+usage itu isinya string
  aktivasi (bukan chunk kuota); satu-satunya nama mirip adalah
  cvmSubscriptionExpired (nama state/event, bukan action).
- **"WebView: timeout 25 dtk — fallback jalur HTTP"** — bridge v1.0.2
  TIDAK PERNAH callback dalam 25 detik, dua kali. Jalur WebView belum
  pernah sekalipun berhasil di HP.

### Diagnosis v1.0.3 (apa arti bukti itu)

1. **Bridge timeout — penyebab paling mungkin: bridge dipasang terlambat.**
   v1.0.2 memasang bridge per ketuk via `addJavascriptInterface`
   SETELAH halaman lama dimuat. Objek yang di-inject Android WebView
   baru tersedia di konteks JS halaman saat halaman itu DIMUAT — dipasang
   belakangan, `window.AndroidQuota` tetap `undefined` di halaman yang
   sedang berjalan, jadi `.then()` ke bridge tidak pernah sampai. Ini
   cocok 100% dengan bukti (timeout dua kali, nol callback, nol log
   tahap). Penyebab lain yang mungkin (JS error sebelum `.then`, fetch
   menggantung tanpa timeout) juga ditutup di v1.0.3 — lihat perbaikan.
2. **Action id default MATI (terbukti, bukan dugaan).** HTTP 409 + isi
   "Server Action unavailable." — server action `fetchSubscriptionAction`
   dengan id `40e0249e…` dari source v0.5.0 sudah tidak diterima lagi.
3. **Discovery HTTP gagal total — nama tidak ada di HTML awal.** Tiga
   kemungkinan tetap sama: nama berubah/di-obfuscate, chunk lazy-load,
   atau HTML HttpURLConnection varian shell lain. Karena itu discovery
   v1.0.3 tidak lagi cuma mencari "fetchSubscriptionAction": ia
   mengumpulkan SEMUA pasangan (id, nama) `createServerReference` dan
   MENCOBA kandidat bernama subscription/usage/quota — di WebView maupun
   HTTP. Kalau nama action memang sudah tidak ada di chunk yang bisa
   diakses, log akan membuktikannya (daftar kandidat kosong).
4. **Jalan alternatif (data kuota dari halaman itu sendiri): BELUM ADA
   BUKTI.** Apakah HTML awal muse.ai (155 ribu karakter) atau flight
   payload di dalamnya sudah berisi `percentUsed` — tidak bisa dicek dari
   VM ini (egress proxy menolak muse.ai 403). v1.0.3 menambahkan scan
   HTML (WebView + HTTP) yang MENCATAT buktinya di log ("percentUsed di
   HTML: YA/tidak" + cuplikan) dan langsung memakai datanya kalau ada —
   tanpa server action. Kalau log menunjukkan "tidak", jalan ini mati
   dan yang tersisa hanyalah menemukan action id baru yang valid.
5. **Action id live TIDAK bisa dicek dari VM ini.** Sama seperti v1.0.2:
   egress proxy menolak muse.ai 403. Verifikasi akhir hanya di HP user.

### Perbaikan v1.0.3

- **Bridge STABIL dipasang SEKALI sebelum halaman dimuat.**
  `QuotaFetcher.installBridge(webView, ctx)` dipanggil di
  `ChatActivity.onCreate` SEBELUM `loadUrl` (berlaku untuk akun 1
  maupun akun 2/3 — subclass mewarisi onCreate). Bridge v1.0.2 yang
  dipasang per ketuk DIHAPUS. Plus keep ProGuard di
  `app/proguard-rules.pro` untuk `QuotaFetcher$QuotaBridge`
  (R8 tidak boleh menghapus/rename method `@JavascriptInterface`).
- **Runner WebView baru (`runScript`): bridge ATAU poll.** Hasil script
  dikirim lewat bridge (cepat) ATAU dibaca berkala dari
  `window['__ma_<token>']` (poll 700 ms — ekspresi sinkron, tidak butuh
  bridge sama sekali). Probe `typeof window.AndroidQuota` di-log
  ("bridge terlihat: ya/TIDAK"), ping tahap di-log (`onPing` +
  `window['__maStage_<token>']`), fetch dibatasi AbortController 12
  dtk supaya menggantung tidak diam, dan timeout mencatat tahap
  terakhir + apakah bridge terlihat. Ketiga badan JS (scan, kuota,
  discovery) diekstrak dari file Java asli dan lolos `node --check`.
- **LANGKAH 0 — scan HTML halaman (flight payload).** Sebelum server
  action, WebView memindai `document.documentElement.outerHTML` untuk
  `percentUsed` (+ label/subtext/resetsAt/topup) — kalau ketemu, kuota
  langsung jadi tanpa server action. Jalur HTTP juga memindai HTML
  `GET /` setelah auth check OK (HTML dipakai ulang oleh discovery,
  tidak fetch 2x). Hasil scan dicatat di log ("percentUsed di HTML:
  YA/tidak" + cuplikan).
- **Discovery mengumpulkan + MENCOBA kandidat createServerReference.**
  WebView: semua pasangan (id, nama) dari script halaman live; kandidat
  bernama subscription/usage/quota (maks 3) langsung dicoba POST server
  action di dalam WebView — kalau body-nya berisi `percentUsed`, kuota
  langsung jadi + id disimpan. HTTP: `discoverAll()` mengembalikan
  `foundId` + daftar kandidat; `tryCandidatesHttp()` mencoba maks 3
  kandidat bernama sama. Semua kandidat + hasil percobaan dicatat di
  log (nama + 8 karakter pertama id + HTTP code + panjang/isi body).
- **Fallback jujur — kuota terakhir tersimpan.** Kalau semua jalur
  gagal tapi ada kuota tersimpan, kartu akun tetap menampilkan angka
  lama dengan label "Terakhir dicek 8 Des 19:04" (`Store.formatFetchedAt`,
  format "d MMM HH:mm" locale id) dan toast-nya berkata "Kuota gagal
  diperbarui — data terakhir (dicek …): Terpakai X%". TIDAK mengarang
  angka baru. Kalau belum pernah berhasil, pesan error lama tetap
  tampil.
- Versi naik ke 1.0.3 (versionCode 4). AI G dan Tauri tidak disentuh.

### Hasil build v1.0.3 + tes harness (2026-12-08 ~12:18 WIB)

- Release (R8/minify, debug signing) — BERHASIL, 6m 0s:
  `app/build/outputs/apk/release/app-arm64-v8a-release.apk` — **669 KB**,
  SHA-256 `cafe418a3575e5af4b54fa5e696ee005c00b8c5ce6eb732e44feb0ea1cd0a577`,
  package `id.multiagen.app`, versionCode 4, versionName 1.0.3, minSdk 24,
  targetSdk 36, label "Multi Agen". `apksigner verify`: v2 scheme true,
  1 signer (debug).
- Harness parser (kode ASLI QuotaFetcher + Store + Providers, javac +
  org.json asli, `/tmp/quota-harness/` — dibuat ulang, /tmp lama sudah
  tidak ada): **15/15 lolos** (7 regresi v1.0/v1.0.2 + 8 baru v1.0.3):
  (18) kandidat ketat 2 pasang dari `createServerReference)("HEX","x",
  "nama")`; (19) kandidat dengan spasi; (20) tanpa createServerReference
  → kosong; (21) scan halaman used=40 + extra 0% + "31B token tersisa";
  (22) scan tidak ketemu → null; (23) percentUsed "40.4" → 40;
  (24) decodeJsString; (25) parse flight payload HTML ter-escape
  (percentUsed=40, label "Free plan"); (26) formatFetchedAt;
  (27) nested depth 6.
- Sintaks JS: 4 snippet (scan, kuota, discovery, wrapper runScript)
  diekstrak dari file Java asli dan lolos `node --check`.
- Tes fungsional scan JS (Node, document stub berisi flight payload
  ter-escape realistis): found=true, percentUsed=40, label "Free plan",
  subtext "Weekly limit resets on Dec 14", topup 31B — LULUS; HTML tanpa
  percentUsed → found=false — LULUS.
- Yang BELUM bisa dibuktikan (jujur): apakah bridge stabil + poll
  benar-benar mengembalikan hasil di HP (tidak ada WebView di VM),
  apakah `percentUsed` ada di HTML halaman live, dan apakah ada kandidat
  `createServerReference` bernama subscription/usage/quota di script
  halaman live. Ketiganya baru terbukti dari log HP v1.0.3. Kalau log
  menunjukkan bridge terlihat + scan "tidak" + kandidat "tidak ada",
  berarti logika kuota tidak ada di chunk yang bisa diakses aplikasi
  ini — dan server action Muse sudah tidak bisa dipakai lagi dari
  aplikasi ini (jalan terakhir yang tersisa: baca kuota dari halaman
  Settings web Muse itu sendiri di dalam WebView, atau terima kuota
  terakhir tersimpan sebagai tampilan).

### Tes tercepat di HP (v1.0.3)

1. Install APK v1.0.3 menimpa v1.0.2 (package sama). Cek tab Saya: harus
   tertulis "Multi Agen 1.0.3".
2. Buka akun Muse → di dalam chat, ketuk **⟳ Kuota**. Kalau berhasil:
   toast "Terpakai X%" + kartu akun menampilkan bar + teks reset.
3. **Kalau masih gagal — kirim SELURUH baris `[Kuota]` dari Saya → Log
   debug.** Yang dicari (sekarang sangat lengkap):
   - "WebView: bridge AndroidQuota dipasang SEBELUM halaman dimuat" →
     bridge terpasang atau tidak.
   - "WebView scan: bridge terlihat: ya/TIDAK" → bridge kelihatan di
     halaman atau tidak (kalau TIDAK, poll yang bekerja).
   - "WebView scan: percentUsed di HTML: YA/tidak" → jalan alternatif
     HTML hidup atau mati.
   - "WebView kuota: hasil diterima via bridge/poll" + "WebView: auth
     HTTP …, server action HTTP …, body N karakter, isi: …" → jalur
     WebView akhirnya jalan atau tetap timeout (kalau timeout, ada
     "tahap terakhir: …").
   - "WebView discovery: N script dicek, … kandidat createServerReference:
     […], … percobaan …" → nama action baru ketemu atau tidak; kalau ada
     "kandidat … BERHASIL", kuota langsung jadi.
   - "HTTP: HTML halaman … percentUsed di HTML: YA/tidak" +
     "Discovery: … kandidat createServerReference: […]" (jalur HTTP) →
     bukti yang sama dari sisi HTTP.
   Dari baris-baris itu langsung ketahuan: bridge jalan atau tidak,
   data kuota ada di HTML atau tidak, dan nama action baru ada atau
   tidak — tanpa tebak-tebakan lagi.
4. Tes juga ⚡ dari Messages (jalur HTTP fallback) — laporkan keduanya.
   Kalau kuota gagal tapi kartu masih menampilkan angka lama dengan
   "Terakhir dicek …", itu memang disengaja (data terakhir, bukan angka
   baru).
5. Akun Muse ke-2: buka chat akun 2 → ⟳ Kuota di sana.

### Yang sudah jadi (v1)

- Layout meniru aplikasi asli (2 screenshot user): Messages (judul kiri atas,
  tombol + bulat kanan atas, search, pill All | Muse | Flow | Gemini | GPT |
  + Site, kartu akun avatar + nama + tag "Muse · Web" + "Buka percakapan" +
  bar kuota), Contacts (seksi lipat "Grup chat saya" + per provider dengan
  hitungan, kartu akun + ikon ⚡/✎/🗑 + chip Extra), bottom nav Pesan | Kontak |
  Saya. Dark theme hitam, aksen hijau, bar kuota biru. UI Indonesia, tanpa
  karakter Cina (dicek: 0 hit CJK di semua source/res).
- Provider tetap: Muse (`muse.ai`), Flow (`flow.google.com`),
  Gemini (`gemini.google.com`), GPT (`chatgpt.com`) + + Site (nama + URL,
  web saja tanpa kuota).
- Multi-akun per provider (maks 3): slot 1 proses utama, slot 2/3 proses
  Android sendiri (`:muse2`, `:flow3`, …) + WebView data-directory suffix
  (Android 9+); di bawah Android 9 fallback cookie-swap (AccountSession).
- Tap akun → percakapan di WebView (file chooser, izin mic, banner offline).
- **Kuota Muse (port protocol_muse.rs, bukan scraping):** POST
  `muse.ai/api/auth/check` → POST `muse.ai/` header `next-action` + body
  `[{"includeAgreement":true}]` → parse RSC cari `subscription.usage`.
  Action id default `40e0249eeae158685b6a8d0c3b203f53dd4f2c7d63`, auto-discovery
  dari `/_next/static/*.js` kalau kedaluwarsa. **Parser sudah diuji dengan
  harness Java terhadap kode asli** (bukan tiruan): respons RSC bersarang →
  used=39, label "Free plan", value "Terpakai 39%", subtext server
  "Weekly limit resets on Dec 14" (verbatim), extraUsed=0, extraValue
  "31B token tersisa"; fallback resetsAt epoch → "Reset sekitar 6 hari lagi";
  tanpa data kuota → null; UNLIMITED → used -1 "Kuota tanpa batas";
  topup setengah terpakai → extraUsed=50. Refresh kuota dari proses akun
  itu sendiri (akun 1 dari home; akun 2/3 via tombol "⟳ Kuota" di
  ChatActivity-nya).
- **Akun yang dihitung = akun yang sudah dibuka:** daftar Messages/Contacts
  hanya menampilkan akun yang pernah dibuka (flag `openedAccounts` di
  Store, ditandai di `ChatActivity.onCreate`). Provider yang belum pernah
  dibuka tampil "0" + "Belum ada akun. Ketuk + untuk menambah."; tombol +
  di provider kosong membuka slot 0 (login) — bukan menambah slot 1.
  Hitungan tampil opened/opened (mis. "1/1").
- Group chat v1 (mode parallel): buat grup dari akun-akun (bisa beda
  provider), 1 pesan diteruskan ke semua member. Member akun 1 dikirim
  lewat WebView tersembunyi 1×1 di GroupChatActivity (SiteAdapter suntik
  pesan ke composer, klik kirim, baca balasan maks 45 dtk); member akun 2/3
  disimpan sebagai pesan tertunda dan otomatis terkirim saat ChatActivity
  akun itu dibuka. Kalau tidak ada balasan terbaca, tampil
  "tidak ada balasan terbaca — buka chatnya" (tidak pernah mengarang balasan).
- Import/copy cookie akun (baca-tulis CookieManager, menu ⋮ di ChatActivity),
  hapus sesi akun, ekspor chat ke Markdown + debug log sederhana (menu Saya).
- Nama akun bisa diubah (menu Saya / edit di Contacts); tag akun bisa diisi
  (mis. "New_York"); ganti nama provider custom + hapus provider custom.

## Yang DITUNDA ke v1.1 (dicatat, tidak dipura-pura jadi)

- **Chat langsung Muse tanpa WebView (Noise, item 7):** tidak di-port —
  butuh WebSocket Noise (`wss://hatch.metaaivm.com/v1/noise`,
  `Noise_XX_25519_AESGCM_SHA256`) + crypto, +1–2 MB dan berisiko; tidak ada
  kode Noise di v1.
- **Group chat mode review + relay, shared context/skill/peran (item 9
  lanjutan):** hanya parallel di v1.
- Kuota Flow/Gemini/GPT: tidak ada di v1 (login + chat saja).

## Yang DIBUANG (sesuai spek, jangan dibuat)

Provider Hark/Cue/Xiaodou/Dot + kuotanya, proxy sing-box per akun, sync
antar HP (relay/LAN/WebDAV), auto-update dalam aplikasi, agen eksternal
OpenAI API/CLI, Zee 3D, Drive sync.

## Belum terverifikasi di HP (butuh tes langsung setelah install)

- Selector composer/kirim/balasan di SiteAdapter.java (Muse/Flow/Gemini/GPT)
  — tebakan terbaik dari struktur situs, **belum dicek di HP**. Kalau kirim
  group chat gagal / balasan tidak terbaca, file inilah yang diperbaiki.
- Alur login tiap provider di WebView, pemisahan sesi akun 2/3 (proses
  terpisah), kuota live dari server Muse (parser sudah diuji sintetis, tapi
  respons asli Muse bisa berbeda bentuk — kalau kuota tidak muncul, cek
  Debug log di menu Saya, lalu kemungkinan action id sudah kedaluwarsa dan
  discovery otomatis akan mencoba cari yang baru).
- Tampilan layout di layar HP sungguhan (ukuran teks, lebar kartu, pill bar).
- Catatan: auto-fetch kuota di Messages hanya jalan sekali per buka halaman;
  setelah login Muse pertama kali, kembali ke Messages lalu ketuk ⚡ di kartu
  akun untuk refresh manual.

## Tes pertama di HP (setelah install APK release arm64)

1. Buka aplikasi → Messages kosong, semua provider 0.
2. Ketuk + di kartu Muse (atau pill Muse → +) → login akun Muse → kembali:
   kartu akun muncul, ketuk ⚡ → kuota "Terpakai X%" + teks reset muncul.
3. Tambah akun Flow/Gemini/GPT dengan cara yang sama (login saja, tanpa kuota).
4. Kontak → + di "Grup chat saya" → pilih 2 akun → kirim 1 pesan → cek
   balasan masuk di tiap member.
5. Coba akun Muse ke-2: Kontak → Muse → + → login akun lain → pastikan sesi
   akun 1 tidak ikut berubah (proses terpisah).
6. Menu ⋮ di chat → salin cookie, hapus sesi; menu Saya → ekspor Markdown,
   lihat debug log.

## Catatan lain

- Artefak build lama AI G (folder `combined/`/`separated/` di
  `app/build/outputs/apk/`) sempat ikut tercopy saat fork dan sudah dihapus.
- Tidak ada referensi kode ke kelas AI G yang dibuang (hanya 2 komentar
  penjelas); tidak ada password keystore release di proyek (hanya password
  standar keystore debug "android").
- Tauri TIDAK disentuh di tugas ini (perintah stop 2026-12-08 07:08 WIB tetap
  berlaku — jangan lanjutkan perbaikan Gradle Tauri).

## v1.0.4 — perbaikan anomali kuota 100%-vs-40% (scan node-aware)

### Anomali (laporan HP user 2026-12-08 22:13 WIB, v1.0.3)
- Pagi itu aplikasi asli menunjukkan akun Gen Used **39–40%**, "Weekly limit
  resets on Dec 14". Kartu Multi Agen v1.0.3 menunjukkan **"Terpakai 100% ·
  +Extra"**, "Weekly limit resets on Dec 8", "Terakhir dicek 8 Des 22:13".
- Angka 100% BELUM TERVERIFIKASI terhadap aplikasi asli — v1.0.4 memperbaiki
  sumbernya DULU sebelum angka ini di-port ke AI G.

### Akar masalah (ditemukan di kode v1.0.3, `QuotaFetcher.JS_SCAN_BODY`)
- Scan halaman mengambil FIRST MATCH tiap field secara GLOBAL di seluruh
  `outerHTML`: `percentUsed` pertama, `usageRowLabel` pertama,
  `statusSubtitle|usageRowFooter` pertama, `resetsAt` pertama,
  `topupBalance`/`topupTotal` pertama — masing-masing bisa berasal dari
  OBJEK usage yang BERBEDA (mis. node "weekly 40%/Dec 14" vs node lain
  "100%/Dec 8", atau baris topup). Field-field itu lalu digabung jadi satu
  kartu seolah-olah satu objek — angka dan teks reset bisa tercampur.
- Jalur server action (RSC) TIDAK punya bug ini: `parseSubscriptionResponse`
  sudah memetakan satu node subscription utuh. Bug hanya di jalur scan HTML
  (STEP 0 WebView + fallback HTTP `parsePageHtml`).

### Perbaikan v1.0.4 (`QuotaFetcher.java`)
- `JS_SCAN_BODY` sekarang hanya mengembalikan HTML mentah
  (`JSON.stringify({html:__h})`); ekstraksi pindah ke Java:
  `extractScanCandidates(html)` mencari SEMUA kemunculan
  `percentUsed`/`percent_used`, mengambil objek `{...}` terdalam yang
  melingkupinya via `enclosingObject` (mundur ≤ 6000 karakter, divalidasi
  `extractBalancedObject` yang string/escape-aware) + objek induknya,
  lalu membangun tiap kandidat lewat `mapSubscriptionValue` yang sama
  (field label diambil dari usage dulu, lalu induk — TIDAK PERNAH dari
  dokumen global).
- `chooseScanQuota`: skor +10 kalau subtext mengandung "Weekly", +5 kalau
  induk punya `usage`, +3 label, +2 resetsAt, +1 state; skor tertinggi
  menang, seri → yang pertama di dokumen. `parsePageHtml` me-log SEMUA
  kandidat (used + label + subtext + skor) dan yang dipilih.
- `parsePageScanResult` (lama) dihapus; jalur WebView dan HTTP sama-sama
  memakai `parsePageHtml`. `import java.util.Locale;` ditambahkan.
- Backup v1.0.3: `/tmp/QuotaFetcher-v103.bak`.

### Harness (baru, `/tmp/qh104` — stub Android + salinan QuotaFetcher/Store/
### Providers/DebugLog + `Test.java`, jar org.json dari cache Gradle): 15/15 LULUS
- HTML dua node (weekly 40%/Dec 14 vs lain 100%/Dec 8, urutan dibalik) →
  memilih weekly 40% di kedua urutan; satu node 100% weekly → 100%;
  tanpa percentUsed → null; flight payload ter-escape → 40;
  percentUsed string "40.4" → 40; jebakan campur footer (node 100% tanpa
  footer + footer Dec 14 di node lain) → 100% TANPA subtext Dec 14;
  topup 31B; regresi: RSC used=39, UNLIMITED → used −1, tanpa data → null,
  nested depth 6 → 40, `bodyPreview`, `formatFetchedAt`, `decodeJsString`.
- Snippet JS lolos `node --check`.

### Build v1.0.4 (verifikasi)
- `assembleRelease` (Gradle 8.9, JDK 17): BUILD SUCCESSFUL in 5m 38s.
- APK: `app/build/outputs/apk/release/app-arm64-v8a-release.apk`,
  684.631 byte (668,6 KB), versionCode 5, versionName 1.0.4,
  package `id.multiagen.app`, label "Multi Agen", debug-signed
  (apksigner verify OK).
- SHA-256: `ca83007030e2d49eaec086510acda58f439cabea424a93cd701e560730b2953b`
- Status: BELUM dites di HP. Tes yang ditunggu: buka kartu akun Gen →
  bandingkan angka + teks reset dengan aplikasi asli (harus 40%/Dec 14
  kalau anomali memang dari campur node; kalau tetap 100%/Dec 8, sumbernya
  di tempat lain — cek Debug log: daftar kandidat + skor yang dipilih).
- v1.0.4 inilah yang di-port ke AI G v1.7.9 (bukan v1.0.3).

## v1.0.5 — Top bar chat seperti aplikasi asli (koreksi user 2026-12-08 23:35 WIB)

Koreksi: user bilang "yang sekarang ada titik tiga tuh, jadi itu titik tiga
diganti" + screenshot referensi top bar aplikasi asli ("← Accounts" |
"Muse · Gen" | "Refresh"). Tugas hapus drawer WORKSPACE (yang sempat
didelegasikan) DIBATALKAN user ("Bukan") — drawer tidak disentuh.

### Yang berubah (ChatActivity.java)
- Bar atas baru, meniru referensi: tombol "← Accounts" (kiri, kembali ke
  daftar akun / Home Pesan), judul "nama akun · Provider" di tengah
  (penamaan yang sudah ada dipertahankan, mis. "Muse AI 1 · Muse" — tidak
  diganti jadi "Gen"), tombol "Refresh" (kanan) untuk SEMUA provider.
- Tombol "⟳ Kuota" (khusus Muse) DIHAPUS — digantikan "Refresh".
  Refresh = muat ulang halaman; kalau providernya Muse, kuota ikut
  di-refresh setelah halaman selesai dimuat (flag pendingQuotaRefresh di
  onPageFinished → refreshQuota() jalur WebView seperti sebelumnya).
  Tidak pernah tampil "⟳ Kuota" DAN "Refresh" sekaligus.
- Tombol menu ⋮ DIHAPUS dari bar atas (showMenu + showImportCookieDialog
  dihapus; import EditText/AlertDialog yang tidak terpakai dibersihkan).
- Tombol back HP (system back) di layar chat sekarang kembali ke Home
  (Pesan) — finish() — konsisten dengan "← Accounts"; tidak lagi mundur
  di dalam halaman WebView.

### Isi menu ⋮ lama → tab Saya (MainActivity.renderMe, seksi "Aksi akun")
- "Salin cookie akun ini": ada (akun 1 semua provider; pilih akun dulu).
- "Impor cookie ke akun ini": ada (akun 1 semua provider; dialog impor
  digeneralisasi dari showImportCookieMe yang tadinya khusus Muse).
  Dua tombol lama "Salin cookie Muse (akun 1)" / "Impor cookie ke Muse
  (akun 1)" di Saya DIHAPUS — digantikan seksi "Aksi akun" (tidak ada
  fungsi yang hilang, cakupan malah meluas ke semua provider).
- "Hapus sesi akun ini": ada (pilih akun dulu). Akun 1 → clearLiveSession
  (proses utama; dialog memperingatkan semua akun 1 ikut keluar) +
  hapus kuota tersimpan. Akun 2/3 → setClearOnOpen + deleteAccountDataDir
  + hapus kuota tersimpan. Dicatat ke DebugLog ("Login").
- "Muat ulang halaman": TIDAK ada tombolnya di Saya — aksi ini hanya
  bermakna di dalam chat; fungsinya pindah ke tombol "Refresh" di bar
  atas chat (di atas).
- Batasan jujur: salin/impor cookie hanya untuk akun 1 — cookie akun 2/3
  tersimpan di prosesnya sendiri dan tidak bisa dibaca dari proses utama.
  Dialog untuk akun 2/3 menjelaskan ini dan hanya menawarkan hapus sesi.
- Teks dialog "Hapus semua data" diperbarui: "hapus lewat menu ⋮ di tiap
  chat" → "hapus lewat Aksi akun di tab Saya".

### Build v1.0.5 (verifikasi)
- Perintah: `cd ~/workspace/multi-agent-native && HOME=/root JAVA_HOME=/home/hatch/jdk17 JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true -Djava.net.preferIPv6Addresses=false" /home/hatch/gradle-8.9/bin/gradle --no-daemon assembleRelease` — BUILD SUCCESSFUL in 5m 8s (42 actionable tasks: 17 executed, 25 up-to-date).
- APK: `app/build/outputs/apk/release/app-arm64-v8a-release.apk`, 685.059 byte (669 KB), SHA-256 `22b417549290fcc25a67c5877a1c31795999fc552be190491242587c36764a44`.
- aapt2 badging: package `id.multiagen.app`, versionCode 6, versionName 1.0.5, label "Multi Agen". apksigner verify OK, signer debug (CN=Android Debug, SHA-256 `2a5d3a7e5937e6020eb9861f7aa778be204b69d20987641d9f5ef46e0a38cc64`) — install timpa v1.0.4 langsung bisa (sama-sama debug).
- Status: BELUM dites di HP.

### Catatan: perbaikan video-temp v1.7.10 AI G — TIDAK BERLAKU di Multi Agen
- Multi Agen tidak punya kode download sama sekali (tidak ada DownloadListener / DownloadManager / DownloadHelper; grep kosong). Mengetuk video di chat Muse di Multi Agen tidak menyimpan file apa pun ke Download — jadi tidak ada file video yang numpuk dan tidak ada yang perlu dipindah ke temp. Tidak dipaksakan.

## v1.0.6 — Paritas AI G v1.7.12–v1.7.14 + Download/Unduhan + Avatar + Perbaikan routing (permintaan user 2026-12-09 03:15 + 03:17 + 03:21 WIB)

### 1. Hapus akun BENAR-BENAR (paritas AI G v1.7.14) — BUG DITEMUKAN + DIPERBAIKI
- Bug lama (ditemukan lewat baca kode, bukan tebakan): 🗑 di Kontak memanggil `Store.deleteAccount` yang hanya menghapus entri array akun + data dir — TAPI `openedAccounts` (daftar akun yang tampil di Pesan/Kontak) TIDAK PERNAH diperbarui, kuota (`"provider:index"`) tidak digeser, member grup tidak diperbaiki, dan data dir slot di atasnya tidak ikut pindah. Akibatnya kartu akun yang dihapus TETAP TAMPIL sebagai hantu (nama default "Muse AI 3", kuota lama), akun yang geser kehilangan sesi, dan grup bisa mengirim ke akun yang salah. Persis bug AI G sebelum v1.7.14.
- Akun 1 (index 0) dulu malah DIBLOKIR total ("Akun pertama tidak bisa dihapus").
- Perbaikan (paritas AI G v1.7.14, diadaptasi — nama class/file Multi Agen berbeda):
  - `AccountSession.deleteAccount(ctx, siteId, index)` (BARU): (1) wipe slot yang dihapus dulu (index 0 → `setClearOnOpen` + hapus snapshot, TIDAK PERNAH hapus dir "main" yang dipakai bersama semua akun-1; index >0 → `deleteAccountDataDir` + hapus flag lama), hapus avatar + kuota slot itu; (2) geser slot di atasnya turun satu lewat `moveSlot` (rename dir WebView `app_webview_<suffix>` → suffix slot bawah, snapshot cookie + flag clear-on-open + kuota + avatar ikut pindah; kalau dir tidak bisa di-rename, sesi akun itu dihapus saja — login lagi, TIDAK BOLEH ada sesi nyasar ke slot salah; pindah ke slot 0 → sesi tidak bisa masuk dir "main", akun itu login lagi + `setClearOnOpen` supaya sesi akun-1 lama tidak bocor); (3) `Store.deleteAccount` (entri array dihapus → nama geser), `Store.shiftKeysAfterDelete` (kunci `openedAccounts` + `pendingMessages`: yang dihapus dibuang, di atasnya -1), `Store.fixMembersForDeletedAccount` (member yang dihapus dibuang, di atasnya geser, grup kosong ikut dihapus + pesannya), active di-clamp mengikuti akunnya.
  - `Store.deleteAccount` sekarang MENGIZINKAN index 0 (guard `index <= 0` → `index < 0`).
  - `MainActivity.showDeleteAccountDialog` (ganti `confirmDeleteAccount`): judul "Hapus akun \"…\"?", pesan menjelaskan akun hilang dari Pesan + Kontak dan login/sesi/nama/avatar/kuota ikut dihapus, tombol "Hapus akun".
  - Saya → "Aksi akun" → "Hapus sesi" TIDAK DIUBAH (logout saja, kartu tetap ada).
- Penalaran alur (belum dites di HP): hapus #3 → hilang dari Pesan+Kontak; hapus #2 dari 3 akun → #3 tampil sebagai #2 dengan nama/avatar/sesi/kuota yang benar; hapus #1 → #2 jadi #1 (nama+avatar tetap, login lagi) dan #3 jadi #2 (sesi utuh); hapus satu-satunya akun → provider tampil "Belum ada akun".

### 2. Teks dialog (paritas AI G v1.7.14) — SEBAGIAN SUDAH BENAR, 2 BUG DIPERBAIKI
- Tema aplikasi `Theme.AppCompat.NoActionBar` (TERANG) → dialog AlertDialog default bertema terang. EditText di dialog rename / buat-grup / tambah-site / impor-cookie TIDAK PERNAH di-set warnanya → teks default gelap → SUDAH BENAR, tidak diubah.
- Bug yang ditemukan (kelas yang sama seperti AI G): CheckBox anggota di dialog "Buat Grup Chat" di-set `setTextColor(Color.WHITE)` eksplisit → nama anggota putih di atas dialog putih = TIDAK KELIHATAN. Diubah ke `#111827`.
- Bonus sekelas: teks Log debug di dialog "Log debug" warnanya `#D1D5DB` (abu terang) di atas dialog putih — hampir tidak terbaca. Diubah ke `#111827`.

### 3. Download + Unduhan (BARU)
- `DownloadHelper.java` (BARU, ~430 baris, dipangkas dari AI G): `attach(context, webView)` — DownloadListener + JS bridge `MultiAgenBlob`.
  - https/http → DownloadManager ke `Download/Multi Agen/<nama>`, cookie + User-Agent WebView diteruskan (download login tetap jalan), notifikasi sistem + toast hasil (sukses/gagal, lewat BroadcastReceiver).
  - blob: (lampiran chat Muse) → dibaca lewat JS di halaman itu sendiri (fetch → FileReader → base64 per chunk 512 KB) lalu ditulis app ke `Download/Multi Agen` lewat MediaStore (API 29+) / file langsung (di bawah 29). Nama asli dicari dari `<a download>` / teks kartu lampiran; watchdog 90 detik kalau bacaan macet; file setengah jadi dihapus kalau gagal. Batasan jujur: kalau halaman sudah me-revoke blob-nya, download gagal — ketuk lagi tombol download-nya.
- `DownloadsList.java` (BARU, dipangkas dari AI G): daftar terbaru dulu, HANYA folder `Download/Multi Agen` (MediaStore RELATIVE_PATH di API 29+, list dir di bawahnya); buka file (APK → installer, lainnya → viewer + MIME); hapus file (ContentResolver.delete / File.delete).
- `DownloadsDialog.java` (BARU, dipangkas dari AI G): dialog "Unduhan" dari tab Saya — ketuk baris untuk membuka, 🗑 per baris untuk menghapus (dengan konfirmasi), tombol "Perbarui" menyegarkan di tempat.
- `ChatActivity`: `DownloadHelper.attach(this, webView)` sekali per WebView (sebelum halaman dimuat).
- Manifest: FileProvider `id.multiagen.app.fileprovider` (buka file di bawah API 29) + `res/xml/file_paths.xml`; `WRITE_EXTERNAL_STORAGE` maxSdkVersion 28 (tulis blob langsung hanya di bawah API 29).
- Ukuran: v1.0.5 685.059 byte (669 KB) → v1.0.6 699.527 byte (683 KB), +14 KB — JAUH di bawah batas +0,5 MB.

### 4. Video TETAP di web (permintaan user 03:15 WIB — TIDAK ADA ACTION_VIEW untuk video)
- ChatActivity sebelumnya TIDAK PUNYA DownloadListener / ACTION_VIEW sama sekali — video sudah diputar in-page di WebView. v1.0.6 TIDAK menambah jalur "buka video di pemutar" apa pun: tidak ada `openVideo`, tidak ada `openAfter`, tidak ada ACTION_VIEW di `ChatActivity` / `DownloadHelper` (grep: hanya ada di komentar + di `DownloadsList.openFile` untuk MEMBUKA FILE UNDUHAN dari Unduhan — itu disengaja user, bukan video chat). Mengetuk video di chat Muse tetap memutar in-page; yang masuk DownloadListener HANYALAH ketukan tombol download yang disengaja. Tidak ada video-temp seperti AI G v1.7.10 karena Multi Agen tidak pernah menyimpan video tontonan ke Download (tidak ada yang numpuk).

### 5. Custom avatar per akun (BARU, tambahan user 03:17 WIB — paritas AI G v1.7.12)
- `AvatarStore.java` (BARU, mirror AI G): `getFilesDir()/avatars/<site>_<index>.jpg`, downscale center-crop 256x256 JPEG kualitas 85, `hasAvatar` / `deleteAvatar` / `saveAvatar` / `loadCircularAvatar`.
- `MainActivity.avatarView`: kalau ada avatar custom → ImageView lingkaran (SATU sumber yang sama untuk Pesan + Kontak); kalau tidak → lingkaran huruf seperti dulu. Ukuran tampil TIDAK DIUBAH: tetap 48dp (AI G 40dp, Multi Agen 48dp — yang dipertahankan adalah "ukuran tidak berubah", bukan angkanya).
- Dialog rename (Kontak → ✎): tombol "Ganti Avatar" (teal `#0F766E`, picker galeri `GetContent image/*`) + "Hapus Avatar" (abu `#374151`, HANYA tampil kalau avatar custom sudah ada).
- Avatar ikut pergeseran + penghapusan akun: `AccountSession.moveSlot` memindahkan file avatar (`moveFile(avatarFile(from), avatarFile(to))`), `deleteAccount` menghapus avatar slot yang dihapus — TIDAK ADA avatar tertukar antar akun.

### 6. Perbaikan routing Flow→Muse (URGENT, laporan user 03:21 WIB — bug sekelas AI G v1.7.11)
- Root cause (terverifikasi di source): `AccountRouter.openAccount()` memakai `FLAG_ACTIVITY_REORDER_TO_FRONT` untuk akun-1 semua provider; `ChatActivity.providerId()` hanya membaca provider dari `getIntent()` saat `onCreate`, dan ChatActivity TIDAK punya `onNewIntent`. Akibatnya buka chat Muse dulu lalu ketuk Flow → activity lama dibawa ke depan, intent Flow diabaikan, `getIntent()` tetap Muse → WebView tetap menampilkan Muse. Akun slot 2/3 kebal karena activity-nya hardcode `fixedProvider()`.
- Perbaikan (`ChatActivity.onNewIntent`, BARU): `setIntent(intent)` + `Store.markOpened` akun baru + reset state halaman + perbarui judul + muat ulang WebView ke `tabUrl()` provider baru — dengan logika muat yang sama seperti `loadInitialPage` (clear-on-open + cookie-swap fallback) supaya sesi yang baru dihapus tetap dihormati. Tidak membuat instance ganda, tombol back tetap `finish()` ke Home. `AccountRouter` TIDAK DIUBAH. Slot 2/3 tidak berubah perilakunya (8 activity slot mewarisi `onNewIntent` ini tapi `providerId()`-nya mengembalikan `fixedProvider()` — URL yang dimuat tetap provider slot itu sendiri).

### 7. Yang TIDAK berubah
- Tetap max 3 akun/provider, kuota Muse, parallel group chat, import/copy cookie, export chat, debug log. AI G, Real G, Tauri tidak disentuh. Tidak di-install ke HP, tidak di-upload, TIDAK di-release ke GitHub (aturan: user harus diberitahu dulu dan mencoba APK sebelum rilis GitHub apa pun).

### Build v1.0.6 (verifikasi lapis 1)
- Perintah: `cd ~/workspace/multi-agent-native && HOME=/root JAVA_HOME=/home/hatch/jdk17 JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true -Djava.net.preferIPv6Addresses=false" /home/hatch/gradle-8.9/bin/gradle --no-daemon assembleRelease` — BUILD SUCCESSFUL in 3m 3s (42 actionable tasks: 13 executed, 29 up-to-date).
- Build pertama GAGAL 1 error kompilasi (`DownloadsDialog.java:110`: `rebuildList` dipakai di dalam inisialisasinya sendiri — variabel final lokal tidak boleh dirujuk dari dalam anonymous class saat inisialisasi) — diperbaiki dengan holder array `Runnable[1]`, build ke-2 sukses.
- APK: `app/build/outputs/apk/release/app-arm64-v8a-release.apk`, 699.527 byte (683 KB), SHA-256 `0a3b66b79b68d057caa0bbfed805023e5427164d7b970683416ecc9249098679`.
- aapt2 badging: package `id.multiagen.app`, versionCode 7, versionName 1.0.6, minSdk 24, targetSdk 36, label "Multi Agen". `unzip -t` OK, `apksigner verify` OK (1 signer, debug).
- String di classes.dex: "Hapus akun" ×2, "Unduhan" ×1, "MultiAgenBlob" ×2, "Ganti Avatar" ×1, "onNewIntent" ×1. Mapping R8 membuktikan class baru ada (`AvatarStore.saveAvatar`, `DownloadHelper.attach`, `DownloadsDialog.dp` — nama ter-obfuscate, wajar untuk release build). FileProvider terkonfirmasi di manifest APK (`androidx.core.content.FileProvider`, authorities `id.multiagen.app.fileprovider`).
- Status: BELUM dites di HP.
