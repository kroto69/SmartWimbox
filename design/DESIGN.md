# DESIGN.md — Cara agent memakai desain SmartWimbox

Dibaca bersama `PRD.md` (§8, §11, §24). Jika ada konflik soal **tampilan**, file ini menang. Soal perilaku dan data, PRD menang.

## 0. Isi folder

```
design/
  DESIGN.md                     file ini
  reference/design-v4.html      SUMBER KEBENARAN visual sejak V4: token, ikon, 4 tab (lihat §9). Menang atas file referensi lain.
  reference/design-system.html  katalog komponen v3 (struktur komponen masih berlaku; warna dan bentuk ikut V4)
  reference/app-flow-mockup.html alur 4 tab (Pantau, Tanya, Riwayat, Router) + ConfirmSheet. Hanya untuk alur dan tata letak layar. Gaya LAMA (biru), jangan ditiru.
  reference/router-ai-form.html  tab Router: multi-router, form tambah router, form model AI (BYOK). Gaya v2, buka di browser dan coba semua tombol.
  kotlin/SwTheme.kt             token warna, font, bentuk, enum Status (sudah jadi)
  kotlin/SwPrimitives.kt        Tape, Led, SegmentMeter, Module (sudah jadi)
  kotlin/Answer.kt              komponen root + cara membuat OpenUILibrary
  kotlin/TrafficTable.kt        contoh satu komponen @OpenUIComponent lengkap (pola yang ditiru)
```

Kode Kotlin di folder ini adalah **titik awal**, belum pernah dikompilasi. Impor dan aturan sudah dicocokkan dengan README kotlin-lang 1.3.0 (PRD §26.6). Pindahkan ke modul app dan build; tangkap galat KSP pertama dulu.

## 1. Cara membaca HTML referensi

HTML adalah **gambar yang bisa diperiksa**, bukan kode untuk disalin. Compose tidak memakai CSS.

1. Buka `reference/design-system.html` di browser (atau screenshot dengan Playwright pada lebar 390px). Lihat dulu hasilnya, jangan hanya membaca sumbernya.
2. Cari komponen yang akan dibuat di bagian "Katalog". Setiap komponen punya satu blok HTML; class CSS-nya dipetakan ke primitif di tabel §3.
3. Nilai angka (warna, padding, radius, ukuran font) diambil dari CSS blok itu dan dari `SwTheme.kt`. Jika `SwTheme.kt` dan HTML berbeda, **HTML benar**, perbaiki `SwTheme.kt`.
4. Setelah komponen jadi, ambil screenshot `@Preview` atau emulator dan bandingkan dengan blok HTML tadi (lihat §6).

## 2. Aturan gaya (tidak boleh dilanggar)

1. **Model hanya memilih komponen dan mengisi data.** Props komponen tidak boleh berisi warna, ukuran, font, ikon bebas, atau emoji. Satu-satunya props visual adalah `status` bertipe **enum Kotlin `Status`** (`normal|ok|warn|crit|off`). OpenUI menjadikannya union string di spec, jadi nilai di luar itu ditolak parser.
2. Warna hanya dari `Sw.c.*`. Dilarang `Color(0xFF…)`, `Color.White/Black` atau `parseColor` di luar `SwTheme.kt` (dicek `ContrastTest.noHardcodedColorsOutsideTheme`).
3. **Warna status hanya lewat LED/teks yang disertai kata atau angka** (ok hijau, warn kuning, crit merah). Kondisi normal berwarna tinta dan baris normal tidak diberi LED.
4. **Pastel hanya untuk kotak ikon kategori dan pill**, tidak pernah berarti status: client = biru, trafik = peach, CPU = mint, uptime/ping = pink.
5. **Pink (aksen) hanya sebagai isi** (titik LED di ikon dan logo, titik asisten, pill). Tidak pernah sebagai warna teks; teks di atas pink memakai `accentInk`.
6. Tanpa gradien dan ilustrasi. Bayangan hanya satu tingkat tipis di kartu (`cardShadow`, 6 % tinta, hilang di tema gelap).
7. Angka besar dan judul: Archivo lebar (wdth 118, ExtraBold untuk angka). IP, waktu, perintah, sumber data: JetBrains Mono.
8. Setiap modul menampilkan **sumber data** di kanan header, misalnya `/ppp active · 3s`.
9. Terang dan gelap wajib jalan. Tes keduanya. Gelap tidak memakai putih atau hitam murni.
10. Target sentuh ≥ 48dp. Teks tidak boleh terpotong di lebar 360dp dan font scale 1.3.
11. Saat data belum lengkap: tampilkan kerangka (`rule2`) atau `SwLoader`, bukan spinner bawaan.

