package id.multiagen.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Multi Agen v1.0 — penyimpanan lokal (file JSON di filesDir, tanpa
 * server, tanpa cloud sync — sync SENGAJA dibuang, lihat BUILD-LOG).
 *
 * Semua pembacaan dilakukan segar dari disk setiap kali (bukan cache
 * di memori), supaya antar-proses (:muse2, :flow3, ...) selalu melihat
 * data yang sama. Android SharedPreferences di-cache per proses dan
 * tidak pernah refresh — itu bug yang dulu bikin drawer AI G
 * menampilkan akun yang salah.
 *
 * Isi store.json:
 * - customProviders: [{id, name, shortName, url}]
 * - accounts: {providerId: [{name, tag}]}
 * - activeAccount: {providerId: index}
 * - groups: [{id, name, members: ["provider:index", ...]}]
 * - groupMessages: {groupId: [{sender, text, ts}]}
 * - quota: {providerId:index: {used, label, value, subtext, extraUsed, extraValue, fetchedAt}}
 * - quotaActionId: string (cache action id Muse, bisa kedaluwarsa)
 *
 * Akun: maksimal 3 per provider (slot 0 = proses utama, slot 1/2 =
 * proses sendiri :<provider>2 / :<provider>3). Provider custom
 * maksimal 1 akun (slot 2/3-nya belum ada activity proses sendiri —
 * lihat AccountRouter).
 */
public final class Store {

    private static final String FILE = "ma_store.json";
    public static final int MAX_ACCOUNTS_PER_PROVIDER = 3;

