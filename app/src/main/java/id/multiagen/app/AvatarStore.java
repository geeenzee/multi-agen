package id.multiagen.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Multi Agen v1.0.6 — avatar custom PER AKUN (paritas AI G v1.7.12).
 *
 * Satu sumber data untuk Pesan dan Kontak: gambar disimpan di
 * storage internal aplikasi (getFilesDir()/avatars/<site>_<index>.jpg
 * — bukan di Download, bukan di galeri publik), dan kedua halaman
 * membaca file yang sama (MainActivity.avatarView), jadi ganti sekali
 * langsung keganti di dua-duanya. Tanpa avatar, kartu tetap memakai
 * lingkaran huruf seperti dulu.
 *
 * Gambar selalu di-downscale ke maks 256x256 (center-crop persegi,
 * JPEG kualitas 85) sebelum disimpan — gambar asli ber-MB-MB tidak
 * pernah disimpan. Semua method tidak pernah throw.
 *
 * PENTING (v1.0.6): avatar ikut saat slot akun digeser (hapus akun
 * tengah → avatar akun atas ikut pindah ke slot bawahnya, lihat
 * AccountSession.moveSlot) dan ikut terhapus saat akun dihapus
 * (AccountSession.deleteAccount) — jangan sampai avatar tertukar
 * antar akun.
 */
public final class AvatarStore {

    private static final String TAG = "MultiAgen Avatar";

    /** Ukuran maksimal gambar yang disimpan (persegi, piksel). */
    public static final int MAX_SIZE_PX = 256;

    private AvatarStore() {
    }

    /** File avatar akun ini (ada atau tidak — cek dengan hasAvatar). */
    public static File avatarFile(Context ctx, String siteId, int index) {
        File dir = new File(ctx.getFilesDir(), "avatars");
        return new File(dir, safe(siteId) + "_" + index + ".jpg");
    }

    public static boolean hasAvatar(Context ctx, String siteId, int index) {
        try {
            File f = avatarFile(ctx, siteId, index);
            return f.exists() && f.length() > 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Hapus avatar akun ini (kembali ke lingkaran huruf). */
    public static boolean deleteAvatar(Context ctx, String siteId, int index) {
        try {
            File f = avatarFile(ctx, siteId, index);
            return !f.exists() || f.delete();
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Simpan gambar dari galeri sebagai avatar akun ini: decode
     * (di-sample supaya tidak OOM), center-crop persegi, downscale
     * ke 256x256, kompres JPEG 85 ke storage internal.
     */
    public static boolean saveAvatar(Context ctx, String siteId, int index, Uri uri) {
        if (ctx == null || uri == null) return false;
        Bitmap decoded = null;
        try {
            // Ukuran asli dulu (tanpa decode penuh).
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;
            // Sample supaya sisi terpanjang <= 512 saat decode.
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxSide / sample > 512) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                decoded = BitmapFactory.decodeStream(in, null, opts);
            }
            if (decoded == null) return false;
            // Center-crop persegi, lalu downscale. "small" adalah
            // salinan piksel yang berdiri sendiri — baru aman
            // me-recycle sumbernya setelah "small" jadi.
            int w = decoded.getWidth();
            int h = decoded.getHeight();
            int side = Math.min(w, h);
            int x = (w - side) / 2;
            int y = (h - side) / 2;
            Bitmap square = Bitmap.createBitmap(decoded, x, y, side, side);
            Bitmap small = Bitmap.createScaledBitmap(square, MAX_SIZE_PX, MAX_SIZE_PX, true);
            decoded.recycle();
            if (square != decoded) square.recycle();
            // Simpan.
            File out = avatarFile(ctx, siteId, index);
            File dir = out.getParentFile();
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                small.recycle();
                return false;
            }
            try (FileOutputStream fos = new FileOutputStream(out)) {
                small.compress(Bitmap.CompressFormat.JPEG, 85, fos);
                fos.flush();
            } finally {
                small.recycle();
            }
            return true;
        } catch (Exception e) {
            Log.d(TAG, "saveAvatar gagal: " + e);
            return false;
        }
    }

    /**
     * Muat avatar akun ini sebagai bitmap lingkaran berdiameter
     * sizePx (untuk ImageView), atau null kalau tidak ada avatar.
     */
    public static Bitmap loadCircularAvatar(Context ctx, String siteId, int index, int sizePx) {
        try {
            File f = avatarFile(ctx, siteId, index);
            if (!f.exists() || f.length() <= 0 || sizePx <= 0) return null;
            Bitmap raw = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (raw == null) return null;
            Bitmap square = raw;
            if (raw.getWidth() != sizePx || raw.getHeight() != sizePx) {
                square = Bitmap.createScaledBitmap(raw, sizePx, sizePx, true);
                raw.recycle();
            }
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setShader(new BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            float r = sizePx / 2f;
            canvas.drawCircle(r, r, r, paint);
            if (square != raw) square.recycle();
            return out;
        } catch (Exception e) {
            Log.d(TAG, "loadCircularAvatar gagal: " + e);
            return null;
        }
    }

    private static String safe(String s) {
        if (s == null || s.isEmpty()) return "site";
        return s.replaceAll("[^A-Za-z0-9_-]", "_");
    }
}