## 3. Katalog: HTML → komponen Compose

Nama komponen harus **persis sama** dengan yang tertulis di `prompts/soul.md` dan hasil `openuiExportSpec`. Root jawaban adalah komponen `Answer` (`kotlin/Answer.kt`).

| Komponen | Primitif yang dipakai | Props (semua data, tanpa gaya) | Dibangun dari |
|---|---|---|---|
| `VerdictHero` | Led, Text besar | `verdict: String`, `status`, `facts: List<Fact{label,value}>`, `actions: List<String>` | Baris vonis di atas jawaban: LED + kalimat satu baris + 2–3 fakta |
| `BriefCard` | Module, Led | `since: String`, `events: List<BriefEvent{time,status,text,action?}>` | Catatan serah terima shift: jam mono, LED, kejadian, tombol tindak lanjut |
| `StatGrid` | Module | `title`, `items: List<Stat{label,value,unit?,status}>` 2–6 | Strip 3 kolom, garis tipis pemisah |
| `TrafficTable` | Module, Led, SegmentMeter | lihat `kotlin/TrafficTable.kt` | Nomor mono, LED, nama, meter 10 segmen, angka |
| `DiagnosisChecklist` | Module, Led | `title`, `checks: List<Check{label,status,detail?,fixAction?}>`, `summary` | Daftar cek berurutan, tombol perbaikan per baris |
| `LatencyCard` | Module, Led | `target`, `rttMs`, `lossPct`, `status`, `points: List<Int>` | Angka besar + sparkline langkah |
| `LogInsight` | Module, Tape | `title`, `groups: List<LogGroup{template,count,status,example}>`, `summary` | Log dikelompokkan per pola, bukan daftar mentah |
| `MonitorCard` | Module, SegmentMeter | `runId`, `title`, `progressPct`, `remainingText`, `metrics` | Monitoring berjalan + tombol Hentikan |
| `ActionProposal` | Module, Tape | `proposalId`, `title`, `target`, `before`, `after`, `commandPreview`, `impact`, `reversible` | Sebelum/sesudah + perintah mono. **Tidak pernah mengeksekusi sendiri**, hanya memicu ConfirmSheet native |
| `ActionResult` | Module, Led | `actionId`, `ok`, `message`, `undoAvailable` | Hasil aksi |
| `DashboardPreview` | Module | `dashboardId`, `title`, `widgets: List<WidgetSpec>` | Pratinjau dashboard hasil AI + tombol Simpan |
| `TrendChart` | Module | `title`, `unit`, `points: List<Point{t,v}>`, `threshold?` | Grafik langkah/sparkline satu warna ink, ambang pakai garis putus warn |
| `Notice` | Led, Text | `level: info|warn|crit`, `text` | Satu-dua kalimat |
| `ChoiceChips` | Text | `options: List<String>` | Chip bergaya perintah, awalan `/` berwarna aksen. Ketuk = `ContinueConversation` |

Komponen **bukan** `@OpenUIComponent` (layar native biasa): tab bar, router switcher, ConfirmSheet, layar Router, Onboarding.

