package id.multiagen.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Multi Agen v1.0 — layar utama. Layout meniru aplikasi asli
 * (screenshot user), BUKAN layout AI G:
 *
 * Messages (layar utama): judul aplikasi kiri atas + tombol + bulat
 * kanan atas; search bar "Cari percakapan, akun, atau grup"; bar pill
 * filter All | Muse | Flow | Gemini | GPT | (+ Site); daftar akun —
 * tiap baris avatar bulat (titik hijau kalau online), nama akun,
 * tag kanan ("Muse · Web"), "Buka percakapan", bar kuota + teks
 * "Terpakai 39% · +Extra" dan "Weekly limit resets on Dec 14".
 *
 * Contacts: judul "Kontak", tombol +, search "Cari akun atau grup";
 * seksi lipat "Grup chat saya" (jumlah + tombol +) berisi grup +
 * "Anggota: N" + edit/hapus; seksi lipat per provider
 * ("Muse · Meta" 1/1 + tombol +, dst.) — seksi kosong: "Belum ada
 * akun. Ketuk + untuk menambah."; kartu akun: avatar, nama, tag,
 * ikon petir/edit/hapus, bar "Free plan" + "40%", "Weekly limit
 * resets on Dec 14" + chip "Extra 0% · 31B token tersisa".
 *
 * Bottom nav (3 tab): Pesan | Kontak | Saya. Tab aktif hijau.
 * Warna: dark theme hitam, kartu abu gelap, aksen hijau untuk
 * pill/tab aktif, biru untuk bar kuota. Bahasa UI: Indonesia.
 *
 * Catatan kuota: refresh kuota Muse HANYA bisa dari proses akun itu
 * sendiri (cookie-nya tinggal di sana). Akun 1 (proses utama) bisa
 * di-refresh dari sini; akun 2/3 harus dibuka chatnya dan menekan
 * tombol "⟳ Kuota" di sana — tombol petir di kartu akun 2/3 membuka
 * chatnya dan memberi tahu hal ini.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAB_MESSAGES = "messages";
    private static final String TAB_CONTACTS = "contacts";
    private static final String TAB_ME = "me";

    private String currentTab = TAB_MESSAGES;
    /** Filter pill: "all" atau providerId. */
    private String filter = "all";
    private String searchQuery = "";

    private LinearLayout contentArea;
    private Button navMessages, navContacts, navMe;
    private final Map<String, Boolean> sectionCollapsed = new HashMap<>();
    private boolean quotaAutoFetched = false;

    /** v1.0.6 — picker galeri untuk "Ganti Avatar" (Kontak → ✎). */
    private String pendingAvatarProvider;
    private int pendingAvatarIndex = -1;
    private final ActivityResultLauncher<String> avatarPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(),
                    (Uri uri) -> {
                        if (uri == null || pendingAvatarProvider == null
                                || pendingAvatarIndex < 0) return;
                        boolean ok = AvatarStore.saveAvatar(this,
                                pendingAvatarProvider, pendingAvatarIndex, uri);
                        Toast.makeText(this, ok ? "Avatar diganti."
                                        : "Gagal menyimpan avatar.",
                                Toast.LENGTH_SHORT).show();
                        pendingAvatarProvider = null;
                        pendingAvatarIndex = -1;
                        showTab(TAB_CONTACTS);
                    });

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackgroundColor(Color.BLACK);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        contentArea = new LinearLayout(this);
        contentArea.setOrientation(LinearLayout.VERTICAL);
        content.addView(contentArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- bottom nav ----
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.parseColor("#111827"));
        nav.setPadding(0, dp(6), 0, dp(6));
        navMessages = navButton("💬", "Pesan");
        navContacts = navButton("👥", "Kontak");
        navMe = navButton("👤", "Saya");
        navMessages.setOnClickListener(v -> showTab(TAB_MESSAGES));
        navContacts.setOnClickListener(v -> showTab(TAB_CONTACTS));
        navMe.setOnClickListener(v -> showTab(TAB_ME));
        nav.addView(navMessages, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(navContacts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nav.addView(navMe, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(nav);

        setContentView(root);
        showTab(TAB_MESSAGES);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // kembali dari chat: nama/kuota mungkin berubah — gambar ulang
        showTab(currentTab);
    }

    private Button navButton(String icon, String label) {
        Button b = new Button(this);
        b.setText(icon + "\n" + label);
        b.setTextSize(11);
        b.setTextColor(Color.parseColor("#6B7280"));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private void showTab(String tab) {
        currentTab = tab;
        navMessages.setTextColor(TAB_MESSAGES.equals(tab) ? Color.parseColor("#22C55E") : Color.parseColor("#6B7280"));
        navContacts.setTextColor(TAB_CONTACTS.equals(tab) ? Color.parseColor("#22C55E") : Color.parseColor("#6B7280"));
        navMe.setTextColor(TAB_ME.equals(tab) ? Color.parseColor("#22C55E") : Color.parseColor("#6B7280"));
        contentArea.removeAllViews();
        if (TAB_MESSAGES.equals(tab)) renderMessages();
        else if (TAB_CONTACTS.equals(tab)) renderContacts();
        else renderMe();
    }

    // ================= Messages =================

    private void renderMessages() {
        // judul + tombol +
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(12), dp(16), dp(8));
        TextView title = new TextView(this);
        title.setText("Multi Agen");
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button add = circleButton("+");
        add.setOnClickListener(v -> onAddPressed());
        header.addView(add);
        contentArea.addView(header);

        // search
        EditText search = new EditText(this);
        search.setHint("Cari percakapan, akun, atau grup");
        search.setHintTextColor(Color.parseColor("#6B7280"));
        search.setTextColor(Color.WHITE);
        search.setBackground(searchBg());
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setTextSize(14);
        if (!searchQuery.isEmpty()) search.setText(searchQuery);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString();
                renderMessagesList();
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.setMargins(dp(16), 0, dp(16), dp(8));
        contentArea.addView(search, sp);

        // pill filter
        HorizontalScrollView pillScroll = new HorizontalScrollView(this);
        pillScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout pills = new LinearLayout(this);
        pills.setOrientation(LinearLayout.HORIZONTAL);
        pills.setPadding(dp(16), 0, dp(16), dp(8));
        addPill(pills, "all", "Semua");
        for (Providers.Provider p : Providers.all(this)) {
            addPill(pills, p.id, p.shortName);
        }
        Button sitePill = pillButton("+ Site", false);
        sitePill.setOnClickListener(v -> showAddSiteDialog());
        pills.addView(sitePill);
        pillScroll.addView(pills);
        contentArea.addView(pillScroll);

        // daftar akun (scroll)
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(4), 0, dp(16));
        list.setTag("messages_list");
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        contentArea.addView(scroll);
        renderMessagesList();

        // auto-fetch kuota Muse akun 1 sekali per tampilan pertama
        if (!quotaAutoFetched) {
            quotaAutoFetched = true;
            Store.Quota q = Store.getQuota(this, "muse", 0);
            if (q.used < 0) refreshMuseQuota(0, false);
        }
    }

    private void renderMessagesList() {
        LinearLayout list = contentArea.findViewWithTag("messages_list");
        if (list == null) return;
        list.removeAllViews();
        List<AccountRef> refs = filteredAccounts();
        if (refs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Belum ada akun di sini. Ketuk + untuk menambah akun.");
            empty.setTextColor(Color.parseColor("#6B7280"));
            empty.setTextSize(14);
            empty.setPadding(dp(16), dp(24), dp(16), dp(24));
            empty.setGravity(Gravity.CENTER);
            list.addView(empty);
            return;
        }
        for (AccountRef ref : refs) {
            list.addView(accountRow(ref, false));
            View divider = new View(this);
            divider.setBackgroundColor(Color.parseColor("#1F2937"));
            list.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
    }

    private void addPill(LinearLayout pills, String id, String label) {
        boolean active = filter.equals(id);
        Button pill = pillButton(label, active);
        pill.setOnClickListener(v -> {
            filter = id;
            showTab(TAB_MESSAGES);
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        p.setMargins(0, 0, dp(8), 0);
        pills.addView(pill, p);
    }

    private Button pillButton(String label, boolean active) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setMinHeight(dp(32));
        b.setMinimumHeight(dp(32));
        b.setPadding(dp(16), 0, dp(16), 0);
        GradientDrawable bg = new GradientDrawable();
        if (active) {
            bg.setColor(Color.parseColor("#22C55E"));
            b.setTextColor(Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#1F2937"));
            b.setTextColor(Color.parseColor("#D1D5DB"));
        }
        bg.setCornerRadius(dp(16));
        b.setBackground(bg);
        return b;
    }

    private GradientDrawable searchBg() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor("#1F2937"));
        d.setCornerRadius(dp(10));
        return d;
    }

    /** v1.0.6 — background pill warna solid (tombol dialog avatar). */
    private GradientDrawable pillBg(String color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(color));
        d.setCornerRadius(dp(8));
        return d;
    }

    private Button circleButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(20);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1F2937"));
        bg.setShape(GradientDrawable.OVAL);
        b.setBackground(bg);
        b.setMinWidth(dp(44));
        b.setMinimumWidth(dp(44));
        b.setMinHeight(dp(44));
        b.setMinimumHeight(dp(44));
        b.setPadding(0, 0, 0, 0);
        return b;
    }

    /** Semua akun yang cocok dengan filter pill + pencarian. */
    private List<AccountRef> filteredAccounts() {
        List<AccountRef> out = new ArrayList<>();
        String q = searchQuery.trim().toLowerCase();
        for (Providers.Provider p : Providers.all(this)) {
            if (!"all".equals(filter) && !filter.equals(p.id)) continue;
            for (int i : Store.getOpenedIndices(this, p.id)) {
                String name = Store.getAccountName(this, p.id, i);
                if (!q.isEmpty() && !name.toLowerCase().contains(q)
                        && !p.shortName.toLowerCase().contains(q)
                        && !p.name.toLowerCase().contains(q)) continue;
                out.add(new AccountRef(p, i));
            }
        }
        return out;
    }

    private static final class AccountRef {
        final Providers.Provider provider;
        final int index;
        AccountRef(Providers.Provider p, int i) { provider = p; index = i; }
    }

    /** Baris akun (dipakai Messages; Contacts memakai kartu yang lebih lengkap). */
    private View accountRow(final AccountRef ref, boolean detailed) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackgroundColor(Color.BLACK);
        row.setOnClickListener(v -> AccountRouter.openAccount(this, ref.provider.id, ref.index));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(avatarView(ref));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(dp(12), 0, dp(8), 0);
        TextView name = new TextView(this);
        name.setText(Store.getAccountName(this, ref.provider.id, ref.index));
        name.setTextSize(16);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setTextColor(Color.WHITE);
        texts.addView(name);
        TextView sub = new TextView(this);
        sub.setText("Buka percakapan");
        sub.setTextSize(13);
        sub.setTextColor(Color.parseColor("#9CA3AF"));
        texts.addView(sub);
        top.addView(texts, tp);
        TextView tag = new TextView(this);
        tag.setText(Store.getAccountDisplayTag(this, ref.provider.id, ref.index));
        tag.setTextSize(11);
        tag.setTextColor(Color.parseColor("#93C5FD"));
        GradientDrawable tagBg = new GradientDrawable();
        tagBg.setColor(Color.parseColor("#1E3A5F"));
        tagBg.setCornerRadius(dp(8));
        tag.setBackground(tagBg);
        tag.setPadding(dp(8), dp(4), dp(8), dp(4));
        top.addView(tag);
        row.addView(top);

        // kuota (khusus Muse; provider lain belum ada kuota di v1)
        if ("muse".equals(ref.provider.id)) {
            Store.Quota quota = Store.getQuota(this, ref.provider.id, ref.index);
            LinearLayout quotaRow = new LinearLayout(this);
            quotaRow.setOrientation(LinearLayout.HORIZONTAL);
            quotaRow.setGravity(Gravity.CENTER_VERTICAL);
            quotaRow.setPadding(dp(60), dp(8), 0, 0);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(Math.max(0, quota.used));
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#3B82F6")));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#374151")));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(6), 1f);
            quotaRow.addView(bar, bp);
            TextView used = new TextView(this);
            used.setTextSize(12);
            used.setTextColor(Color.parseColor("#D1D5DB"));
            if (quota.used >= 0) {
                used.setText("Terpakai " + quota.used + "%"
                        + (quota.extraUsed >= 0 ? " · +Extra" : ""));
            } else {
                used.setText("Kuota belum diambil");
            }
            LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            up.setMargins(dp(8), 0, 0, 0);
            quotaRow.addView(used, up);
            row.addView(quotaRow);
            if (quota.subtext != null && !quota.subtext.isEmpty()) {
                TextView reset = new TextView(this);
                reset.setText(quota.subtext);
                reset.setTextSize(12);
                reset.setTextColor(Color.parseColor("#9CA3AF"));
                reset.setPadding(dp(60), dp(2), 0, 0);
                row.addView(reset);
            }
            // v1.0.3: kalau kuota yang tampil adalah data lama (fetch
            // terakhir gagal), beri label kapan terakhir berhasil dicek.
            if (quota.used >= 0 && quota.fetchedAt > 0) {
                TextView stale = new TextView(this);
                stale.setText("Terakhir dicek " + Store.formatFetchedAt(quota.fetchedAt));
                stale.setTextSize(11);
                stale.setTextColor(Color.parseColor("#6B7280"));
                stale.setPadding(dp(60), dp(1), 0, 0);
                row.addView(stale);
            }
        }
        return row;
    }

    /**
     * Avatar bulat: foto custom (kalau ada, satu sumber yang sama
     * untuk Pesan + Kontak — v1.0.6) atau huruf awal nama di warna
     * provider; titik online di pojok. Ukuran tampil tetap 48dp.
     */
    private View avatarView(AccountRef ref) {
        FrameLayout wrap = new FrameLayout(this);
        wrap.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        Bitmap custom = AvatarStore.loadCircularAvatar(this,
                ref.provider.id, ref.index, dp(48));
        if (custom != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(custom);
            wrap.addView(iv, new FrameLayout.LayoutParams(dp(48), dp(48)));
        } else {
            TextView av = new TextView(this);
            String name = Store.getAccountName(this, ref.provider.id, ref.index);
            av.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
            av.setTextSize(20);
            av.setTypeface(null, android.graphics.Typeface.BOLD);
            av.setTextColor(Color.WHITE);
            av.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ref.provider.badgeColor);
            bg.setShape(GradientDrawable.OVAL);
            av.setBackground(bg);
            wrap.addView(av, new FrameLayout.LayoutParams(dp(48), dp(48)));
        }
        // titik online: hijau kalau ada cookie login (hanya bisa dicek untuk akun 1 di proses ini)
        boolean online = false;
        if (ref.index == 0) {
            online = !CookieTools.readCookies(ref.provider.id).isEmpty();
        }
        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setColor(online ? Color.parseColor("#22C55E") : Color.parseColor("#6B7280"));
        dotBg.setShape(GradientDrawable.OVAL);
        dot.setBackground(dotBg);
        FrameLayout.LayoutParams dp2 = new FrameLayout.LayoutParams(dp(12), dp(12));
        dp2.gravity = Gravity.BOTTOM | Gravity.END;
        wrap.addView(dot, dp2);
        return wrap;
    }

    /** Refresh kuota Muse akun 1 dari proses ini; akun 2/3 harus dibuka chatnya. */
    private void refreshMuseQuota(int index, boolean showToast) {
        if (index > 0) {
            if (showToast) {
                Toast.makeText(this, "Buka akun ini untuk refresh kuota (tombol ⟳ Kuota di chat).",
                        Toast.LENGTH_LONG).show();
            }
            AccountRouter.openAccount(this, "muse", index);
            return;
        }
        QuotaFetcher.fetch(this, r -> {
            if (r.status == QuotaFetcher.Status.OK) {
                Store.saveQuota(this, "muse", index, r.quota);
                if (showToast) {
                    Toast.makeText(this, r.quota.used >= 0
                            ? "Kuota diperbarui: Terpakai " + r.quota.used + "%"
                            : "Kuota diperbarui.", Toast.LENGTH_LONG).show();
                }
                showTab(currentTab);
            } else {
                // v1.0.3 (jujur): kalau refresh gagal tapi ada kuota
                // tersimpan, tampilkan data terakhir + kapan dicek.
                Store.Quota last = Store.getQuota(this, "muse", index);
                if (showToast) {
                    if (last.used >= 0) {
                        Toast.makeText(this, "Kuota gagal diperbarui — data terakhir (dicek "
                                + Store.formatFetchedAt(last.fetchedAt) + "): Terpakai "
                                + last.used + "%", Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, r.error, Toast.LENGTH_LONG).show();
                    }
                }
                DebugLog.log(this, "Kuota", "refresh gagal: " + r.error);
                showTab(currentTab);
            }
        });
    }

    private void onAddPressed() {
        if ("all".equals(filter)) {
            // pilih provider dulu
            List<Providers.Provider> all = Providers.all(this);
            String[] names = new String[all.size() + 1];
            for (int i = 0; i < all.size(); i++) names[i] = all.get(i).name;
            names[all.size()] = "+ Site baru…";
            new AlertDialog.Builder(this)
                    .setTitle("Tambah akun ke provider mana?")
                    .setItems(names, (d, which) -> {
                        if (which == all.size()) showAddSiteDialog();
                        else addAccountTo(all.get(which).id);
                    })
                    .show();
        } else {
            addAccountTo(filter);
        }
    }

    private void addAccountTo(String providerId) {
        if (Store.getOpenedCount(this, providerId) == 0) {
            Toast.makeText(this, "Buka akun pertama — login dengan akunmu di sini.",
                    Toast.LENGTH_LONG).show();
            AccountRouter.openAccount(this, providerId, 0);
            return;
        }
        int idx = Store.addAccount(this, providerId);
        if (idx < 0) {
            Toast.makeText(this, "Maksimal " + Store.MAX_ACCOUNTS_PER_PROVIDER
                    + " akun per provider.", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Akun ditambahkan — login dengan akun berbeda di sini.",
                Toast.LENGTH_LONG).show();
        AccountRouter.openAccount(this, providerId, idx);
    }

    private void showAddSiteDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        final EditText nameInput = new EditText(this);
        nameInput.setHint("Nama situs (mis. Grok)");
        form.addView(nameInput);
        final EditText urlInput = new EditText(this);
        urlInput.setHint("Alamat web (mis. grok.com)");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        form.addView(urlInput, lp);
        new AlertDialog.Builder(this)
                .setTitle("Tambah Site")
                .setMessage("Site baru hanya membuka web-nya (tanpa kuota).")
                .setView(form)
                .setPositiveButton("Tambah", (d, which) -> {
                    String id = Store.addCustomProvider(this,
                            nameInput.getText().toString(), urlInput.getText().toString());
                    if (id == null) {
                        Toast.makeText(this, "Nama / alamat web tidak valid.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    Toast.makeText(this, "Site ditambahkan.", Toast.LENGTH_SHORT).show();
                    filter = id;
                    showTab(TAB_MESSAGES);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ================= Contacts =================

    private void renderContacts() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(12), dp(16), dp(8));
        TextView title = new TextView(this);
        title.setText("Kontak");
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button add = circleButton("+");
        add.setOnClickListener(v -> onAddPressed());
        header.addView(add);
        contentArea.addView(header);

        EditText search = new EditText(this);
        search.setHint("Cari akun atau grup");
        search.setHintTextColor(Color.parseColor("#6B7280"));
        search.setTextColor(Color.WHITE);
        search.setBackground(searchBg());
        search.setPadding(dp(14), dp(10), dp(14), dp(10));
        search.setTextSize(14);
        if (!searchQuery.isEmpty()) search.setText(searchQuery);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s.toString();
                showTab(TAB_CONTACTS);
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.setMargins(dp(16), 0, dp(16), dp(8));
        contentArea.addView(search, sp);

        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(4), 0, dp(16));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        contentArea.addView(scroll);

        // --- seksi grup chat ---
        List<Store.Group> groups = Store.getGroups(this);
        list.addView(sectionHeader("💬  Grup chat saya", String.valueOf(groups.size()),
                "groups", () -> showCreateGroupDialog()));
        if (!isCollapsed("groups")) {
            if (groups.isEmpty()) {
                list.addView(emptyText("Belum ada grup. Ketuk + untuk membuat grup chat."));
            }
            for (Store.Group g : groups) {
                if (!matchesSearch(g.name)) continue;
                list.addView(groupRow(g));
            }
        }

        // --- seksi per provider ---
        for (Providers.Provider p : Providers.all(this)) {
            int count = Store.getOpenedCount(this, p.id);
            String key = "provider:" + p.id;
            String countText = count == 0 ? "0" : count + "/" + count;
            list.addView(sectionHeader("  " + p.name, countText, key,
                    () -> addAccountTo(p.id)));
            if (isCollapsed(key)) continue;
            if (count == 0) {
                list.addView(emptyText("Belum ada akun. Ketuk + untuk menambah."));
                continue;
            }
            for (int i : Store.getOpenedIndices(this, p.id)) {
                AccountRef ref = new AccountRef(p, i);
                if (!matchesSearch(Store.getAccountName(this, p.id, i))
                        && !matchesSearch(p.name)) continue;
                list.addView(accountCard(ref));
                View divider = new View(this);
                divider.setBackgroundColor(Color.parseColor("#1F2937"));
                list.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 1));
            }
        }
    }

    private boolean matchesSearch(String s) {
        String q = searchQuery.trim().toLowerCase();
        return q.isEmpty() || (s != null && s.toLowerCase().contains(q));
    }

    private boolean isCollapsed(String key) {
        Boolean b = sectionCollapsed.get(key);
        return b != null && b;
    }

    private View sectionHeader(String title, String count, final String key, Runnable onAdd) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(10));
        row.setBackgroundColor(Color.parseColor("#111827"));
        TextView chevron = new TextView(this);
        chevron.setText(isCollapsed(key) ? "▸ " : "▾ ");
        chevron.setTextColor(Color.parseColor("#9CA3AF"));
        chevron.setTextSize(14);
        row.addView(chevron);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setTextColor(Color.WHITE);
        row.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView c = new TextView(this);
        c.setText(count);
        c.setTextSize(13);
        c.setTextColor(Color.parseColor("#9CA3AF"));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.setMargins(0, 0, dp(8), 0);
        row.addView(c, cp);
        Button add = new Button(this);
        add.setText("+");
        add.setTextSize(16);
        add.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#374151"));
        bg.setShape(GradientDrawable.OVAL);
        add.setBackground(bg);
        add.setMinWidth(dp(32));
        add.setMinimumWidth(dp(32));
        add.setMinHeight(dp(32));
        add.setMinimumHeight(dp(32));
        add.setPadding(0, 0, 0, 0);
        add.setOnClickListener(v -> onAdd.run());
        row.addView(add);
        row.setOnClickListener(v -> {
            sectionCollapsed.put(key, !isCollapsed(key));
            showTab(TAB_CONTACTS);
        });
        return row;
    }

    private TextView emptyText(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.parseColor("#6B7280"));
        t.setTextSize(13);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private View groupRow(final Store.Group g) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setOnClickListener(v -> {
            android.content.Intent i = new android.content.Intent(
                    this, GroupChatActivity.class);
            i.putExtra(GroupChatActivity.EXTRA_GROUP_ID, g.id);
            startActivity(i);
        });
        TextView av = new TextView(this);
        av.setText("👥");
        av.setTextSize(20);
        av.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#374151"));
        bg.setShape(GradientDrawable.OVAL);
        av.setBackground(bg);
        row.addView(av, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(dp(12), 0, dp(8), 0);
        TextView name = new TextView(this);
        name.setText(g.name);
        name.setTextSize(16);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setTextColor(Color.WHITE);
        texts.addView(name);
        TextView sub = new TextView(this);
        sub.setText("Anggota: " + g.members.size());
        sub.setTextSize(12);
        sub.setTextColor(Color.parseColor("#9CA3AF"));
        texts.addView(sub);
        row.addView(texts, tp);
        Button del = iconButton("🗑");
        del.setOnClickListener(v -> confirmDeleteGroup(g));
        row.addView(del);
        return row;
    }

    private void confirmDeleteGroup(final Store.Group g) {
        new AlertDialog.Builder(this)
                .setTitle("Hapus grup?")
                .setMessage("Grup \"" + g.name + "\" dan riwayat chatnya akan dihapus.")
                .setPositiveButton("Hapus", (d, which) -> {
                    Store.deleteGroup(this, g.id);
                    showTab(TAB_CONTACTS);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private Button iconButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setTextColor(Color.parseColor("#D1D5DB"));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(dp(36));
        b.setMinimumWidth(dp(36));
        b.setMinHeight(dp(36));
        b.setMinimumHeight(dp(36));
        b.setPadding(0, 0, 0, 0);
        return b;
    }

    /** Kartu akun lengkap (Contacts): avatar, nama, tag, ⚡/✎/🗑, bar kuota. */
    private View accountCard(final AccountRef ref) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackgroundColor(Color.parseColor("#111827"));
        card.setOnClickListener(v -> AccountRouter.openAccount(this, ref.provider.id, ref.index));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(avatarView(ref));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.setMargins(dp(12), 0, dp(8), 0);
        TextView name = new TextView(this);
        name.setText(Store.getAccountName(this, ref.provider.id, ref.index));
        name.setTextSize(16);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setTextColor(Color.WHITE);
        texts.addView(name);
        top.addView(texts, tp);
        TextView tag = new TextView(this);
        tag.setText(Store.getAccountDisplayTag(this, ref.provider.id, ref.index));
        tag.setTextSize(11);
        tag.setTextColor(Color.parseColor("#93C5FD"));
        GradientDrawable tagBg = new GradientDrawable();
        tagBg.setColor(Color.parseColor("#1E3A5F"));
        tagBg.setCornerRadius(dp(8));
        tag.setBackground(tagBg);
        tag.setPadding(dp(8), dp(4), dp(8), dp(4));
        top.addView(tag);
        Button bolt = iconButton("⚡");
        bolt.setOnClickListener(v -> {
            if ("muse".equals(ref.provider.id)) refreshMuseQuota(ref.index, true);
            else Toast.makeText(this, "Kuota " + ref.provider.shortName
                    + " belum tersedia di v1.", Toast.LENGTH_SHORT).show();
        });
        top.addView(bolt);
        Button edit = iconButton("✎");
        edit.setOnClickListener(v -> showRenameDialog(ref));
        top.addView(edit);
        Button del = iconButton("🗑");
        del.setOnClickListener(v -> showDeleteAccountDialog(ref));
        top.addView(del);
        card.addView(top);

        if ("muse".equals(ref.provider.id)) {
            Store.Quota quota = Store.getQuota(this, ref.provider.id, ref.index);
            LinearLayout quotaRow = new LinearLayout(this);
            quotaRow.setOrientation(LinearLayout.HORIZONTAL);
            quotaRow.setGravity(Gravity.CENTER_VERTICAL);
            quotaRow.setPadding(dp(60), dp(8), 0, 0);
            TextView label = new TextView(this);
            label.setText(quota.label.isEmpty() ? "Free plan" : quota.label);
            label.setTextSize(13);
            label.setTextColor(Color.WHITE);
            quotaRow.addView(label);
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(Math.max(0, quota.used));
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#3B82F6")));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#374151")));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, dp(6), 1f);
            bp.setMargins(dp(8), 0, dp(8), 0);
            quotaRow.addView(bar, bp);
            TextView pct = new TextView(this);
            pct.setText(quota.used >= 0 ? quota.used + "%" : "—");
            pct.setTextSize(13);
            pct.setTypeface(null, android.graphics.Typeface.BOLD);
            pct.setTextColor(Color.parseColor("#60A5FA"));
            quotaRow.addView(pct);
            card.addView(quotaRow);
            LinearLayout sub = new LinearLayout(this);
            sub.setOrientation(LinearLayout.HORIZONTAL);
            sub.setGravity(Gravity.CENTER_VERTICAL);
            sub.setPadding(dp(60), dp(4), 0, 0);
            TextView reset = new TextView(this);
            String resetText = quota.subtext.isEmpty() ? "Kuota belum diambil — ketuk ⚡" : quota.subtext;
            if (quota.used >= 0 && quota.fetchedAt > 0) {
                resetText += " · terakhir dicek " + Store.formatFetchedAt(quota.fetchedAt);
            }
            reset.setText(resetText);
            reset.setTextSize(12);
            reset.setTextColor(Color.parseColor("#9CA3AF"));
            sub.addView(reset, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (quota.extraUsed >= 0 || !quota.extraValue.isEmpty()) {
                TextView extra = new TextView(this);
                extra.setText("Extra " + quota.extraUsed + "% · " + quota.extraValue);
                extra.setTextSize(11);
                extra.setTextColor(Color.parseColor("#93C5FD"));
                GradientDrawable eb = new GradientDrawable();
                eb.setColor(Color.parseColor("#1E3A5F"));
                eb.setCornerRadius(dp(10));
                extra.setBackground(eb);
                extra.setPadding(dp(8), dp(4), dp(8), dp(4));
                sub.addView(extra);
            }
            card.addView(sub);
        }
        return card;
    }

    private void showRenameDialog(final AccountRef ref) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        final EditText nameInput = new EditText(this);
        nameInput.setHint("Nama akun");
        nameInput.setText(Store.getAccountName(this, ref.provider.id, ref.index));
        form.addView(nameInput);
        final EditText tagInput = new EditText(this);
        tagInput.setHint("Tag (mis. New_York) — kosongkan untuk tag bawaan");
        tagInput.setText(Store.getAccountTag(this, ref.provider.id, ref.index));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        form.addView(tagInput, lp);
        // v1.0.6 — avatar custom per akun (paritas AI G v1.7.12):
        // satu sumber untuk Pesan + Kontak; "Hapus Avatar" hanya
        // tampil kalau avatar custom sudah ada.
        LinearLayout avatarRow = new LinearLayout(this);
        avatarRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.setMargins(0, dp(12), 0, 0);
        Button changeAvatar = new Button(this);
        changeAvatar.setText("Ganti Avatar");
        changeAvatar.setTextSize(12);
        changeAvatar.setAllCaps(false);
        changeAvatar.setTextColor(Color.WHITE);
        changeAvatar.setBackground(pillBg("#0F766E"));
        changeAvatar.setPadding(dp(14), dp(8), dp(14), dp(8));
        changeAvatar.setOnClickListener(v -> {
            pendingAvatarProvider = ref.provider.id;
            pendingAvatarIndex = ref.index;
            try {
                avatarPickerLauncher.launch("image/*");
            } catch (Exception e) {
                Toast.makeText(this, "Tidak bisa membuka galeri.",
                        Toast.LENGTH_SHORT).show();
            }
        });
        avatarRow.addView(changeAvatar);
        if (AvatarStore.hasAvatar(this, ref.provider.id, ref.index)) {
            Button deleteAvatar = new Button(this);
            deleteAvatar.setText("Hapus Avatar");
            deleteAvatar.setTextSize(12);
            deleteAvatar.setAllCaps(false);
            deleteAvatar.setTextColor(Color.WHITE);
            deleteAvatar.setBackground(pillBg("#374151"));
            deleteAvatar.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams dap = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dap.setMargins(dp(8), 0, 0, 0);
            deleteAvatar.setOnClickListener(v -> {
                AvatarStore.deleteAvatar(this, ref.provider.id, ref.index);
                Toast.makeText(this, "Avatar dihapus.", Toast.LENGTH_SHORT).show();
                showTab(TAB_CONTACTS);
            });
            avatarRow.addView(deleteAvatar, dap);
        }
        form.addView(avatarRow, ap);
        new AlertDialog.Builder(this)
                .setTitle("Ubah akun")
                .setView(form)
                .setPositiveButton("Simpan", (d, which) -> {
                    Store.setAccountName(this, ref.provider.id, ref.index,
                            nameInput.getText().toString());
                    Store.setAccountTag(this, ref.provider.id, ref.index,
                            tagInput.getText().toString());
                    showTab(TAB_CONTACTS);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    /**
     * v1.0.6 — HAPUS AKUN beneran (paritas AI G v1.7.14). Dulu 🗑
     * hanya menghapus sesi/data dir + entri array, TAPI
     * "openedAccounts" tidak pernah diperbarui — kartu akun yang
     * dihapus TETAP TAMPIL di Pesan + Kontak sebagai hantu (nama
     * default, kuota lama). Sekarang AccountSession.deleteAccount:
     * sesi + nama + avatar + kuota hilang, slot di atasnya geser
     * turun satu (sesi/nama/kuota/avatar ikut pindah, tidak ada
     * lubang, tidak ada akun tertukar), member grup diperbaiki.
     * Beda dengan "Hapus sesi" di Saya → "Aksi akun" (logout saja,
     * kartu tetap ada) — itu TIDAK diubah.
     */
    private void showDeleteAccountDialog(final AccountRef ref) {
        final String name = Store.getAccountName(this, ref.provider.id, ref.index);
        new AlertDialog.Builder(this)
                .setTitle("Hapus akun \"" + name + "\"?")
                .setMessage("Akun ini akan hilang dari Pesan dan Kontak. "
                        + "Login, sesi, nama, avatar, dan kuota tersimpannya ikut dihapus. "
                        + "Akun lain tidak berubah.")
                .setPositiveButton("Hapus akun", (d, which) -> {
                    AccountSession.deleteAccount(this, ref.provider.id, ref.index);
                    Toast.makeText(this, "Akun \"" + name + "\" dihapus.",
                            Toast.LENGTH_SHORT).show();
                    DebugLog.log(this, "Akun", "akun dihapus dari Kontak: " + name);
                    showTab(TAB_CONTACTS);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showCreateGroupDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        final EditText nameInput = new EditText(this);
        nameInput.setHint("Nama grup (mis. Group chat 1)");
        form.addView(nameInput);
        TextView hint = new TextView(this);
        hint.setText("Pilih anggota (bisa beda provider):");
        hint.setTextColor(Color.parseColor("#9CA3AF"));
        hint.setTextSize(13);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.setMargins(0, dp(12), 0, dp(4));
        form.addView(hint, hp);
        final List<AccountRef> allRefs = new ArrayList<>();
        final List<CheckBox> boxes = new ArrayList<>();
        for (Providers.Provider p : Providers.all(this)) {
            for (int i : Store.getOpenedIndices(this, p.id)) {
                allRefs.add(new AccountRef(p, i));
                CheckBox cb = new CheckBox(this);
                cb.setText(Store.getAccountName(this, p.id, i) + " (" + p.shortName + ")");
                // v1.0.6 — dialog AlertDialog default bertema TERANG:
                // teks putih di atas dialog putih tidak kelihatan
                // (bug yang sama seperti AI G sebelum v1.7.14).
                cb.setTextColor(Color.parseColor("#111827"));
                form.addView(cb);
                boxes.add(cb);
            }
        }
        if (allRefs.isEmpty()) {
            Toast.makeText(this, "Belum ada akun — tambah akun dulu.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Buat Grup Chat")
                .setView(form)
                .setPositiveButton("Buat", (d, which) -> {
                    List<String> members = new ArrayList<>();
                    for (int i = 0; i < boxes.size(); i++) {
                        if (boxes.get(i).isChecked()) {
                            members.add(allRefs.get(i).provider.id + ":" + allRefs.get(i).index);
                        }
                    }
                    if (members.isEmpty()) {
                        Toast.makeText(this, "Pilih minimal 1 anggota.",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String id = Store.addGroup(this, nameInput.getText().toString(), members);
                    if (id == null) {
                        Toast.makeText(this, "Gagal membuat grup.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    showTab(TAB_CONTACTS);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ================= Me =================

    /** Versi dari manifest (bukan hardcode) — v1.0.1 tampil "v1.0.0" karena hardcode. */
    private String appVersion() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v != null ? v : "?";
        } catch (Exception e) {
            return "?";
        }
    }

    private void renderMe() {
        ScrollView scroll = new ScrollView(this);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(16), dp(12), dp(16), dp(16));
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        contentArea.addView(scroll);

        TextView title = new TextView(this);
        title.setText("Saya");
        title.setTextSize(24);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(Color.WHITE);
        list.addView(title);

        TextView info = new TextView(this);
        info.setText("Multi Agen " + appVersion() + "\nPaket: id.multiagen.app\n\n"
                + "Pengelola multi-akun AI (Muse, Flow, Gemini, GPT + Site).\n"
                + "Semua data tersimpan lokal di perangkat ini — tanpa server, tanpa sync.");
        info.setTextColor(Color.parseColor("#D1D5DB"));
        info.setTextSize(14);
        info.setPadding(0, dp(12), 0, dp(16));
        list.addView(info);

        // v1.0.5: "Aksi akun" — pindahan isi menu ⋮ di chat (yang dihapus):
        // salin/impor cookie + hapus sesi per akun. "Muat ulang halaman"
        // dari menu ⋮ pindah ke tombol "Refresh" di bar atas chat.
        TextView actionsTitle = new TextView(this);
        actionsTitle.setText("Aksi akun");
        actionsTitle.setTextSize(16);
        actionsTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        actionsTitle.setTextColor(Color.WHITE);
        actionsTitle.setPadding(0, dp(8), 0, dp(8));
        list.addView(actionsTitle);
        list.addView(meButton("Pilih akun — salin / impor cookie / hapus sesi",
                v -> showAccountActionsDialog()));
        list.addView(meButton("Unduhan", v -> DownloadsDialog.show(this)));
        list.addView(meButton("Lihat log debug", v -> showDebugLog()));
        list.addView(meButton("Hapus kuota tersimpan", v -> {
            for (Providers.Provider p : Providers.all(this)) {
                int n = Store.getAccountCount(this, p.id);
                for (int i = 0; i < n; i++) Store.clearQuota(this, p.id, i);
            }
            Toast.makeText(this, "Kuota tersimpan dihapus.", Toast.LENGTH_SHORT).show();
        }));
        list.addView(meButton("Hapus semua data", v -> new AlertDialog.Builder(this)
                .setTitle("Hapus semua data?")
                .setMessage("Semua akun, grup, site custom, dan kuota tersimpan akan dihapus. "
                        + "Sesi login di WebView TIDAK ikut terhapus — hapus lewat Aksi akun di tab Saya.")
                .setPositiveButton("Hapus semua", (d, which) -> {
                    Store.clearAll(this);
                    quotaAutoFetched = false;
                    Toast.makeText(this, "Semua data dihapus.", Toast.LENGTH_LONG).show();
                    showTab(TAB_MESSAGES);
                })
                .setNegativeButton("Batal", null)
                .show()));

        TextView about = new TextView(this);
        about.setText("\nTentang kuota: angka Terpakai diambil dari server Muse "
                + "(bukan dari halaman Settings). Kalau Muse mengubah formatnya, "
                + "kuota bisa hilang sementara — chat tetap bisa dipakai normal.\n\n"
                + "Group chat: mode parallel di v1. Mode review/relay dan chat "
                + "langsung Muse (Noise) direncanakan untuk v1.1.");
        about.setTextColor(Color.parseColor("#6B7280"));
        about.setTextSize(12);
        list.addView(about);
    }

    private View meButton(String label, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1F2937"));
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 0, dp(8));
        b.setLayoutParams(p);
        return b;
    }

    /**
     * v1.0.5: "Aksi akun" di Saya — pindahan isi menu ⋮ di chat (dihapus
     * dari bar atas chat). Pilih akun dulu, lalu pilih aksinya.
     * Batasan jujur: salin/impor cookie hanya untuk akun 1 — cookie
     * akun 2/3 tersimpan di prosesnya sendiri dan tidak bisa dibaca
     * dari proses utama ini. Hapus sesi bisa untuk semua akun.
     */
    private void showAccountActionsDialog() {
        final java.util.List<AccountRef> refs = new java.util.ArrayList<>();
        final java.util.List<String> labels = new java.util.ArrayList<>();
        for (Providers.Provider p : Providers.all(this)) {
            for (int i : Store.getOpenedIndices(this, p.id)) {
                refs.add(new AccountRef(p, i));
                labels.add(Store.getAccountName(this, p.id, i) + " · " + p.shortName);
            }
        }
        if (refs.isEmpty()) {
            Toast.makeText(this, "Belum ada akun — buka dulu satu akun dari Pesan.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Pilih akun")
                .setItems(labels.toArray(new String[0]),
                        (d, which) -> showAccountActionMenu(refs.get(which)))
                .show();
    }

    private void showAccountActionMenu(final AccountRef ref) {
        final String pid = ref.provider.id;
        final String name = Store.getAccountName(this, pid, ref.index);
        if (ref.index == 0) {
            String[] items = {"Salin cookie akun ini", "Impor cookie ke akun ini",
                    "Hapus sesi akun ini"};
            new AlertDialog.Builder(this)
                    .setTitle(name)
                    .setItems(items, (d, which) -> {
                        if (which == 0) {
                            boolean ok = CookieTools.copyCookies(this, pid);
                            Toast.makeText(this, ok
                                            ? "Cookie disalin — jangan dibagikan ke siapa pun."
                                            : "Belum ada cookie (akun ini belum login).",
                                    Toast.LENGTH_LONG).show();
                        } else if (which == 1) {
                            showImportCookieFor(pid, name);
                        } else {
                            confirmDeleteSession(ref);
                        }
                    })
                    .show();
        } else {
            // Akun 2/3: cookie-nya di proses sendiri — dari Saya hanya hapus sesi yang bisa.
            new AlertDialog.Builder(this)
                    .setTitle(name)
                    .setMessage("Salin / impor cookie hanya untuk akun 1 — cookie akun 2/3 "
                            + "tersimpan di prosesnya sendiri.")
                    .setItems(new String[]{"Hapus sesi akun ini"},
                            (d, which) -> confirmDeleteSession(ref))
                    .setNegativeButton("Batal", null)
                    .show();
        }
    }

    private void confirmDeleteSession(final AccountRef ref) {
        final String name = Store.getAccountName(this, ref.provider.id, ref.index);
        String msg = ref.index == 0
                ? "Sesi akun ini dihapus — semua akun 1 di proses utama ikut keluar "
                + "dan harus login lagi. Akun 2/3 tidak berubah."
                : "Sesi akun ini dihapus — buka akun itu lagi untuk login baru. "
                + "Akun lain tidak berubah.";
        new AlertDialog.Builder(this)
                .setTitle("Hapus sesi \"" + name + "\"?")
                .setMessage(msg)
                .setPositiveButton("Hapus sesi", (d, which) -> {
                    if (ref.index == 0) {
                        AccountSession.clearLiveSession(() -> runOnUiThread(() -> {
                            Store.clearQuota(this, ref.provider.id, ref.index);
                            Toast.makeText(this, "Sesi " + name + " dihapus — silakan login lagi.",
                                    Toast.LENGTH_LONG).show();
                        }));
                    } else {
                        AccountSession.setClearOnOpen(this, ref.provider.id, ref.index);
                        AccountSession.deleteAccountDataDir(this, ref.provider.id, ref.index);
                        Store.clearQuota(this, ref.provider.id, ref.index);
                        Toast.makeText(this, "Sesi " + name + " dihapus — silakan login lagi.",
                                Toast.LENGTH_LONG).show();
                    }
                    DebugLog.log(this, "Login", "sesi dihapus dari Saya: " + name);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showImportCookieFor(final String providerId, final String accountName) {
        final EditText input = new EditText(this);
        input.setHint("Tempel cookie di sini (nama=nilai; nama=nilai)");
        input.setMinLines(3);
        new AlertDialog.Builder(this)
                .setTitle("Impor cookie ke " + accountName)
                .setMessage("Cookie adalah kunci login. Hanya tempel cookie dari perangkatmu sendiri.")
                .setView(input)
                .setPositiveButton("Pasang", (d, which) -> {
                    int n = CookieTools.importCookies(providerId, input.getText().toString());
                    Toast.makeText(this, n > 0 ? n + " cookie dipasang."
                            : "Tidak ada cookie yang dikenali.", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private void showDebugLog() {
        TextView tv = new TextView(this);
        tv.setText(DebugLog.read(this));
        // v1.0.6 — dialog AlertDialog default bertema TERANG: teks
        // abu terang #D1D5DB di atas dialog putih hampir tidak
        // terbaca; ubah ke gelap.
        tv.setTextColor(Color.parseColor("#111827"));
        tv.setTextSize(11);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Log debug")
                .setView(sv)
                .setPositiveButton("Tutup", null)
                .setNeutralButton("Hapus log", (d, which) -> DebugLog.clear(this))
                .show();
    }
}
