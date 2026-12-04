/* Service worker (v97): syarat install sebagai aplikasi + UPDATE WEBSITE TANPA DEPLOY ULANG.
   - Jaringan dulu (selalu versi terbaru), cadangan dari cache saat offline.
   - Kalau owner sudah upload website.zip lewat menu titik 3, file situs diambil dari Supabase Storage (bucket "site")
     sesuai versi aktif di tabel site_state. Belum ada versi / SQL belum dijalankan = situs bawaan hosting seperti biasa.
   - sw.js dan updater.js TIDAK pernah ditimpa oleh zip (supaya menu owner selalu ada).
   - Darurat: buka alamat-situs/?base=1 -> versi bawaan hosting dipakai 10 menit di browser itu. */
const V = 'harga-v175';
const SHELL = ['./', 'index.html', 'style.css', 'ui124.css', 'dialog.js', 'gifpp.js', 'ring.js', 'wall.js', 'sesi.js', 'app.js', 'updater.js', 'saldo.js', 'stiker.js', 'dm.js', 'call.js', 'bot.js', 'scrape.js', 'nimegami.js', 'login.js', 'kustom.js', 'idakun.js', 'owner.js', 'livecode.js', 'wabot.js', 'wabot2.js', 'musik.js', 'tele.js', 'tepub.js', 'servermc.js', 'tiktok.js', 'animelyn.js', 'anprofil.js', 'mangalyn.js', 'reels.js', 'anload.js', 'anfast.js', 'anroom.js', 'autoscroll.js', 'pwa.js', 'gambar.js', 'premium-foto.js', 'upscale.js', 'bigjpg.js', 'bigjpg2.js', 'alighlyn.js', 'alighlyn2.js', 'preset.js', 'efisien.js', 'riwayat.js', 'home.js', 'tata.js', 'games.js', 'rpg.js', 'rpg-audio.js', 'qr.js', 'config.js', 'tgapp.js', 'troli.js', 'menu.js', 'manifest.webmanifest', 'img/icon-192.png', 'img/icon-512.png', 'img/logo.png', 'img/maskot.png', 'data/rpg-map.json'];

/* ---- Supabase (kunci publishable, aman dipublikasikan) ---- */
let SB_URL = 'https://uqruqyxcrrcbvxcnneoy.supabase.co';
let SB_KEY = 'sb_publishable_E6-6oV34hz9eQWiZvXLBrQ_tU9NWMKX';
try { self.window = self; importScripts('config.js'); if (self.APP_CONFIG && self.APP_CONFIG.SUPABASE_URL) { SB_URL = self.APP_CONFIG.SUPABASE_URL; SB_KEY = self.APP_CONFIG.SUPABASE_ANON_KEY || SB_KEY; } } catch (e) { /* pakai bawaan */ }

const OV = 'site-ov';          // cache: versi aktif (ov.json)
const BLOBS = 'site-blobs';    // cache: isi file per hash
const PROTECTED = new Set(['sw.js', 'updater.js']);
let ov = null;                 // { id, manifest } | { id: null }
let ovInit = null;
let bypassUntil = 0;

const blobUrl = h => SB_URL + '/storage/v1/object/public/site/blobs/' + h;
const sbGet = (path, ms) => {
  const ctl = new AbortController(); const t = setTimeout(() => ctl.abort(), ms || 3000);
  return fetch(SB_URL + path, { headers: { apikey: SB_KEY }, cache: 'no-store', signal: ctl.signal }).finally(() => clearTimeout(t));
};

function initOv() {
  if (!ovInit) ovInit = (async () => {
    try { const r = await (await caches.open(OV)).match('ov.json'); if (r) ov = await r.json(); } catch (e) { /* kosong */ }
  })();
  return ovInit;
}

