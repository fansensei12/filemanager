# TabFiles
File manager ala Windows Explorer untuk tablet Android. Bisa drag & drop banyak file + folder sekaligus ke aplikasi lain (browser, dll.) lewat split-screen / freeform window.

## Build APK debug via GitHub
1. Upload seluruh isi folder ini ke repo GitHub (branch `main`).
2. Buka tab **Actions** → workflow **Build Debug APK** (jalan otomatis saat push).
3. Setelah hijau, unduh artifact **TabFiles-debug-apk** → `app-debug.apk`, lalu install di tablet.

## Cara pakai
- Beri izin "Akses semua file" saat diminta.
- Centang beberapa file/folder (atau tekan lama satu item), lalu tekan lama item terpilih dan seret ke aplikasi lain di layar terbelah.
- Folder otomatis diperluas menjadi semua file di dalamnya (maks. 500).

## Fitur tambahan
- **Ekstrak arsip**: pilih file arsip lalu tekan "Ekstrak arsip". Hasil masuk ke folder bernama sama dengan arsip. Mendukung zip, apk, jar, 7z, rar (RAR4), tar, tar.gz/tgz, tar.bz2/tbz2, gz, bz2. Arsip berpassword belum didukung.
- **Ubah nama**: pilih satu item lalu tekan "Ubah nama". Nama lengkap termasuk ekstensi (setelah titik) bisa diubah; ada konfirmasi jika ekstensi berubah.

## Tampilan
Logo adaptive icon, tampilan detail ala Explorer (kolom Nama/Tanggal/Jenis/Ukuran, klik judul kolom untuk mengurutkan), ikon berwarna per jenis file, sidebar lokasi dengan penanda lokasi aktif.
