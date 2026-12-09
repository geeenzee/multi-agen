package id.multiagen.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

/**
 * Multi Agen v1.0.6 — dialog daftar Unduhan (dipangkas dari
 * DownloadsDialog AI G v1.7.12).
 *
 * Dibuka dari tab Saya → "Unduhan". Daftar terbaru dulu dari
 * DownloadsList (folder Download / "Multi Agen"): ketuk baris
 * untuk membuka file (APK → installer), ketuk 🗑 untuk menghapus
 * file itu (dengan konfirmasi). Tombol "Perbarui" menyegarkan
 * daftar di tempat.
 */
public final class DownloadsDialog {

    private DownloadsDialog() {
    }

    /** Tampilkan dialog "Unduhan" di atas activity yang diberikan. */
    public static void show(final Activity activity) {
        final Context ctx = activity;
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 16);
        body.setPadding(pad, dp(activity, 8), pad, dp(activity, 8));

        final LinearLayout listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        body.addView(listContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog[] dialogRef = new AlertDialog[1];
        // Holder array supaya Runnable bisa memanggil dirinya sendiri
        // dari dalam tubuhnya (final lokal tidak boleh dipakai di
        // dalam inisialisasi dirinya sendiri — error kompilasi).
        final Runnable[] rebuildListRef = new Runnable[1];

        final Runnable rebuildList = new Runnable() {
            @Override
            public void run() {
                listContainer.removeAllViews();
                java.util.List<DownloadsList.Item> items = DownloadsList.list(ctx);
                if (items.isEmpty()) {
                    TextView empty = new TextView(ctx);
                    empty.setText("Belum ada unduhan.\n\nFile yang diunduh dari Multi Agen "
                            + "akan muncul di sini (folder Download / \"Multi Agen\").");
                    empty.setTextColor(Color.parseColor("#9CA3AF"));
                    empty.setTextSize(13);
                    empty.setPadding(0, dp(activity, 12), 0, dp(activity, 12));
                    listContainer.addView(empty);
                    return;
                }
                for (final DownloadsList.Item item : items) {
                    LinearLayout row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(activity, 10), dp(activity, 10),
                            dp(activity, 10), dp(activity, 10));
                    row.setBackgroundColor(Color.parseColor("#1F2937"));

                    LinearLayout texts = new LinearLayout(ctx);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    TextView name = new TextView(ctx);
                    name.setText(item.name);
                    name.setTextColor(Color.WHITE);
                    name.setTextSize(13);
                    name.setSingleLine(true);
                    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    texts.addView(name);
                    TextView meta = new TextView(ctx);
                    meta.setText(DownloadsList.formatSize(item.sizeBytes)
                            + "  •  " + DownloadsList.formatDate(item.dateMillis)
                            + (item.isApk() ? "  •  ketuk untuk memasang" : ""));
                    meta.setTextColor(Color.parseColor("#9CA3AF"));
                    meta.setTextSize(11);
                    meta.setSingleLine(true);
                    meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    texts.addView(meta);
                    row.addView(texts, new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    Button del = new Button(ctx);
                    del.setText("🗑");
                    del.setTextSize(14);
                    del.setTextColor(Color.parseColor("#F87171"));
                    del.setBackgroundColor(Color.TRANSPARENT);
                    del.setMinWidth(dp(activity, 36));
                    del.setMinimumWidth(dp(activity, 36));
                    del.setMinHeight(dp(activity, 36));
                    del.setMinimumHeight(dp(activity, 36));
                    del.setPadding(0, 0, 0, 0);
                    del.setOnClickListener(v -> new AlertDialog.Builder(activity)
                            .setTitle("Hapus file?")
                            .setMessage("File \"" + item.name + "\" akan dihapus dari Download/Multi Agen.")
                            .setPositiveButton("Hapus", (d, which) -> {
                                boolean ok = DownloadsList.deleteFile(activity, item);
                                Toast.makeText(activity, ok
                                                ? "File dihapus."
                                                : "Gagal menghapus file.",
                                        Toast.LENGTH_SHORT).show();
                                if (rebuildListRef[0] != null) rebuildListRef[0].run();
                            })
                            .setNegativeButton("Batal", null)
                            .show());
                    row.addView(del);

                    row.setOnClickListener(v -> {
                        // Tutup dulu supaya installer/viewer sistem
                        // tampil di atas.
                        if (dialogRef[0] != null) dialogRef[0].dismiss();
                        DownloadsList.openFile(activity, item);
                    });
                    listContainer.addView(row);
                    View gap = new View(ctx);
                    gap.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 6)));
                    listContainer.addView(gap);
                }
            }
        };
        rebuildListRef[0] = rebuildList;
        rebuildList.run();

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Unduhan")
                .setView(scroll)
                .setPositiveButton("Perbarui", (d, which) -> {
                    // Disegarkan di tempat lewat hook di bawah —
                    // tombol ini tidak menutup dialog.
                })
                .setNegativeButton("Tutup", null)
                .create();
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(d -> dialogRef[0] = null);
        // "Perbarui" menyegarkan DI TEMPAT, bukan menutup: hook
        // tombolnya setelah show() lalu rebuild daftarnya.
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                v -> { if (rebuildListRef[0] != null) rebuildListRef[0].run(); });
    }

    private static int dp(Activity activity, int value) {
        float density = activity.getResources().getDisplayMetrics().density;
        return (int) (value * density + 0.5f);
    }
}
