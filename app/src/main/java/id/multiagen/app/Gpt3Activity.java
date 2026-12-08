package id.multiagen.app;

/** Akun 2 (slot 2) provider gpt — proses sendiri (:gpt3), sesi terpisah. */
public class Gpt3Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "gpt"; }
    @Override protected int fixedIndex() { return 2; }
}
