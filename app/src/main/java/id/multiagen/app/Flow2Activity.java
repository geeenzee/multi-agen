package id.multiagen.app;

/** Akun 1 (slot 1) provider flow — proses sendiri (:flow2), sesi terpisah. */
public class Flow2Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "flow"; }
    @Override protected int fixedIndex() { return 1; }
}
