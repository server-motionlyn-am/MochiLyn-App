// Kunci di sini AMAN dipublikasikan (publishable key). Jangan pernah taruh kunci "secret" di file ini.
window.APP_CONFIG = {
  SUPABASE_URL: 'https://uqruqyxcrrcbvxcnneoy.supabase.co',
  SUPABASE_ANON_KEY: 'sb_publishable_E6-6oV34hz9eQWiZvXLBrQ_tU9NWMKX',
  OWNER_EMAIL_DOMAIN: 'harga.example.com', // username MochiLynImup -> mochilynimup@harga.example.com
  DRIVE_API_KEY: 'AIzaSyCi4QUoCg9HY6MPrL0zNy1fSCGKgbLekOI', // v60: kunci API Google Drive untuk streaming Drive langsung di pemutar AnimeLynn (cara buat: README bagian AW). Kosong = pakai unduhan langsung Drive saja.
  APP_UPDATE_URL: 'https://www.hiurakyuu.web.id', // (aplikasi Android): alamat website yang dipakai tombol "Update aplikasi". Ganti ke domain baru di sini (lewat menu update website) -> aplikasi ikut pindah otomatis saat Update ditekan, tanpa build APK baru. Kosong = pakai alamat yang tersimpan di aplikasi.
  ANIME_PROXY_URL: '' // v55 (opsional): alamat proxy streaming AnimeLynn di panel Pterodactyl, mis. 'https://anime.domainku.com' atau 'http://IP:PORT'. Kosong = video diputar langsung dari Google Drive.
};