async function refreshOv() {
  await initOv();
  try {
    const r = await sbGet('/rest/v1/site_state?id=eq.1&select=active_version', 2800);
    if (!r.ok) return;                         // tabel belum ada / error: pertahankan yang ada
    const j = await r.json();
    const id = j[0] ? j[0].active_version : null;
    if (id == null) { if (!ov || ov.id !== null) { ov = { id: null }; await saveOv(); } return; }
    if (ov && ov.id === id && ov.manifest) return;
    const m = await sbGet('/rest/v1/site_versions?id=eq.' + id + '&select=manifest', 5000);
    if (!m.ok) return;
    const mj = await m.json();
    if (!mj[0]) return;
    ov = { id, manifest: mj[0].manifest };
    await saveOv();
    pruneBlobs();
  } catch (e) { /* offline: pakai versi yang tersimpan */ }
}
async function saveOv() {
  try { await (await caches.open(OV)).put('ov.json', new Response(JSON.stringify(ov), { headers: { 'Content-Type': 'application/json' } })); } catch (e) {}
}
async function pruneBlobs() {
  try {
    if (!ov || !ov.manifest) return;
    const keep = new Set(Object.values(ov.manifest).filter(x => x && x.h).map(x => blobUrl(x.h)));
    const c = await caches.open(BLOBS);
    for (const k of await c.keys()) if (!keep.has(k.url)) c.delete(k);
  } catch (e) {}
}

async function fromBlob(p, ent) {
  const url = blobUrl(ent.h);
  const c = await caches.open(BLOBS);
  let res = await c.match(url);
  if (!res) {
    const f = await fetch(url, { mode: 'cors' });
    if (!f.ok) return null;
    await c.put(url, f.clone()).catch(() => {});
    res = f;
  }
  const type = ent.t || 'application/octet-stream';
  if (p === 'index.html') {
    let html = await res.text();
    const tag = '<script>window.__SITE_OV=' + (ov.id | 0) + '</script>';
    html = /<head[^>]*>/i.test(html) ? html.replace(/<head[^>]*>/i, m => m + tag) : tag + html;
    if (!/updater\.js/.test(html)) html = /<\/body>/i.test(html) ? html.replace(/<\/body>/i, '<script src="updater.js?v=103"></script></body>') : html + '<script src="updater.js?v=103"></script>';
    return new Response(html, { status: 200, headers: { 'Content-Type': 'text/html; charset=utf-8' } });
  }
  return new Response(res.body, { status: 200, headers: { 'Content-Type': type } });
}

async function netFirst(r) {
  try {
    const res = await fetch(r);
    if (res && res.ok) { const cp = res.clone(); caches.open(V).then(c => c.put(r, cp)).catch(() => {}); }
    return res;
  } catch (e) {
    const m = await caches.match(r, { ignoreSearch: true });
    return m || (r.mode === 'navigate' ? (await caches.match('index.html')) || Response.error() : Response.error());
  }
}

async function handle(r, u) {
  const scope = new URL(self.registration.scope).pathname;
  let p = decodeURIComponent(u.pathname);
  p = p.startsWith(scope) ? p.slice(scope.length) : p.replace(/^\//, '');
  if (p === '' || p.endsWith('/')) p += 'index.html';
  const nav = r.mode === 'navigate';
  if (nav && u.searchParams.has('base')) bypassUntil = Date.now() + 600000;
  if (!PROTECTED.has(p) && Date.now() > bypassUntil) {
    try {
      if (nav) await refreshOv(); else await initOv();
      const man = ov && ov.manifest;
      const ent = man && man[p];
      if (ent && ent.h) { const resp = await fromBlob(p, ent); if (resp) return resp; }
      else if (man && man.__meta__ && man.__meta__.replace) return new Response('Tidak ada di versi ini', { status: 404, headers: { 'Content-Type': 'text/plain; charset=utf-8' } }); // mode "Ganti": file yang tidak ada di zip dihapus
    } catch (e) { /* jatuh ke versi hosting */ }
  }
  return netFirst(r);
}

self.addEventListener('install', e => {
  e.waitUntil(caches.open(V).then(c => Promise.all(SHELL.map(u => c.add(u).catch(() => {})))).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== V && k !== OV && k !== BLOBS).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const r = e.request;
  if (r.method !== 'GET') return;
  const u = new URL(r.url);
  if (u.origin !== location.origin) return;
  e.respondWith(handle(r, u));
});
/* Halaman bertanya: versi aktif berapa? (untuk pengunjung pertama yang masih memuat versi bawaan) */
self.addEventListener('message', e => {
  if (!e.data || e.data.type !== 'check') return;
  const port = e.ports && e.ports[0];
  e.waitUntil((async () => { await refreshOv(); if (port) port.postMessage({ id: ov && ov.id != null ? ov.id : null, bypass: Date.now() < bypassUntil }); })());
});
