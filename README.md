# Multi Agen

Aplikasi Android ringan untuk mengelola banyak akun AI (Muse, Flow, Gemini, GPT) dalam satu tempat — ala Multi-Agent Account Manager, tapi native dan super kecil.

- **Ukuran:** ~670 KB (APK release arm64)
- **Android:** 7.0+ (minSdk 24)
- **Bahasa UI:** Indonesia
- **Paket:** `id.multiagen.app`

## Fitur

- 4 tab provider: **Muse | Flow | Gemini | GPT** + tambah site sendiri (**+ Site**)
- Maksimal **3 akun per provider**, masing-masing sesi terpisah (proses sendiri)
- **Kuota Muse** di kartu akun (Terpakai %, +Extra, reset mingguan) — diambil dari halaman Muse yang sudah login
- **Grup chat paralel**: satu pesan diteruskan ke semua akun sekaligus
- **Salin / impor cookie** akun, ekspor chat, log debug di aplikasi
- Tema gelap, aksen hijau

## Bangun sendiri

Butuh Android SDK + JDK 17:

```sh
./gradlew assembleRelease
```

APK hasil build: `app/build/outputs/apk/release/app-arm64-v8a-release.apk`

Signing debug (keystore debug dibuat otomatis Gradle saat build pertama).

## Rilis

Lihat tab [Releases](../../releases) untuk APK siap install.

## Lisensi

Kode aplikasi ini ditulis dari nol (native Android). Terinspirasi oleh
[multi-agent-account-manager](https://github.com/ldjx7/multi-agent-account-manager)
(Apache-2.0) — bukan fork, tidak memakai kodenya.
