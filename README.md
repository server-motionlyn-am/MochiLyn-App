# MochiLyn App

- Nama: **MochiLyn App** · Versi: **0.9.2** (versionCode 902) · Package: **mochilynapp.com**
- Izin: internet, mikrofon, penyimpanan
- Hasil unduhan: **Storage/MochiLynD** (kalau izin "Akses semua file" belum diberikan: Download/MochiLynD)
- File situs ada di folder `web/` dan ikut masuk ke dalam APK, jadi aplikasi tetap terpasang dan terbuka walau domain kedaluwarsa.
  Fitur yang memakai Supabase / layanan luar (login, chat, upload CDN, dll) tetap butuh internet dan layanan itu masih aktif.

## Cara build lewat GitHub
1. Buat repo baru di GitHub (disarankan **Private**, karena keystore penanda tangan ada di repo).
2. Taruh isi proyek ini di repo (lihat dua cara di bawah).
3. Buka tab **Actions** -> workflow **Build MochiLyn App (APK)** jalan otomatis (atau tekan **Run workflow**).
4. Setelah hijau (sekitar 5-8 menit), APK ada di **Releases** (`MochiLynApp-0.9.2.apk`) dan di Artifacts.

### Cara A: dari komputer / Termux (git)
```
git init && git add . && git commit -m "MochiLyn App 0.9.2"
git branch -M main
git remote add origin https://github.com/USERNAME/NAMA-REPO.git
git push -u origin main
```

### Cara B: dari HP lewat browser (tanpa git)
1. Di repo kosong: **Add file -> Upload files** -> pilih `MochiLynApp-project.zip` (jangan dibongkar) -> Commit.
2. **Add file -> Create new file**, nama file: `.github/workflows/build-apk.yml`, isi dengan isi file `build-apk.yml` dari zip -> Commit.
3. Workflow otomatis membongkar zip lalu build APK.

## Update isi website (tanpa build APK baru)
Mulai 0.9.2 aplikasi punya tombol update sendiri:
1. Buka menu **☰ > Fitur > Update aplikasi** lalu tekan **Update**.
2. Aplikasi mengambil isi website terbaru dari domain (bawaan: `https://www.hiurakyuu.web.id`), sama persis dengan yang dilihat pengunjung:
   - kalau owner sudah upload versi lewat menu update website (Supabase), versi aktif itu yang dipakai;
   - kalau belum, file dari hosting domain.
3. Hasilnya disimpan di storage privat aplikasi (`/data/user/0/mochilynapp.com/files/site`). Tersembunyi, tidak terhapus lewat file manager; kalau **Hapus data** aplikasi dari pengaturan Android, isi situs kembali ke versi bawaan APK dan tombol Update perlu ditekan lagi.
4. File bawaan APK (folder `web/`) tetap ada sebagai cadangan, jadi aplikasi tetap terbuka walau belum pernah update / domain mati.

Ganti domain:
- Paling gampang: ubah `APP_UPDATE_URL` di `config.js` website (lewat menu update website) ke domain baru. Saat Update ditekan, aplikasi pindah sendiri.
- Atau ketik alamat baru langsung di kolom "Alamat website" pada dialog Update (cocok kalau domain lama sudah mati).

APK baru (build GitHub) hanya perlu kalau kode aplikasi Android-nya berubah, bukan untuk isi website.
Cara lama (tetap bisa): `bash tools/sync-web.sh website_harga_vXXX.zip`, naikkan `versionCode`/`versionName` di `app/build.gradle`, push, tunggu build.

## Catatan
- Keystore `app/mochilyn.jks` dipakai untuk semua build. **Simpan cadangannya**: kalau hilang, update harus lewat uninstall dulu.
- Service worker dimatikan di dalam aplikasi; update isi situs lewat tombol Update (lihat di atas).
- Android 11+: aktifkan "Akses semua file" untuk MochiLyn App supaya unduhan masuk ke Storage/MochiLynD.
