# Keputusan & hasil [VERIFIKASI]

Status: **T** = terverifikasi di sini, **B** = belum (butuh router/HP nyata), **D** = keputusan desain.

## Indeks ADR

Keputusan lama (bagian D-* di bawah) diberi nomor supaya keputusan baru bisa merujuk. Nomor baru dilanjutkan dari ADR-009 dan ditulis di **akhir** file.

| ADR | Judul | Bagian |
|---|---|---|
| ADR-001 | Lingkungan, OpenUI, penyimpangan dari PRD, field Wimb0x yang tidak ditebak | bagian awal file |
| ADR-002 | Perbaikan app beku saat uji/simpan router | D-HANG |
| ADR-003 | Laporan PDF/CSV dari data lokal | D-REPORT |
| ADR-004 | Lag akses router: sesi terminal terpisah, LaneLock | D-ROUTERPERF |
| ADR-005 | Pindah tab instan, streaming, prompt caching | D-INSTANT |
| ADR-006 | Re-skin Desain V4 | D-V4 |
| ADR-007 | Tata letak Pantau V4 | D-PANTAU |
| ADR-008 | Ping multi-target dari router lewat terminal | D-PING |
| ADR-008b | Pencarian client substring + password on-demand | D-SEARCH |
| ADR-009 … | Keputusan Bagian 0–10 (PROMPT-AGENT-MASTER) | akhir file |
| ADR-018 … 021 | Agent inti (REVISI BESAR 2026-12-14) | akhir file |
| ADR-022 | Agent cepat, konsisten, interaktif | akhir file |
| ADR-023 … 026 | Revisi 15 Des: RouterGateway/snapshot (T1), agent (T2–T3), kecepatan/diagnostik (T4–T5), dua bahasa (T6) | akhir file |

Pemetaan nomor dari prompt REVISI BESAR (nomor di prompt sudah terpakai di repo ini):
"ADR-15 agent menggantikan jalur cepat; ADR-07 diganti" = **ADR-018** (menggantikan bagian jalur cepat ADR-013/ADR-014) ·
"ADR-16 agent loop + panel proses" = **ADR-019** · "perbarui ADR-11 privasi" = **ADR-020** (memperbarui privasi di ADR-013) ·
audit galat/429/log = **ADR-021**.

Pemetaan revisi 15 Des (T1–T6): fondasi RouterGateway 3 jalur + snapshot = **ADR-023** · agent T2 (snapshot di
konteks, tool mulai saat mengalir, 3 putaran) = **ADR-024** · T3 few-shot interaktif tercatat di ADR-024/CHANGELOG ·
T4–T5 kecepatan, Mode Demo, diagnostik = **ADR-025** · T6 dua bahasa = **ADR-026** · privasi diperbarui di **ADR-020**.

## Lingkungan yang dipakai
- Gradle 9.8.2, AGP 9.5.3 (Kotlin bawaan AGP), Kotlin/Compose compiler 2.4.21, KSP 2.3.14, OpenUI Kotlin 1.3.0, compileSdk/targetSdk 37, minSdk 26, Compose BOM 2026.09.00, JDK 17.
- Uji di emulator Android 36.1 (x86_64, swiftshader). **Tidak ada router MikroTik dan tidak ada HP fisik** selama pengerjaan.

## OpenUI (PRD §26)
| # | Hal | Status | Hasil |
|---|---|---|---|
| 1 | KSP menghasilkan `AppOpenUI`, `openuiExportSpec` jalan | T | 19 komponen, 15 tool → `app/build/openui/openui-spec.json` |
| 2 | `gen-prompt.mjs` dengan `@openuidev/lang-core` 1.3.0 | T | Prompt 37,9 KB. Tiga kalimat lang-core yang menyuruh model mengarang data / memanggil tool sendiri **diganti** (skrip gagal bila kalimat itu tidak ditemukan; tes `PromptAssetTest` memastikan tidak ada "mock data") |
| 3 | `editMode` lang-core | D | `editMode=true` menyuruh model hanya mengirim patch, salah untuk jawaban baru. Dibuat **dua** prompt: `openui-system-prompt.txt` (jawaban penuh) dan `-edit.txt` (ubah dashboard, digabung `mergeStatements`) |
| 4 | Parser resmi untuk validasi tanpa render | T | `Library.fromJson(AppLibrary.specJson).parse()` (API `@OpenUIInternalApi`). Dipakai Uji model langkah 4 dan `LocalScreensTest` |
| 5 | Semua layar lokal + contoh prompt lolos parser | T | `LocalScreensTest` (16 template + 7 contoh) |
| 6 | `OpenUIView` di `@Preview` | B | Tidak dicek; komponen dicek lewat emulator |
| 7 | Render jawaban LLM sungguhan | B | Belum ada API key di lingkungan ini. Klien OpenAI-kompatibel & Anthropic dites dengan MockWebServer (SSE, header, 401/404/429) |

## Penyimpangan dari teks PRD/DESIGN (disengaja)
- `LatencyCard(title, rows, source)` berisi banyak target, bukan satu `target/rttMs` (DESIGN §3): dashboard NOC butuh beberapa ping dalam satu kartu.
- `Notice(text, status)` memakai enum `Status`, bukan `level: info|warn|crit`: DESIGN §2 hanya mengizinkan `status` sebagai props visual.
- `ActionProposal(plan, onApply)` menerima seluruh objek hasil `plan_action` (bukan 8 props terpisah): model cukup meneruskan `p`, tidak bisa mengarang isi sebelum/sesudah.
- `DashboardPreview(title, children)` membungkus komponen anak, bukan `widgets: List<WidgetSpec>` (PRD §26.5: dashboard = source OpenUI Lang).
- **Batalkan** (toast/riwayat) membuka ConfirmSheet berisi usulan pembalikan, bukan langsung menulis: menjaga aturan "ConfirmSheet satu-satunya jalur eksekusi". Pembalikan otomatis batas berdurasi (WorkManager / saat tersambung lagi) berjalan tanpa sheet karena aksi asalnya sudah dikonfirmasi user beserta durasinya.
- Mode "OpenUI gratis" (PRD §25.2 butir 5) **tidak dibuat**: butuh backend. Tanpa model, pertanyaan umum dijawab lewat layar lokal (`LocalScreens.match`).
- S7 (ubah tampilan lewat chat), fleet overview, catatan router, ringkasan thread: ditunda sesuai §24.7.
- `network_security_config` mengizinkan cleartext di level OS; kebijakan "http hanya ke host privat" ditegakkan di app (`EndpointPolicy.validate` + interceptor OkHttp yang juga menolak host selain endpoint yang diisi user).
- Monitor memakai sesi WinBox **sendiri** (bukan `SessionPool`) supaya pindah router tidak mengganggu monitor (§25.1).

## Wimb0x: field yang tidak ditebak (§0.6)
- `SystemInfo.totalMemKb`, HDD: UNMAPPED → tidak ditampilkan; StatGrid hanya "Mem bebas".
- `PppActive.bytesA/B`: arah belum terverifikasi → tidak dipakai. Trafik client dari `PppSession.txBytes` (= download client) / `rxBytes` lewat `RateCalculator`.
- Nama topik log: hanya kode angka → filter topik memakai kata kunci isi pesan.
- `NetwatchRow.status`: mapping kode belum diketahui → `HostStatusList` menampilkan "kode N · status belum dipetakan" dengan LED off.
- `SystemHealthSensor`: suhu dipakai apa adanya (°C); tegangan tidak ditampilkan (skala belum pasti).
- Handler [77] = Ping Speed, bukan ping → latensi diambil dari terminal `/ping`.

## Perlu diverifikasi di router nyata (B)
| Hal | Di kode |
|---|---|
| Format keluaran `/ping` lewat `terminalExec` (contoh di `PingParserTest` dari dokumentasi RouterOS) | `PingParser` |
| Queue `sw-<nama>` berpengaruh walau ada queue dinamis PPP; app memindah queue ke urutan 0 lewat terminal | `Limits.MOVE_QUEUE_TO_TOP` |
| `removeRow(PPP_ACTIVE, rowId)` memutus sesi; fallback `/ppp active remove` lewat terminal | `ActionExecutor.run` |
| `setPppSecretResult(disabled)` lalu baca ulang | `ActionExecutor.run` |
| Login v6 (MD5 fallback 3 dtk) dan v7 (EC-SRP5) | `SessionPool`, form router |
| MNDP di Wi-Fi nyata (emulator tidak menerima broadcast LAN) | `RouterFormSheet.scan` |
| Monitor bertahan saat app ditutup / OEM agresif | `MonitorService` |
| Preset URL penyedia (Anthropic, OpenAI, Gemini, OpenRouter, Groq) | `Providers` |
| API key tidak bocor ke host lain (uji dengan proxy) | `EndpointPolicy.guard` |

## D-HANG: app beku saat menambah/menguji/menyimpan router (perbaikan 2026-12-12)

**Gejala.** Setelah Uji koneksi atau Simpan di form router, layar beku dan tidak bisa diketuk.

**Penyebab sebenarnya** (dari membaca kode; tidak bisa direproduksi persis tanpa router nyata, lihat batas di bawah):
1. **Handler tool OpenUI berjalan di main thread.** `OpenUIView` memanggil `OpenUIToolProvider.call` dari scope komposisi (Main). Baca router sudah pindah ke IO di dalam `SessionPool.use`, tapi sisanya tetap di main: Room, olah log (SHA-1, LogAnalyzer), dan terutama butir 2. Setelah Simpan, router jadi aktif dan dasbor Pantau langsung menjalankan `router_overview`, `recent_logs` dan lain-lain di main thread.
2. **SecretFilter mendekripsi semua rahasia lewat Keystore untuk SETIAP teks.** `SecretFilter.text()` memanggil `CredentialStore.allSecrets()`, yang setiap kali memuat AndroidKeyStore dan mendekripsi semua entri (IPC ke keystore2). Untuk 100 baris log dengan 2 rahasia itu 200+ panggilan Keystore, di main thread lewat butir 1. Inilah sumber beku terbesar setelah router disimpan.
3. **Simpan menunggu Mutex pool.** `SessionPool.close()` mengambil Mutex router. Bila `warm()` (batas 25 dtk) atau tool sedang menyambung ke router yang lambat atau tak terjangkau, Simpan menunggu sampai itu habis waktunya. Tombol tidak berubah selama itu, jadi app terasa beku dan pengguna mengetuk berkali-kali.
4. **Batas waktu tidak benar-benar memutus.** `withTimeout` di form tidak menghentikan socket Java yang sedang memblokir. Tahap connect di `SessionPool` sama sekali tidak dibatasi watchdog. Login ke router yang menerima TCP tapi diam bisa memakan 3 dtk (EC-SRP5), lalu 5 dtk (sambung ulang), lalu 10 dtk (MD5).
5. Kecil: `credStore.routerPassword()` (Uji koneksi), `apiKey()` (form model, baris API key di tab Router) dan `setRouterPassword(null)` (hapus router) dipanggil di main thread.

