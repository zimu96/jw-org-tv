package it.zimu96.jwtv

/**
 * Riconosce nelle pagine del sito i video, gli elenchi video, le immagini e i file da scaricare, e li toglie al
 * JavaScript pesante di jw.org per darli all'app: lettore nativo ([PlayerActivity]), pagine veloci in stile sito
 * ([SiteHtml]), immagine ingrandibile ([ImageActivity]) e download dentro l'app ([Offline]).
 * In più mette accanto a ogni video, e ai pulsanti di download del sito, l'icona di stato (scaricato o no).
 *
 * Sul sito un video si apre con un indirizzo come
 *   https://www.jw.org/it/biblioteca-digitale/video/#it/mediaitems/StudioMonthlyPrograms/pub-jwb-145_7_VIDEO
 * oppure, dalle pagine delle serie, con  ...?lank=pub-gnj_1_VIDEO ; nelle pagine di un singolo video il lettore è
 * dichiarato con  data-jsonurl="...GETPUBMEDIALINKS?...&pub=ebtv&track=5..." (da cui la chiave pub-ebtv_5_VIDEO).
 * Un elenco con  .../biblioteca-digitale/video/#it/categories/VODStudio .
 */
object Intercept {
    private val VIDEO = Regex("(?:mediaitems/(?:[^/#?&]+/)?|[?&]lank=)(pub-[^/#?&]+_VIDEO)", RegexOption.IGNORE_CASE)

    /** La chiave del video dentro un indirizzo, o null se l'indirizzo non è un video. */
    fun videoKey(url: String?): String? = url?.let { VIDEO.find(it)?.groupValues?.get(1) }