Urutan pembuatan yang disarankan: `SwTheme` → primitif → `TrafficTable` → `VerdictHero` → `StatGrid` → `DiagnosisChecklist` → sisanya.

## 4. Mengapa komponen tidak boleh punya props gaya

BYOK berarti model bisa Claude, GPT, Gemini, atau model lokal. Jika model boleh mengisi warna atau ikon, tampilan berbeda per model dan sering jelek. Dengan hanya `status`, semua model menghasilkan tampilan sama, dan jika model salah mengisi status, parser menolak nilai itu dan prop memakai default `normal`.

## 5. Contoh pola satu komponen

Lihat `kotlin/TrafficTable.kt`. Pola wajib:
- KDoc 1–2 kalimat: **apa** dan **kapan dipakai** (model membaca ini).
- Default props berupa konstanta. Parameter posisional: yang terpenting di depan, ≤ 6 parameter.
- Props data (`rows`, `facts`) berbentuk data class yang **sama persis** dengan output tool lokal (PRD §26.2).
- `status: Status` (enum), bukan String.
- Hanya memakai `Module`, `Led`, `SegmentMeter`, `Tape`, `Text`, `Row`, `Column`.
- `@Preview` terang dan gelap, data dummy hanya di preview.

## 6. Cek hasil (wajib sebelum komponen dianggap selesai)

Untuk setiap komponen:
1. Preview terang dan gelap tanpa error.
2. Screenshot pada 360dp dan 411dp, font scale 1.0 dan 1.3. Tidak ada teks terpotong atau tumpang tindih.
3. Bandingkan berdampingan dengan blok HTML pada `design-system.html`. Periksa: urutan elemen, jarak, tebal garis, huruf besar pada tape, warna LED per status.
4. Panggil dengan `status` bernilai sembarang (`"merah"`, `""`) dan data kosong: tidak crash.
5. Preview memakai `XComponent.preview(...)` (helper generated). Uji juga `OpenUIView(source = "root = Answer([...])", ...)` dengan source tertulis tangan. [VERIFIKASI] `OpenUIView` di `@Preview`; bila gagal, uji di emulator.

## 7. Jika ada keraguan

Jangan menambah gaya baru. Pakai primitif yang ada. Jika desain butuh sesuatu yang tidak ada di HTML, catat di `design/OPEN_QUESTIONS.md` dan lanjut dengan padanan terdekat.

## 8. Layar Router dan Model AI

Referensi: `reference/router-ai-form.html` (gaya v2). Perilaku lengkap ada di PRD §25. Bagian visual yang harus ditiru:
- Daftar router = satu `Module`; baris memakai `Led`, nama, tape grup, mono `host:port · versi · mode`, latensi di kanan. Router aktif: tape aksen "AKTIF" + garis aksen kiri 3dp.
- Form berada di bottom sheet (HP) dengan header, isi yang bisa di-scroll, dan footer tombol tetap. Field: label mono huruf besar 10,5sp di atas, input tinggi 48dp, radius 8dp, fokus = garis aksen + cincin `accentBg`, galat = garis `crit` + teks `crit` di bawah.
- Uji koneksi dan Uji model = daftar langkah dengan `Led` (idle abu, berjalan kuning berkedip, ok hijau, gagal merah) dan waktu mono di kanan.
- Hasil: kotak `okBg` atau `critBg` dengan judul tebal dan satu-dua kalimat tindakan.
- Toggle bentuk kotak (bukan bulat). Chip bergaya perintah memakai awalan `/` berwarna aksen.

## 9. Desain V4 (berlaku sejak re-skin V4)

Sumber: `reference/design-v4.html`. Buka di browser lebar 412px dan klik keempat tab.

### 9.1 Token (implementasi di `app/.../ui/theme/SwTheme.kt`)

