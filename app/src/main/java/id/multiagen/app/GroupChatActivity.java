package id.multiagen.app;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Multi Agen v1.0 — group chat (mode parallel).
 *
 * Satu pesan diteruskan ke semua member, tiap member menjawab
 * lewat akunnya sendiri. Cara kirim:
 * - Member akun-1 (Muse/Flow/Gemini/GPT): dikirim otomatis dari
 *   sini lewat WebView tersembunyi (1x1, proses utama — cookie akun-1
 *   memang tinggal di proses ini). WebView dimuat, pesan diisi ke
 *   kolom chat + tombol kirim diklik (SiteAdapter), lalu balasan
 *   dibaca berkala sampai berubah / timeout 45 detik.
 * - Member akun 2/3: cookie-nya tinggal di proses lain (:muse2 dst.)
 *   dan TIDAK BISA dibaca dari sini — pesannya disimpan sebagai
 *   pesan tertunda (Store.setPendingMessage): saat user membuka chat
 *   akun itu, pesan otomatis diisi + dikirim (ChatActivity).
 *   Di thread, member ini ditandai "kirim manual".
 *
 * JUJUR: balasan HANYA ditampilkan kalau benar-benar terbaca dari
 * halaman web. Kalau tidak terbaca (selector tidak cocok / timeout),
 * thread menampilkan catatan "tidak ada balasan terbaca — buka
 * chatnya" dan TIDAK PERNAH mengarang isi balasan. Selector ada di
 * SiteAdapter dan belum terverifikasi di HP (lihat BUILD-LOG.md).
 *
 * Mode review / relay, shared context / skill / peran: v1.1
 * (lihat BUILD-LOG.md) — di v1 ini hanya parallel.
 */
public class GroupChatActivity extends AppCompatActivity {

    public static final String EXTRA_GROUP_ID = "id.multiagen.app.EXTRA_GROUP_ID";

