package it.zimu96.jwtv

/**
 * Riconosce i video, gli elenchi video e le immagini del sito e li toglie al JavaScript pesante di jw.org per darli
 * all'app: il lettore nativo ([PlayerActivity]), gli elenchi nativi ([LibraryActivity]) e l'immagine ingrandibile
 * ([ImageActivity]).
 *
 * Sul sito un video si apre con un indirizzo come
 *   https://www.jw.org/it/biblioteca-digitale/video/#it/mediaitems/StudioMonthlyPrograms/pub-jwb-145_7_VIDEO
 * oppure, dai collegamenti condivisi, con  ...finder?...&lank=pub-jwb-145_7_VIDEO ;
 * un elenco con  .../biblioteca-digitale/video/#it/categories/VODStudio .
 * Le chiavi sono quelle del servizio pubblico dei video (vedi [JwApi]).
 */
object Intercept {
    private val VIDEO = Regex("(?:mediaitems/(?:[^/#?&]+/)?|[?&]lank=)(pub-[^/#?&]+_VIDEO)", RegexOption.IGNORE_CASE)
    private val CATEGORY = Regex("#[A-Za-z-]+/categories/([A-Za-z0-9_]+)")
    private const val LIBRERIA = "/biblioteca-digitale/video"

    /** La chiave del video dentro un indirizzo, o null se l'indirizzo non è un video. */
    fun videoKey(url: String?): String? = url?.let { VIDEO.find(it)?.groupValues?.get(1) }

    /**
     * La categoria dei video da mostrare con gli elenchi nativi: una categoria precisa, oppure la radice se è la
     * pagina dei video del sito. null = non è una pagina di video (resta il sito).
     */
    fun libraryKey(url: String?): String? {
        if (url == null || !url.contains(LIBRERIA)) return null
        return CATEGORY.find(url)?.groupValues?.get(1) ?: LibraryActivity.ROOT
    }

    /**
     * Script iniettato nelle pagine: al clic su un collegamento a un video o a un elenco di video, o su un'immagine
     * (fase di cattura, prima del codice del sito) lo ferma e chiama l'app. Se il sito cambia indirizzo da solo,
     * chiama l'app e torna indietro, così il lettore pesante non resta aperto. Le immagini dentro un collegamento a
     * un'altra pagina restano normali (il clic apre la pagina). Se non riconosce niente, la pagina funziona come prima.
     * (Niente simbolo del dollaro qui dentro: è una stringa Kotlin.)
     */
    const val SCRIPT = """
(function () {
  if (window.__jwtv) return;
  window.__jwtv = 1;
  var VID = /(?:mediaitems\/(?:[^\/#?&]+\/)?|[?&]lank=)(pub-[^\/#?&]+_VIDEO)/i;
  var CAT = /#[A-Za-z-]+\/categories\/([A-Za-z0-9_]+)/;
  var IMG = /\.(jpe?g|png|gif|webp)([?#]|${'$'})/i;
  var last = '', lastAt = 0;
  function once(id) {
    var now = Date.now();
    if (id === last && now - lastAt < 2000) return false;
    last = id; lastAt = now;
    return true;
  }
  function inLibrary() { return (location.pathname || '').indexOf('/biblioteca-digitale/video') >= 0; }
  function video(u) { var m = VID.exec(u || ''); return m ? m[1] : null; }
  function category(u) { var m = CAT.exec(u || ''); return (m && inLibrary()) ? m[1] : null; }
  function go(u) {
    var v = video(u);
    if (v) { if (once('v' + v)) { try { JwTv.openVideo(v); } catch (e) {} } return true; }
    var c = category(u);
    if (c) { if (once('c' + c)) { try { JwTv.openCategory(c); } catch (e) {} } return true; }
    return false;
  }
  function bestImg(img) {
    var el = img, names = ['data-zoom', 'data-img-size-xl', 'data-img-size-lg'];
    for (var k = 0; k < 4 && el && el.getAttribute; k++, el = el.parentElement) {
      for (var i = 0; i < names.length; i++) {
        var v = el.getAttribute(names[i]);
        if (v && /^https?:/i.test(v)) return v;
      }
    }
    return img.currentSrc || img.src || '';
  }
  function image(t) {
    if (!t || t.tagName !== 'IMG') return false;
    var r = t.getBoundingClientRect();
    if ((t.naturalWidth || 0) < 200 || r.width < 120) return false;
    var a = t.parentNode;
    while (a && a.nodeType === 1 && a.tagName !== 'A') a = a.parentNode;
    var u = '';
    if (a && a.nodeType === 1) {
      var h = a.getAttribute('href') || '';
      if (h && h.charAt(0) !== '#' && !/^javascript:/i.test(h)) {
        if (!IMG.test(h)) return false;
        u = a.href;
      }
    }
    if (!u) u = bestImg(t);
    if (!u || !once('i' + u)) return false;
    try { JwTv.openImage(u); } catch (e) { return false; }
    return true;
  }
  document.addEventListener('click', function (e) {
    var t = e.target;
    while (t && t.nodeType === 1 && t.tagName !== 'A') t = t.parentNode;
    if (t && t.nodeType === 1) {
      var h = t.getAttribute('href') || '';
      if (go(h) || go(t.href)) { e.preventDefault(); e.stopImmediatePropagation(); return; }
    }
    if (image(e.target)) { e.preventDefault(); e.stopImmediatePropagation(); }
  }, true);
  window.addEventListener('hashchange', function () {
    if (go(location.href)) { try { history.back(); } catch (e) {} }
  });
})();
"""
}
