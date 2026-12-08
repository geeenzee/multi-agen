package id.multiagen.app;

/** Akun 2 (slot 2) provider flow — proses sendiri (:flow3), sesi terpisah. */
public class Flow3Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "flow"; }
    @Override protected int fixedIndex() { return 2; }
}
