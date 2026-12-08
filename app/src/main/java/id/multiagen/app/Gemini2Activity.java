package id.multiagen.app;

/** Akun 1 (slot 1) provider gemini — proses sendiri (:gemini2), sesi terpisah. */
public class Gemini2Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "gemini"; }
    @Override protected int fixedIndex() { return 1; }
}
