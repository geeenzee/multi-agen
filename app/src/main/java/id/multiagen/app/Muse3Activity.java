package id.multiagen.app;

/** Akun 2 (slot 2) provider muse — proses sendiri (:muse3), sesi terpisah. */
public class Muse3Activity extends ChatActivity {
    @Override protected String fixedProvider() { return "muse"; }
    @Override protected int fixedIndex() { return 2; }
}