| token | terang | gelap | dipakai untuk |
|---|---|---|---|
| paper | #EFECE6 | #121214 | latar layar, kotak fakta di dalam kartu |
| card | #FFFFFF | #1C1C20 | kartu (Module) |
| ink / ink2 / ink3 | #18181B / #3F3F46 / #52525B | #F4F2EE / #C9C6BF / #9A978F | teks utama / sekunder / label |
| rule / rule2 | #D6D1C7 / #E9E5DD | #34343A / #26262B | garis kartu / pemisah baris, kerangka |
| ledOff | #D4D0C8 | #3A3A40 | LED mati, segmen meter kosong |
| accent | #F694C1 | #F694C1 | isi saja (LED ikon, logo, titik asisten) |
| tapeBg / tapeInk | #18181B / #EFECE6 | #2A2A30 / #F4F2EE | tape judul modul, gelembung pengguna, toast |
| pastel blue/peach/mint/pink | #A3B4FA / #FBC687 / #7CD7B3 / #F694C1 | sama | kotak ikon kategori dan pill, teks di atasnya #18181B |
| ok / okFill | #0A7455 / #12A37A | #5DCB8A / #3FB672 | teks / LED dan meter |
| warn / warnFill | #7A5B00 / #E0A800 | #F2B847 / #EFA514 | |
| crit / critFill | #B3202A / #E5383B | #FF7A62 / #E8543A | |

Semua pasangan teks lolos WCAG AA ≥ 4,5 (laporan: `app/build/reports/contrast.md`, dibuat `ContrastTest`). Terendah: ok/okBg terang 4,82.

Tombol utama dan chip terpilih memakai **tinta penuh** (`ink` + teks `paper`): gelap di tema terang, terang di tema gelap, supaya tetap paling menonjol di kedua tema.

### 9.2 Bentuk dan huruf

- Radius: kartu 14dp, kotak dalam dan tombol 10dp, chip/tape/pill/kotak ikon 4dp, LED dan segmen meter 2dp, gelembung 14dp dengan sudut kanan-bawah 4dp.
- Huruf: vonis 22sp lebar 800; nama router/brand 16sp; angka besar 21sp; angka tengah 17sp; isi 13,5sp; kecil 12sp; tape/label mono 11,5sp huruf besar dengan spasi 0,05em; label nav Archivo 12sp tebal.
- LED: kotak 10dp (14dp di vonis) dengan cincin 1dp tinta 35 %.

### 9.3 Ikon (`ui/components/SwIcons.kt`)

Garis 1,75 di viewBox 24, ujung bulat, satu kotak kecil berisi pink sebagai "LED". Ukuran 20dp di dalam kotak 28dp radius 4 (`IconBox`), 24dp di nav, 12–14dp di tape. 24 ikon diambil persis dari path di `design-v4.html` (pantau, tanya, riwayat, router, clients, client, traffic, cpu, gauge, pin, search, send, report, latency, wan, uptime, download, table, share, log, plug, alert, key, chevron). 9 tambahan digambar dengan gaya yang sama untuk kebutuhan app: plus, close, copy, refresh, check, stop, mic, chevronRight, settings. Logo: kotak tinta, tiga batang terang, LED pink.

### 9.4 Tata letak per tab

