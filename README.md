# TABFile by NOOR IRFAN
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

## Drag ke tab & buka arsip
- **Drag ke tab**: pilih file/folder → tekan lama item terpilih → seret ke judul tab (atau ke lokasi di sidebar) → pilih "Salin ke sini" / "Pindahkan ke sini". Folder ikut utuh. Bekerja antar tab dalam aplikasi; drag ke aplikasi lain tetap bisa.
- **Buka arsip**: ketuk zip/rar/7z/tar/gz/bz2 untuk melihat isinya seperti folder. Isi diekstrak otomatis ke cache sementara (hanya-baca, dibersihkan setelah 24 jam). Salin/seret file keluar untuk mengambilnya. Tombol Ekstrak tetap ada untuk ekstrak permanen.

## Info penyimpanan
Panel kiri menampilkan kartu penyimpanan (terpakai / total / tersedia + bar warna: biru, kuning >75%, merah >90%) untuk penyimpanan internal dan kartu SD/USB (Android 11+). Ketuk kartu untuk membuka lokasinya. Diperbarui setiap berpindah folder.

## Cari, urutkan, zip, teks baru, kategori
- **Cari** (ikon kaca pembesar): cari nama file/folder di folder ini atau seluruh penyimpanan; hasil tampil sebagai daftar dengan folder asal.
- **Urutkan** (ikon sort): nama, tanggal, jenis, ukuran (naik/turun). Klik judul kolom juga tetap bisa.
- **Buat zip**: pilih item → Buat zip.
- **Teks baru**: membuat .txt lalu membuka editor mirip Notepad. File teks (txt, md, json, xml, dll.) dibuka di editor bawaan.
- **KATEGORI** di panel kiri: Dokumen, Gambar, Video, Audio, Arsip, APK — menampilkan semua file jenis itu dari penyimpanan internal.

## Indeks kategori, file tersembunyi, tentang
- **Indeks kategori (cache)**: semua kategori dibangun dari sekali pindai dan disimpan (memori + file cache), jadi membuka Dokumen/Gambar/dll. instan. Segar otomatis di latar belakang bila sudah >5 menit atau ada perubahan; tombol muat ulang memindai ulang. Kategori baru: **Terbaru** (7 hari terakhir) dan **Besar** (>100 MB).
- **File tersembunyi**: ikon mata di bar path untuk menampilkan/menyembunyikan file berawalan titik. Tombol **Sembunyikan/Munculkan** menambah/menghapus titik di depan nama item terpilih.
- **Tentang**: ketuk judul "TABFile" atau ikon info — TABFile by NOOR IRFAN.

## Kunci (PIN), HTML, ikon jenis file
- **Kunci**: pilih item → **Kunci** (pertama kali membuat PIN 4–8 angka). Item terkunci bertanda gembok; membuka, menyalin, memindah, membagikan, menghapus, mengganti nama, menyeret, dll. meminta PIN (sesi terbuka 5 menit). **Buka kunci** juga butuh PIN. Ikon gembok di bar atas: kunci sesi sekarang / ubah PIN. 5× salah → tunggu 30 detik. Catatan: ini kunci di dalam TABFile, file tidak dienkripsi.
- **HTML**: ketuk file .html/.htm → pilihan browser. Untuk mengedit: pilih file → **Edit teks**; di editor ada tombol **Browser** untuk pratinjau.
- **Ikon**: Word, Excel, PowerPoint, PDF, HTML, teks punya ikon sendiri; kolom Jenis menampilkan nama jenisnya.
