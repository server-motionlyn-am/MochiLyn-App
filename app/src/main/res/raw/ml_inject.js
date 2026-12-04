(function () {
  if (window.__mlInjected) return;
  window.__mlInjected = true;

  // 1) Situs dimuat dari paket aplikasi: service worker tidak dipakai (update lewat build baru).
  try { delete Navigator.prototype.serviceWorker; } catch (e) {}

  // 2) Unduhan blob:/data: (hasil Upscale, Efisien, dll) disimpan ke Storage/MochiLynD lewat aplikasi.
  function send(m) {
    if (window.MochiLynAndroid && window.MochiLynAndroid.postMessage) window.MochiLynAndroid.postMessage(m);
  }
  function toB64(blob) {
    return new Promise(function (ok, no) {
      var r = new FileReader();
      r.onload = function () { var s = String(r.result); ok(s.slice(s.indexOf(',') + 1)); };
      r.onerror = function () { no(r.error); };
      r.readAsDataURL(blob);
    });
  }
  var seq = 0;
  async function save(href, name) {
    var id = Date.now().toString(36) + (seq++);
    try {
      var blob = await (await fetch(href)).blob();
      send('B|' + id + '|' + encodeURIComponent(name || '') + '|' + (blob.type || ''));
      var CH = 1572864;
      for (var o = 0; o < blob.size; o += CH) {
        send('C|' + id + '|' + await toB64(blob.slice(o, o + CH)));
      }
      send('E|' + id);
    } catch (e) {
      send('F|' + id + '|' + encodeURIComponent(String((e && e.message) || e)));
    }
  }
  window.__mlSave = save;

  function wanted(a) {
    return a && a.hasAttribute && a.hasAttribute('download') && /^(blob|data):/.test(a.href || '');
  }
  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (wanted(this)) { save(this.href, this.getAttribute('download')); return; }
    return origClick.apply(this, arguments);
  };
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
    if (wanted(a)) {
      e.preventDefault();
      e.stopImmediatePropagation();
      save(a.href, a.getAttribute('download'));
    }
  }, true);

  // 3) Menu "Update aplikasi" (di menu ☰ > Fitur). Isi situs diambil dari domain website lalu disimpan di dalam aplikasi.
  //    Skrip ini ada di APK (bukan di folder web/), jadi tidak tertimpa oleh update website.
  var mluCb = null, mluHooked = false, mluBusy = false, mluBase0 = '';
  function mluSend(m) {
    var a = window.MochiLynAndroid;
    if (!a || !a.postMessage) return false;
    if (!mluHooked && a.addEventListener) {
      mluHooked = true;
      a.addEventListener('message', function (e) {
        var j;
        try { j = JSON.parse(e.data); } catch (x) { return; }
        if (mluCb) mluCb(j);
      });
    }
    a.postMessage(m);
    return true;
  }
  function mluEl(id) { return document.getElementById(id); }
  function mluMsg(t, err) { var m = mluEl('mluMsg'); if (m) { m.textContent = t || ''; m.className = 'mlu-msg' + (err ? ' err' : ''); } }
  function mluBar(pc) {
    var b = mluEl('mluBar'); if (!b) return;
    b.hidden = pc == null;
    if (pc != null) b.firstElementChild.style.width = Math.max(0, Math.min(100, pc)) + '%';
  }
  function mluLock(on) {
    mluBusy = on;
    ['mluGo', 'mluForce', 'mluReset', 'mluBase'].forEach(function (id) { var e = mluEl(id); if (e) e.disabled = on; });
  }
  function mluInfo(j) {
    var el = mluEl('mluInfo'); if (!el) return;
    var t = 'Aplikasi v' + (j.app || '?') + '\n';
    if (j.installed) {
      var d = j.at ? new Date(j.at).toLocaleString('id-ID') : '';
      t += 'Isi situs: ' + (j.label || 'terbaru') + (d ? ' (diperbarui ' + d + ')' : '');
    } else {
      t += 'Isi situs: ' + (j.bundled || 'bawaan') + ' (bawaan APK, belum pernah update)';
    }
    el.textContent = t;
    var b = mluEl('mluBase');
    if (b && j.base) { mluBase0 = j.base; if (document.activeElement !== b) b.value = j.base; }
  }
  function mluEvent(j) {
    if (j.ev === 'status') { mluInfo(j); return; }
    if (j.ev === 'p') { mluMsg(j.t || ''); mluBar(j.pc); return; }
    if (j.ev === 'error') { mluLock(false); mluBar(null); mluMsg(j.msg || 'Gagal.', true); mluSend('U|status'); return; }
    if (j.ev === 'done') {
      mluBar(null);
      var note = j.note ? '\n' + j.note : '';
      if (j.upToDate) { mluLock(false); mluMsg('Sudah versi terbaru ✅ (' + (j.label || '') + ')' + note); mluSend('U|status'); return; }
      mluMsg('Berhasil update ke ' + (j.label || 'versi terbaru') + ' (' + (j.files || 0) + ' file). Memuat ulang…' + note);
      setTimeout(function () { mluSend('U|reload'); }, 1200);
    }
  }
  function mluStyle() {
    if (mluEl('mluCss')) return;
    var st = document.createElement('style'); st.id = 'mluCss';
    st.textContent =
      '#mluBox{position:fixed;inset:0;z-index:2147483000;background:rgba(0,0,0,.55);display:flex;align-items:center;justify-content:center;padding:16px}' +
      '#mluBox .mlu-card{width:100%;max-width:420px;max-height:92vh;overflow:auto;box-sizing:border-box;background:var(--card,#fff);color:var(--ink,#222);border:2px solid var(--ink,#222);border-radius:14px;padding:16px;box-shadow:4px 4px 0 var(--ink,#222);font:inherit}' +
      '#mluBox h2{margin:0 0 8px;font-size:1.15rem}' +
      '#mluBox .mlu-info{margin:0 0 12px;white-space:pre-line;font-weight:600;color:var(--muted,#666);font-size:.9rem}' +
      '#mluBox label{display:block;font-weight:700;font-size:.85rem}' +
      '#mluBox input{display:block;width:100%;box-sizing:border-box;margin-top:4px;padding:10px 12px;border:2px solid var(--ink,#222);border-radius:8px;background:var(--bg,#fff);color:var(--ink,#222);font:inherit}' +
      '#mluBox .mlu-bar{height:10px;border:2px solid var(--ink,#222);border-radius:99px;overflow:hidden;margin:12px 0 4px;background:var(--bg,#eee)}' +
      '#mluBox .mlu-bar i{display:block;height:100%;width:0;background:var(--focus,#c2185b);transition:width .2s}' +
      '#mluBox .mlu-msg{min-height:1.3em;margin:8px 0;font-weight:700;white-space:pre-line;overflow-wrap:anywhere}' +
      '#mluBox .mlu-msg.err{color:var(--danger,#c62828)}' +
      '#mluBox .mlu-row{display:flex;gap:8px;margin-top:6px}' +
      '#mluBox .mlu-b{flex:1;padding:12px;border:2px solid var(--ink,#222);border-radius:10px;background:var(--focus,#c2185b);color:#fff;font:inherit;font-weight:800;cursor:pointer}' +
      '#mluBox .mlu-b.ghost{background:transparent;color:var(--ink,#222)}' +
      '#mluBox .mlu-b:disabled{opacity:.5}' +
      '#mluBox .mlu-small{margin:12px 0 0;font-size:.8rem;color:var(--muted,#666)}' +
      '#mluBox .mlu-small a{color:var(--focus,#c2185b);font-weight:700;text-decoration:underline;cursor:pointer}';
    (document.head || document.documentElement).appendChild(st);
  }
  function mluGo(force) {
    if (mluBusy) return;
    var v = (mluEl('mluBase').value || '').trim();
    mluLock(true); mluBar(3); mluMsg('Menyiapkan…');
    if (v && v !== mluBase0) { mluSend('U|domain|' + v); }
    mluSend(force ? 'U|force' : 'U|update');
  }
  function mluClose() { if (mluBusy) return; var b = mluEl('mluBox'); if (b) b.remove(); mluCb = null; }
  function mluOpen() {
    var x = document.querySelector('.hmb-x'); if (x) x.click();   // tutup menu ☰ dulu
    setTimeout(function () {
      if (mluEl('mluBox')) return;
      mluStyle();
      var box = document.createElement('div'); box.id = 'mluBox';
      box.innerHTML =
        '<div class="mlu-card" role="dialog" aria-label="Update aplikasi">' +
        '<h2>Update aplikasi</h2>' +
        '<p class="mlu-info" id="mluInfo">Memuat…</p>' +
        '<label>Alamat website<input id="mluBase" type="url" inputmode="url" autocapitalize="off" autocomplete="off" spellcheck="false" placeholder="https://www.hiurakyuu.web.id"></label>' +
        '<div class="mlu-bar" id="mluBar" hidden><i></i></div>' +
        '<p class="mlu-msg" id="mluMsg" role="status"></p>' +
        '<div class="mlu-row"><button type="button" class="mlu-b ghost" id="mluX">Tutup</button><button type="button" class="mlu-b" id="mluGo">Update</button></div>' +
        '<p class="mlu-small">Hasil update disimpan di dalam aplikasi (tersembunyi). Kalau data aplikasi dihapus, tekan Update lagi.</p>' +
        '<p class="mlu-small"><a id="mluForce">Unduh ulang semua</a> · <a id="mluReset">Kembali ke versi bawaan APK</a></p>' +
        '</div>';
      document.body.appendChild(box);
      mluEl('mluX').onclick = mluClose;
      mluEl('mluGo').onclick = function () { mluGo(false); };
      mluEl('mluForce').onclick = function () { mluGo(true); };
      mluEl('mluReset').onclick = function () {
        if (mluBusy) return;
        if (!window.confirm('Kembali ke isi situs bawaan APK? Hasil update dihapus dari aplikasi, lalu tekan Update lagi untuk mengambil yang terbaru.')) return;
        mluMsg('Menghapus hasil update…'); mluSend('U|reset');
        setTimeout(function () { mluMsg('Selesai. Memuat ulang…'); mluSend('U|reload'); }, 800);
      };
      box.addEventListener('click', function (e) { if (e.target === box) mluClose(); });
      mluCb = mluEvent;
      if (!mluSend('U|status')) {
        mluEl('mluInfo').textContent = '';
        mluMsg('Fitur ini butuh Android System WebView yang lebih baru. Perbarui dulu lewat Play Store.', true);
        mluEl('mluGo').disabled = true;
      }
    }, 160);
  }
  var mluSched = false;
  function mluTick() {
    if (mluSched) return;
    mluSched = true;
    requestAnimationFrame(function () {
      mluSched = false;
      var b = document.getElementById('hmbBody'); if (!b) return;
      // "Pasang aplikasi" (PWA) tidak berguna di dalam aplikasi ini
      var pw = b.querySelector('[data-pwa]');
      if (pw) {
        var l = pw.parentElement, h = l && l.previousElementSibling;
        if (l) l.remove();
        if (h && h.classList && h.classList.contains('hmb-sec')) h.remove();
      }
      if (b.querySelector('#mluSec')) return;
      var tb = document.querySelector('.hmb-tabs [aria-selected="true"]');
      if (!tb || tb.getAttribute('data-t') !== 'fitur') return;
      var w = document.createElement('div'); w.id = 'mluSec';
      w.innerHTML = '<p class="hmb-sec">Aplikasi</p><div class="hmb-list"><button type="button" class="hmb-it" id="mluOpen"><span class="hmb-ic">⬇</span>Update aplikasi</button></div>';
      b.insertBefore(w, b.firstChild);
      w.querySelector('#mluOpen').onclick = mluOpen;
    });
  }
  var mluObs = null;
  function mluStart() {
    if (mluObs || !document.documentElement) return;
    mluObs = new MutationObserver(mluTick);
    mluObs.observe(document.documentElement, { childList: true, subtree: true });
    mluTick();
  }
  mluStart();
  document.addEventListener('DOMContentLoaded', mluStart);
})();