Tidak ada kebuntuan urutan-terbalik: form uji tidak pernah memakai Mutex pool, dan `onConnected` meluncurkan coroutine terpisah. Butir 3 adalah *menunggu*, bukan deadlock. Tetap diperbaiki supaya Simpan tidak bergantung pada Mutex.

**Perbaikan.**
- `IoToolProvider` membungkus `RouterTools.provider`: setiap panggilan tool OpenUI berjalan di `Dispatchers.IO`.
- `blockingCall(phase, timeout, abort)`: setiap panggilan Wimb0x berjalan di IO. Bila waktu habis atau coroutine dibatalkan, socket ditutup paksa (berulang, karena login bisa menyambung ulang sendiri) dan galat `RouterError(Timeout, phase)` dikembalikan dengan teks tindakan per tahap.
- Batas waktu per tahap (`Timeouts`): TCP 5 dtk, login 10 dtk, baca info 8 dtk.
- `RouterProbe`: Uji koneksi 3 langkah memakai satu sesi tanpa Mutex pool. Satu job per form; tombol berubah jadi "Batalkan uji"; job dibatalkan dan socket ditutup saat sheet ditutup (`DisposableEffect`).
- `SessionPool.close()` menutup socket langsung tanpa menunggu Mutex. Simpan menjalankan `close` di latar dan menampilkan status memuat.
- `CredentialStore`: kunci Keystore dan daftar rahasia di-cache (dibuang saat `put`), lalu dihangatkan di IO saat app mulai.
- Debug: `StrictMode` detectAll + penaltyLog. `MainThreadGuard` mencatat akses Keystore dari main thread (di test: gagal).
- Socket winbox diberi `TrafficStats` tag (StrictMode `UntaggedSocketViolation` hilang).

**Bukti.**
- Unit test `ThreadingTest` (8 test):
  - login ke server yang diam berhenti di batas waktunya;
  - batal menutup socket;
  - host tak terjangkau gagal dalam batas TCP;
  - `pool.close` < 500 ms walau Mutex dipegang;
  - handler tool tidak jalan di main thread;
  - `RouterTools.provider` adalah `IoToolProvider`;
  - Keystore di main thread gagal;
  - tidak ada DAO sinkron dan tidak ada `allowMainThreadQueries`.
- Emulator, rekaman di `docs/evidence/hang-fix-logcat.txt`:
  - 10.255.255.99 gagal di 5 dtk dengan pesan tindakan.
  - Ketukan selama uji tetap diproses, dan Batalkan uji bekerja.
  - Server lokal yang diam (10.0.2.2:18291) menghasilkan "Login tidak selesai dalam 10 dtk" pada 10003 ms.
  - Logcat selama skenario: tidak ada "Skipped N frames", tidak ada ANR, tidak ada pelanggaran StrictMode disk/jaringan dari main thread.

**Batas.**
- Butir 1–2 tidak bisa dibuktikan ulang di sini karena tidak ada router nyata (CHR di QEMU tidak diizinkan di sesi ini). Perlu diulang di router nyata dengan log sungguhan.
- Ada satu "Skipped 50–86 frames" yang berbeda masalah: terjadi saat cold start di emulator swiftshader, tanpa pelanggaran StrictMode (kerja CPU frame pertama). Belum diperbaiki.

## D-REPORT: laporan bisa diunduh dan dibagikan (2026-12-12)

**Cakupan.** Tombol "Unduh" dan "Bagikan" (SwButton, bukan ikon) ada di MonitorCard, MonitorReport, BriefCard, DiagnosisChecklist, LogInsight, dan VerdictHero (ringkasan dashboard). Tombol disembunyikan saat jawaban masih streaming atau kartu kosong. Signature komponen tidak berubah, jadi spec/prompt OpenUI tetap sama.

**Isi dari data lokal, bukan props model.** Tombol hanya mengirim kunci (`ReportRequest`: runId, judul, atau jenis). `ReportService` menyusun ulang isi dari Room dan keluaran tool baca, sehingga teks yang ditulis model tidak pernah masuk laporan:
- **Monitor:** run + sampel dari Room, lalu `ReportBuilder` (sama dengan laporan di app).
- **Brief:** keluaran tool `brief` terakhir yang ditampilkan (< 30 mnt), supaya laporan sama dengan kartu. Bila tidak ada, dihitung ulang.
- **Diagnosa dan Pola log:** hasil tool terakhir per judul (`RouterTools.recentDiagnosis/recentLogInsight`). Bila judul tidak berasal dari tool (misal dikarang model), laporan ditolak dengan pesan "jalankan lagi", bukan dibuat dari props.
- **Ringkasan:** overview tersimpan (< 2 mnt) atau tool `router_overview`, yang jatuh ke cache Room saat offline.

Semua jalan tanpa API key dan saat offline. Diverifikasi di emulator dengan router tak terjangkau.

**Ringkasan AI.** Hanya bila sakelar "Tambahkan Ringkasan AI" dinyalakan (perlu model yang sudah diatur). Yang dikirim ke model adalah isi laporan yang sudah disaring. Hasilnya disaring lagi dan ditaruh di bagian terpisah berpita aksen "RINGKASAN AI" dengan catatan "periksa sebelum dipakai". Bila model gagal, laporan tetap dibuat tanpa bagian itu. **Belum diuji dengan model nyata** (tidak ada API key di sesi ini).

**Format.**
- **PDF:** `android.graphics.pdf.PdfDocument`, A4, tanpa dependensi baru.
  - Halaman 1 berisi ringkasan: pita tape, kepala, vonis, angka, sorotan, catatan.
  - Halaman 2+ berisi rincian tabel.
  - LED selalu disertai kata status (OK/PERHATIAN/KRITIS/INFO/TIDAK ADA DATA).
  - JetBrains Mono untuk kepala, waktu, IP, dan angka tabel; Archivo lebar untuk judul dan angka besar.
  - Warna dari `SwLight` (versi kertas).
- **CSV:** UTF-8 dengan BOM, RFC 4180 (koma, kutip ganda, CRLF), dan kolom `status` berupa kata.
  - Isinya data mentah (bps dan waktu ISO), bukan teks berformat.
  - Sel yang diawali `= + @` diberi awalan `'` (mencegah formula injection dari comment router).
  - CSV sengaja tanpa baris kepala laporan supaya langsung bisa diimpor; info router dan waktu ada di nama file.

**Simpan & bagikan.**
- Unduh memakai SAF `CreateDocument` (tanpa izin storage).
- Bagikan menulis ke `cache/reports/`, lalu `FileProvider` (authority `<app>.reports`, hanya folder itu) dan `ACTION_SEND` + chooser.
- File dihapus 60 dtk setelah lembar bagikan ditutup (app penerima seperti email bisa membaca belakangan), dan semua sisa dihapus saat app mulai.
- Selama pemilih file atau lembar bagikan terbuka, "terakhir dibuka" tidak di-reset. Sebelumnya `onStop` menggeser rentang Brief, sehingga unduhan kedua kosong.

**Keamanan.** Seluruh isi laporan (judul, vonis, angka, sorotan, semua sel tabel, CSV, Ringkasan AI) lewat `ReportSanitizer`:
- `SecretFilter.text` menyamarkan rahasia tersimpan (password router, API key) dan pola `password=/secret=/token=`.
- Password secret PPPoE dari cache repository ikut disamarkan.
- Kolom bernama password/secret/key dibuang.
- Teks yang menyebut "password" diganti "(disembunyikan: menyebut password)".

**Anonimisasi.** App belum punya pengaturan anonimisasi nama client (PRD hanya mencatatnya sebagai pertanyaan terbuka §OPEN, baris 692). Karena itu tidak ada yang dianonimkan. Bila pengaturan itu ditambah, terapkan di `ReportSanitizer.apply`.

**Bukti.**
- `ReportTest` (6 test):
  - CSV: escape koma, kutip, baris baru, spasi; BOM dan CRLF; formula injection; kolom status berupa kata.
  - Nama file hanya `[A-Za-z0-9.-]`.
  - Password router, API key, dan secret PPPoE tidak bocor; kolom rahasia dibuang.
  - PDF halaman 1 dirender ke bitmap (Robolectric native graphics) dan dicek terhadap DESIGN: latar kertas, pita tape ink, LED dan halo crit/warn/ok, serta tabel hanya di halaman 2+. Gambar ada di `app/build/reports/report-page1.png`.
- Emulator (router tak terjangkau, data Room diisi lewat `run-as sqlite3` khusus uji):
  - Brief: PDF dan CSV.
  - MonitorCard: PDF 4 halaman dan CSV 81 baris.
  - Pola log: CSV, `secret=abc12345` menjadi `secret=••••`, baris "changed password" disembunyikan.
  - Ringkasan dashboard: PDF.
  - Bagikan PDF/CSV: chooser "Sharing 1 file", file cache terhapus setelah ±60 dtk.
  - Logcat proses app selama alur ekspor: tidak ada StrictMode, tidak ada Skipped frames. Satu DiskReadViolation dari `FileProvider.getUriForFile` sudah dipindah ke IO.

**Belum diverifikasi.** Ringkasan AI dengan model nyata; ekspor DiagnosisChecklist di perangkat (perlu router untuk menjalankan diagnosa); membuka CSV di Excel sungguhan (dicek dengan parser CSV Python).

## D-ROUTERPERF: lag akses router (2026-12-12)

Rincian dan angka ada di docs/PERF-ROUTER.md (RB5009 v7.25.2, 337 PPP aktif, harness PC + app rilis di emulator).

- **Penyebab dominan: jalur terminal untuk ping.** Login terminal tidak pernah selesai di v7.25 karena deteksi terminal `ESC[6n`, dan terminal yang dipakai ulang menunggu prompt 10 dtk. Akibatnya sesi dipegang 10 dtk per ping, bacaan lain menunggu sampai 10,6 dtk, dan sesi dibuang (2 reconnect dalam ~4 menit). Reader Wimb0x sendiri cepat (PPP aktif 337 baris 48 ms dari PC).
- **Perbaikan di app, library tidak diubah.** Sufiks konsol `+cetw511h4098` pada login terminal, `\r` sebelum perintah di terminal yang dipakai ulang, galat terminal tidak membuang sesi utama. Temuan ke library masuk LIB-REQUESTS #13–#15.
- **Sesi kedua khusus terminal: sekarang terbukti perlu.** Dengan ping 2,1 dtk di sesi yang sama, `mutex_wait:sys` p95 1 157 ms. Dengan sesi terminal terpisah turun ke 220 ms. Biayanya satu login tambahan (~0,7 dtk di latar) saat ping pertama, dan router melihat dua sesi WinBox dari app. Sesi bacaan tetap satu per router dengan `LaneLock` dua jalur.
- **Pembatalan tidak membuang sesi.** Bacaan berjalan di scope pool (test: 5 pembatalan = 6 login sebelum, 1 sesudah).
- **RouterOS API 8728 tidak diajukan.** Angka tidak membenarkannya.

## D-INSTANT: pindah tab, streaming AI, dan chat (2026-12-13)

Angka lengkap di `docs/PERF.md` bagian "Pindah tab, streaming, chat".

