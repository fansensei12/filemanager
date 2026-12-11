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

## Tab, salin/potong/tempel, mode pilih
- Tombol **+** di bar tab membuka tab baru (sama dengan folder saat ini). Tekan lama lokasi di sidebar = buka di tab baru. Tombol x menutup tab.
- Pilih file → **Salin** / **Potong** → pindah ke folder tujuan (di tab lain) → **Tempel**. Nama bentrok otomatis diberi " (2)".
- Checkbox tersembunyi. Tekan lama sebuah item untuk masuk mode pilih; ketuk item lain untuk menambah/mengurangi. Tekan lama item yang sudah dipilih untuk menyeretnya ke aplikasi lain.

## Bagikan & tampilan HP
- **Bagikan**: pilih file/folder → tombol Bagikan → pilih aplikasi (WhatsApp, Gmail, dll.). Folder dibagikan sebagai semua file di dalamnya (maks. 500).
- **Panel kiri**: tombol menu (☰) di bar atas untuk tampil/sembunyi; geser garis pembatas untuk mengubah lebar. Pengaturan tersimpan.
- **Layar HP** (lebar < 600dp, termasuk split-screen sempit): panel kiri tersembunyi secara default, kolom tanggal/jenis diganti baris tanggal di bawah nama.

## Folder baru, hapus, instal APK
- **Folder baru**: membuat folder di lokasi tab aktif.
- **Hapus**: menghapus item terpilih (dengan konfirmasi, permanen).
- **APK**: ketuk file .apk untuk memasangnya. Saat pertama kali, izinkan "Pasang aplikasi tidak dikenal" untuk TabFiles di pengaturan. (File APK juga masih bisa diekstrak lewat tombol Ekstrak.)
