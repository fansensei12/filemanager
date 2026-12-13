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

## Tampilan Gambar & Video
- Tombol **tampilan** (ikon kotak) di bar path: Daftar, Kotak kecil, Kotak sedang, Kotak besar. Berisi thumbnail asli foto dan video (video ada ikon play).
- Kategori **Gambar** dan **Video** otomatis tampil sebagai kotak sedang; pilihan untuk kategori itu dan untuk folder biasa disimpan terpisah.
- Mode Daftar juga menampilkan thumbnail kecil untuk foto/video. Pemilihan, seret, bagikan, kunci tetap bekerja di semua mode.

## Penampil foto & pemutar video bawaan
- Ketuk foto/video → dibuka di penampil bawaan. Geser kiri/kanan untuk foto/video berikutnya di daftar yang sama (hasil pencarian & kategori juga), cubit untuk zoom, ketuk dua kali untuk zoom cepat, ketuk sekali untuk menyembunyikan bilah.
- Foto: JPG, PNG, GIF/WebP animasi, BMP, HEIC/HEIF, AVIF (Android 12+), ICO, SVG. Format yang tidak didukung perangkat (mis. TIFF) menampilkan pesan + tombol "buka dengan aplikasi lain".
- Video (ExoPlayer): MP4, MKV, WebM, MOV, 3GP, FLV, MPEG-TS/PS, Ogg. Kemampuan akhir bergantung codec perangkat; AVI/WMV mungkin tidak didukung → tombol buka dengan aplikasi lain.
- Bilah atas: tutup, bagikan, buka dengan aplikasi lain.

## Berbagi file lewat Wi-Fi / hotspot
- Ikon Wi-Fi di bar atas → pilih folder (folder ini / seluruh penyimpanan), kata sandi, dan apakah boleh unggah/hapus → **Mulai**. Alamat seperti `http://192.168.1.5:8080` muncul; buka di browser perangkat lain pada Wi-Fi/hotspot yang sama.
- Halaman web: jelajah folder, unduh file (mendukung streaming video/lanjut unduh), unduh folder sebagai ZIP, dan (jika diizinkan) unggah banyak file dengan seret-lepas, folder baru, hapus.
- Berjalan di latar belakang lewat notifikasi (ada tombol Hentikan). Item terkunci PIN dan file tersembunyi tidak ikut tampil. Koneksi HTTP biasa (tidak terenkripsi).

## Tampilan berbagi & halaman web desktop
- **Alamat IP**: hanya antarmuka jaringan lokal yang ditampilkan (Wi-Fi/Hotspot, Ethernet, USB/Bluetooth tethering, Wi-Fi Direct), lengkap dengan labelnya. Alamat data seluler (rmnet/ccmni) dan VPN disembunyikan. Rentang 192.168.x.x, 10.x.x.x, dan 172.16–31.x.x semuanya normal; angka tergantung router/hotspot.
- **Dialog di aplikasi**: kartu jaringan terdeteksi, pilihan folder, kata sandi + tombol Acak, saklar izin unggah; saat aktif ada alamat besar dengan tombol Salin/Bagikan, ringkasan pengaturan, dan statistik langsung (perangkat aktif, terkirim, diterima).
- **Halaman web (PC/laptop)**: tata letak lebar, tampilan Daftar/Kotak dengan thumbnail foto & video, cari, urutkan (ingat pilihan), seret-lepas unggah. Klik foto/video/audio membuka penampil layar penuh: panah kiri/kanan atau geser untuk berpindah, Esc untuk menutup, klik foto untuk zoom, video bisa di-seek. HEIC/TIFF/DNG dikonversi ke JPEG otomatis agar bisa dibuka di browser.