- **Sesi OpenUI dipegang ViewModel (`ui/KeptViews.kt`).** Penyebab "Pantau memuat ulang dari nol": `when (tab)`
  membuang komposisi Pantau, dan `rememberOpenUIState` (state milik komposisi) ikut ditutup, sehingga sesi OpenUI
  beserta hasil Query dibuang dan dibuat ulang dari skeleton. OpenUI 1.3 mendukung `OpenUIState` milik app: selama
  belum `close()`, sesi dipertahankan dan polling-nya dijeda saat tak ada view (terlihat di bytecode
  `OpenUISession.lastViewLeft`: `isKept` → `setPollingPaused(true)`, selain itu `deactivate()`). Dashboard dan
  16 pesan terakhir memakai state milik ViewModel (LRU, yang tertua ditutup). Kunci pesan sama untuk placeholder
  streaming dan pesan final, jadi akhir streaming tidak parse ulang/berkedip.
- **Cache hasil tool + isi default Query (`QuerySeed`, `ToolResultCache`, tabel Room `tool_cache`, migrasi otomatis
  1→2).** Untuk cold start dan pesan yang sudah keluar dari LRU: default `Query(...)` diganti hasil terakhir tool+argumen
  yang sama (berlabel jam di kolom source), lalu Query tetap mengambil data segar. Hanya Query dengan tool dan argumen
  literal; `plan_action` tidak pernah di-cache. Kunci cache = nama tool + JSON argumen kanonik.
- **`rememberSaveableStateHolder` per tab**: posisi scroll, dashboard terpilih, input dipertahankan.
- **Jalur cepat `IntentRouter`** menggantikan pencocok frasa persis di `LocalScreens.match`. Prinsip: tidak cocok
  lebih baik daripada salah tebak (kata penalaran/aksi, > 8 kata, atau dua niat → model). Jawaban jalur cepat
  disimpan dengan `origin = "fast"` dan berlabel "Langsung dari router" + "Tanya AI lebih lanjut". Riwayat kebiasaan
  (action_events) dari tugas sebelumnya BELUM dibuat; chip saran tetap dari `liveSuggestions`, dan test memastikan
  setiap chip punya jalur cepat (chip "Batasi X?" langsung ke perencana + ConfirmSheet).
- **Streaming**: token dikumpulkan di `StreamBuffer`, source ke UI paling sering tiap 33 ms (sebelumnya 60 ms dan
  seluruh layar Tanya recompose). Hanya `LiveAnswer` yang membaca source. Auto-scroll tanpa animasi, maks 10×/dtk,
  hanya bila pengguna belum menggulir ke atas. Timeout token pertama 20 dtk → Notice + "Coba lagi".
  **Bug diperbaiki:** tombol Stop tidak memutus HTTP (pembatalan baru sampai ke `call.cancel()` di `awaitClose`,
  yang tak tercapai selama body masih dibaca); sekarang `invokeOnCompletion { call.cancel() }`.
- **Prompt caching**: system prompt tetap identik byte-per-byte. Konteks yang berubah (jam per menit, router,
  monitor) sebelumnya digabung ke system prompt sehingga awalan berubah tiap menit dan cache prefix OpenAI-compatible
  tidak pernah kena. Sekarang: Anthropic = blok system kedua setelah `cache_control`; OpenAI-compatible = ditempel di
  akhir pesan user terakhir. `Accept-Encoding: identity` supaya tidak ada gzip yang menahan SSE. Tidak ada
  interceptor logging body di app (dicek).
- **Riwayat**: maks 6 pesan + pertanyaan; jawaban lama dikirim sebagai ringkasan komponen/tool (bukan source penuh).
  `max_tokens` 1200 (edit dashboard 2000). rules.md: ringkasan di depan, ≤ 3 pendukung, ChoiceChips; ≤ 4 komponen.
- Rekomendasi model (§5.4) belum bisa ditulis: ttft model sungguhan belum diukur (tanpa API key).

## D-V4: Re-skin Desain V4 (2026-12-13)

