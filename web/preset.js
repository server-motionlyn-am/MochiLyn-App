/* PRESET & XML (v134): menu Home "Preset & Xml", halaman #preset. Butuh preset-setup.sql.
   Daftar preset Alight Motion: video YouTube, Preset 5MB+, Preset 5MB- (compress), Xml (Drive), Audio (Drive), video TikTok.
   Semua orang (termasuk tamu) bisa melihat; Owner menambah / mengubah / menghapus lewat Panel Owner di halaman ini.
   Memakai: app, esc, $, isOwner, rpc (app.js), konfirm / kabar (dialog.js). */
'use strict';

const PR = { list: null, q: '', edit: null, err: '', n: 8 };
const PR_LINK = [
  ['p_besar', '⬇', 'Preset 5MB+', 'Link Preset 5MB+'],
  ['p_kecil', '⬇', 'Preset 5MB− (compress)', 'Link Preset 5MB− (compress)'],
  ['xml', '📄', 'Xml (Drive)', 'Link Xml via Google Drive'],
  ['audio', '🎵', 'Audio (Drive)', 'Link Audio via Google Drive'],
  ['tiktok', '🎶', 'Video TikTok', 'Link video TikTok']
];
const prUrl = u => { try { const x = new URL(String(u || '').trim()); return /^https?:$/.test(x.protocol) ? x.href : ''; } catch (e) { return ''; } };
const prYt = u => {
  try {
    const x = new URL(String(u || '').trim()); let id = '';
    if (x.hostname === 'youtu.be') id = x.pathname.slice(1);
    else if (/(^|\.)youtube\.com$/.test(x.hostname)) id = x.searchParams.get('v') || ((x.pathname.match(/\/(shorts|embed|live)\/([\w-]{6,})/) || [])[2] || '');
    return /^[\w-]{6,20}$/.test(id) ? id : '';
  } catch (e) { return ''; }
};

function prCard(x, i) {
  const yid = prYt(x.yt), yl = prUrl(x.yt);
  const vid = yid
    ? `<div class="pr-vid" data-yt="${esc(yid)}"><img src="https://i.ytimg.com/vi/${esc(yid)}/hqdefault.jpg" alt="" loading="lazy" referrerpolicy="no-referrer"><button type="button" class="pr-play" aria-label="Putar video">▶</button></div>`
    : '';
  const ls = [];
  if (yl) ls.push(`<a class="pr-b yt" href="${esc(yl)}" target="_blank" rel="noopener noreferrer"><i>▶</i>Buka di YouTube</a>`);
  PR_LINK.forEach(([k, ic, lbl]) => { const u = prUrl(x[k]); if (u) ls.push(`<a class="pr-b" href="${esc(u)}" target="_blank" rel="noopener noreferrer"><i>${ic}</i>${esc(lbl)}</a>`); });
  const own = isOwner() ? `<span class="pr-own"><button type="button" class="mini" data-pe="${x.id}" aria-label="Ubah">✎</button><button type="button" class="mini danger" data-pd="${x.id}" aria-label="Hapus">🗑</button></span>` : '';
  return `<article class="card pr-card" style="--d:${Math.min(i, 8) * 40}ms">${vid}
    <div class="pr-hd"><span class="pr-no">${PR.list.length - PR.list.indexOf(x)}</span><b>${esc(x.versi)}</b>${own}</div>
    <div class="pr-links">${ls.join('') || '<span class="hint">Belum ada link.</span>'}</div></article>`;
}

function prForm(x) {
  const v = x || {};
  const fld = (id, lbl, val, ph, max) => `<label class="fld">${lbl}<input id="prf_${id}" maxlength="${max || 600}" value="${esc(val || '')}" placeholder="${esc(ph || '')}" autocomplete="off"></label>`;
  return `<details class="notice pr-form" open id="prFormBox"><summary><b>Panel Owner · ${x ? 'Ubah preset' : 'Tambah preset'}</b></summary>
    ${fld('versi', 'Versi Preset', v.versi, 'Prst 001 [proyek 81]', 80)}
    ${fld('yt', 'Link video YouTube', v.yt, 'https://youtu.be/…')}
    ${PR_LINK.map(([k, , , lbl]) => fld(k, lbl, v[k], 'https://…')).join('')}
    <div class="row"><button type="button" class="btn" id="prSave">${x ? '✔ Simpan perubahan' : '＋ Simpan preset'}</button>${x ? '<button type="button" class="mini" id="prCancel">Batal</button>' : ''}</div>
    <p class="err" id="prErr" role="alert"></p></details>`;
}