    private Store() {}

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE);
    }

    private static synchronized JSONObject read(Context ctx) {
        try {
            File f = file(ctx);
            if (!f.exists()) return new JSONObject();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(f), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
                if (sb.length() == 0) return new JSONObject();
                return new JSONObject(sb.toString());
            }
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static synchronized void write(Context ctx, JSONObject o) {
        try {
            File tmp = new File(ctx.getFilesDir(), FILE + ".tmp");
            try (OutputStreamWriter w = new OutputStreamWriter(
                    new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                w.write(o.toString());
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file(ctx));
        } catch (Exception ignored) {
        }
    }

    /** JSONObject.put melempar JSONException (checked) — helper diam-diam. */
    private static void putQuiet(JSONObject o, String key, Object value) {
        try { o.put(key, value); } catch (Exception ignored) {}
    }

    private static JSONObject accountsObj(JSONObject root) {
        JSONObject o = root.optJSONObject("accounts");
        if (o == null) { o = new JSONObject(); putQuiet(root, "accounts", o); }
        return o;
    }

    private static JSONArray accountsArr(JSONObject root, String providerId) {
        JSONObject o = accountsObj(root);
        JSONArray a = o.optJSONArray(providerId);
        if (a == null) { a = new JSONArray(); putQuiet(o, providerId, a); }
        return a;
    }

    private static JSONObject accountObj(JSONArray arr, int index) {
        if (index < 0 || index >= arr.length()) return null;
        JSONObject o = arr.optJSONObject(index);
        return o != null ? o : new JSONObject();
    }

    // ---- provider custom ----

    public static List<Providers.Provider> getCustomProviders(Context ctx) {
        List<Providers.Provider> out = new ArrayList<>();
        try {
            JSONArray a = read(ctx).optJSONArray("customProviders");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                String name = o.optString("name", "");
                String url = o.optString("url", "");
                if (id.isEmpty() || name.isEmpty() || url.isEmpty()) continue;
                String letter = name.substring(0, 1).toUpperCase();
                out.add(new Providers.Provider(id, name, o.optString("shortName", name),
                        url, letter, 0xFF475569, false, true));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static Providers.Provider getCustomProvider(Context ctx, String id) {
        for (Providers.Provider p : getCustomProviders(ctx)) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    /** Host semua provider custom (untuk snapshot cookie fallback). */
    public static List<String> getCustomHosts(Context ctx) {
        List<String> out = new ArrayList<>();
        for (Providers.Provider p : getCustomProviders(ctx)) {
            try {
                String h = new java.net.URL(p.url).getHost();
                if (h != null && !h.isEmpty()) out.add(h);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** Tambah provider custom; mengembalikan id-nya, atau null kalau URL tidak valid / nama kosong. */
    public static String addCustomProvider(Context ctx, String name, String url) {
        name = name == null ? "" : name.trim();
        url = url == null ? "" : url.trim();
        if (name.isEmpty()) return null;
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
        try {
            java.net.URL u = new java.net.URL(url);
            if (u.getHost() == null || u.getHost().isEmpty()) return null;
        } catch (Exception e) {
            return null;
        }
        if (name.length() > 30) name = name.substring(0, 30);
        JSONObject root = read(ctx);
        JSONArray a = root.optJSONArray("customProviders");
        if (a == null) { a = new JSONArray(); putQuiet(root, "customProviders", a); }
        String id = "custom-" + System.currentTimeMillis();
        try {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("shortName", name);
            o.put("url", url);
            a.put(o);
        } catch (Exception e) {
            return null;
        }
        write(ctx, root);
        return id;
    }

    public static boolean deleteCustomProvider(Context ctx, String id) {
        JSONObject root = read(ctx);
        JSONArray a = root.optJSONArray("customProviders");
        if (a == null) return false;
        JSONArray kept = new JSONArray();
        boolean found = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) { found = true; continue; }
            if (o != null) kept.put(o);
        }
        if (!found) return false;
        putQuiet(root, "customProviders", kept);
        // hapus juga akun-akunnya
        JSONObject acc = accountsObj(root);
        acc.remove(id);
        write(ctx, root);
        return true;
    }

    // ---- akun ----

    public static int getAccountCount(Context ctx, String providerId) {
        Providers.Provider p = Providers.byId(ctx, providerId);
        int max = (p != null && p.isCustom) ? 1 : MAX_ACCOUNTS_PER_PROVIDER;
        int n = accountsArr(read(ctx), providerId).length();
        if (n <= 0) return 1; // slot pertama selalu ada (belum login = halaman login)
        return Math.min(max, n);
    }

    /**
     * Akun yang sudah pernah dibuka (punya sesi). Daftar Messages /
     * Contacts HANYA menampilkan akun yang sudah dibuka — provider
     * yang belum pernah dibuka tampil 0 + "Belum ada akun", sama
     * seperti aplikasi aslinya. Slot 1 selalu ada secara implisit,
     * tapi belum dihitung sebagai akun sebelum dibuka.
     */
    public static java.util.List<Integer> getOpenedIndices(Context ctx, String providerId) {
        java.util.List<Integer> out = new ArrayList<>();
        try {
            JSONObject root = read(ctx);
            JSONArray a = root.optJSONArray("openedAccounts");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                String key = a.optString(i);
                if (key == null) continue;
                String[] parts = key.split(":");
                if (parts.length == 2 && providerId.equals(parts[0])) {
                    try { out.add(Integer.parseInt(parts[1])); } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
        java.util.Collections.sort(out);
        return out;
    }

    public static int getOpenedCount(Context ctx, String providerId) {
        return getOpenedIndices(ctx, providerId).size();
    }

    public static void markOpened(Context ctx, String providerId, int index) {
        JSONObject root = read(ctx);
        JSONArray a = root.optJSONArray("openedAccounts");
        if (a == null) { a = new JSONArray(); putQuiet(root, "openedAccounts", a); }
        String key = providerId + ":" + index;
        for (int i = 0; i < a.length(); i++) {
            if (key.equals(a.optString(i))) return;
        }
        a.put(key);
        write(ctx, root);
    }

    /** Nama akun; default "<Singkat> AI <n>". */
    public static String getAccountName(Context ctx, String providerId, int index) {
        Providers.Provider p = Providers.byId(ctx, providerId);
        String def = p != null ? p.shortName + " AI " + (index + 1) : "Akun " + (index + 1);
        JSONObject o = accountObj(accountsArr(read(ctx), providerId), index);
        if (o == null) return def;
        String saved = o.optString("name", "").trim();
        return saved.isEmpty() ? def : saved;
    }

    /** Tag akun (mis. "New_York"); kosong = tampilkan tag provider. */
    public static String getAccountTag(Context ctx, String providerId, int index) {
        JSONObject o = accountObj(accountsArr(read(ctx), providerId), index);
        return o == null ? "" : o.optString("tag", "").trim();
    }

    /** Tag yang ditampilkan di kartu: tag akun, atau "<Provider> · Web". */
    public static String getAccountDisplayTag(Context ctx, String providerId, int index) {
        String tag = getAccountTag(ctx, providerId, index);
        if (!tag.isEmpty()) return tag;
        Providers.Provider p = Providers.byId(ctx, providerId);
        return p != null ? p.shortName + " · Web" : "";
    }

    public static void setAccountName(Context ctx, String providerId, int index, String name) {
        setAccountField(ctx, providerId, index, "name", name);
    }

    public static void setAccountTag(Context ctx, String providerId, int index, String tag) {
        setAccountField(ctx, providerId, index, "tag", tag);
    }

    private static void setAccountField(Context ctx, String providerId, int index, String key, String value) {
        if (index < 0) return;
        JSONObject root = read(ctx);
        JSONArray arr = accountsArr(root, providerId);
        while (arr.length() <= index) arr.put(new JSONObject());
        try {
            JSONObject o = arr.optJSONObject(index);
            if (o == null) { o = new JSONObject(); arr.put(index, o); }
            if (value == null || value.trim().isEmpty()) o.remove(key);
            else o.put(key, value.trim().length() > 30 ? value.trim().substring(0, 30) : value.trim());
        } catch (Exception ignored) {
        }
        write(ctx, root);
    }

    /** Tambah slot akun; mengembalikan index baru, atau -1 kalau sudah maksimal. */
    public static int addAccount(Context ctx, String providerId) {
        JSONObject root = read(ctx);
        JSONArray arr = accountsArr(root, providerId);
        int max = MAX_ACCOUNTS_PER_PROVIDER;
        Providers.Provider p = Providers.byId(ctx, providerId);
        if (p != null && p.isCustom) max = 1;
        if (arr.length() >= max) return -1;
        arr.put(new JSONObject());
        write(ctx, root);
        return arr.length() - 1;
    }

    /**
     * Hapus akun. v1.0.6: slot 0 BOLEH dihapus (dulu diblokir) —
     * AccountSession.deleteAccount yang mengatur urutannya (sesi
     * slot 0 tidak bisa dihapus dari dir "main" yang dipakai bersama,
     * jadi akun yang geser ke slot 0 login lagi + flag clear-on-open).
     * Entri array dihapus → nama slot di atasnya otomatis geser turun
     * satu. Kuota / openedAccounts / pendingMessages / member grup
     * digeser terpisah (moveQuota / shiftKeysAfterDelete /
     * fixMembersForDeletedAccount) — array JSON ini tidak ikut geser
     * sendiri karena kuncinya "provider:index".
     */
    public static boolean deleteAccount(Context ctx, String providerId, int index) {
        if (index < 0) return false;
        JSONObject root = read(ctx);
        JSONArray arr = accountsArr(root, providerId);
        if (index >= arr.length()) return false;
        JSONArray kept = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            if (i != index) kept.put(arr.opt(i));
        }
        putQuiet(accountsObj(root), providerId, kept);
        JSONObject active = root.optJSONObject("activeAccount");
        if (active != null && active.optInt(providerId, 0) >= kept.length()) {
            try { active.put(providerId, Math.max(0, kept.length() - 1)); } catch (Exception ignored) {}
        }
        write(ctx, root);
        return true;
    }

    /** Pindahkan kuota tersimpan dari slot `from` ke slot `to` (saat geser akun). */
    public static void moveQuota(Context ctx, String providerId, int from, int to) {
        if (from == to) return;
        JSONObject root = read(ctx);
        JSONObject all = root.optJSONObject("quota");
        if (all == null) return;
        JSONObject o = all.optJSONObject(quotaKey(providerId, from));
        all.remove(quotaKey(providerId, to));
        if (o != null) {
            try { all.put(quotaKey(providerId, to), o); } catch (Exception ignored) {}
        }
        all.remove(quotaKey(providerId, from));
        write(ctx, root);
    }

    /**
     * v1.0.6 — setelah satu akun dihapus, geser kunci-kunci yang
     * menunjuk slot di atasnya: "openedAccounts" (daftar akun yang
     * tampil di Pesan/Kontak) dan "pendingMessages". Tanpa ini kartu
     * akun yang dihapus TETAP TAMPIL sebagai hantu (bug yang sama
     * seperti AI G sebelum v1.7.14 — openedAccounts tidak pernah
     * diperbarui saat hapus akun).
     */
    public static void shiftKeysAfterDelete(Context ctx, String providerId, int deletedIndex) {
        JSONObject root = read(ctx);
        shiftKeyArray(root, "openedAccounts", providerId, deletedIndex);
        shiftKeyArray(root, "pendingMessages", providerId, deletedIndex);
        write(ctx, root);
    }

    /** Helper shiftKeysAfterDelete: kunci "provider:index" — yang dihapus dibuang, di atasnya -1. */
    private static void shiftKeyArray(JSONObject root, String arrayKey,
                                      String providerId, int deletedIndex) {
        if (arrayKey.equals("pendingMessages")) {
            // pendingMessages adalah JSONObject, bukan JSONArray.
            JSONObject all = root.optJSONObject(arrayKey);
            if (all == null) return;
            JSONObject kept = new JSONObject();
            Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                String[] parts = key.split(":");
                if (parts.length == 2 && providerId.equals(parts[0])) {
                    try {
                        int idx = Integer.parseInt(parts[1]);
                        if (idx == deletedIndex) continue;
                        if (idx > deletedIndex) {
                            putQuiet(kept, providerId + ":" + (idx - 1), all.opt(key));
                            continue;
                        }
                    } catch (Exception ignored) {}
                }
                putQuiet(kept, key, all.opt(key));
            }
            putQuiet(root, arrayKey, kept);
            return;
        }
        JSONArray a = root.optJSONArray(arrayKey);
        if (a == null) return;
        JSONArray kept = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            String key = a.optString(i);
            if (key == null) continue;
            String[] parts = key.split(":");
            if (parts.length == 2 && providerId.equals(parts[0])) {
                try {
                    int idx = Integer.parseInt(parts[1]);
                    if (idx == deletedIndex) continue; // buang
                    if (idx > deletedIndex) {
                        kept.put(providerId + ":" + (idx - 1));
                        continue;
                    }
                } catch (Exception ignored) {}
            }
            kept.put(key);
        }
        putQuiet(root, arrayKey, kept);
    }

    /**
     * v1.0.6 — perbaiki member grup setelah satu akun dihapus
     * (paritas GroupStore AI G v1.7.14). Member yang menunjuk akun
     * yang dihapus dibuang; member provider yang sama dengan index
     * di atasnya geser turun satu (mengikuti pergeseran slot),
     * supaya grup tidak mengirim ke akun yang salah. Grup yang
     * kehabisan member ikut dihapus (beserta pesannya).
     */
    public static void fixMembersForDeletedAccount(Context ctx, String siteId, int deletedIndex) {
        JSONObject root = read(ctx);
        JSONArray a = root.optJSONArray("groups");
        if (a == null) return;
        JSONArray kept = new JSONArray();
        boolean changed = false;
        java.util.List<String> emptiedIds = new java.util.ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            JSONArray ma = o.optJSONArray("members");
            if (ma == null) { kept.put(o); continue; }
            JSONArray nm = new JSONArray();
            boolean groupChanged = false;
            for (int j = 0; j < ma.length(); j++) {
                String m = ma.optString(j);
                String[] parts = m.split(":");
                if (parts.length == 2 && siteId.equals(parts[0])) {
                    try {
                        int idx = Integer.parseInt(parts[1]);
                        if (idx == deletedIndex) { groupChanged = true; continue; } // buang
                        if (idx > deletedIndex) {
                            nm.put(siteId + ":" + (idx - 1));
                            groupChanged = true;
                            continue;
                        }
                    } catch (Exception ignored) {}
                }
                nm.put(m);
            }
            if (nm.length() == 0) {
                emptiedIds.add(o.optString("id", ""));
                changed = true;
                continue;
            }
            if (groupChanged) {
                try { o.put("members", nm); } catch (Exception ignored) {}
                changed = true;
            }
            kept.put(o);
        }
        if (!changed) return;
        putQuiet(root, "groups", kept);
        JSONObject msgs = root.optJSONObject("groupMessages");
        if (msgs != null) for (String id : emptiedIds) msgs.remove(id);
        write(ctx, root);
    }

    public static int getActiveAccount(Context ctx, String providerId) {
        JSONObject active = read(ctx).optJSONObject("activeAccount");
        int n = active == null ? 0 : active.optInt(providerId, 0);
        return Math.max(0, Math.min(getAccountCount(ctx, providerId) - 1, n));
    }

    public static void setActiveAccount(Context ctx, String providerId, int index) {
        JSONObject root = read(ctx);
        JSONObject active = root.optJSONObject("activeAccount");
        if (active == null) { active = new JSONObject(); putQuiet(root, "activeAccount", active); }
        try { active.put(providerId, Math.max(0, Math.min(getAccountCount(ctx, providerId) - 1, index))); } catch (Exception ignored) {}
        write(ctx, root);
    }

    // ---- grup chat ----

    public static final class Group {
        public final String id;
        public final String name;
        /** Member dalam bentuk "providerId:index". */
        public final List<String> members;
        public Group(String id, String name, List<String> members) {
            this.id = id; this.name = name; this.members = members;
        }
    }

    public static List<Group> getGroups(Context ctx) {
        List<Group> out = new ArrayList<>();
        try {
            JSONArray a = read(ctx).optJSONArray("groups");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                List<String> m = new ArrayList<>();
                JSONArray ma = o.optJSONArray("members");
                if (ma != null) for (int j = 0; j < ma.length(); j++) m.add(ma.optString(j));
                out.add(new Group(o.optString("id", ""), o.optString("name", "Grup"), m));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static Group getGroup(Context ctx, String id) {
        for (Group g : getGroups(ctx)) if (g.id.equals(id)) return g;
        return null;
    }

    public static String addGroup(Context ctx, String name, List<String> members) {
        if (members == null || members.isEmpty()) return null;
        name = name == null ? "" : name.trim();
        if (name.isEmpty()) name = "Group chat " + (getGroups(ctx).size() + 1);
        if (name.length() > 30) name = name.substring(0, 30);
        JSONObject root = read(ctx);
        JSONArray a = root.optJSONArray("groups");
        if (a == null) { a = new JSONArray(); putQuiet(root, "groups", a); }
        String id = "g" + System.currentTimeMillis();
        try {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            JSONArray ma = new JSONArray();
            for (String m : members) ma.put(m);
            o.put("members", ma);
            a.put(o);
        } catch (Exception e) {
            return null;
        }
        write(ctx, root);
        return id;
    }

    public static boolean deleteGroup(Context ctx, String id) {
        JSONObject root = read(ctx);
        JSONArray a = root.optJSONArray("groups");
        if (a == null) return false;
        JSONArray kept = new JSONArray();
        boolean found = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) { found = true; continue; }
            if (o != null) kept.put(o);
        }
        if (!found) return false;
        putQuiet(root, "groups", kept);
        JSONObject msgs = root.optJSONObject("groupMessages");
        if (msgs != null) msgs.remove(id);
        write(ctx, root);
        return true;
    }

    public static final class GroupMsg {
        public final String sender;
        public final String text;
        public final long ts;
        public GroupMsg(String sender, String text, long ts) {
            this.sender = sender; this.text = text; this.ts = ts;
        }
    }

    public static List<GroupMsg> getGroupMessages(Context ctx, String groupId) {
        List<GroupMsg> out = new ArrayList<>();
        try {
            JSONObject root = read(ctx);
            JSONObject msgs = root.optJSONObject("groupMessages");
            if (msgs == null) return out;
            JSONArray a = msgs.optJSONArray(groupId);
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(new GroupMsg(
                        o.optString("sender", ""), o.optString("text", ""), o.optLong("ts", 0)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void addGroupMessage(Context ctx, String groupId, String sender, String text) {
        if (text == null || text.trim().isEmpty()) return;
        JSONObject root = read(ctx);
        JSONObject msgs = root.optJSONObject("groupMessages");
        if (msgs == null) { msgs = new JSONObject(); putQuiet(root, "groupMessages", msgs); }
        JSONArray a = msgs.optJSONArray(groupId);
        if (a == null) { a = new JSONArray(); }
        try {
            JSONObject o = new JSONObject();
            o.put("sender", sender);
            o.put("text", text);
            o.put("ts", System.currentTimeMillis());
            a.put(o);
            // batasi 200 pesan per grup supaya file tidak membengkak
            while (a.length() > 200) a.remove(0);
            msgs.put(groupId, a);
        } catch (Exception ignored) {
        }
        write(ctx, root);
    }

    public static void clearGroupMessages(Context ctx, String groupId) {
        JSONObject root = read(ctx);
        JSONObject msgs = root.optJSONObject("groupMessages");
        if (msgs != null) msgs.remove(groupId);
        write(ctx, root);
    }

    // ---- kuota Muse (cache) ----

    public static final class Quota {
        public int used = -1;              // percentUsed, -1 = belum ada data
        public String label = "";          // mis. "Free plan"
        public String value = "";          // mis. "Terpakai 40%"
        public String subtext = "";        // mis. "Weekly limit resets on Dec 14"
        public int extraUsed = -1;
        public String extraValue = "";     // mis. "31B tokens left"
        public long fetchedAt = 0;
    }

    private static String quotaKey(String providerId, int index) {
        return providerId + ":" + index;
    }

    public static Quota getQuota(Context ctx, String providerId, int index) {
        Quota q = new Quota();
        try {
            JSONObject root = read(ctx);
            JSONObject all = root.optJSONObject("quota");
            if (all == null) return q;
            JSONObject o = all.optJSONObject(quotaKey(providerId, index));
            if (o == null) return q;
            q.used = o.optInt("used", -1);
            q.label = o.optString("label", "");
            q.value = o.optString("value", "");
            q.subtext = o.optString("subtext", "");
            q.extraUsed = o.optInt("extraUsed", -1);
            q.extraValue = o.optString("extraValue", "");
            q.fetchedAt = o.optLong("fetchedAt", 0);
        } catch (Exception ignored) {
        }
        return q;
    }

    /** "8 Des 19:04" — label kapan kuota terakhir berhasil dicek (0 = belum pernah). */
    public static String formatFetchedAt(long ms) {
        if (ms <= 0) return "";
        try {
            return new java.text.SimpleDateFormat("d MMM HH:mm", new java.util.Locale("id", "ID"))
                    .format(new java.util.Date(ms));
        } catch (Exception e) {
            return "";
        }
    }

    public static void saveQuota(Context ctx, String providerId, int index, Quota q) {
        JSONObject root = read(ctx);
        JSONObject all = root.optJSONObject("quota");
        if (all == null) { all = new JSONObject(); putQuiet(root, "quota", all); }
        try {
            JSONObject o = new JSONObject();
            o.put("used", q.used);
            o.put("label", q.label);
            o.put("value", q.value);
            o.put("subtext", q.subtext);
            o.put("extraUsed", q.extraUsed);
            o.put("extraValue", q.extraValue);
            o.put("fetchedAt", System.currentTimeMillis());
            all.put(quotaKey(providerId, index), o);
        } catch (Exception ignored) {
        }
        write(ctx, root);
    }

    public static void clearQuota(Context ctx, String providerId, int index) {
        JSONObject root = read(ctx);
        JSONObject all = root.optJSONObject("quota");
        if (all != null) all.remove(quotaKey(providerId, index));
        write(ctx, root);
    }

    // ---- cache action id Muse ----

    public static String getMuseActionId(Context ctx) {
        return read(ctx).optString("quotaActionId", "");
    }

    public static void saveMuseActionId(Context ctx, String id) {
        if (id == null || id.isEmpty()) return;
        JSONObject root = read(ctx);
        try { root.put("quotaActionId", id); } catch (Exception ignored) {}
        write(ctx, root);
    }

    // ---- pesan tertunda (group chat → buka akun manual) ----

    /** Pesan grup yang menunggu dikirim saat akun itu dibuka di ChatActivity. */
    public static void setPendingMessage(Context ctx, String providerId, int index, String text) {
        JSONObject root = read(ctx);
        JSONObject all = root.optJSONObject("pendingMessages");
        if (all == null) { all = new JSONObject(); putQuiet(root, "pendingMessages", all); }
        try {
            if (text == null || text.isEmpty()) all.remove(quotaKey(providerId, index));
            else all.put(quotaKey(providerId, index), text);
        } catch (Exception ignored) {}
        write(ctx, root);
    }

    public static String takePendingMessage(Context ctx, String providerId, int index) {
        JSONObject root = read(ctx);
        JSONObject all = root.optJSONObject("pendingMessages");
        if (all == null) return null;
        String v = all.optString(quotaKey(providerId, index), null);
        if (v == null || v.isEmpty()) return null;
        all.remove(quotaKey(providerId, index));
        write(ctx, root);
        return v;
    }

    // ---- util ----

    /** Semua data aplikasi (dipakai Me > Hapus semua data). */
    public static void clearAll(Context ctx) {
        try {
            //noinspection ResultOfMethodCallIgnored
            file(ctx).delete();
        } catch (Exception ignored) {
        }
        // hapus juga snapshot cookie + flag akun
        try {
            File dir = ctx.getFilesDir();
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    String n = f.getName();
                    if (n.startsWith("ma_sess_") || n.startsWith("ma_clear_")
                            || n.startsWith("ma_acct")) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Dump store sebagai JSON (debug, tanpa cookie/sesi). */
    public static String dumpJson(Context ctx) {
        return read(ctx).toString();
    }
}
