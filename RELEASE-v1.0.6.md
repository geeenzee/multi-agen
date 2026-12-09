# RELEASE v1.0.6 — Multi Agen

- **APK:** `app/build/outputs/apk/release/app-arm64-v8a-release.apk`
- **Ukuran:** 699.527 byte (683 KB) — v1.0.5 669 KB, +14 KB
- **SHA-256:** `0a3b66b79b68d057caa0bbfed805023e5427164d7b970683416ecc9249098679`
- **Package:** `id.multiagen.app`, versionCode 7, versionName 1.0.6, minSdk 24, debug-signed (install timpa v1.0.5 langsung bisa)

## Yang berubah vs v1.0.5

1. **Hapus akun beneran (Kontak → 🗑).** Dulu kartu akun yang dihapus TETAP TAMPIL sebagai hantu (daftar `openedAccounts` tidak pernah diperbarui, kuota tidak digeser). Sekarang akun hilang dari Pesan + Kontak, sesi/nama/avatar/kuota ikut terhapus, slot di atasnya geser turun satu (sesi/nama/kuota/avatar ikut pindah, tidak tertukar), member grup diperbaiki. Akun 1 sekarang juga bisa dihapus (dulu diblokir) — akun yang geser ke slot 1 login lagi. Saya → "Aksi akun" → "Hapus sesi" tetap logout saja.
2. **Download + Unduhan (baru).** Ketuk tombol download di chat → file tersimpan ke `Download/Multi Agen` (https via DownloadManager, blob: via pembaca blob). Tab Saya → "Unduhan": daftar file, ketuk untuk membuka, 🗑 untuk menghapus.
3. **Video tetap di web.** Mengetuk video di chat Muse tetap memutar in-page di WebView — TIDAK dilempar ke pemutar bawaan HP. Yang masuk download HANYALAH ketukan tombol download yang disengaja.
4. **Custom avatar per akun (baru).** Kontak → ✎ → "Ganti Avatar" (pilih dari galeri) / "Hapus Avatar" (hanya muncul kalau avatar sudah ada). Avatar yang sama tampil di Pesan + Kontak; ikut pindah saat slot akun digeser, ikut terhapus saat akun dihapus.
5. **Perbaikan routing Flow→Muse (bug urgent).** Dulu ketuk Flow malah kebuka Muse (activity lama dibawa ke depan, intent baru diabaikan). Sekarang ketuk provider mana pun membuka provider itu.
6. **Teks dialog yang tidak kelihatan.** Nama anggota di dialog "Buat Grup Chat" dulu putih di atas dialog putih (tidak kelihatan) → sekarang gelap. Teks Log debug juga digelapkan. Dialog rename/tambah-site sudah benar, tidak diubah.

## Yang TIDAK berubah

Max 3 akun/provider, kuota Muse, parallel group chat, import/copy cookie, export chat, debug log. Tidak di-release ke GitHub — user harus mencoba dulu.

## Tes di HP

1. **Hapus akun ke-3:** Kontak → tambah akun ke-3 → ketuk 🗑 di kartunya → "Hapus akun" → kartu harus HILANG dari Kontak DAN Pesan (dulu nyangkut).
2. **Pergeseran:** tambah 3 akun Muse → hapus yang tengah → akun #3 tampil sebagai #2 dengan nama/avatar/sesi yang benar.
3. **Hapus akun 1:** hapus akun pertama → akun #2 jadi #1 (nama+avatar tetap, login lagi), #3 jadi #2 (sesi utuh).
4. **Routing:** buka chat Muse → kembali → buka Flow AI 1 → pastikan yang kebuka Flow, bukan Muse. Lalu sebaliknya (Flow → Muse). Gonta-ganti berkali-kali tetap benar.
5. **Download:** di chat Muse, ketuk tombol download pada lampiran (foto/file) → toast "Mengunduh …" → cek Saya → "Unduhan" → file muncul. Ketuk file untuk membuka, 🗑 untuk menghapus.
6. **Video:** ketuk video di chat Muse → video berputar di dalam aplikasi (TIDAK muncul chooser/pemutar bawaan HP).
7. **Avatar:** Kontak → ✎ → "Ganti Avatar" → pilih foto → cek avatar tampil di Pesan + Kontak. "Hapus Avatar" → kembali ke huruf. Hapus akun tengah → avatar akun atas tidak tertukar.
8. **Hapus sesi tetap ada:** Saya → "Aksi akun" → pilih akun → "Hapus sesi" (kartu akun TETAP ada).