function prDraw() {
  const box = document.getElementById('prList'); if (!box) return;
  if (!PR.list) { box.innerHTML = '<p class="hint">Memuat…</p>'; return; }
  const q = PR.q.trim().toLowerCase();
  const ls = PR.list.filter(x => !q || x.versi.toLowerCase().includes(q));
  const c = document.getElementById('prCount'); if (c) c.textContent = PR.list.length ? `${ls.length} dari ${PR.list.length}` : '';
  const show = ls.slice(0, PR.n);
  box.innerHTML = show.length
    ? show.map(prCard).join('') + (ls.length > show.length ? `<button type="button" class="btn ghost pr-more" id="prMore">Tampilkan lebih banyak (${ls.length - show.length})</button>` : '')
    : `<p class="hint">${PR.list.length ? 'Tidak ada yang cocok.' : (PR.err || 'Belum ada preset.')}</p>`;
}

async function prLoad() {
  try { const r = await rpc('preset_list', {}); PR.list = Array.isArray(r) ? r : []; PR.err = ''; }
  catch (e) { PR.list = []; PR.err = 'Gagal memuat. Pastikan preset-setup.sql sudah dijalankan di Supabase.'; }
  prDraw();
}

function prMountForm() {
  const h = document.getElementById('prFormWrap'); if (!h) return;
  h.innerHTML = isOwner() ? prForm(PR.edit) : '';
  const sv = document.getElementById('prSave'); if (!sv) return;
  const cn = document.getElementById('prCancel'); if (cn) cn.onclick = () => { PR.edit = null; prMountForm(); };
  sv.onclick = async () => {
    const g = id => (document.getElementById('prf_' + id)?.value || '').trim();
    const err = document.getElementById('prErr'); err.textContent = '';
    const d = { versi: g('versi'), yt: g('yt') };
    PR_LINK.forEach(([k]) => { d[k] = g(k); });
    if (!d.versi) { err.textContent = 'Versi Preset wajib diisi.'; return; }
    for (const k of ['yt', ...PR_LINK.map(a => a[0])]) if (d[k] && !prUrl(d[k])) { err.textContent = 'Link harus diawali https://'; return; }
    const lbl = sv.textContent; sv.disabled = true; sv.textContent = 'Menyimpan…';
    try {
      const r = await rpc('preset_simpan', { p_id: PR.edit ? PR.edit.id : null, p_data: d });
      if (r && r.error) { err.textContent = r.error === 'bukan_owner' ? 'Khusus Owner.' : 'Gagal: ' + r.error; sv.disabled = false; sv.textContent = lbl; return; }
      PR.edit = null; prMountForm(); await prLoad(); kabar('Preset tersimpan ✓');
    } catch (e) { err.textContent = 'Gagal menyimpan: ' + (e && e.message ? e.message : e); sv.disabled = false; sv.textContent = lbl; }
  };
}

function viewPreset() {
  document.title = 'Preset & Xml';
  app.innerHTML = `<a class="back" href="#">Menu utama</a>
    <h1>Preset &amp; Xml</h1>
    <p class="hint">Preset &amp; Xml Alight Motion lengkap: video, preset, xml, audio, dan sound TikTok. Gratis, tanpa login.</p>
    <div id="prFormWrap"></div>
    <div class="pr-bar"><input id="prQ" type="search" placeholder="Cari versi preset…" value="${esc(PR.q)}" autocomplete="off"><small id="prCount"></small></div>
    <div id="prList" class="pr-list"></div>`;
  prMountForm();
  document.getElementById('prQ').oninput = e => { PR.q = e.target.value; PR.n = 8; prDraw(); };
  document.getElementById('prList').onclick = async e => {
    if (e.target.closest('#prMore')) { PR.n += 8; prDraw(); return; }
    const pl = e.target.closest('.pr-vid');
    if (pl && !pl.classList.contains('on')) {
      pl.innerHTML = `<iframe src="https://www.youtube-nocookie.com/embed/${encodeURIComponent(pl.dataset.yt)}?autoplay=1&rel=0&playsinline=1" title="Video preset" allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen referrerpolicy="strict-origin-when-cross-origin"></iframe>`;
      pl.classList.add('on'); return;
    }
    const ed = e.target.closest('button[data-pe]');
    if (ed) { PR.edit = (PR.list || []).find(x => String(x.id) === ed.dataset.pe) || null; prMountForm(); document.getElementById('prFormBox')?.scrollIntoView({ behavior: 'smooth', block: 'center' }); return; }
    const dl = e.target.closest('button[data-pd]');
    if (dl) {
      const x = (PR.list || []).find(y => String(y.id) === dl.dataset.pd); if (!x) return;
      if (!(await konfirm(`Hapus preset "${x.versi}"?`))) return;
      try { const r = await rpc('preset_hapus', { p_id: x.id }); if (r && r.error) throw new Error(r.error); await prLoad(); }
      catch (er) { kabar('Gagal menghapus: ' + (er && er.message ? er.message : er)); }
    }
  };
  prDraw(); prLoad();
}
