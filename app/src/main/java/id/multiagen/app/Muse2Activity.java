package id.multiagen.app;

/** Akun 1 (slot 1) provider muse — proses sendiri (:muse2), sesi terpisah. */
public class Muse2Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "muse"; }
    @Override protected int fixedIndex() { return 1; }
}