    /**
     * Script iniettato nelle pagine (niente simbolo del dollaro qui dentro: è una stringa Kotlin).
     * - Nasconde il collegamento «Vai direttamente al contenuto» (serve solo a chi usa la tastiera, ma compare quando
     *   la pagina riceve il focus) e spegne la selezione del testo e il menu che compare tenendo premuto.
     * - Al clic (fase di cattura, prima del codice del sito): video, elenchi, immagini grandi e file da scaricare passano
     *   all'app; le immagini dentro un collegamento verso un'altra pagina, o che sul sito non si aprono, restano normali.
     */
    const val SCRIPT = """
(function () {
  if (window.__jwtv) return;
  window.__jwtv = 1;
  var VID = /(?:mediaitems\/(?:[^\/#?&]+\/)?|[?&]lank=)(pub-[^\/#?&]+_VIDEO)/i;
  var CAT = /#[A-Za-z-]+\/categories\/(?:[^\/#?]+\/)*([A-Za-z0-9_]+)/;
  var IMG = /\.(jpe?g|png|gif|webp)([?#]|${'$'})/i;
  var FILE = /\.(pdf|epub|mp3|m4a|mp4|m4v|jwpub|zip|rtf|docx?|brf)([?#]|${'$'})/i;
  var SIZE = /\(\s*[0-9]+(?:[.,][0-9]+)?\s*(?:KB|MB|GB)\s*\)/i;
  var state = { videos: [], files: [], active: {} };
  var badges = [], marks = [];
  var last = '', lastAt = 0;
  var SVG_DL = '<svg viewBox="0 0 24 24" width="22" height="22"><path d="M12 3v11m0 0l-4.5-4.5M12 14l4.5-4.5M5 20h14" stroke="#fff" stroke-width="2.4" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>';
  var SVG_OK = '<svg viewBox="0 0 24 24" width="22" height="22"><path d="M5 13l4.5 4.5L19 7" stroke="#fff" stroke-width="2.8" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>';

  function addStyle() {
    if (document.getElementById('__jwtv_css')) return;
    var host = document.head || document.documentElement;
    if (!host) return;
    var st = document.createElement('style');
    st.id = '__jwtv_css';
    st.textContent = '#screenReaderNavLinkTop,.jsSkipToContentLink{display:none!important}' +
      '*{-webkit-user-select:none!important;user-select:none!important;-webkit-touch-callout:none!important}' +
      'input,textarea,[contenteditable]{-webkit-user-select:text!important;user-select:text!important}';
    host.appendChild(st);
  }
  addStyle();
  document.addEventListener('contextmenu', function (e) { e.preventDefault(); }, true);

  function once(id) {
    var now = Date.now();
    if (id === last && now - lastAt < 2000) return false;
    last = id; lastAt = now;
    return true;
  }
  function stop(e) { e.preventDefault(); e.stopImmediatePropagation(); }
  function inLibrary() { return /^\/[A-Za-z-]+\/biblioteca-digitale\/video\/?${'$'}/.test(location.pathname || ''); }
  function video(u) { var m = VID.exec(u || ''); return m ? m[1] : null; }
  function category(u) { var m = CAT.exec(u || ''); return (m && inLibrary()) ? m[1] : null; }
  function catUrl(c) { return location.origin + location.pathname + '?jwtv=cat~' + c; }
  function go(u) {
    var v = video(u);
    if (v) { if (once('v' + v)) { try { JwTv.openVideo(v); } catch (e) {} } return true; }
    var c = category(u);
    if (c) { if (once('c' + c)) { location.assign(catUrl(c)); } return true; }
    return false;
  }
  // Pagine di un singolo video: il lettore è dichiarato con data-jsonurl (pub=... track=... formato mp4)
  function jsonVideo(el) {
    while (el && el.nodeType === 1) {
      var u = el.getAttribute('data-jsonurl');
      if (u) {
        var p = /[?&]pub=([^&]+)/.exec(u), t = /[?&]track=([0-9]+)/.exec(u), f = /fileformat=([^&]+)/i.exec(u);
        if (p && t && f && /mp4|m4v/i.test(decodeURIComponent(f[1]))) return 'pub-' + decodeURIComponent(p[1]) + '_' + t[1] + '_VIDEO';
        return null;
      }
      el = el.parentNode;
    }
    return null;
  }
  function closestA(el) {
    while (el && el.nodeType === 1 && el.tagName !== 'A') el = el.parentNode;
    return (el && el.nodeType === 1) ? el : null;
  }
  function closestCls(el, cls) {
    while (el && el.nodeType === 1) {
      if (el.classList && el.classList.contains(cls)) return el;
      el = el.parentNode;
    }
    return null;
  }
  // Collegamento a un file da scaricare (MP3, PDF, EPUB...): ha l'estensione giusta e sembra un pulsante di download
  function isDownload(a) {
    var h = a.href || '';
    if (!FILE.test(h)) return false;
    var cls = (a.className || '') + ' ' + (a.parentElement ? (a.parentElement.className || '') : '');
    return a.hasAttribute('download') || SIZE.test(a.textContent || '') || /download|scarica/i.test(cls);
  }
  function ctxTitle(a) {
    var el = a.parentElement;
    for (var k = 0; k < 5 && el; k++, el = el.parentElement) {
      var t = (el.innerText || '').replace(/\s+/g, ' ').replace(SIZE, '').trim();
      if (t.length > 8) return t.slice(0, 90);
    }
    return (document.title || '').slice(0, 90);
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
  // L'immagine è cliccabile sul sito? (il cursore diventa una manina, o ha un attributo di zoom)
  function clickable(el) {
    for (var k = 0; k < 6 && el && el.nodeType === 1; k++, el = el.parentNode) {
      try { if (window.getComputedStyle(el).cursor === 'pointer') return true; } catch (e) {}
      if (el.getAttribute && el.getAttribute('data-zoom')) return true;
    }
    return false;
  }
  function image(t) {
    if (!t || t.tagName !== 'IMG') return false;
    var r = t.getBoundingClientRect();
    if ((t.naturalWidth || 0) < 200 || r.width < 120) return false;
    var a = closestA(t), u = '';
    if (a) {
      var h = a.getAttribute('href') || '';
      if (h && h.charAt(0) !== '#' && !/^javascript:/i.test(h)) {
        if (!IMG.test(h)) return false;
        u = a.href;
      }
    }
    // Le immagini che sul sito non si aprono (per esempio quella grande in cima a una pubblicazione) restano come sono
    if (!u && !clickable(t)) return false;
    if (!u) u = bestImg(t);
    if (!u || !once('i' + u)) return false;
    try { JwTv.openImage(u); } catch (e) { return false; }
    return true;
  }

  // ---- icone di stato: accanto a ogni video (miniatura) e ai pulsanti di download del sito
  function paintBadge(s) {
    var k = s.getAttribute('data-k'), pct = state.active[k];
    if (pct !== undefined) { s.style.background = '#3F7FE0'; s.textContent = pct + '%'; }
    else if (state.videos.indexOf(k) >= 0) { s.style.background = '#2e7d32'; s.innerHTML = SVG_OK; }
    else { s.style.background = 'rgba(0,0,0,.72)'; s.innerHTML = SVG_DL; }
  }
  function addBadge(a, k) {
    var s = document.createElement('span');
    s.className = '__jwtv_b';
    s.setAttribute('data-k', k);
    s.style.cssText = 'position:absolute;top:6px;right:6px;z-index:9;min-width:34px;height:34px;padding:0 7px;border-radius:17px;' +
      'display:flex;align-items:center;justify-content:center;color:#fff;font:700 14px sans-serif;box-shadow:0 1px 5px rgba(0,0,0,.7);cursor:pointer;';
    if (window.getComputedStyle(a).position === 'static') a.style.position = 'relative';
    a.appendChild(s);
    badges.push(s);
    paintBadge(s);
  }
  function paintMark(a) {
    var done = state.files.indexOf(a.href) >= 0;
    a.__jf.innerHTML = done ? SVG_OK.replace('width="22" height="22"', 'width="16" height="16"').replace(/#fff/g, '#7ddc8a') + ' scaricato' : '';
  }
  function addMark(a) {
    var s = document.createElement('span');
    s.className = '__jwtv_f';
    s.style.cssText = 'margin-left:8px;font:700 13px sans-serif;color:#7ddc8a;display:inline-flex;align-items:center;gap:4px;';
    a.appendChild(s);
    a.__jf = s;
    marks.push(a);
    paintMark(a);
  }
  function decorate() {
    var as = document.querySelectorAll('a[href]');
    for (var i = 0; i < as.length; i++) {
      var a = as[i];
      if (a.__jx) continue;
      a.__jx = 1;
      var k = video(a.getAttribute('href')) || video(a.href);
      if (k) { if (a.querySelector('img, .jsRespImg, picture')) addBadge(a, k); }
      else if (isDownload(a)) addMark(a);
    }
  }
  // Il pulsante «Scarica» della pagina di un video (pagina fatta dall'app): testo secondo lo stato
  function paintButtons() {
    var bs = document.querySelectorAll('.__jwtv_dl');
    for (var i = 0; i < bs.length; i++) {
      var k = bs[i].getAttribute('data-k'), t = bs[i].querySelector('.buttonText'), pct = state.active[k];
      if (!t) continue;
      t.textContent = pct !== undefined ? ('Scarico ' + pct + '%') : (state.videos.indexOf(k) >= 0 ? 'Elimina download' : 'Scarica');
    }
  }
  function paintAll() {
    for (var i = 0; i < badges.length; i++) paintBadge(badges[i]);
    for (var j = 0; j < marks.length; j++) paintMark(marks[j]);
    paintButtons();
  }
  // L'app lo richiama quando cambia qualcosa (download iniziato, finito, eliminato)
  // Tutti i link a video della pagina (liste, miniature, pubblicazioni): si preparano in sottofondo
  window.__jwtvScan = function () {
    var out = [], seen = {};
    var as = document.querySelectorAll('a[href]');
    for (var i = 0; i < as.length && out.length < 16; i++) {
      var h = as[i].href || '';
      if (!h || seen[h]) continue;
      if (VID.test(h) || (/\/biblioteca-digitale\/video\/[^?#]+/i.test(h) && h.indexOf('jwtv=') < 0)) { seen[h] = 1; out.push(h); }
    }
    if (out.length) { try { JwTv.scan(JSON.stringify(out)); } catch (e) {} }
  };
  // La scansione parte da sola quando la pagina è pronta, e di nuovo dopo un attimo (il contenuto arriva a pezzi)
  setTimeout(function () { window.__jwtvScan(); }, 700);
  setTimeout(function () { window.__jwtvScan(); }, 2500);
  // Cursore fermo su una scheda: si prepara il suo video (vedi MainActivity.preparaSottoCursore)
  var cursoreSu = null; // il link a un video che il cursore ha sotto adesso
  window.__jwtvAt = function (x, y) {
    var el = document.elementFromPoint(x, y);
    var a = el && el.closest ? el.closest('a[href]') : null;
    var key = null, pagina = null;
    if (a) {
      var m = VID.exec(a.href);
      if (m) key = m[1];
      else if (/\/biblioteca-digitale\/video\/[^?#]+/i.test(a.href) && a.href.indexOf('jwtv=') < 0) pagina = a.href;
    }
    var ora = key || pagina;
    if (ora === cursoreSu) return;      // ancora sullo stesso link
    if (cursoreSu) { try { JwTv.leave(); } catch (e) {} }
    cursoreSu = ora;
    if (key) { try { JwTv.prefetch(key); } catch (e) {} }
    else if (pagina) { try { JwTv.scan(JSON.stringify([pagina])); } catch (e) {} }
  };
  window.__jwtvRefresh = function () {
    try { state = JSON.parse(JwTv.state()); } catch (e) {}
    paintAll();
  };

  document.addEventListener('click', function (e) {
    var t = e.target;
    var b = closestCls(t, '__jwtv_b');
    if (b) { stop(e); try { JwTv.toggleVideo(b.getAttribute('data-k')); } catch (x) {} return; }
    var d = closestCls(t, '__jwtv_dl');
    if (d) { stop(e); try { JwTv.toggleVideo(d.getAttribute('data-k')); } catch (x) {} return; }
    var del = closestCls(t, '__jwtv_del');
    if (del) { stop(e); try { JwTv.deleteItem(del.getAttribute('data-t'), del.getAttribute('data-k')); } catch (x) {} return; }
    var op = closestCls(t, '__jwtv_open');
    if (op) { stop(e); try { JwTv.openDoc(op.getAttribute('data-k')); } catch (x) {} return; }
    var a = closestA(t);
    if (a) {
      if (isDownload(a)) { stop(e); try { JwTv.downloadFile(a.href, ctxTitle(a)); } catch (x) {} return; }
      if (go(a.getAttribute('href') || '') || go(a.href)) { stop(e); return; }
    }
    var jv = jsonVideo(t);
    if (jv) { stop(e); if (once('v' + jv)) { try { JwTv.openVideo(jv); } catch (x) {} } return; }
    if (image(t)) stop(e);
  }, true);
  window.addEventListener('hashchange', function () {
    var c = category(location.href);
    if (c) { location.replace(catUrl(c)); return; }
    if (go(location.href)) { try { history.back(); } catch (e) {} }
  });

  function init() {
    addStyle();
    // Arrivati dal menu del sito su una categoria dei video (…/video/#it/categories/KEY): si passa alla pagina veloce
    var c0 = category(location.href);
    if (c0) { location.replace(catUrl(c0)); return; }
    window.__jwtvRefresh();
    decorate();
    var timer = 0;
    new MutationObserver(function () {
      clearTimeout(timer);
      timer = setTimeout(decorate, 400);
    }).observe(document.documentElement, { childList: true, subtree: true });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
})();
"""
}
