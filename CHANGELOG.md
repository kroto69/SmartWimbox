# Changelog

Entri terbaru di atas. Format: tanggal · bagian · ringkas.

## 2026-12-15 · Revisi 15 Des (T1–T6)
- **Bahasa Inggris dan Indonesia.** Pilih "Ikuti sistem", Bahasa Indonesia, atau English di Router → Tampilan, atau ketuk ID/EN di layar Login. Berlaku langsung tanpa membuka ulang app. Laporan PDF/CSV, notifikasi, dan angka (1.482 vs 1,482) ikut berganti.
- **AI menjawab dalam bahasa pesanmu.** Tulis dalam bahasa Inggris, jawabannya bahasa Inggris; tulis dalam bahasa Indonesia, jawabannya bahasa Indonesia. Bisa dikunci ke satu bahasa di "Bahasa jawaban AI".
- **Data live lebih cepat.** Trafik interface dan PPP aktif kini dikirim router begitu berubah (router v7 dengan login EC-SRP5); router lama otomatis kembali membaca berkala.
- **AI lebih cepat menjawab.** Ringkasan router selalu siap di latar, jadi pertanyaan seperti "gimana kondisi router?" bisa dijawab tanpa membaca ulang. Pembacaan router dimulai selagi AI masih menulis, dan vonis tampil paling awal.
- **Mode Demo** (Router → Percakapan & AI): panel proses agent selalu terbuka, cocok untuk presentasi dan rekaman.
- **"Lihat proses" lebih lengkap:** waktu sampai Maksud dan kartu pertama, asal data tiap langkah (ringkasan/push/router/terminal), token, dan cache.

## 2026-12-14 · Agent cepat & interaktif
- Jawaban lebih cepat: pemeriksaan router berjalan bersamaan; ping yang lambat tidak lagi menahan jawaban, hasilnya muncul sendiri di kartu.
- "WA/Facebook error" kini dicek sungguhan: DNS router, blokir di firewall/address-list/layer7/DNS static, jangkauan (ping + HTTPS), dan koneksi.
- Interface down disebut namanya dan perannya (WAN/uplink vs port kosong), jadi vonis tidak lagi "tidak down" tanpa penjelasan.
- Jawaban interaktif: vonis dengan tombol, checklist yang bisa dibuka, "Ping ulang"/"Tes DNS lagi" memperbarui kartu yang sama, ketuk interface untuk grafik trafik live 60 detik, tab DNS/Blokir/Ping.
- Tidak ada lagi pesan terkirim dua kali; chip tidak lagi berisi pertanyaanmu sendiri; "Lihat proses" lebih jelas dan mudah diketuk; judul percakapan otomatis.

## 2026-12-14 · Agent inti · AI menjadi inti SmartWimbox
- Semua pertanyaan, chip, dan tombol kini dijawab AI yang membaca router dulu (status, interface, link down, ping, client, log, profil) sebelum menjawab.
- Panel proses: lihat maksud yang dipahami, langkah yang dibaca, dan tampilan yang disusun; setelah selesai menciut jadi satu baris "Lihat proses".
- "cek rka", "RAKA sukamaju", "budi aktif?" menemukan client walau salah ketik; "batasi dia 5M" tahu "dia" siapa.
- "cek traffik apakah down" memeriksa link dan trafik, bukan mencari client.
- Akun RADIUS tidak lagi ditandai merah "secret tidak ada".
- Galat AI lebih jelas: kunci salah, model salah, saldo habis, dan batas laju punya pesan berbeda; "Coba lagi (N dtk)", "Uji model", "Pengaturan Model AI". Jawaban dasar tanpa AI tampil dengan label.
- Lebih hemat: putaran membaca data memakai prompt pendek; satu permintaan AI sekaligus; ringkasan latar tidak bersamaan dengan chat. Opsi model cepat untuk putaran alat. Log permintaan AI di Router → Model AI.
- 👍/👎 dan "Bukan ini maksud saya": AI belajar dari pilihanmu, disimpan di HP saja.
- Layar Login tampil setiap app dibuka; router terakhir paling atas, satu ketukan masuk. Tambah router cukup "Tes & simpan".
- Privasi ketat: nama pelanggan diganti alias sebelum dikirim ke AI.

## 2026-12-14 · Bagian 9 · Laporan
- Laporan PDF halaman 2 kini memuat pola log dan daftar perubahan yang kamu lakukan ke router selama rentang itu.
- Nama file: SmartWimbox_<router>_<jenis>_<tanggal-jam>.pdf/csv.
- CSV voucher terbuka rapi di Excel (UTF-8 BOM); ekspor voucher meminta konfirmasi dulu.

## 2026-12-13 · Bagian 10 · Mode Script
- Minta konfigurasi apa saja di Tanya; AI mengusulkan script, app memeriksa tiap baris (risiko, terjemahan, galat, peringatan "bisa memutus akses"), kamu yang menyetujui.
- Perintah berbahaya (reset, reboot, /user remove, :execute, /import, /tool fetch, sandi tertulis, dll.) ditolak; tombol Terapkan mati.
- Terapkan (Aman): backup otomatis, nilai lama dicatat, jadwal pembatalan 90 dtk, berhenti di galat pertama, "Urungkan yang sudah jalan".
- Pustaka script di tab Router: draf, jalankan ulang lewat pratinjau, ekspor .rsc tanpa sandi.
- Akun router tanpa hak write hanya bisa membuat draf.