    private String groupId;
    private Store.Group group;
    private LinearLayout messagesLayout;
    private ScrollView scrollView;
    private EditText input;
    private TextView statusView;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<WebView> hiddenWebViews = new ArrayList<>();
    private boolean sending = false;

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        groupId = getIntent() != null ? getIntent().getStringExtra(EXTRA_GROUP_ID) : null;
        group = groupId != null ? Store.getGroup(this, groupId) : null;
        if (group == null) {
            Toast.makeText(this, "Grup tidak ditemukan.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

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
        Button back = new Button(this);
        back.setText("←");
        back.setTextSize(16);
        back.setTextColor(Color.WHITE);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setMinWidth(dp(40));
        back.setMinimumWidth(dp(40));
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView title = new TextView(this);
        title.setText(group.name + "  ·  " + group.members.size() + " anggota");
        title.setTextSize(15);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.WHITE);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(title, tp);
        Button exportBtn = new Button(this);
        exportBtn.setText("Ekspor");
        exportBtn.setTextSize(11);
        exportBtn.setTextColor(Color.parseColor("#60A5FA"));
        exportBtn.setBackgroundColor(Color.TRANSPARENT);
        exportBtn.setAllCaps(false);
        exportBtn.setOnClickListener(v -> exportMarkdown());
        bar.addView(exportBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(bar);

        // ---- chip anggota ----
        LinearLayout membersRow = new LinearLayout(this);
        membersRow.setOrientation(LinearLayout.HORIZONTAL);
        membersRow.setPadding(dp(12), dp(8), dp(12), dp(4));
        for (String m : group.members) {
            String[] parts = m.split(":");
            if (parts.length != 2) continue;
            int idx = 0;
            try { idx = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
            final String pid = parts[0];
            final int aidx = idx;
            Button chip = new Button(this);
            chip.setText(Store.getAccountName(this, pid, aidx));
            chip.setTextSize(11);
            chip.setAllCaps(false);
            chip.setTextColor(Color.WHITE);
            chip.setBackground(membersChipBg(pid));
            chip.setMinHeight(dp(28));
            chip.setMinimumHeight(dp(28));
            chip.setPadding(dp(10), 0, dp(10), 0);
            chip.setOnClickListener(v -> AccountRouter.openAccount(this, pid, aidx));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
            cp.setMargins(0, 0, dp(6), 0);
            membersRow.addView(chip, cp);
        }
        content.addView(membersRow);

        statusView = new TextView(this);
        statusView.setTextSize(11);
        statusView.setTextColor(Color.parseColor("#9CA3AF"));
        statusView.setPadding(dp(12), dp(2), dp(12), dp(4));
        content.addView(statusView);

        // ---- daftar pesan ----
        scrollView = new ScrollView(this);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        messagesLayout = new LinearLayout(this);
        messagesLayout.setOrientation(LinearLayout.VERTICAL);
        messagesLayout.setPadding(dp(12), dp(4), dp(12), dp(12));
        scrollView.addView(messagesLayout, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scrollView);

        // ---- input ----
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setPadding(dp(12), dp(8), dp(12), dp(12));
        inputRow.setBackgroundColor(Color.parseColor("#111827"));
        input = new EditText(this);
        input.setHint("Tulis pesan untuk semua anggota…");
        input.setHintTextColor(Color.parseColor("#6B7280"));
        input.setTextColor(Color.WHITE);
        input.setBackgroundColor(Color.parseColor("#1F2937"));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inputRow.addView(input, ip);
        Button send = new Button(this);
        send.setText("Kirim");
        send.setTextColor(Color.WHITE);
        send.setBackgroundColor(Color.parseColor("#22C55E"));
        send.setAllCaps(false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.setMargins(dp(8), 0, 0, 0);
        send.setOnClickListener(v -> sendToAll());
        inputRow.addView(send, sp);
        content.addView(inputRow);

        // WebView tersembunyi (1x1) untuk pengiriman otomatis
        FrameLayout hidden = new FrameLayout(this);
        hidden.setLayoutParams(new FrameLayout.LayoutParams(1, 1));
        root.addView(hidden);
        hiddenContainer = hidden;

        setContentView(root);
        renderMessages();
    }

    private FrameLayout hiddenContainer;

    private android.graphics.drawable.GradientDrawable membersChipBg(String providerId) {
        Providers.Provider p = Providers.byId(this, providerId);
        int color = p != null ? p.badgeColor : 0xFF475569;
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(14));
        return d;
    }

    private void renderMessages() {
        messagesLayout.removeAllViews();
        List<Store.GroupMsg> msgs = Store.getGroupMessages(this, groupId);
        if (msgs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Belum ada pesan. Tulis pesan di bawah — pesan akan diteruskan ke semua anggota grup.");
            empty.setTextColor(Color.parseColor("#6B7280"));
            empty.setTextSize(13);
            empty.setPadding(dp(4), dp(12), dp(4), dp(12));
            messagesLayout.addView(empty);
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
        for (Store.GroupMsg m : msgs) {
            LinearLayout bubble = new LinearLayout(this);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(dp(10), dp(8), dp(10), dp(8));
            boolean isSystem = m.sender.startsWith("Sistem");
            boolean isUser = "Kamu".equals(m.sender);
            bubble.setBackgroundColor(isUser ? Color.parseColor("#14532D")
                    : isSystem ? Color.parseColor("#1F2937") : Color.parseColor("#1E3A5F"));
            TextView sender = new TextView(this);
            sender.setText(m.sender + "  ·  " + fmt.format(new Date(m.ts)));
            sender.setTextSize(11);
            sender.setTypeface(null, android.graphics.Typeface.BOLD);
            sender.setTextColor(Color.parseColor("#9CA3AF"));
            bubble.addView(sender);
            TextView body = new TextView(this);
            body.setText(m.text);
            body.setTextSize(14);
            body.setTextColor(Color.WHITE);
            body.setPadding(0, dp(4), 0, 0);
            bubble.addView(body);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.setMargins(0, 0, 0, dp(8));
            messagesLayout.addView(bubble, bp);
        }
        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private void addMsg(String sender, String text) {
        Store.addGroupMessage(this, groupId, sender, text);
        renderMessages();
    }

    private void sendToAll() {
        if (sending) {
            Toast.makeText(this, "Masih mengirim pesan sebelumnya…", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        input.setText("");
        sending = true;
        addMsg("Kamu", text);
        statusView.setText("Mengirim ke " + group.members.size() + " anggota…");
        // kirim satu per satu (berurutan, supaya WebView tersembunyi tidak berebut)
        dispatchNext(0, text);
    }

    private void dispatchNext(final int pos, final String text) {
        if (pos >= group.members.size()) {
            sending = false;
            statusView.setText("Selesai. Balasan yang tidak terbaca bisa dilihat dengan membuka chat anggota.");
            return;
        }
        String m = group.members.get(pos);
        String[] parts = m.split(":");
        if (parts.length != 2) { dispatchNext(pos + 1, text); return; }
        final String pid = parts[0];
        int idx = 0;
        try { idx = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
        final String memberName = Store.getAccountName(this, pid, idx);
        if (idx > 0) {
            // Akun 2/3: cookie di proses lain — simpan pesan tertunda.
            Store.setPendingMessage(this, pid, idx, text);
            addMsg("Sistem", memberName + " (akun " + (idx + 1) + "): pesan disimpan — "
                    + "buka chat akun ini untuk mengirim otomatis.");
            DebugLog.log(this, "Grup", "member " + memberName + " akun-2/3 -> pesan tertunda");
            dispatchNext(pos + 1, text);
            return;
        }
        Providers.Provider p = Providers.byId(this, pid);
        if (p == null) {
            addMsg("Sistem", memberName + ": provider tidak ditemukan.");
            dispatchNext(pos + 1, text);
            return;
        }
        dispatchViaHiddenWebView(p, memberName, text, () -> dispatchNext(pos + 1, text));
    }

    /** Kirim lewat WebView tersembunyi + baca balasan (polling, timeout 45 dtk). */
    @SuppressLint("SetJavaScriptEnabled")
    private void dispatchViaHiddenWebView(final Providers.Provider p, final String memberName,
                                          final String text, final Runnable done) {
        final WebView wv = new WebView(this);
        hiddenWebViews.add(wv);
        hiddenContainer.addView(wv, new FrameLayout.LayoutParams(1, 1));
        CookieManager.getInstance().setAcceptCookie(true);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        final String[] baseline = {""};
        final boolean[] finished = {false};
        final Runnable finish = () -> {
            if (finished[0]) return;
            finished[0] = true;
            try { hiddenContainer.removeView(wv); wv.destroy(); } catch (Exception ignored) {}
            hiddenWebViews.remove(wv);
            done.run();
        };
        // timeout keseluruhan 60 detik
        handler.postDelayed(finish, 60000);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // tunggu halaman web app-nya siap, lalu baca baseline + kirim
                handler.postDelayed(() -> {
                    if (finished[0]) return;
                    view.evaluateJavascript(SiteAdapter.readReplyScript(p.id), base -> {
                        baseline[0] = unquoteJs(base);
                        view.evaluateJavascript(
                                SiteAdapter.sendScript(p.id, ChatActivity.jsString(text)), sent -> {
                            DebugLog.log(GroupChatActivity.this, "Grup",
                                    "kirim ke " + memberName + ": " + sent);
                            if (!"\"OK\"".equals(sent)) {
                                addMsg("Sistem", memberName + ": gagal mengirim otomatis (" + sent
                                        + ") — buka chatnya untuk mengirim manual.");
                                finish.run();
                                return;
                            }
                            pollReply(view, p.id, memberName, baseline[0],
                                    System.currentTimeMillis(), finish);
                        });
                    });
                }, 2500);
            }
        });
        wv.loadUrl(p.url);
    }

    private void pollReply(final WebView view, final String providerId, final String memberName,
                           final String baseline, final long startMs, final Runnable finish) {
        if (System.currentTimeMillis() - startMs > 45000) {
            addMsg("Sistem", memberName + ": tidak ada balasan terbaca dalam 45 detik — "
                    + "buka chatnya untuk melihat balasan.");
            finish.run();
            return;
        }
        view.evaluateJavascript(SiteAdapter.readReplyScript(providerId), value -> {
            String reply = unquoteJs(value);
            if (reply != null && reply.length() > baseline.length() + 10) {
                // balasan baru: ambil bagian yang belum ada di baseline
                String fresh = reply;
                if (!baseline.isEmpty() && reply.startsWith(baseline)) {
                    fresh = reply.substring(baseline.length()).trim();
                }
                if (fresh.length() > 8000) fresh = fresh.substring(0, 8000) + "…";
                if (!fresh.isEmpty()) {
                    addMsg(memberName, fresh);
                    finish.run();
                    return;
                }
            }
            handler.postDelayed(() -> pollReply(view, providerId, memberName, baseline, startMs, finish), 3000);
        });
    }

    /** Nilai balik evaluateJavascript: string JSON-quoted, atau "null". */
    private static String unquoteJs(String v) {
        if (v == null || "null".equals(v)) return "";
        try {
            Object o = new org.json.JSONTokener(v).nextValue();
            if (o instanceof String) return (String) o;
        } catch (Exception ignored) {
        }
        return v;
    }

    /** Ekspor thread grup ke Markdown: disalin ke clipboard + disimpan di filesDir. */
    private void exportMarkdown() {
        List<Store.GroupMsg> msgs = Store.getGroupMessages(this, groupId);
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(group.name).append("\n\n");
        sb.append("Anggota: ");
        List<String> names = new ArrayList<>();
        for (String m : group.members) {
            String[] parts = m.split(":");
            if (parts.length == 2) {
                try { names.add(Store.getAccountName(this, parts[0], Integer.parseInt(parts[1]))); }
                catch (Exception ignored) { names.add(m); }
            }
        }
        sb.append(android.text.TextUtils.join(", ", names)).append("\n\n");
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        for (Store.GroupMsg m : msgs) {
            sb.append("**").append(m.sender).append("** (")
                    .append(fmt.format(new Date(m.ts))).append("):\n\n")
                    .append(m.text).append("\n\n");
        }
        String md = sb.toString();
        try {
            File f = new File(getFilesDir(), "grup-" + groupId + ".md");
            try (OutputStreamWriter w = new OutputStreamWriter(
                    new FileOutputStream(f), StandardCharsets.UTF_8)) {
                w.write(md);
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("chat-grup", md));
            Toast.makeText(this, "Chat diekspor (Markdown disalin + tersimpan di " + f.getName() + ").",
                    Toast.LENGTH_LONG).show();
            DebugLog.log(this, "Ekspor", "grup " + group.name + ": " + msgs.size() + " pesan");
        } catch (Exception e) {
            Toast.makeText(this, "Gagal ekspor: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        for (WebView wv : new ArrayList<>(hiddenWebViews)) {
            try { wv.destroy(); } catch (Exception ignored) {}
        }
        hiddenWebViews.clear();
        super.onDestroy();
    }
}