- **Header**: logo + "SmartWimbox", lalu pill router (LED status + nama + chevron) yang membuka lembar pilih router. Mode baca saja menampilkan tape "Baca".
- **Pantau** (Prompt B/C): tanpa kartu vonis dan tanpa daftar pemakaian teratas. Urutan: `SystemCard` (2×2 kotak paper: kotak ikon pastel, angka besar, sub-baris, meter hanya bila persen diketahui, LED hanya waspada/kritis; baris mono board · versi · IP + salin) → `NetworkCard` (3 sel: Client, WAN ↓, Ping) → `TrafficLiveCard` (pita "Trafik" + nama interface + tipe + pill Live; chip 4 teratas + Lainnya; Unduh/Unggah + Puncak; grafik area 60 dtk Canvas `drawWithCache`, sumbu ringkas 1G/500M; toggle Semua/Unduh/Unggah; tombol "Tanya AI soal ini") → `PingChartCard` (grafik multi-garis 10 menit: warna seri `SwColors.series` DAN gaya garis solid/putus/titik/titik-putus, label di ujung garis tanpa bertumpuk, celah saat tanpa balasan; baris per target: LED, contoh gaya garis, nama + IP mono, ms terakhir, rata-rata, loss, pill Cepat/Stabil/Lambat/Putus/DNS gagal; tombol Atur) → Brief.
- **Tanya**: gelembung pengguna tinta di kanan; header asisten "● SmartWimbox · jam [· langsung dari router]"; kartu jawaban; baris aksi tabel sama lebar (Detail, Batasi, Sematkan; Diagnosa/Putus di baris berikutnya); chip lanjutan dengan ikon; kolom tanya menempel di atas nav. Batasi/Putus selalu lewat `plan_action` + ConfirmSheet.
- **Riwayat**: chip Semua/Laporan/Pola log; kartu laporan monitoring dengan segmented 2J/24J/7H, 4 kotak metrik berpastel (meter hanya bila persen diketahui), tombol PDF/CSV/Bagikan; kartu pola log yang bisa dibuka (150 ms).
- **Router**: kartu info (kotak ikon, nama · board, versi · host, 3 kotak CPU/Uptime/Suhu), daftar interface, kontrol cepat (Ping, Uji, Ganti), lalu daftar router dan model AI.
- **Nav bawah**: 4 tab, ikon 24dp, garis tinta 3dp di atas tab aktif, ikon tab tidak aktif `ink3`.

### 9.5 PDF laporan

PDF selalu tema terang dengan token V4: pita tape tinta + LED pink, LED status selalu disertai kata, angka dan waktu mono.

## 10. Layar & lembar baru (Bagian 1–6, 2026-12-13)

Semua memakai token V4 (`Sw.c`) dan komponen yang ada; tidak ada warna atau bentuk baru.

- **Login** (`LoginScreen`): logo + daftar router (`RouterLoginList`): LED status, nama, Tape label
  Baca saja/Uji/Produksi (Produksi = warn), MD5/EC-SRP5, latensi terakhir. Ketuk = masuk; tahan = menu.
  Progres 3 langkah inline (`StepRows`), galat dalam `ResultBox` + Coba lagi. Kunci app = `LockScreen`.
- **Tanya**: header Baru · Bersihkan · Riwayat (tombol kecil); penanda mono ink3 "Pesan sebelumnya diringkas untuk
  AI"; jawaban jalur cepat punya "Jelaskan" + "Tanya AI lebih lanjut"; chip saran bisa ditahan (sembunyikan).
- **Router**: modul Kelola (PPPoE secret / Simple queue / Hotspot user + "+ Tambah", "Buat voucher hotspot"),
  Masuk & keamanan, Percakapan & AI (mode riwayat, izin nama client, hapus kebiasaan).
- **CrudSheet**: Tape router + label; formulir (`SwField`, `SelectChip` dari data nyata), pratinjau (`KvRow`
  sebelum → sesudah, nilai berubah warna `ok`, `CodeBlock` perintah + pembatalan, Tape "TANPA JARING PENGAMAN"
  warn), hitung mundur `SwType.hero` (crit ≤ 10 dtk), tombol "Urungkan sekarang" + "OK, permanenkan" (Primary).
- **Riwayat**: filter Semua/Laporan/Pola log/**Perubahan**; aksi CRUD yang menunggu OK menampilkan "Buka".
- **Formulir OpenUI** (`PppoeForm`, `QueueForm`, `HotspotBatchForm`): `Module` "Formulir" berisi `KvRow` nilai yang
  disebut pengguna (sandi selalu ••••) + tombol "Buka formulir"; tidak ada tombol tulis di kartu.
- PDF voucher dan laporan selalu tema terang dari `SwLight` (tidak ada int warna literal; dicek `ContrastTest`).