## 2026-12-13 · Bagian 7–8 · Pemeriksaan desain dan Pantau
- PDF voucher memakai token tema terang (tanpa warna literal); uji warna diperketat.
- Perbaikan: data lama (metrik/log 7 hari, sampel monitor 30 hari) kembali dipangkas saat app dibuka; sebelumnya ikut berhenti bersama pengumpulan latar.

## 2026-12-13 · Bagian 6 · Buat/ubah/hapus dengan Terapkan (Aman)
- PPPoE secret, simple queue, hotspot user dan voucher: dari chat ("buatkan pppoe nama … sandi … profile …") atau Router → Kelola.
- Pratinjau sebelum → sesudah, perintah yang dibangun app, dampak, pembatalan. Terapkan (Aman) memasang jadwal pembatalan di router; tekan OK untuk mempermanenkan, atau router membatalkan sendiri.
- Notifikasi hitung mundur dengan OK/Urungkan; jadwal yang tertinggal diperiksa saat login.
- Sandi di chat diganti {{PW1}} sebelum disimpan atau dikirim ke AI.
- Voucher hotspot diekspor ke CSV/PDF. Riwayat → filter "Perubahan".

## 2026-12-13 · Bagian 5 · Rekomendasi chip
- Chip di Tanya mengikuti kebiasaanmu (jenis pertanyaan, jam, router) + maks 2 saran sesuai keadaan (CPU/latensi tinggi).
- Tahan chip untuk menyembunyikan; "Hapus kebiasaan untuk saran" di Router → Percakapan & AI.

## 2026-12-13 · Bagian 4 · AI paham konteks
- Setiap pertanyaan ke AI membawa ringkasan router, keadaan terakhir, dan nama interface/profil/queue/hotspot yang nyata.
- Tombol "Jelaskan" di jawaban jalur cepat: data yang tampil (disaring, tanpa IP) dijelaskan AI.
- Pengaturan "Izinkan AI melihat nama client yang sedang dibahas" (bawaan mati).

## 2026-12-13 · Bagian 3 · Riwayat chat
- Pengaturan "Riwayat chat": Simpan + ringkas (bawaan), Hapus saat app ditutup, Jangan simpan (Riwayat disembunyikan).
- Tanya: Baru, Bersihkan (Urungkan 5 dtk), Riwayat dengan geser-hapus dan Hapus semua.
- Percakapan panjang diringkas otomatis untuk AI; penanda "Pesan sebelumnya diringkas untuk AI".

## 2026-12-13 · Bagian 2 · DataHub dan Monitoring aktif
- `DataHub`: satu poller per (router, sumber), berhenti 5 dtk setelah tak terlihat, saat app di latar, atau layar mati; backoff; hemat baterai 2×.
- Kartu Pantau membaca nilai hub (Query tidak menambah panggilan). Query di latar dijawab dari cache.
- CollectWorker (pengumpulan latar 30 menit) dimatikan.
- Monitoring: durasi 15 m/1 j/2 j/6 j/sampai dihentikan, pilih metrik, agregat per menit, peringatan dengan debounce, "pantau trafik 1 jam" dari chat.

## 2026-12-13 · Bagian 1 · Login = pilih router
- Layar Login sebagai layar pertama; masuk otomatis ke router terakhir (bisa dimatikan); progres TCP/login/info dengan galat per tahap.
- Label router Baca saja/Uji/Produksi, "Ingat sandi" (mati = sandi hanya di memori), favorit, hapus + Urungkan.
- Kunci app biometrik/PIN (opsional), Ganti router dari pill, Keluar dari router.

## 2026-12-13 · Bagian 0 · Batas waktu per tool
- `TimedToolProvider`: setiap tool OpenUI dibatasi waktu (baca 8 dtk, ping 20 dtk, gabungan 15 dtk); galat/timeout jadi data kartu + "Coba lagi".
- Hasil galat tidak disimpan di cache hasil tool.
- `TickGate` umum (lewati tick yang belum selesai) menggantikan `CycleGate`.
- Test: `TimeoutGateTest`.

## 2026-12-13 · Bagian D · Dokumentasi proyek
- Tambah AGENTS.md, CLAUDE.md, docs/STATUS.md, docs/ROADMAP.md, docs/ARCHITECTURE.md, docs/PROMPT-AGENT-MASTER.md.
- DECISIONS.md: indeks ADR (keputusan lama ADR-001..008b), keputusan baru mulai ADR-009.
- README.md ditulis ulang untuk manusia (apa, build, pasang, tautan).

## Sebelum 2026-12-13 (ringkas dari git log)
- 4d004a7 Pantau V4, grafik ping router, pencarian client, password secret on-demand.
- 397d5f1 Re-skin Desain V4.
- 9dff025 Pindah tab instan, jalur cepat tanpa LLM, streaming mulus.
- 34cf9fb / 344b61e Performa router: SW_PERF, jalur ping terminal, LaneLock.
- c18e90e Laporan PDF/CSV. faafb3b Perbaikan beku saat uji/simpan router.
- 4875506..e6de279 Kerangka app, data, aksi, UI, test.
