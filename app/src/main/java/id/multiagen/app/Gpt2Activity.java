package id.multiagen.app;

/** Akun 1 (slot 1) provider gpt — proses sendiri (:gpt2), sesi terpisah. */
public class Gpt2Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "gpt"; }
    @Override protected int fixedIndex() { return 1; }
}
