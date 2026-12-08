package id.multiagen.app;

/**
 * Multi Agen v1.0 — katalog provider.
 *
 * 4 provider bawaan (tetap): Muse, Flow, Gemini, GPT. Provider lain
 * (Hark / Cue / Doubao / Dot) SENGAJA tidak ada — lihat BUILD-LOG.md.
 * Provider custom ditambah lewat "+ Site" (nama + URL), disimpan di
 * Store; provider custom hanya membuka web, tanpa kuota.
 *
 * URL masuk:
 * - Muse: https://muse.ai
 * - Flow (Google): https://flow.google.com
 * - Gemini: https://gemini.google.com
 * - GPT (ChatGPT): https://chatgpt.com
 */
public final class Providers {

    public static final class Provider {
        public final String id;
        /** Nama lengkap, mis. "Muse · Meta". */
        public final String name;
        /** Nama pendek untuk pill, mis. "Muse". */
        public final String shortName;
        public final String url;
        public final String badgeLetter;
        public final int badgeColor;
        /** true kalau login pakai akun Google. */
        public final boolean isGoogle;
        public final boolean isCustom;

        public Provider(String id, String name, String shortName, String url,
                        String badgeLetter, int badgeColor,
                        boolean isGoogle, boolean isCustom) {
            this.id = id;
            this.name = name;
            this.shortName = shortName;
            this.url = url;
            this.badgeLetter = badgeLetter;
            this.badgeColor = badgeColor;
            this.isGoogle = isGoogle;
            this.isCustom = isCustom;
        }
    }

    public static final Provider MUSE = new Provider(
            "muse", "Muse · Meta", "Muse", "https://muse.ai",
            "M", 0xFF0F766E, false, false);
    public static final Provider FLOW = new Provider(
            "flow", "Google Flow", "Flow", "https://flow.google.com",
            "F", 0xFF7C3AED, true, false);
    public static final Provider GEMINI = new Provider(
            "gemini", "Gemini", "Gemini", "https://gemini.google.com",
            "G", 0xFF2563EB, true, false);
    public static final Provider GPT = new Provider(
            "gpt", "GPT · ChatGPT", "GPT", "https://chatgpt.com",
            "C", 0xFF10A37F, false, false);

    public static final Provider[] BUILTIN = {MUSE, FLOW, GEMINI, GPT};

    /** Urutan pill di layar utama. */
    public static final String[] DEFAULT_IDS = {"muse", "flow", "gemini", "gpt"};

    private Providers() {}

    public static Provider builtinById(String id) {
        if (id == null) return null;
        for (Provider p : BUILTIN) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    /** Provider bawaan atau custom (lewat Store). */
    public static Provider byId(android.content.Context ctx, String id) {
        Provider p = builtinById(id);
        if (p != null) return p;
        return Store.getCustomProvider(ctx, id);
    }

    /** Semua provider: bawaan + custom, sesuai urutan pill. */
    public static java.util.List<Provider> all(android.content.Context ctx) {
        java.util.List<Provider> out = new java.util.ArrayList<>();
        for (Provider p : BUILTIN) out.add(p);
        out.addAll(Store.getCustomProviders(ctx));
        return out;
    }

    /** URL halaman tambah-akun milik provider (Google pakai AddSession). */
    public static String accountChooserUrl(Provider p) {
        if (p == null || !p.isGoogle) return null;
        try {
            return "https://accounts.google.com/AddSession?continue="
                    + java.net.URLEncoder.encode(p.url, "UTF-8");
        } catch (Exception e) {
            return "https://accounts.google.com/AddSession";
        }
    }
}