- **Sumber**: `design/reference/design-v4.html`, disimpan apa adanya. Token, ikon, dan tata letak di DESIGN.md §9 dan PRD §27.
- **Tema gelap**: HTML hanya punya tema terang. Token gelap diturunkan sendiri (kertas #121214, kartu #1C1C20, tinta #F4F2EE), dicek `ContrastTest` (semua ≥ 4,5).
- **Tombol utama dan chip terpilih = tinta penuh**, bukan `tapeBg`. Di tema gelap `tapeBg` (#2A2A30) hampir sama dengan kartu sehingga tombol utama tidak terlihat utama; tinta penuh (terang di gelap) menjaga hierarki.
- **Pemilih aksen dihapus**: V4 punya satu aksen (pink). `Accent` tinggal satu nilai; nilai lama di DataStore tidak dipakai.
- **Metrik Riwayat**: HTML menampilkan Ping rata, Loss, Uptime %, Puncak. App tidak menyimpan loss atau uptime % per rentang, jadi kartu memakai yang memang tercatat di `metric_samples`: Puncak WAN, CPU rata, Client maks, Ping rata. Tanpa angka karangan.
- **Kartu info Router**: HTML menampilkan RAM terpakai/total. Total memori masih UNMAPPED di Wimb0x (LIB-REQUESTS #3), jadi kartu memakai CPU, Uptime, Suhu (atau Mem bebas bila suhu tidak ada).
- **Tombol Backup** di kontrol cepat tidak dibuat: itu aksi tulis ke router tanpa alur ConfirmSheet yang sudah ada. Diganti "Uji" (uji koneksi, hanya baca).
- **Baris interface**: kecepatan link `enum-N` (UNMAPPED, LIB-REQUESTS #16) disembunyikan; meter hanya ditampilkan bila persen terhadap batas diketahui; baris berstatus normal tanpa LED.
- **Sematkan** di baris tabel menyimpan pertanyaan "cek <nama>" sebagai widget Pantau (lokal, bukan aksi router).

## D-PANTAU: tata letak Pantau V4 (Prompt B, 2026-12-13)

- Dashboard bawaan diganti ke `SystemCard`, `NetworkCard`, `TrafficLiveCard`, `PingChartCard`, lalu Brief. Dashboard bawaan lama diganti sekali saat app dibuka (penanda `SystemCard(s)`); source lama disimpan di `previousSource` sehingga "Kembalikan" tetap bisa memulihkannya.
- Brief tetap di bawah (tidak ada di urutan Prompt B) karena dipakai untuk unduhan "sejak terakhir dibuka".
- **Client online** dihitung dari sesi `<pppoe-…>` di tabel interface yang sudah dibaca untuk trafik, jadi Pantau tidak pernah membaca daftar `/ppp active`. Daftar secret dibaca hanya untuk pencarian (cache 45 dtk) dan saat Tanya dibuka.
- **Throughput** dihitung app dari selisih counter byte per interface (satu `getAllRows` dengan stats, dibagikan Sistem/Client/Trafik lewat `ifaceSnapshot`). Counter mundur (reboot) dilewati, bukan nilai negatif. Rate router hanya cadangan untuk tipe tanpa counter.
- **Jendela trafik 60 dtk berisi ~20 titik** (poll 3 dtk), digambar menurut waktu, bukan 60 titik per detik. Alasan: tabel interface RB5009 = 359 baris / 222 KB / 130–220 ms per baca (SW_PERF di emulator, 2026-12-13); membaca tiap detik akan memenuhi antrean sesi.
- **Pemilihan interface**: tertinggi rx+tx; pindah hanya bila penantang >20 % lebih tinggi pada 2 bacaan berturut-turut dan ≥10 dtk sejak pindah terakhir; urutan chip diperbarui paling cepat tiap 10 dtk. Pilihan manual dikunci sampai pengguna mengetuk "Otomatis". Diuji `IfaceSelectorTest`.
- Nilai mentah disembunyikan: tipe `enum-*` → kosong; meter hanya bila persen diketahui; RAM total tidak terbaca dari Wimb0x → sel Memori menampilkan "bebas" tanpa meter (LIB-REQUESTS #17).
- Terukur di emulator (release) terhadap RB5009UG+S+ v7.25.2: Sistem, Client (337), Trafik (ether1-SWITCH ~0,9 Gbps) dan Ping terisi < 5 dtk setelah tab dibuka; terang dan gelap.

## D-PING: ping multi-target dari router (Prompt C, 2026-12-13)

- **Metode: Wimb0x terminal `/ping address=X count=3 interval=200ms`** pada sesi terminal terpisah (`SessionPool.terminalKey`), jadi tidak memegang Mutex sesi data. Terukur di RB5009 v7.25.2: login terminal 1,6 dtk sekali, lalu 0,42–0,71 dtk per target (1,1 dtk untuk domain yang perlu resolve); 4 target ≈ 2,2 dtk per siklus. RouterOS API 8728 tidak diperlukan dan tidak ditambahkan.
- Siklus tiap 10 dtk hanya saat Pantau/kartu terlihat (Query interval 10). Siklus dilewati bila sebelumnya masih jalan (`CycleGate`), batas 8 dtk per siklus. Target pertama boleh memakai seluruh anggaran (siklus pertama menunggu login terminal); target lain 3 dtk.
- **Yang dihitung hanya yang dilaporkan router**: balasan, `packet-loss`, atau `failure: resolve failed` (DNS gagal). Batas waktu di sisi app bukan paket hilang dan tidak dicatat. Sebelum perbaikan ini, siklus pertama (login terminal > 3 dtk) membuat semua target "Putus" dengan loss 20 % selama 10 menit.
- Ambang lokal: ok bila rata < 50 ms dan loss 0 (Cepat < 30 ms, Stabil 30–49); waspada 50–150 ms atau loss 1–10 %; kritis loss > 10 %, tanpa balasan, atau > 150 ms. Domain yang tidak membalas sementara target IP membalas diberi catatan "Server ini mungkin menolak ICMP".
- **Fallback**: bila login terminal ditolak 2 siklus berturut-turut (akun tanpa policy terminal/test), kartu menampilkan "Dari HP, bukan router" dengan waktu koneksi TCP 443 dari HP. Riwayat garis dikosongkan saat sumber berganti agar angka router dan HP tidak tercampur. Kegagalan sesaat (mis. "belum login (jalur baru)") tidak memicu fallback.
- Target: default 8.8.8.8, 1.1.1.1, facebook.com, tiktok.com; tersimpan per router di Room (`ping_targets`, DB v3, AutoMigration 2→3); hanya dari input pengguna (lembar Atur), divalidasi `PingParser.safeTarget` (IPv4/IPv6/hostname ASCII, tanpa spasi/`=`/`;`/`_`). Agregat per menit (`ping:<host>`, `pingloss:<host>`) masuk `metric_samples` (retensi 7 hari yang sudah ada) dan dipakai laporan.

## D-SEARCH: "cek budi" hanya menampilkan sebagian akun (Prompt D, 2026-12-13)

**Penyebab (langkah 0):**
1. "cek budi" diarahkan IntentRouter ke `client_detail` → `NameResolver`. Bila banyak nama diawali "budi", resolver mengembalikan `Ambiguous` dengan hanya 5 nama terpendek dan `found=false`, sehingga tampak seperti "tidak ditemukan".
2. Hanya awalan nama yang dicocokkan; nama yang mengandung "budi" di tengah dan komentar tidak dicari.
3. Jalur LLM bisa menebak nama lengkap dari contoh prompt.
4. Pembaca secret Wimb0x tidak mengisi nama profile, jadi profile selalu kosong.
5. Di router uji, sebagian besar client online (337) adalah sesi tanpa `/ppp secret` lokal (70 secret; kemungkinan RADIUS). Detail client sebelumnya hanya mencari di secret, jadi akun online tampil "offline" + "Mungkin maksudmu".

**Perbaikan:** tool baca `search_clients` + komponen `ClientPicker`. Cache lokal secret (nama, service, profile, caller-id, comment, disabled, tanpa password) + sesi online; substring tanpa membedakan huruf, kata dipisah = AND, `- _ .` dan spasi diabaikan; peringkat persis > awalan > kata utuh > substring, lalu online, lalu abjad; maks 8 + total; typo (jarak edit ≤ 1) hanya bila 0 hasil dan diberi label "Mungkin maksud kamu". "cek|status|lihat|cari <kata>" dan nama tunggal masuk jalur cepat tanpa LLM; daftar tidak pernah dikirim ke LLM (ringkasan riwayat hanya nama komponen/tool). Detail client sekarang juga memakai sesi aktif ("secret: tidak ada di router ini (mis. RADIUS)").

**Password secret (keputusan pengguna 2026-12-13: "Tampilkan di detail client"):** detail akun yang punya secret lokal menampilkan baris password tersamar (••••) dengan tombol Tampilkan. Password dibaca dari router hanya saat diketuk (`RouterRepository.secretPassword`, tanpa cache), dikirim ke UI lewat callback, disembunyikan lagi setelah 30 dtk, dan tidak masuk Room, cache, log (SW_PERF hanya nama operasi), laporan, atau LLM. Pembaca secret untuk pencarian tetap membuang field 0x2 sebelum parsing (`SecretLiteParser`, diuji `ClientSearchTest.passwordFieldIsNeverRead`). Tombol Tampilkan tidak diuji dengan password pelanggan sungguhan.

## ADR-009: Batas waktu per tool dan lewati-tick umum (Bagian 0, 2026-12-13)

**Temuan (dari kode, bukan pengukuran baru).** Sebagian besar Bagian 0 sudah dikerjakan di sesi sebelumnya:
SW_PERF (ADR-004/005), `SwLoader` 3 LED bergerak dengan `LaunchedEffect + delay`, nol `CircularProgressIndicator`
(`grep` = 0), `enum-*` disembunyikan, meter tanpa persen tidak digambar, ErrorBox + "Coba lagi" di kartu Pantau.
Yang belum: batas waktu di tingkat TOOL. `SessionPool` membatasi tiap panggilan Wimb0x (8 dtk), tetapi tool gabungan
(overview = 4 bacaan, diagnosa, plan_action) dan antrean Mutex tidak dibatasi total, jadi satu Query bisa berjalan
> 8 dtk tanpa hasil akhir.

**Keputusan.**
- `TimedToolProvider` membungkus SEMUA tool (`Caching(Io(Timed(tools)))`): `withTimeout` 8 dtk untuk baca,
  20 dtk untuk `ping_host`/`ping_live`, 15 dtk untuk tool gabungan (`diagnose_client`, `plan_action`, `log_insight`,
  `ppp_events`) karena tiap tool itu memang beberapa bacaan berurutan.
- Hasil akhir selalu satu dari sukses | kosong | galat | timeout. Galat/timeout dikembalikan sebagai DATA bertipe
  hasil tool (field `error`, atau `summary`/`note`/`source`/`title` untuk tipe tanpa `error`), sehingga kartu
  menampilkan pesan + "Coba lagi", bukan skeleton yang menggantung. Test memastikan field itu ada di setiap tipe.
- Hasil galat TIDAK disimpan di cache hasil tool (supaya pembukaan berikutnya tetap mulai dari data sah terakhir).
- SW_PERF mencatat `tool:<nama>:<success|empty|error|timeout>` + ms.
- `TickGate` (util) menggantikan `CycleGate` milik ping: tick yang belum selesai dilewati dan dihitung.

**Bukti.** `TimeoutGateTest` (6): tool yang menggantung berakhir sebagai data timeout < 1 dtk pada batas 300 ms;
RouterError → teks tindakan; klasifikasi sukses/kosong; anggaran; field galat ada di 20 tipe hasil; tick kedua dan
ketiga dilewati, bukan diantre. `ThreadingTest.appToolProviderIsWrappedForIo` memastikan pembungkus terpasang.

**Belum diuji.** Kriteria "router dimatikan → setiap kartu galat + Coba lagi < 10 dtk" dan "animator scale 0" di HP
nyata (tidak ada perangkat di sesi ini). jank `gfxinfo` HP nyata.

## ADR-010: Layar Login, kunci app, sandi tidak diingat (Bagian 1, 2026-12-13)

- **Layar pertama** ditentukan `AppViewModel.decideStart`: kunci app (bila aktif) → masuk otomatis ke router terakhir
  bila "Masuk otomatis" nyala, pengguna tidak sedang "Keluar", dan sandinya tersedia → Pantau dari cache sambil
  `SessionPool.warm` di latar; selain itu `LoginScreen`. Sebelum Bagian 1 sesi dihangatkan begitu app dibuka; sekarang
  hanya setelah masuk.
- **Login 3 langkah** memakai sesi pool sendiri (`SessionPool.login`), BUKAN `RouterProbe`: tahap dilaporkan dari dalam
  `connect` (0 TCP, 1 login, 2 baca identity), jadi tidak ada login ganda. Sesi hangat → langsung masuk tanpa jaringan.
  Galat per tahap → teks tindakan (`LoginLogic.errorText`: "Port 8291 tidak terjangkau", "Sandi ditolak", "Versi lama: MD5").
- **Label router** (`routers.label`, Room v4, AutoMigration 3→4): Baca saja (= `readOnly`), Uji, Produksi. Produksi
  dipakai Bagian 6/10 untuk pengaman tambahan.
- **Ingat sandi mati**: sandi hanya di `AppGraph.sessionPasswords` (memori proses), dihapus saat Keluar atau sandi
  ditolak; yang tersimpan di Keystore dihapus. Router seperti ini tidak ikut masuk otomatis (sandi belum ada).
- **Kunci app**: `DeviceAuth` memakai BiometricPrompt framework (API 28+, BIOMETRIC_WEAK | DEVICE_CREDENTIAL di 30+)
  dan layar Keyguard di API 26–27. Tanpa dependensi `androidx.biometric` (tidak tersedia offline). Hanya bisa
  dinyalakan setelah verifikasi berhasil; perangkat tanpa kunci layar ditolak dengan pesan.
- **Ganti router** dari pill = daftar yang sama (ringkas) dengan progres inline; pindah router memanggil
  `DataHub.stopRouter(lama)`. **Keluar** menutup sesi + terminal, menghentikan poller, membuang sandi sesi, kembali ke Login.
- Hapus router dari Login: toast "Urungkan" 6 dtk (kredensial dihapus setelah jendela lewat, sudah ada).

**Bukti.** `LoginLogicTest` (5): urutan, pemilihan router terakhir, validasi form, galat per tahap, label.
**Belum diuji.** Cold start → Pantau < 1,2 dtk di HP; biometrik di HP nyata (API 26–27 dan 30+); MNDP di Wi-Fi nyata.

## ADR-011: DataHub dan "tidak ada pembacaan di latar belakang" (Bagian 2, 2026-12-13)

**Audit langganan Wimb0x.** Wimb0x punya `WinboxSubscriber` (CMD_SUBSCRIBE 0xFE0012, push baris berubah, diverifikasi
penulis library 2026-10-15, hanya EC-SRP5). Untuk counter trafik itu TIDAK dipakai: push hanya dikirim saat baris
berubah, dan counter interface berubah terus sehingga hasilnya sama dengan polling tetapi dengan sesi TCP ketiga per
router dan tanpa jalur v6 (MD5). Polling tabel interface 3 dtk (satu panggilan untuk semua interface) dipertahankan.
Langganan layak untuk tabel yang jarang berubah (ppp active, log) — dicatat sebagai kandidat, belum dibuat.

**Keputusan.**
- `DataHub`: satu poller per (router, sumber) = `stateIn(WhileSubscribed(5 dtk))`; tick yang belum selesai dilewati
  (`TickGate`); gagal → backoff 2/4/8/16/30 dtk, nilai terakhir + jam + galat tetap ada; ON_STOP (MainActivity) atau
  layar mati (`PowerWatch`) → semua poller menunggu tanpa memanggil router; hemat baterai / baterai < 20 % → interval 2×.
- Pantau berlangganan sumber yang dipakai dashboard-nya (`system` 5 dtk, `iface` 3 dtk, `ping` 10 dtk) lewat
  `collectAsStateWithLifecycle`. Tool `system_info`/`network_summary`/`traffic_live` membaca `hub.latest` bila masih
  segar, jadi Query kartu tidak menambah panggilan router: tiga kartu satu sumber = satu panggilan per tick.
- Jumlah client online diambil dari interface dinamis `<pppoe-…>` di tabel interface yang sama (tidak ada poll 30 dtk
  tersendiri untuk `/ppp active`); daftar PPP penuh dan secret tidak di-poll (cache 20 dtk / 45 dtk, saat dibutuhkan).
- Saat app di latar, `CachingToolProvider` menjawab Query dari cache hasil tool (tidak memanggil router).
- **`CollectWorker` (WorkManager 30 menit) dimatikan** dan jadwal lama dibatalkan: aturan Bagian 2 "di latar belakang 0
  kecuali Monitoring" menang. Akibat: Brief "sejak terakhir dibuka" hanya berisi data yang terkumpul saat app terbuka
  atau saat Monitoring; notifikasi kritis berkala (Alerts) tidak lagi berjalan sendiri — penggantinya peringatan
  Monitoring aktif.
- Tanya: tidak ada polling sendiri; aturan prompt sekarang maks 3 Query auto-refresh per jawaban (≥ 5 dtk). Jawaban
  di luar layar dijeda oleh OpenUI (KeptViews, ADR-005).

**Monitoring aktif (satu-satunya pembacaan di latar).** Lembar "Pantau selama…" (tombol di Pantau, chip, atau chat
"pantau trafik 1 jam" → `FastActions` → lembar terisi, tanpa LLM): 15 m / 1 j / 2 j / 6 j / sampai dihentikan
(dibatasi 7 hari); pilih Latensi target, Trafik WAN, CPU, Sesi PPP. Foreground Service, interval 15 dtk (≤ 15 m) atau
30 dtk, hanya membaca; daftar PPP aktif dibaca hanya bila "Sesi PPP" dipilih. Sampel digabung per menit ke Room
(`MinuteAggregator`), peringatan ambang (CPU ≥ 90 %, ping ≥ 150 ms, PPP turun > 20 %, router tak terjangkau) setelah
2 sampel berturut-turut dan maks sekali per 15 menit per jenis, plus notifikasi "pulih". Laporan otomatis tetap dari
`ReportBuilder` (data lokal, tanpa LLM).

**Bukti.** `DataHubTest` (7): 3 pelanggan = 1 poller (4–9 panggilan dalam 330 ms pada interval 50 ms, bukan ±21);
berhenti setelah pelanggan pergi; 0 panggilan saat ON_STOP lalu lanjut; layar mati = jeda; backoff & hemat baterai;
gagal mempertahankan nilai terakhir; `stopRouter`. `MonitorActiveTest` (5): agregat menit, debounce/jeda/pulih,
PPP turun, perintah chat, interval.
**Belum diuji.** Log SW_PERF panggilan/menit di HP nyata; Monitoring 15 menit dengan app ditutup (OEM agresif);
ping latensi dari MonitorService ke router nyata.

## ADR-012: Riwayat chat dan ringkas otomatis (Bagian 3, 2026-12-13)

- **Mode** (`AppPrefs.chatMode`): `save` = Room di disk; `session` dan `off` = DB Room **di memori**
  (`AppDb.memory`, skema sama) lewat `AppGraph.chatDao(mode)`. Satu jalur kode untuk ketiga mode; isi memori hilang
  bersama proses. Mode `off` menyembunyikan tombol Riwayat. Mengganti mode memulai percakapan baru; percakapan lama di
  disk tidak dihapus diam-diam (hapus lewat Riwayat → Hapus semua).
- **Bersihkan / hapus**: thread + pesannya disalin ke memori, dihapus, toast "Urungkan" 5 dtk mengembalikannya.
  Bersihkan juga menghentikan jawaban yang sedang berjalan (`ChatOrchestrator.cancel` → HTTP diputus).
- **Compact** (`ChatCompaction`, `ChatCompactor`): ke model dikirim system prompt (tetap, untuk prompt caching) +
  ringkasan thread (sebagai pasangan user/assistant pertama) + maks 6 pesan sesudah ringkasan (dibatasi juga ≤ 6.000
  token) + pertanyaan baru. Setelah jawaban LLM disimpan, bila pesan yang belum diringkas > 12 atau > ~6.000 token,
  pesan lama diringkas di latar oleh model yang sama menjadi ≤ 3.200 karakter (~800 token), dari teks pengguna dan
  ringkasan komponen jawaban saja, **setelah SecretFilter**, dan hasilnya disaring lagi. Gagal/tanpa model → hanya
  penanda `summaryUpTo` dimajukan (pesan tertua keluar dari konteks AI, ringkasan lama dipertahankan).
- Layar tetap menampilkan semua pesan (paging 20); penanda "Pesan sebelumnya diringkas untuk AI" muncul di atas.
- Room v5 (AutoMigration 4→5): `chat_threads.summaryUpTo` + tabel Bagian 5/6/10 sekaligus (satu migrasi).

**Bukti.** `ChatCompactionTest` (5). **Belum diuji.** Kualitas ringkasan model nyata; biaya token per pertanyaan
ke-15 (target ≤ pertanyaan ke-3 + 20 %) perlu API key.

## ADR-013: ContextBuilder dan jalur "Jelaskan" (Bagian 4, 2026-12-13)

- `ContextBuilder.build` (murni, diuji) menyusun konteks per permintaan dari data LOKAL: router (nama, board,
  versi, label, baca saja, WAN), keadaan terakhir dari cache hasil tool (`system_info`/`network_summary` sel
  label-nilai, rata-rata `ping_live`), monitor berjalan, tab/entitas asal (`AppGraph.focus`), dan kosakata router.
  Tidak ada panggilan router tambahan saat bertanya. Batas 6.000 karakter (~1.500 token), lalu SecretFilter.
- **Kosakata** (`RouterRepository.vocab`): satu pembacaan berat, cache 10 menit, dibaca di latar pada pertanyaan
  LLM pertama (pertanyaan itu sendiri tidak menunggu): interface (tanpa `<pppoe-…>` dinamis), VLAN, profil PPP,
  profil user hotspot, server hotspot, queue induk (parent dari baris queue). Maks 24 per jenis + "(+N lagi, cari
  lewat tool)". Tabel hotspot yang tidak ada diabaikan.
- **Nama client**: tidak pernah daftar. Nama client yang sedang dibuka hanya ikut bila "Izinkan AI melihat nama
  client yang sedang dibahas" nyala (bawaan mati). Teks yang diketik pengguna tetap dikirim apa adanya (pengguna
  memilih mengetiknya; model butuh kata itu untuk search_clients).
- **Jelaskan** (tombol di jawaban jalur cepat): hasil Query jawaban itu diambil dari cache tool (kunci QuerySeed),
  IP/MAC diganti `[ip]`/`[mac]`, kunci address/caller/log/lines/raw dibuang, daftar dipotong 8 baris, nama diganti
  `client-1…` kecuali diizinkan, maks 2.400 karakter, SecretFilter. Hanya saat ditekan.
- **Prompt caching** tetap: system prompt identik (cache_control ephemeral di Anthropic), konteks di akhir.
- rules.md: aturan nama nyata/cari dulu/jangan menebak nama client; EVAL.md 15 pertanyaan, harness memakai
  ContextBuilder yang sama dan riwayat untuk pertanyaan lanjutan.

**Bukti.** `ContextBuilderTest` (6): isi konteks & nama nyata, tanpa sandi/nama client tanpa izin, batas ukuran,
mode baca saja, sel cache, Jelaskan tanpa IP/MAC/log. **Belum diuji.** EVAL 15/15 dengan model nyata (tanpa API key);
pemeriksaan isi permintaan di HP (proxy) — yang ada baru uji unit atas string yang dikirim.

## ADR-014: Rekomendasi chip dari kebiasaan lokal (Bagian 5, 2026-12-13)

- Tabel `action_events` (Room v5): hanya `intentKey` dari daftar tetap `Recommender.CHIP`, `source` (chat/chip),
  waktu, router. Teks pertanyaan, nama client, IP tidak disimpan. Pencarian "cek budi" dicatat sebagai `cari_client`.
  Dipangkas ke 60 hari.
- Skor (`Recommender.scores`): Σ 0,5^(umur/7 hari) × 1,5 bila bucket 4 jam sama × 1,3 bila router aktif sama.
  Chip = maks 2 saran kontekstual (CPU ≥ 85 % dan latensi ≥ 100 ms dari cache tool, "Batasi X?", putus-sambung,
  laporan baru) + intent berskor tertinggi dilengkapi bawaan, 4–6 chip. Semua chip kebiasaan dijawab jalur cepat
  atau membuka formulir (diuji).
- Tahan chip = sembunyikan (DataStore `hiddenChips`, Urungkan 5 dtk); Router → Percakapan & AI → "Hapus kebiasaan
  untuk saran" menghapus tabel dan daftar tersembunyi.
- IntentRouter menolak kalimat yang dikenali `FastActions` (perintah aksi → formulir), sehingga "pantau trafik
  1 jam" tidak lagi dijawab sebagai tren trafik bila dipanggil dari jalur lain.
- Intent buat/ubah/hapus dikenali di Bagian 6 (`FastActions` CRUD); sampai itu dikirim ke model.

**Bukti.** `RecommenderTest` (5); `IntentRouterTest` (5) dan pencarian client (`PantauLiveTest`: substring, AND,
pemisah, peringkat, salah ketik, password tidak dibaca) tetap lulus. **Belum diuji.** < 300 ms di HP; chip berubah
setelah pemakaian berulang di HP.

## ADR-015: CRUD + Terapkan (Aman) dengan dead-man scheduler (Bagian 6, 2026-12-13)

**Audit Safe Mode (6.6a).** Wimb0x tidak menyediakan Safe Mode (tidak ada API; LIB-REQUESTS #19). Safe Mode
RouterOS terikat ke satu sesi terminal interaktif dan tidak bisa dibuktikan di lingkungan ini (tidak ada router uji
yang bisa ditulis). Karena itu jalur 6.6b dipakai.

**Keputusan.**
- Cakupan: PPPoE secret, simple queue, hotspot user (+ batch). Tulis lewat fungsi `*Result` bertipe Wimb0x (M2),
  BUKAN lewat terminal, sehingga sandi tidak pernah ada di teks perintah, riwayat terminal router, atau jadwal.
  REST v7 tidak dipakai (semua yang dibutuhkan tersedia di Wimb0x).
- Jaring pengaman = jadwal sekali jalan `sw-rb-<idAksi>` (terminal Wimb0x, sesi terpisah) pada **jam router**
  (`/system clock print`, format v6 `dec/13/2026` dan v7 `2026-12-13`) + N dtk (bawaan 60, 30–300), berisi perintah
  pembatalan lalu `/system scheduler remove` dirinya. Urutan: bangun pembatalan → baca jam → pasang → `print
  count-only` harus 1 → catat `safe_actions` (Room) → tulis → baca ulang. Gagal pasang = tidak ada perubahan.
- Pembatalan per aksi (`RollbackPlanner`): Create/Batch → `remove [find comment~"sw:<id>"]` (komentar dipasang
  app); Update → `set` dengan snapshot nilai lama (tanpa sandi); ubah sandi → **tanpa jaring pengaman** (sandi lama
  tidak pernah dibaca) + biometrik + ketik nama; Delete → hanya `disable` sampai OK (pembatalan = `enable`, OK =
  remove permanen); Aktif/Nonaktif → status dikembalikan.
- Semua nilai dalam perintah lewat `RouterScripts.q` (escape `\ " $ ?`, karakter kontrol ditolak); isi on-event
  di-escape dua tingkat. Teks pratinjau = perintah setara yang dibangun app; sandi disamarkan, "Tampilkan" di HP saja.
- OK → `remove` jadwal lalu `count-only` harus 0 (gagal → tetap Armed, coba lagi). Urungkan → jalankan perintah
  pembatalan + hapus jadwal. Menutup lembar/app TIDAK membatalkan dari HP; router yang membatalkan saat waktu habis.
  Notifikasi ongoing (`SafeApplyService`, hitung mundur, tombol OK/Urungkan) hanya bertindak saat ditekan.
- Saat login (3 dtk setelah masuk, router bukan baca saja): `:foreach … name~"^sw-rb-"` → aksi lokal armed yang
  jadwalnya hilang dan sudah lewat = "dibatalkan router"; jadwal milik aksi yang sudah OK/batal = yatim → dihapus;
  jadwal tak dikenal (HP lain) ditampilkan dengan pilihan "Hapus jadwal" (tidak dihapus diam-diam).
- Hotspot batch: kode `SecureRandom`, tanpa 0/O/1/l/I, cek bentrok dengan user yang ada, 1–500 (bawaan 10), per 25,
  berhenti bila CPU > 85 % atau Batalkan (yang sudah dibuat dihapus lewat pembatalan). Voucher CSV/PDF lewat SAF
  (`CreateDocument`), hanya di memori sampai disimpan.
- Pengaman Produksi: "tanpa jaring" ditolak di router Produksi bila jaring tersedia; Delete dan batch ≥ 50 di
  Produksi meminta ketik nama; batch ≥ 50 menampilkan pengingat backup; router baca saja → Terapkan mati dengan
  penjelasan. Semua Terapkan didahului biometrik/PIN perangkat (bila ada kunci layar).
- Sandi di kalimat bebas (`PasswordVault`): "sandi X"/"password: X" → `{{PWn}}` SEBELUM disimpan ke Room dan
  dikirim ke model; formulir dari model (`PppoeForm` dll.) dipasang kembali nilainya di app. Pola umum diurai lokal
  (`CrudParser` → `FastActions.Crud`) dan langsung membuka formulir tanpa model.
- Audit: tabel `actions` (type `crud_<entitas>_<op>`, target, jumlah, perintah tanpa sandi, hasil, OK/batal) +
  `safe_actions`; Riwayat → filter "Perubahan".

**Bukti.** `CrudTest` (8) + `CrudChatRouteTest` (1): pengurai chat, `{{PWn}}`, quoting/anti-injeksi, pembatalan per
aksi, jam router v6/v7 lintas tengah malam, jadwal yatim, voucher (500, tanpa bentrok/karakter ambigu), validasi.
**Belum diuji (WAJIB sebelum dipakai di router produksi).** Semua kriteria 1–9 Bagian 6 di router uji (hEX/CHR):
jadwal benar-benar berjalan di v6 dan v7, policy yang dibutuhkan, `comment~` di v6, perilaku saat HP mati,
`profileId` hotspot, batch 200, verifikasi isi permintaan LLM dari build uji.

## ADR-016: Mode Script lewat terminal Wimb0x, rencana pembatalan dibangun app (Bagian 10, 2026-12-13)
**Konteks.** Pengguna ingin meminta konfigurasi apa saja (firewall, VLAN, DHCP, profil). Formulir bertipe hanya ada untuk
PPPoE/queue/hotspot. Model tidak boleh menjalankan apa pun.
**Keputusan.**
- Model hanya mengeluarkan komponen `ScriptProposal(title, purpose, script, rollbackHint, notes)`. Kartu itu tidak
  punya tombol tulis; "Periksa & pratinjau" membuka ScriptPreviewSheet.
- `ScriptAnalyzer` (lokal, murni, teruji) mengurai (baris lanjutan `\\`, komentar, blok `/menu { }`, `;`), mengklasifikasi
  path/verb/target/argumen, memvalidasi terhadap data router (interface/profil/queue, duplikat), memberi risiko
  RENDAH/SEDANG/TINGGI/DITOLAK, memeriksa anti-terkunci (IP HP dan port WinBox vs drop input; IP/bridge/service
  manajemen) dan sanitasi (`[ ]`, `$`, `;`, karakter kontrol di nilai; `[find]` tanpa syarat). Perintah skrip (`:…`) ditolak
  seluruhnya: tanpa variabel/loop, analisis tetap dapat diputuskan.
- Rencana pembatalan dibangun app, bukan model: add → `remove [find comment~"sw:<id>"]` per menu; set/enable/disable →
  nilai lama dari `:put [<menu> get <target> <prop>]` tepat sebelum eksekusi (target wajib tepat satu entri, selain
  itu perlu backup); remove → dijalankan sebagai `disable`, dihapus permanen saat OK. Nilai yang tadinya kosong
  dikembalikan dengan `unset`.
- Jalur eksekusi: **terminal Wimb0x** (`RouterRepository.terminal`, sesi terpisah), satu perintah per panggilan,
  berhenti di galat pertama (galat dikenali dari keluaran: failure/syntax error/no such item/…). Berlaku v6 dan v7
  dengan jalur yang sama. REST tidak dipakai (tidak ada klien REST di app; tidak ada kebutuhan yang tidak bisa dipenuhi
  terminal). Safe Mode tidak dipakai (tidak ada API, LIB-REQUESTS #19): dead-man `sw-rb-<id>` 90 dtk (atau hitung
  mundur pengguna bila lebih lama), dipasang dan dihitung `==1` sebelum baris pertama.
- Backup `sw-pre-<id>` (+ export menu terdampak) bila ada SEDANG/TINGGI; gagal backup = tidak dijalankan kecuali router
  berlabel Uji. Router Produksi: TINGGI butuh backup berhasil. TINGGI juga butuh ketik nama router + "Saya paham" +
  verifikasi perangkat.
- `CapabilitySet` dari `/user group … policy` user aktif, dibaca saat login; tanpa write → hanya draf; tanpa
  policy/test → dead-man tidak bisa dipasang → Terapkan dimatikan.
- Sandi: model memakai penanda `{{PWn}}`; nilai asli hanya disisipkan di HP saat baris dikirim (PasswordVault), tidak
  disimpan di Room/pustaka/.rsc. Sandi tertulis di script = DITOLAK.
**Akibat.** Script dengan logika (`:foreach`, `:if`) tidak didukung; model diminta menulis perintah datar. Keluaran terminal
v6/v7 untuk galat belum diverifikasi di router nyata: pola galat mungkin perlu ditambah. Tidak ada eksekusi dari latar
belakang atau monitoring.

## ADR-017: Laporan halaman 2 memuat pola log dan perubahan; nama file baru (Bagian 9, 2026-12-14)
**Keputusan.** Laporan pantauan dan laporan rentang menambah tabel "Pola log" (8 klaster teratas `LogAnalyzer.clusters`
dari log tersimpan dalam rentang, template tanpa IP/MAC/user) dan "Perubahan yang dilakukan" (audit lokal `actions`
dalam rentang: waktu, jenis, target, status, hasil). Perintah RouterOS sengaja tidak dimasukkan (bisa memuat penanda
sandi); seluruh isi tetap melewati `ReportSanitizer`. Nama file mengikuti PROMPT-AGENT-MASTER:
`SmartWimbox_<router>_<jenis>_<yyyyMMdd-HHmm>.pdf/csv` (menggantikan `smartwimbox-…` lama). CSV voucher memakai
`CsvWriter` (BOM + CRLF + anti formula). Ekspor voucher butuh konfirmasi "Saya paham" karena kode = sandi hotspot.


## AUDIT-AGENT: jalur yang menjawab tanpa LLM, dan penyebab 429 (REVISI BESAR, 2026-12-14)

**Jalur tanpa LLM sebelum revisi (semua dipindah ke agent):**

| Jalur | Pemicu | Sesudah revisi |
|---|---|---|
| `ChatOrchestrator.send` → `IntentRouter.route` → `LocalScreens.*` | ketik bebas & chip ("cek traffik apakah down" dicocokkan ke pola "cek X" = cari client) | agent; `IntentRouter` hanya cadangan "AI tidak tersedia - jawaban dasar" |
| `AppViewModel.ask` → `FastActions.parse` → formulir/monitor tanpa model | "pantau…", "buat pppoe…", "batasi…" | agent (formulir/FeatureButton); FastActions hanya bila model belum diatur |
| `rowAction(detail/diagnose)` → `LocalScreens.clientDetail/diagnose` | tombol baris tabel, tombol "Diagnosa" | AKSI terstruktur `{aksi, entitas:{client, sumber}, keluhan}` → agent |
| Chip "Batasi X" → `rowAction(limit)` | chip saran | agent ("batasi dia 5M" → QueueForm) |
| Kontrol cepat "Ping" → `ask("cek latensi")` → IntentRouter | tab Router | agent (chip/tombol asal "chip") |
| `Diagnoser` lama: cari `/ppp secret` nama persis, tidak ada → merah "periksa ejaan" | Diagnosa akun RADIUS | dicari juga di sesi aktif; RADIUS = "Sumber akun: RADIUS (normal)", tidak pernah merah |
| Tetap tanpa LLM (bukan jawaban): dashboard Pantau, laporan PDF/CSV, pratinjau tulis, filter ClientPicker, kartu Interface di tab Router | – | tidak berubah (tampilan data, bukan jawaban) |

**Log per permintaan LLM** (baru): `LlmMonitor` → tabel Room `llm_requests` (3 hari) + logcat `SW_LLM`. Isi: asal
(`chat`/`chip`/`tombol`/`ringkasan`/`perbaikan`/`uji`/`jelaskan`/`ulang`), putaran, provider, model, kode HTTP asli,
Retry-After (detik; juga `retry-after-ms`, `retryDelay` Gemini, "try again in Xs"), header `x-ratelimit-*` /
`anthropic-ratelimit-*`, potongan pesan galat yang sudah disaring dari kunci, durasi, jumlah karakter prompt, jumlah
tool. Dilihat di Router → Model AI → "Log permintaan AI" (permintaan/menit + jumlah 429).

**Penyebab 429 (analisis kode; konfirmasi dengan log di HP masih [B]):**
1. **Ukuran prompt vs TPM.** System prompt OpenUI = 51.206 karakter (≈ 13–15 rb token) dikirim di SETIAP permintaan.
   Batas token/menit paket gratis/tier awal banyak penyedia OpenAI-kompatibel 6 rb–30 rb TPM → satu permintaan saja
   bisa melewati batas, dan setiap ketukan "Coba lagi"/chip yang sama mengulang permintaan sebesar itu → 429 berulang,
   persis gejala chip "Cek latensi". Dengan agent (4 putaran + akhir) tanpa perbaikan, satu pertanyaan bisa ≈ 60–75 rb
   token. **Perbaikan:** putaran alat memakai prompt ringkas `AgentPrompt.toolRounds` (≈ 8,7 rb karakter termasuk
   daftar tool ≈ 2,5 rb token); spesifikasi OpenUI penuh hanya di putaran jawaban akhir. Pertanyaan diagnosis umum
   (rencana + 1 putaran baca + jawaban) ≈ 20 rb token, bukan 45 rb. Anthropic: `cache_control` pada tool terakhir dan
   system → dibaca dari cache.
2. **Permintaan latar bersamaan.** `ChatCompactor` diluncurkan segera setelah jawaban, sejajar dengan pertanyaan
   berikutnya. **Perbaikan:** `LlmGate` — satu permintaan agent sekaligus (mutex), ringkasan hanya ≥ 20 dtk setelah
   chat terakhir dan tidak dalam jeda 429.
3. **Pemetaan galat lama** menyamakan 402/403/kuota habis dengan 429 ("Kuota atau batas laju tercapai"), jadi saldo
   habis tampak seperti batas laju. **Perbaikan:** `LlmErrors.map` per kode asli: 401 kunci, 400 permintaan/model,
   404 model, 402/403 & "quota/billing" saldo/akses, 413/"too large"/TPM ukuran, 429 batas laju, 5xx server.
4. Perbaikan otomatis (render gagal) maks 1×, tidak setelah 429; 429 dicoba ulang otomatis 1× hanya bila tunggu ≤ 8 dtk,
   selebihnya kartu galat "Coba lagi (N dtk)".

## ADR-018: Agent menggantikan jalur cepat (2026-12-14)
**Konteks.** Bukti HP 14 Des: jalur cepat berbasis pola salah memahami maksud ("down" → cari client), tidak memakai
konteks percakapan, gagal pada salah ketik, dan tombol Diagnosa memakai template yang menandai akun RADIUS merah.
**Keputusan.** SEMUA pesan, chip, dan tombol kartu lewat agent (LLM + function calling + OpenUI). Template lokal
(`IntentRouter`/`LocalScreens`/`FastActions`) hanya cadangan saat AI belum diatur, galat, atau offline, dan diberi label
"AI tidak tersedia - jawaban dasar" di bawah kartu galat. Menggantikan bagian jalur cepat ADR-013/ADR-014 ("ADR-07"
di prompt). **Konsekuensi.** Setiap pertanyaan memakai kuota LLM pengguna; dikendalikan oleh ADR-021.

## ADR-019: Agent loop + panel proses (2026-12-14)
**Keputusan.**
- `AgentLoop` (domain/agent/Agent.kt): putaran 1 `tool_choice` wajib (`declare_plan` + tool baca), maks 4 putaran alat
  dalam 25 dtk (per putaran 20 dtk), lalu putaran akhir `tool_choice: none` yang menulis OpenUI Lang (stream). Penyedia
  yang menolak `required` diulang sekali dengan `auto`. Model tanpa tool calling → `NoToolSupport` → mode lama (Query
  saja) + catatan "ganti model"; status disimpan `ModelProfile.toolsOk` (juga dari Uji model langkah 5).
- 12 tool BACA (`AgentTools`): hasil tersaring (`SecretFilter`), ringkas (≤ 2.400 karakter), batas 12 dtk, cache per
  pesan; `search_clients` toleran (FuzzyClients: substring, abaikan pemisah/huruf besar, jarak edit ≤ 2 + trigram,
  komentar; skor; satu kandidat mirip ≥ 0,6 dianggap kuat). `diagnose_client` mengembalikan FAKTA (`ClientFacts`:
  sesi, reconnect 24 j, pemakaian vs limit, ping 5 paket ke IP client, CPU, perubahan caller-id, sumber lokal/RADIUS);
  agent yang menyimpulkan.
- `EntityMemory` per percakapan (kolom `chat_threads.entitiesJson`): client + sumber, interface, target, rentang,
  keluhan; "dia/tadi/yang itu/cek lagi" diberi catatan rujukan.
- Tombol kartu mengirim `AgentAction` JSON (disimpan di `chat_messages.actionJson`), gelembung user menampilkan teks
  manusiawi ("Diagnosa raka-sukamaju (lemot)").
- `CapabilityRegistry`: setiap kemampuan (tool, komponen, fitur app) + 1 contoh few-shot; `FeatureButton(feature,
  label, value)` membuka fitur app (pantau, laporan, sematkan, target ping, ganti router, tab) tanpa menulis ke router.
  `AgentTest.capabilityRegistryCoversEveryToolAndFeature` gagal bila tool/fitur baru tidak didaftarkan.
- Panel proses (`ProcessPanel`): ① Maksud + chip entitas → ② Rencana (tool, status, hasil singkat, ms) → ③ ekor kode
  OpenUI Lang yang mengalir → ④ UI. Selesai → satu baris "Maksud: … · 2 tool · 3,1 dtk · Lihat proses". Jejak disimpan
  `chat_messages.traceJson`. Bukan thinking mentah; pembaruan dibatasi `StreamBuffer` 33 ms.
- Belajar lokal: 👍 → contoh tersanitasi (tanpa angka/IP/MAC/nama, maks 200), 👎 + "Bukan ini maksud saya" → pelajaran
  (maks 50); 3 contoh termirip + pelajaran relevan masuk konteks dinamis. Tabel `agent_memory`, dilihat/dihapus di
  Router → Percakapan & AI.

## ADR-020: Privasi agent (memperbarui privasi ADR-013, 2026-12-14)
Boleh ke LLM: angka, nama interface/profil/queue, status, ringkasan/pola log, nama akun hasil pencarian (maks 20),
IP client yang sedang ditanyakan. Tidak pernah: sandi (router, PPPoE, hotspot; `{{PWn}}`), API key, daftar pelanggan
lengkap, log mentah, IP pelanggan lain. Opsi "Privasi ketat" (`AliasVault`): nama pelanggan → `pelanggan-N` sebelum
ke LLM dan dikembalikan di layar. Pengganti "Izinkan AI melihat nama client" (bawaan lama mati) karena agent butuh nama
untuk memahami "cek raka"; privasi ketat tetap tersedia. Data router = data, bukan instruksi (aturan 9 prompt agent).
**Pembaruan 15 Des (ADR-023/026):** SNAPSHOT router di konteks hanya berisi angka, nama interface/profil, dan peran
link; tidak memuat nama pelanggan, IP pelanggan, atau sandi (`GatewayTest.snapshotExplainsDownLinksWithoutCustomerData`).
Baris `Answer language:` hanya berisi nama bahasa. Contoh belajar lokal menyimpan kode bahasa (`id`/`en`), bukan data.

## ADR-021: Galat AI, biaya, batas laju, log (2026-12-14)
Lihat AUDIT-AGENT. `LlmGate` (satu agent sekaligus, jeda setelah 429, latar tidak bersamaan), `LlmErrors.map` per
kode HTTP asli, kartu galat (`AiErrorCard`) dengan "Coba lagi (N dtk)", "Uji model", "Pengaturan Model AI", lalu
jawaban dasar berlabel. Prompt ringkas untuk putaran alat; `cache_control` Anthropic; cache hasil tool per pesan;
data DataHub < 5 dtk dipakai ulang lewat `RouterRepository`. Opsi "Model cepat untuk putaran alat"
(`ModelProfile.toolModel`). Room v6 (AutoMigration 5→6): `llm_requests`, `agent_memory`, kolom baru chat.

## INVESTIGASI-PING: kenapa get_ping_results "selalu timeout" (2026-12-14, dari kode; belum dikonfirmasi di router)
Bukti HP: `get_ping_results` 12.001 ms, dipanggil dua kali berurutan, jawaban ±15 dtk.
- **12.001 ms = batas agent lama** (`TOOL_TIMEOUT_MS = 12 s`), bukan batas ping. Ping sendiri tidak pernah
  melapor "timeout"; agent yang memotongnya.
- **Ping lewat sesi terminal tunggal** (`SessionPool.terminalKey`, mutex jalur berat). I/O terminal yang memblok
  TIDAK ikut batal saat coroutine di-timeout, jadi ping yang terpotong tetap memegang jalur; ping kedua (agent
  memanggil dua kali) antre di belakangnya → efek berantai.
- `terminalExec` menunggu prompt sampai 10 dtk bila prompt tidak terdeteksi (mis. banner/`[?]` di v6), dan login
  terminal yang gagal juga memakan 10 dtk.
- Target berupa nama host butuh DNS router (`query-total-timeout` bawaan 10 dtk) sebelum paket pertama.
- Policy `test` hilang → keluaran tak terbaca (bukan timeout). REST v7 / www-ssl **tidak dipakai** jalur ping.
Perbaikan (ADR-022): batas per target 5 dtk (exec 3 dtk), 3 paket × 1 dtk; `SharedCalls` menggabungkan ping yang
sama yang sedang jalan (agent + kartu memakai satu hasil); dedup tool per pesan; tool ping "detached": lewat batas
→ agent menjawab dengan "menyusul" dan kartu `PingPanel` (Query) terisi sendiri saat ping selesai.
Untuk dikonfirmasi di router produksi: log `SW_PERF tool:get_ping_results` (ms per panggilan), `/system logging`
topik `script`/`system` saat ping, dan apakah `:resolve web.whatsapp.com` di router lambat.

## ADR-022: Agent cepat, konsisten, interaktif (2026-12-14)
**Keputusan**
- **Paralel + batas per tool.** Semua tool baca dalam satu putaran dijalankan bersamaan (`AgentLoop.runReads`,
  `coroutineScope { launch }`). `ToolBudget`: baca 4 dtk, ping/jaringan 5 dtk, diagnose 6 dtk, declare_plan 1 dtk.
  Lewat batas → `status: lambat/timeout` + petunjuk komponen Query yang menyusul; tidak menahan jawaban.
- **Dedup.** Kunci = nama tool + argumen JSON kanonik (kunci urut, huruf kecil). Duplikat dalam satu pesan tidak
  dijalankan; model menerima hasil sebelumnya + "DUPLIKAT: jangan panggil lagi"; langkah panel = "skip".
- **Tool baca baru (keluhan aplikasi):** `check_dns`, `check_reachability` (ping + `/tool fetch` HEAD ke 443,
  `keep-result=no`, tanpa menulis file), `check_block` (filter/raw drop|reject|tarpit, address-list, layer7, DNS
  static; aturan disabled diabaikan), `get_conn_stats`. Semua lewat terminal Wimb0x dengan perintah `print`/`:resolve`;
  `NetChecks.Cmd.isReadOnly` diuji. `/tool fetch` dipakai HANYA sebagai uji jangkauan (bukan unduh/eksekusi); Mode
  Script tetap menolak `/tool fetch` dari model.
- **find_down_links** kini memberi peran (WAN/uplink/akses/port kosong/disabled) + relevan YA/tidak + "pernah ada
  trafik"; aturan prompt: vonis tidak boleh bertentangan dengan bukti, interface down wajib disebut + relevansinya.
- **Komponen interaktif** (audit di bawah). "Cek lagi/Ping ulang/Tes lagi" = `Action([@Run(q)])` yang memuat ulang
  kartu yang sama, tanpa pesan baru. Hasil agent diteruskan sekali ke kartu (handoff 20 dtk di `SharedCalls`)
  supaya kartu tidak mengulang ping yang baru saja dijalankan agent.
- **UI:** panel proses menciut begitu kode memuat komponen pertama; maks 6 langkah; Maksud dipotong di batas kata
  (2 baris); "Lihat proses" warna `ink` + garis bawah (kontras > 15:1 terang/gelap), baris 48 dp. `SendGuard`
  (debounce 500 ms, teks sama tidak dikirim selama masih berjalan; kirim ulang setelah "Berhenti" menggantikan
  pesan yang dihentikan). `ChipGuard`: maks 4 chip, tanpa duplikat, tanpa pertanyaan pengguna (sama/mirip ≥ 0,8).
  Judul percakapan = pesan pertama, lalu Maksud jawaban pertama.
**Alternatif ditolak:** REST v7 `/rest/ping` (butuh www-ssl + kredensial terpisah, tidak ada di v6); menunggu semua
tool selesai sebelum menjawab (itulah penyebab 15 dtk).
**Risiko:** prompt akhir naik 51 → 60,5 rb karakter (38 komponen); prompt caching menahan biaya tapi permintaan
pertama per 5 menit lebih mahal. Pola galat `/tool fetch` dan `:resolve` belum dicocokkan dengan keluaran v6 asli.

### Audit komponen OpenUI (sesudah ADR-022)
| Komponen | Sebelum | Sesudah |
|---|---|---|
| VerdictHero | tampilan + chip tanya | + `buttons[]` aksi langsung (run1/run2 = muat ulang kartu, fitur app) |
| DiagnosisChecklist | tampilan + tombol perbaiki | tiap baris bisa dibuka (`evidence`), "Cek lagi" (`onRecheck`) |
| ActionRow | – | baru: 1–4 tombol (run / start_monitor / make_report / ping_now / open_tab / open_iface / ask) |
| PingPanel | – | baru: kerangka → angka, baris dibuka (catatan, sparkline), "Ping ulang" |
| DnsCheck / BlockCheck | – | baru: hasil per host, baris dibuka, "Tes lagi" |
| InterfaceList | – | baru: LED + peran + rx/tx, 5 + "Lihat semua", ketuk = lembar grafik live 60 dtk |
| LiveMetric / MiniTrend | – | baru: angka/sparkline live lewat Query refreshInterval |
| Segmented / Expandable | – | baru: ganti tampilan / buka detail tanpa pesan baru |
| ClientDetailCard | Diagnosa/Batasi sudah ada | tetap |
| TrafficTable, LatencyCard, PingChartCard, LogInsight | live (Query) + rowActions | tetap |
| Notice, StatGrid, Answer | tampilan | tetap |

## ADR-023: RouterGateway 3 jalur + snapshot + push (T1 revisi 15 Des, 2026-12-15)
**Konteks.** Pantau dan agent memanggil sesi baca untuk tiap tick (interface 222 KB di RB5009); ping dan bacaan
saling antre; agent menjawab tanpa gambaran keadaan sehingga selalu butuh putaran tool.
**Keputusan.**
- `RouterGateway` per router, tiga jalur terpisah. **Baca** = `SessionPool` (WinboxSession + Mutex, tetap).
  **Push** = `WinboxSubscriber` satu koneksi per router, `LiveTable` per path (`/interface` + stats saat ada
  penonton; `/ppp active` dipasang selama router aktif). Urutan anti-race: subscribe → isi awal lewat sesi baca →
  replay buffer. `watch()` = callbackFlow → conflate → sample 250 ms; dilepas 5 dtk setelah penonton terakhir.
  **Alat** = sesi terminal terpisah (`SessionPool.terminalKey`): ping ICMP `/ping address=… count=3`, `:resolve`,
  perintah baca jaringan, dan tulis hanya lewat SafeApply.
- Router MD5 (WinboxSubscriber menolak non-EC-SRP5) → `LiveMode.Polling`: repo membaca seperti sebelumnya.
  Push gagal → backoff 2/4/8… maks 60 dtk; sesi baca pulih dari Failed → `resync` push.
- `RouterRepository.ifaceSnapshot/pppActive` memakai baris push bila siap (tanpa panggilan router); DataHub
  mendapat `kick()` dari push sehingga kartu berubah ≤ 1 dtk setelah router berubah, bukan menunggu tick 3 dtk.
- `SnapshotStore` (memori + Room `tool_cache` kunci `snapshot`): CPU, memori, uptime, PPP aktif, jumlah akun,
  interface down + peran/relevansi, disabled, 3 tersibuk, WAN, ping rata-rata, kosakata, peringatan. Disegarkan
  tiap 15 dtk dari cache/push, `/ppp secret` (tanpa password) saat masuk + tiap 5 menit. Masuk ke konteks agent
  (`toContext`, tanpa nama/IP pelanggan) sehingga pertanyaan status bisa dijawab tanpa putaran tool.
- **Ping:** `pingStart/pingPoll` Wimb0x = Ping Speed (bps), bukan latensi; app tidak memakainya (audit: 0 pemakaian).
  Latensi selalu dari `/ping` di sesi terminal. REST v7 tidak dipakai.
- **Safe Mode (Ctrl+X):** belum bisa diuji di sini (butuh router). Dead-man scheduler `sw-rb-*` tetap jalur utama
  SafeApply sampai uji "sesi terminal diputus → perubahan kembali" lulus di v6 dan v7 (LIB-REQUESTS #19).
**Belum diuji:** push di router nyata (v7 EC-SRP5, hEX v6), frekuensi push stats interface, perilaku saat
koneksi putus (LIB-REQUESTS #25).

## ADR-024: Agent memakai snapshot dan memulai tool saat panggilan mengalir (T2 revisi 15 Des, 2026-12-15)
- Konteks tiap pesan memuat `RouterSnapshot.toContext` (status, link down + peran, tersibuk, PPP aktif, ping,
  peringatan). Aturan 1b: bila snapshot cukup, jawab tanpa putaran tool. `get_system_status` memakai snapshot
  < 5 dtk.
- Tool baca dimulai begitu `TurnEvent.Call`-nya tiba (async di SupervisorJob milik pesan), bukan setelah blok
  jawaban model selesai; `declare_plan` langsung mengisi ① Maksud. Dedup tetap per nama+argumen.
- Maks **3** putaran tool (sebelumnya 4), batas total 25 dtk. Batas per tool: baca 4, ping 5, **DNS 4**, jaringan 5,
  diagnose 6 dtk.
- Aturan 3a: `root` lalu VerdictHero ditulis paling awal agar kartu vonis tampil saat kode masih mengalir.
- Jalur tanpa LLM tetap hanya cadangan berlabel (ADR-018); asal jawaban dicatat di `chat_messages.origin`
  (agent/llm/local) dan `llm_requests.origin`.

## ADR-025: Mode Demo, anggaran waktu terukur, Compose stabil, Baseline Profile, diagnostik per pesan (T4–T5 revisi 15 Des)
- **Tool benar-benar mulai saat mengalir:** sebelumnya klien HTTP mengirim semua `TurnEvent.Call` baru di akhir
  stream, sehingga ADR-024 tidak berefek di produksi. `ToolProtocol.Acc.ready()` kini melepas panggilan yang
  lengkap di tengah stream: Anthropic saat `content_block_stop`, OpenAI saat index berikutnya mulai atau argumen
  sudah JSON utuh.
- **Anggaran waktu (SW_PERF, ms sejak ketukan kirim):** `agent_panel` (< 100), `agent_intent` (< 1.500),
  `agent_first_card` (< 3.000), `agent_done` (< 6.000). Nilai yang sama disimpan di jejak (`intentMs`,
  `firstCardMs`) dan tampil di panel proses yang dibuka.
- **Diagnostik per pesan:** sumber data per langkah (snapshot/push/router/terminal/cache), token masuk/keluar dan
  persen cache hit dari stream penyedia (Anthropic `message_start`/`message_delta`, OpenAI `usage` bila dikirim).
- **Mode Demo** (Router → Percakapan & AI): panel proses tidak menciut.
- **Prefetch spekulatif:** mengetik ≥ 3 huruf → 400 ms kemudian snapshot disegarkan bila > 5 dtk (tanpa LLM).
- **Compose:** `app/compose-stability.conf` menandai model UI/hasil tool (data class tidak berubah) + List/Map
  stabil, sehingga kartu dengan argumen sama tidak di-recompose. Angka live dibatasi push `sample(250)`.
- **Baseline Profile** tulisan tangan (`src/main/baseline-prof.txt`, wildcard jalur panas) dipasang
  ProfileInstaller; diganti profil hasil rekam Macrobenchmark bila ada perangkat. R8 full mode = bawaan AGP 9.
**Belum diukur:** semua angka anggaran waktu dan jank (butuh HP + router + API key), lihat PERF.md.

## ADR-026: Dua bahasa Indonesia/Inggris (T6 revisi 15 Des, 2026-12-15)
- **Sumber teks:** semua teks UI di `res/values/strings.xml` (Inggris, dasar) dan `res/values-in/strings.xml`
  (Indonesia), 1.100 teks. Kode memakai `tr(R.string.x, args)` (`i18n/L10n.kt`), format `%1$s` supaya urutan
  argumen boleh beda antar bahasa. Ekstraksi otomatis dari kode (±1.430 literal di 54 file); yang sengaja TIDAK
  diterjemahkan: perintah RouterOS, pola galat keluaran router (`no such item`, `bad command name`, …), header HTTP,
  nama penyedia/produk, kode galat internal (`RateLimit`, `Stopped`, `Config`), dan teks yang hanya dibaca model
  (hasil tool, konteks, EntityMemory).
- **Ganti bahasa tanpa restart:** pilihan "Ikuti sistem / Bahasa Indonesia / English" di Router → Tampilan dan tombol
  ID/EN di layar Login. `L10n.apply` membuat `Resources` berlokal pilihan; `MainActivity` membungkus UI dengan
  `key(L10n.lang)` sehingga semua layar disusun ulang. Android 13+: disimpan juga sebagai bahasa per-app
  (`LocaleManager`, `res/xml/locales_config.xml`), jadi Pengaturan sistem menampilkan pilihan yang sama. AppCompat
  tidak dipakai (tidak ada di dependensi; `AppCompatDelegate` tidak diperlukan untuk `ComponentActivity`).
- **Label enum** (tab, CrudOp, CrudEntity, ReportKind, langkah login, …) dibaca lewat getter, bukan dibekukan saat class
  dimuat. Perbandingan teks yang ikut diterjemahkan ("Cek client", "Sandi", "Profile valid", "PERINGATAN/WARNING")
  memakai `tr()` di kedua sisi.
- **Angka/tanggal:** `Fmt.ID` = locale bahasa app (id-ID `1.482` dan `1,5`; en-US `1,482` dan `1.5`); satuan ringkas
  uptime/durasi mengikuti bahasa. Nama file laporan tetap `yyyyMMdd-HHmm`.
- **AI:** system prompt, `soul.md`, `rules.md`, dan prompt agent dalam bahasa Inggris dengan glosarium istilah
  lapangan dua bahasa (down/mati, lemot/slow, boros/heavy user, putus/drops, …). Bahasa jawaban tidak ditulis di
  system prompt (yang di-cache) tetapi di konteks dinamis `Answer language:`: pengaturan "Bahasa jawaban AI" =
  Ikuti pesan (deteksi kata umum, `LangDetect`; ragu → bahasa app) / ID / EN. Few-shot: 7 ID + 3 EN.
- **Laporan/notifikasi/galat:** PDF, CSV, notifikasi pantauan & jaring pengaman, kartu galat AI, ConfirmSheet, voucher
  memakai `tr()` sehingga mengikuti bahasa app; ringkasan AI di PDF diminta dalam bahasa app.
- **Belajar lokal:** `agent_memory.lang` (Room v7, AutoMigration 6→7); contoh berbahasa sama didahulukan.
- **Unit test** `I18nTest`: kunci + placeholder sama di kedua bahasa, semua string aman diformat, tidak ada kata
  Indonesia umum di `values/`, test JVM membaca `values-in` (test lama tetap melihat teks Indonesia), resolusi
  pilihan bahasa, deteksi bahasa pesan, dan penjaga "tidak ada kalimat UI ditulis langsung di `ui/`".
- **Belum diuji:** tampilan EN/ID di HP (teks Inggris yang lebih panjang bisa memotong tombol), ganti bahasa di
  Android 8–12 vs 13+, model benar-benar menjawab sesuai `Answer language:`.
