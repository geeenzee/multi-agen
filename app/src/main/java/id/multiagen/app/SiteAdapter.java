package id.multiagen.app;

/**
 * Multi Agen v1.0 — adapter situs untuk group chat (kirim pesan ke
 * kolom chat tiap provider lewat JavaScript di WebView).
 *
 * PENTING (jujur): selector di bawah ini adalah TEBAKAN TERBAIK dari
 * struktur umum halaman web tiap provider — BELUM TERVERIFIKASI di
 * HP, karena WebView tidak bisa dijalankan di VM ini. Group chat
 * memakai banyak kandidat selector + fallback generik (textarea
 * terakhir, tombol kirim terakhir), mencatat tiap langkah ke DebugLog,
 * dan TIDAK PERNAH mengarang balasan: kalau balasan tidak berhasil
 * dibaca dari halaman, pesannya ditandai gagal dan user diminta buka
 * chat membernya secara manual (pesan tertunda sudah disiapkan lewat
 * Store.setPendingMessage). Kalau selector terbukti salah di HP,
 * yang perlu diperbaiki HANYA file ini.
 *
 * Cara kirim (umum): isi kolom composer -> kirim event input ->
 * klik tombol kirim. Cara baca balasan: ambil teks elemen pesan
 * asisten terakhir, bandingkan dengan yang sudah ada sebelumnya.
 */
public final class SiteAdapter {

    private SiteAdapter() {}

    /**
     * JavaScript untuk mengisi composer dengan pesan dan menekan kirim.
     * Mengembalikan string "OK" / "NO_COMPOSER" / "NO_SEND" lewat
     * ValueCallback (dipanggil dengan nilai boolean/string JS).
     * Pesan di-escape ke JSON string oleh pemanggil (lihat
     * GroupChatActivity.jsString).
     */
    public static String sendScript(String providerId, String jsMessage) {
        String composer;
        String sendBtn;
        switch (providerId) {
            case "gpt": // ChatGPT: #prompt-textarea
                composer = "document.querySelector('#prompt-textarea')";
                sendBtn = "document.querySelector('button[data-testid=\"send-button\"]')"
                        + " || document.querySelector('button[aria-label*=\"Send\"]')";
                break;
            case "gemini": // Gemini: editor contenteditable
                composer = "document.querySelector('div[contenteditable=\"true\"]')"
                        + " || document.querySelector('textarea')";
                sendBtn = "document.querySelector('button[aria-label*=\"Send\"]')"
                        + " || document.querySelector('button[aria-label*=\"Kirim\"]')";
                break;
            case "flow": // Google Flow: kolom teks generik
                composer = "document.querySelector('textarea')"
                        + " || document.querySelector('div[contenteditable=\"true\"]')";
                sendBtn = "document.querySelector('button[type=\"submit\"]')";
                break;
            case "muse": // Muse: textarea composer
            default:
                composer = "document.querySelector('textarea')";
                sendBtn = "document.querySelector('button[type=\"submit\"]')"
                        + " || document.querySelector('button[aria-label*=\"Send\"]')";
                break;
        }
        // Fallback generik kalau selector spesifik tidak ketemu: textarea terakhir.
        return "(function(){"
                + "var msg=" + jsMessage + ";"
                + "var c=" + composer + ";"
                + "if(!c){var tas=document.querySelectorAll('textarea');"
                + " if(tas.length>0) c=tas[tas.length-1];}"
                + "if(!c){var eds=document.querySelectorAll('div[contenteditable=\"true\"]');"
                + " if(eds.length>0) c=eds[eds.length-1];}"
                + "if(!c) return 'NO_COMPOSER';"
                + "try{"
                + " if(c.tagName==='TEXTAREA'||c.tagName==='INPUT'){c.focus();"
                + "  var setter=Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,'value');"
                + "  if(c.tagName==='INPUT'){setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value');}"
                + "  if(setter&&setter.set){setter.set.call(c,msg);}else{c.value=msg;}"
                + "  c.dispatchEvent(new Event('input',{bubbles:true}));"
                + " }else{c.focus();document.execCommand('selectAll',false,null);"
                + "  document.execCommand('insertText',false,msg);}"
                + "}catch(e){return 'FILL_ERROR:'+e.message;}"
                + "var b=" + sendBtn + ";"
                + "if(!b){var btns=document.querySelectorAll('button[type=\"submit\"]');"
                + " if(btns.length>0) b=btns[btns.length-1];}"
                + "if(!b) return 'NO_SEND';"
                + "if(b.disabled) return 'SEND_DISABLED';"
                + "b.click(); return 'OK';"
                + "})()";
    }

    /**
     * JavaScript untuk membaca teks balasan asisten terakhir.
     * Mengembalikan teksnya (atau "" kalau tidak ketemu). Strategi
     * generik: ambil semua elemen yang tampak seperti pesan asisten
     * (berdasarkan atribut umum), ambil yang terakhir dan terpanjang.
     * Ini bagian yang paling rapuh — tiap situs menandai pesannya
     * dengan cara berbeda.
     */
    public static String readReplyScript(String providerId) {
        String candidates;
        switch (providerId) {
            case "gpt":
                candidates = "'[data-message-author-role=\"assistant\"]'";
                break;
            case "gemini":
                candidates = "'message-content, .model-response-text, [data-test-id=\"conversation\"]'";
                break;
            case "muse":
            case "flow":
            default:
                candidates = "'[data-message-author-role=\"assistant\"], article, .assistant-message'";
                break;
        }
        return "(function(){"
                + "var sels=" + candidates + ";"
                + "var els=document.querySelectorAll(sels);"
                + "var best='';"
                + "for(var i=0;i<els.length;i++){var t=(els[i].innerText||'').trim();"
                + " if(t.length>best.length) best=t;}"
                + "if(!best){var ps=document.querySelectorAll('main p, main div');"
                + " for(var j=0;j<ps.length;j++){var t2=(ps[j].innerText||'').trim();"
                + "  if(t2.length>best.length&&t2.length<20000) best=t2;}}"
                + "return best;})()";
    }
}
