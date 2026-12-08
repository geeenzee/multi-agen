package id.multiagen.app;

/** Akun 2 (slot 2) provider gemini — proses sendiri (:gemini3), sesi terpisah. */
public class Gemini3Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "gemini"; }
    @Override protected int fixedIndex() { return 2; }
}
