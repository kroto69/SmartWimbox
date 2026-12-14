# PRD — SmartWimbox

> App Android pintar untuk mengelola router MikroTik lewat percakapan.
> Jawaban AI tampil sebagai layar interaktif (OpenUI + Jetpack Compose),
> data diambil langsung dari router lewat protokol WinBox (library Wimb0x).

| | |
|---|---|
| Versi dokumen | 1.0 — 11 Desember 2026 |
| Target | Burn The Chat (OpenUI Buildathon), track **Application** |
| Batas submit internal | **19 Desember 2026, 23:00 WIB** (panitia tutup 20 Des, jam belum pasti) |
| Platform | Android (APK), Kotlin, Jetpack Compose |
| Library router | `github.com/kroto69/Wimb0x` (Kotlin, nol dependensi, TCP 8291) |
| Library UI generatif | OpenUI untuk Jetpack Compose (`com.openui:openui-compose`) |
| Pemilik produk | user (network engineer ISP) |
| Pelaksana | coding agent, mengikuti dokumen ini |

---

## 0. Cara memakai dokumen ini (untuk agent)

> **Urutan prioritas bila bertentangan: §26 > §25 > §24 > bagian lain.** §26 memuat temuan dari kode dan dokumentasi resmi OpenUI Kotlin 1.3.0 yang mengubah beberapa asumsi awal.

1. Kerjakan berurutan per **Fase** di §18. Jangan lompat fase sebelum kriteria terima fase sebelumnya lulus.
2. **§24 (Smart, mudah, bikin kembali) mengalahkan bagian lain bila bertentangan.** Baca §24 sebelum membangun UI.
   **§25 (multi-router, BYOK, performa) mengalahkan §5 A2/§5.4/§11.1/§15 soal backend dan form pengaturan.** Tampilan: `design/DESIGN.md`.
3. Setiap hal bertanda **[VERIFIKASI]** belum pasti. Uji dulu dengan spike kecil, catat hasilnya di `docs/DECISIONS.md`, baru bangun di atasnya.
4. **Dilarang data dummy di kode produksi.** Semua angka di layar berasal dari router. Data contoh hanya boleh di `@Preview` dan test, di source set terpisah (`src/debug` atau `src/test`).
5. Jangan mengubah source library Wimb0x di dalam repo app. Kalau library perlu diubah, catat di `docs/LIB-REQUESTS.md`.
6. Field router yang di Wimb0x ditandai `UNMAPPED` atau "arah belum terverifikasi" **tidak boleh ditebak**. Tampilkan "tidak tersedia" atau sembunyikan.
7. Commit kecil per fitur, pesan commit Bahasa Inggris singkat.

---

## 1. Ringkasan

Admin ISP mengelola ratusan sampai ribuan client PPPoE dari router MikroTik. WinBox kuat tetapi berbasis menu dan tabel. Di HP, mencari "siapa yang bikin link penuh" atau "kenapa client X tidak konek" butuh banyak langkah.

SmartWimbox membalik pola itu: admin cukup **bertanya**, dan app menjawab dengan **layar** (kartu, tabel, checklist, grafik) yang berisi data nyata dan tombol aksi. Perubahan ke router selalu lewat kartu konfirmasi yang menampilkan perintah RouterOS-nya.

### Tujuan lomba
Kriteria juri track Application: **kegunaan**, **kecocokan antarmuka**, **kerapian UX** (masing-masing 1–5). Maka MVP fokus pada sedikit skenario yang benar-benar berguna dan sangat rapi, bukan banyak fitur setengah jadi.

### Metrik sukses MVP
- 5 skenario demo (§4) berjalan end-to-end di HP fisik ke router sungguhan.
- Jawaban pertama mulai tampil (komponen pertama ter-render) < 3 detik setelah kirim, pada koneksi normal.
- Aksi jalur cepat (tombol, tanpa LLM) selesai < 1,5 detik.
- Nol crash selama rekaman demo.

---

## 2. Pengguna

**Persona utama: admin jaringan ISP kecil-menengah.**
- Mengelola router MikroTik campuran: RouterOS v6 (mis. RB750Gr3/hEX) dan v7 (mis. CCR2116, x86/CHR).
- Router inti melayani ±1.500 client PPPoE dengan profile seperti `PAKET-HEMAT`, `STANDART`, `VIP`, `Vip++`.
- Sering di lapangan, membuka app dari HP, butuh jawaban cepat dan aksi cepat.
- Paham istilah RouterOS; tidak perlu dijelaskan dasar-dasarnya.

**Pekerjaan yang ingin diselesaikan:**
1. "Router aman nggak sekarang?"
2. "Siapa yang bikin bandwidth penuh, dan batasi dia."
3. "Client X komplain nggak bisa internet, cek kenapa."
4. "Pantau jaringan sejam ke depan, kasih laporan."
5. "Tadi siapa saja yang putus-sambung?"

---

## 3. Prinsip produk

1. **Jawaban adalah layar.** Teks maksimal satu kalimat pengantar. Sisanya komponen.
2. **Data dulu, kesimpulan kemudian.** Model wajib memanggil tool sebelum menyimpulkan.
3. **AI mengusulkan, manusia memutuskan.** Model tidak punya akses tulis ke router. Semua perubahan lewat kartu konfirmasi dan tombol yang ditekan user.
4. **Jalur cepat tanpa LLM.** Tombol di layar memanggil router langsung. LLM hanya untuk memahami bahasa bebas dan menyusun layar.
5. **Warna = status.** Biru normal, kuning waspada, merah kritis, abu-abu nonaktif, hijau berhasil. Selalu disertai angka atau label.
6. **Bisa dibatalkan.** Setiap aksi tercatat dan punya tombol batal bila memungkinkan.
7. **Rahasia tetap di HP.** Password router dan secret PPPoE tidak pernah dikirim ke LLM.

---

## 4. Cakupan MVP

### 4.1 Skenario demo (wajib)

| ID | User bilang | Layar yang muncul | Aksi di layar |
|---|---|---|---|
| **S1** | "Gimana kondisi router?" | `StatGrid` (CPU, uptime, client online, trafik WAN) + `Notice` bila ada masalah | "Lihat client terboros", "Log terakhir" |
| **S2** | "Siapa yang paling boros bandwidth?" | `TrafficTable` 5 client teratas, bar berwarna menurut % batas profile | Ketuk baris → Batasi / Putus / Detail |
| **S3** | "Batasi budi-rt03 jadi 30 Mbps sejam" (atau dari tombol S2) | `ActionProposal`: target, batas, durasi, perintah RouterOS, dampak | Terapkan / Batal → `ActionResult` + Batalkan |
| **S4** | "Kenapa sari.h nggak bisa konek?" | `DiagnosisChecklist`: secret ada? disabled? sesi aktif? log gagal login? profile? | Aksi sesuai temuan (Enable secret, Lihat log) |
| **S5** | "Pantau trafik dan koneksi 1 jam, terus kasih laporan" | `MonitorCard` (berjalan) → setelah selesai `MonitorReport` | Hentikan, Lihat laporan |
| **S6** | "Buatkan dashboard: interface trafik tertinggi, ping ke 8.8.8.8 dan 1.1.1.1, latency, uptime" | `DashboardPreview` berisi widget dengan data asli | Simpan / Ubah / Buang → muncul di tab Pantau, tetap ada setelah app ditutup (detail §22) |
| **S7** | "Pakai tema gelap, aksen hijau, tampilan lebih padat" | `PrefsProposal` dengan pratinjau | Terapkan / Batal (detail §22.6) |

### 4.2 Layar app

Empat tab bawah (mockup referensi: canvas "MikroTik Co-pilot mockup"):

1. **Pantau** — beranda. Alert aktif, ringkasan router, kartu yang disematkan, monitor berjalan, laporan terbaru. Tidak memanggil LLM.
2. **Tanya** — chat. Setiap jawaban asisten adalah satu `OpenUIView`.
3. **Riwayat** — log aksi (siapa, kapan, perintah, hasil, tombol batal) dan daftar laporan monitor.
4. **Router** — daftar router, login, pilihan model AI (gratis/BYOK), toggle "Tanya dulu sebelum mengubah" (selalu ON di MVP, tidak bisa dimatikan).

### 4.3 Di luar cakupan MVP (jangan dikerjakan)
- Hotspot/voucher, firewall editor, routing, VLAN editor, script scheduler.
- Multi-user/role, sinkron cloud, akses jarak jauh lewat relay.
- Renderer OpenUI buatan sendiri (pakai renderer Compose resmi).
- iOS.
- Login via MAC address (Wimb0x hanya resolve MAC→IP via MNDP; boleh jadi fitur Fase 6 bila waktu ada).

---

## 5. Arsitektur

### 5.1 Gambaran

```
┌──────────────────────────── HP Android (APK) ────────────────────────────┐
│                                                                          │
│  UI Compose                                                              │
│   ├─ Tab Pantau / Riwayat / Router  (Compose biasa, data dari Room+repo) │
│   └─ Tab Tanya: ChatScreen                                               │
│        └─ per pesan asisten: OpenUIView(source, isStreaming, library,    │
│                                         onAction)                        │
│                                                                          │
│  Domain                                                                  │
│   ├─ ChatOrchestrator   : kirim pesan, terima stream SSE, tool loop      │
│   ├─ ToolRegistry       : @OpenUITool (BACA saja) → RouterRepository     │
│   ├─ ActionExecutor     : aksi TULIS, hanya dari onAction Custom         │
│   └─ MonitorEngine      : sampling di Foreground Service                 │
│                                                                          │
│  Data                                                                    │
│   ├─ RouterRepository   : satu WinboxSession per router, Mutex, reconnect│
│   ├─ Room               : routers, chats, actions, monitor_runs, samples │
│   └─ Keystore/DataStore : password router, API key                       │
│                                                                          │
└───────────────┬───────────────────────────────────────┬──────────────────┘
                │ TCP 8291 (WinBox, LAN/VPN)            │ HTTPS SSE
                ▼                                       ▼
        Router MikroTik v6/v7                  Backend tipis (OpenUI route)
                                                        │
                                                        ▼
                                                  LLM (OpenUI Cloud /
                                                  Claude / OpenAI / Gemini)
```

### 5.2 Keputusan arsitektur

| # | Keputusan | Alasan |
|---|---|---|
| A1 | Wimb0x dipanggil **di HP**, bukan di backend | Router ada di LAN/VPN yang dijangkau HP; tidak perlu server yang bisa melihat router |
| A2 | **DIGANTI oleh §25.** Panggilan LLM dari app langsung ke endpoint yang diisi user (BYOK). Backend tipis hanya opsional untuk mode gratis OpenUI Cloud | User memasukkan endpoint, API key, dan model sendiri; tanpa server perantara, lebih ringan dan privat |
| A3 | Tool **baca** dieksekusi di HP lewat `@OpenUITool` | Data router tidak lewat backend kecuali hasil yang perlu dibaca model |
| A4 | Tool **tulis tidak pernah** didaftarkan ke model | Model hanya bisa mengusulkan (`ActionProposal`). Eksekusi via `onAction` → `ActionExecutor` |
| A5 | Satu `WinboxSession` per router, dijaga `Mutex`, di `Dispatchers.IO` | `WinboxSession` tidak thread-safe (lihat ARCHITECTURE.md Wimb0x) |
| A6 | Nilai live (CPU, trafik) **di-poll**; tabel (secret, active) boleh `liveTable` | Subscribe Wimb0x hanya push perubahan struktural; counter tidak pernah di-push |
| A7 | Monitoring di **Foreground Service** | WorkManager periodik minimal 15 menit; sampling 10–60 detik butuh FGS |

### 5.3 ~~Jalur tool-call OpenUI Compose~~ (USANG: lihat §26.1 dan §26.2)

> Spike T1/T2 tidak diperlukan. Tool OpenUI adalah Query yang dijalankan renderer di HP, bukan tool loop LLM. Teks di bawah dipertahankan hanya sebagai riwayat.

Dokumentasi OpenUI Compose menunjukkan `@OpenUITool` dengan handler `suspend` di app, dan backend yang menyusun system prompt dari spec yang diekspor. Belum pasti bagaimana model di backend memicu tool yang dieksekusi di HP (apakah stream SSE membawa event tool-call yang dijawab app, lalu app melanjutkan ke backend).

**Spike Fase 1 wajib menjawab ini.** Ada dua kemungkinan:

- **Jalur T1 (diharapkan):** OpenUI menangani tool loop klien↔backend. App cukup mendaftarkan `openUITools { on(...) { ... } }`.
- **Jalur T2 (cadangan):** bila tool loop tidak didukung, pakai **prefetch berbasis intent**:
  1. App mengirim pesan ke backend dengan mode `classify` → model mengembalikan JSON `{intent, args}` (mis. `{"intent":"top_clients","args":{"limit":5}}`).
  2. App menjalankan tool lokal, lalu mengirim pesan kedua berisi hasil tool sebagai konteks → model menulis OpenUI Lang.
  3. Intent dibatasi ke daftar tool di §7. Intent tidak dikenal → model menjawab dengan `ChoiceChips`.

Catat keputusan di `docs/DECISIONS.md`.

### 5.4 Backend tipis (OPSIONAL, lihat §25.2)

> Jika bertentangan dengan §25, ikuti §25.

- Berasal dari `npx @openuidev/cli@latest create` (pilihan backend: Vercel AI SDK) atau route minimal Node/Kotlin.
- Satu endpoint: `POST /api/chat` → SSE. Frame `data:` berisi `delta` teks OpenUI Lang dan flag `done` (sesuai dokumentasi OpenUI Compose).
- System prompt = `soul.md` + `rules.md` + spec komponen (`openui-spec` hasil `./gradlew openuiExportSpec`) + konteks router dari app (§15).
- API key: default key OpenUI Cloud milik pengembang (untuk demo). Bila user mengisi BYOK, app mengirim header `X-LLM-Provider` dan `X-LLM-Key`; backend memakai key itu **tanpa menyimpan** dan tanpa log.
- Backend **tidak** menerima kredensial router.
- Untuk demo: backend jalan di laptop/VPS; app memakai `BACKEND_URL` dari `local.properties` (debug) atau setelan.

---

## 6. Alur

### 6.1 Pertanyaan bebas (jalur LLM)

1. User mengetik di tab Tanya → `ChatOrchestrator.send(text)`.
2. App menyusun `RouterContext` (§15.3) dan mengirim `{messages, routerContext}` ke backend.
3. Model memilih tool baca → app menjalankan handler → hasil (sudah disaring dari rahasia) dikembalikan ke model. (Jalur T1 atau T2, §5.3.)
4. Model menulis OpenUI Lang; app menambahkan setiap `delta` ke `source` pesan; `OpenUIView` recompose; `isStreaming=false` setelah `done`.
5. Pesan dan `source` final disimpan di Room (tabel `chat_messages`).

### 6.2 Tombol di layar (jalur cepat, tanpa LLM)

1. Komponen memicu `LocalOpenUITrigger` → `onAction(Custom(name, payload))`.
2. `ActionRouter` memetakan `name`:
   - aksi **baca** (mis. `open_client_detail`, `refresh`) → panggil repository, render komponen dari **template lokal** (string OpenUI Lang yang dibangun di Kotlin dari data), tambahkan sebagai pesan asisten baru tanpa LLM.
   - aksi **tulis** (mis. `limit_client`) → buka `ConfirmSheet` (lihat 6.3).
   - `ContinueConversation(message)` → kirim sebagai giliran user berikutnya ke LLM (jalur 6.1).

### 6.3 Aksi tulis dengan konfirmasi

1. Sumber aksi: tombol di komponen, atau `ActionProposal` dari model.
2. `ActionExecutor.prepare(action)` → validasi argumen, baca state router saat ini, hitung dampak, susun **perintah RouterOS setara** (untuk ditampilkan), simpan `pending_action` di memori.
3. Tampilkan `ConfirmSheet` (Compose native, bukan OpenUI) berisi target, nilai baru, durasi, perintah, dampak.
4. User tekan **Terapkan** → `ActionExecutor.execute(id)` → panggil fungsi `*Result` Wimb0x → `WriteResult.Ok/Err/Timeout`.
5. Verifikasi: baca ulang baris (atau `verifiedSet` untuk SET).
6. Simpan ke tabel `actions` (audit). Tampilkan `ActionResult` di chat dengan tombol **Batalkan** bila ada `undo`.
7. Aksi berdurasi (mis. limit 1 jam) → jadwalkan pembatalan otomatis (§9.3).

### 6.4 Monitoring

Lihat §10.

---

## 7. Tool baca (didaftarkan ke model)

Semua tool: `suspend`, jalan di `Dispatchers.IO`, lewat `RouterRepository` (Mutex). Timeout 8 detik per tool. Error dikembalikan sebagai objek `{error: "...", hint: "..."}`, **bukan** exception, supaya model bisa menampilkan `Notice`.

Semua hasil **disaring**: tidak ada password, secret, key. Nama client boleh.

### 7.1 `router_overview`
- **Args:** tidak ada.
- **Wimb0x:** `getSystemInfo()`, `getPppActive()` (jumlah), `getInterfaces()` via `getAllRows(INTERFACE, withStats=true)` untuk WAN, `getSystemHealth()` (opsional).
- **Return:**
```json
{
  "identity": "Core-1", "board": "CCR2116-12G-4S+", "version": "7.16",
  "uptimeSec": 1234567, "cpuLoad": 28, "freeMemKb": 812345,
  "pppActiveCount": 1482,
  "wan": {"name": "sfp-sfpplus1", "rxBps": 1230000000, "txBps": 210000000, "running": true},
  "health": [{"name": "temperature", "value": "48", "unit": "C"}],
  "unavailable": ["totalMemKb"]
}
```
- Catatan: `totalMemKb`, `totalHddKb` **UNMAPPED** di Wimb0x → jangan tampilkan persen memori; tampilkan free mem saja.
- WAN: nama interface WAN diambil dari setelan router di app (user memilih sekali saat setup). Bila belum diset, pilih interface non-PPPoE dengan rx terbesar dan tandai `"wanGuessed": true`.

### 7.2 `top_clients`
- **Args:** `limit` (int, default 5, maks 20), `direction` (`"download"`|`"upload"`, default download).
- **Wimb0x:** `getPppSessions()` (dari tabel interface dengan stats) + `getPppSecrets()` + `getPppProfiles()` + `parseRateLimitFirstPair(profile.rateLimit)`.
- **Perhitungan rate:**
  - Jika baris interface PPPoE memberi `txRateBps/rxRateBps` → pakai langsung.
  - Jika tidak → ambil dua sampel `txBytes/rxBytes` berjarak 2 detik, rate = Δbytes×8/Δt.
  - **Arah:** pakai `PppSession.txBytes` = download klien, `rxBytes` = upload klien (sesuai KDoc Wimb0x). **Jangan** pakai `PppActive.bytesA/B` (arah belum terverifikasi).
  - `trafficAvailable=false` → keluarkan dari ranking, hitung di `excludedCount`.
- **% batas:** rate / batas download profile. Profile tanpa rate-limit → `limitBps=null`, `pct=null`.
- **Return:**
```json
{
  "sampledAt": "2026-12-11T17:05:03+07:00",
  "totalActive": 1482, "excludedCount": 3,
  "clients": [
    {"name": "budi-rt03", "profile": "VIP", "rateBps": 92000000, "limitBps": 100000000,
     "pct": 92, "uploadBps": 9000000, "remoteAddress": "10.10.2.87", "uptimeSec": 97200}
  ]
}
```
- **Performa:** 1.500 sesi = 1.500 baris interface. Ukur waktu `getAllRows(INTERFACE, withStats=true)` di CCR2116 pada Fase 2. Bila > 3 detik, cache hasil 5 detik di repository.

### 7.3 `client_detail`
- **Args:** `name` (string, wajib).
- **Wimb0x:** `getPppSecrets()` (cari name), `getPppActive()`/`getPppSessions()` (sesi), `getPppProfiles()`, `getQueues()` (queue yang menarget remote address atau bernama `sw-<name>`), `getLogs()` (filter message berisi name, 20 terakhir).
- **Return:** `secret {name, profile, service, disabled, comment}` (tanpa password), `session {online, remoteAddress, callerId, uptimeSec, rateDownBps, rateUpBps} | null`, `queues[]`, `recentLogs[]`.
- Nama tidak ditemukan → `{error:"not_found", suggestions:[3 nama terdekat]}` (Levenshtein, dari daftar secret).

### 7.4 `diagnose_client`
- **Args:** `name`.
- **Logika (deterministik di Kotlin, bukan di LLM):** kembalikan daftar cek berurutan, tiap cek `{id, label, status: ok|warn|fail|unknown, detail, fixAction?}`:
  1. `secret_exists` — secret ada.
  2. `secret_enabled` — tidak disabled. fail → `fixAction: enable_secret`.
  3. `profile_valid` — profile ada di daftar profile.
  4. `session_active` — ada di PPP active.
  5. `login_errors` — log 1 jam terakhir mengandung name + pola gagal (`authentication failed`, `login failed`, `no response`, `disconnected`). Pola dalam konstanta, mudah diubah.
  6. `flapping` — jumlah log connect/disconnect name ≥ 5 dalam 1 jam → warn.
  7. `queue_limit` — ada queue `sw-<name>` aktif → warn "sedang dibatasi SmartWimbox", `fixAction: remove_limit`.
- Model hanya menyajikan hasilnya dan merangkum penyebab paling mungkin.

### 7.5 `interface_traffic`
- **Args:** `name` (opsional; kosong = semua interface fisik + bridge + vlan, tanpa `<pppoe-*>`).
- **Wimb0x:** `getAllRows(INTERFACE, withStats=true)` → `parseInterfaceRow`.
- **Return:** `[{name, type, running, rxBps, txBps, speed, disabled}]`.

### 7.6 `recent_logs`
- **Args:** `topic` (opsional: `ppp`, `system`, `error`, `critical`), `contains` (opsional), `limit` (default 20, maks 50).
- **Wimb0x:** `getLogs()`; filter di Kotlin.
- **Return:** `[{time, topics, message}]` terbaru dulu. Saring pesan yang mengandung kata `password`.

### 7.7 `ppp_events`
- **Args:** `sinceMinutes` (default 60).
- **Sumber:** log PPP dari router + sampel monitor lokal bila ada. Kelompokkan per client: jumlah connect, disconnect, terakhir terlihat.
- **Return:** `{windowMin, totalDisconnects, topFlapping: [{name, disconnects, lastAt}]}`.

### 7.8 `monitor_status`
- **Args:** tidak ada. **Sumber:** Room. **Return:** monitor berjalan + 3 laporan terakhir (ringkas).

### 7.9 `propose_action` (tool khusus, tidak menyentuh router)
- Dipakai model untuk **mengusulkan** perubahan. Handler hanya memvalidasi dan mengisi data nyata, **tidak mengeksekusi**.
- **Args:** `type` (`limit_client`|`remove_limit`|`disconnect_client`|`enable_secret`|`disable_secret`|`start_monitor`), `target`, `params` (objek).
- **Return:** objek `proposal {id, type, target, before, after, commandPreview, impact, reversible}` yang lalu dirender model dengan komponen `ActionProposal`. Tombol "Terapkan" di komponen membawa `proposal.id`.

---

## 8. Komponen OpenUI (`@OpenUIComponent`)

> **Tampilan: baca `design/DESIGN.md` dulu.** Katalog komponen final, aturan "tanpa props gaya", dan token ada di sana (`design/reference/design-system.html` + `design/kotlin/*.kt`). Tabel di bawah menjelaskan perilaku dan data; jika nama atau props berbeda dengan DESIGN.md §3, ikuti DESIGN.md. Komponen tambahan dari desain v2: `VerdictHero`, `BriefCard`, `LatencyCard`, `LogInsight`, `DashboardPreview`.

Aturan umum:
- Setiap komponen punya **KDoc** 1–2 kalimat: *apa* dan *kapan dipakai*. Model membaca KDoc ini.
- Default props harus konstanta (batasan OpenUI).
- Semua aksi lewat `LocalOpenUITrigger` dengan `Custom(name, payload)` sesuai §9.
- Warna diambil dari `StatusColor` (enum: `NORMAL, WARN, CRITICAL, OFF, OK`) yang dipetakan ke tema; komponen menerima `status` sebagai string enum, bukan hex.
- Mendukung tema terang dan gelap.
- Target sentuh ≥ 48dp. Font angka tabular.
- Saat `isStreaming`, komponen yang datanya belum lengkap menampilkan skeleton.

| Komponen | Props | KDoc (ringkas) |
|---|---|---|
| `StatGrid` | `title: String`, `items: List<StatItem{label, value, unit?, status}>` (2–6) | Ringkasan angka kondisi router. Pakai untuk "kondisi router", "router aman?" |
| `TrafficTable` | `title`, `live: Boolean`, `rows: List<TrafficRow{name, badge?, valueText, limitText?, pct?, status, detail?}>`, `footer?`, `rowActions: List<String>` | Daftar client/interface diurutkan menurut trafik, dengan bar % batas. Baris bisa diketuk untuk aksi |
| `ClientDetailCard` | `name, profile, online, fields: List<KV>, status` | Detail satu client PPPoE |
| `DiagnosisChecklist` | `title, checks: List<Check{label, status, detail?, fixAction?, fixLabel?}>`, `summary` | Hasil diagnosa langkah demi langkah dengan tombol perbaikan per cek |
| `TrendChart` | `title, unit, points: List<Point{t, v}>`, `threshold?` | Grafik garis tren waktu (trafik, sesi putus). Maks 120 titik |
| `MonitorCard` | `runId, title, progressPct, remainingText, metrics: List<StatItem>` | Monitoring yang sedang berjalan. Tombol Hentikan dan Lihat |
| `MonitorReport` | `runId, title, period, highlights: List<String>, stats: List<StatItem>`, `topClients?` | Laporan hasil monitoring |
| `ActionProposal` | `proposalId, title, target, before, after, commandPreview, impact, reversible` | Usulan perubahan ke router. Tidak pernah mengubah apa pun sampai user menekan Terapkan |
| `ActionResult` | `actionId, ok, message, undoAvailable` | Hasil eksekusi aksi |
| `Notice` | `level: info|warn|critical, text` | Peringatan atau info penting satu-dua kalimat |
| `ChoiceChips` | `prompt?, options: List<String>` | Pertanyaan balik / saran pertanyaan lanjutan. Ketuk = `ContinueConversation(option)` |

Setelah komponen jadi: jalankan `./gradlew openuiExportSpec`, salin spec ke backend, pastikan nama di `soul.md` §3 sama persis.

### 8.1 Template lokal (jalur cepat)

`LocalScreens.kt` membangun string OpenUI Lang dari data untuk aksi tanpa LLM (refresh, buka detail, hasil aksi). Format harus sama dengan yang dihasilkan model. **[VERIFIKASI]** sintaks OpenUI Lang dari dokumentasi/spec; buat unit test yang mem-parse template lokal dengan parser OpenUI.

---

## 9. Aksi (`onAction`)

### 9.1 Daftar aksi

| `Custom.name` | Payload | Jenis | Konfirmasi |
|---|---|---|---|
| `refresh` | `{screen}` | baca | tidak |
| `open_client_detail` | `{name}` | baca | tidak |
| `open_logs` | `{contains?}` | baca | tidak |
| `pin_card` | `{query, component}` | lokal | tidak |
| `limit_client` | `{name, downBps, upBps, durationMin?}` | tulis | **ya** |
| `remove_limit` | `{name}` | tulis | **ya** |
| `disconnect_client` | `{name}` | tulis | **ya** |
| `enable_secret` / `disable_secret` | `{name}` | tulis | **ya** |
| `apply_proposal` | `{proposalId}` | tulis | **ya** (buka ConfirmSheet dari proposal) |
| `undo_action` | `{actionId}` | tulis | **ya** |
| `start_monitor` | `{metrics, durationMin, intervalSec}` | lokal | **ya** (izin notifikasi + baterai) |
| `stop_monitor` | `{runId}` | lokal | tidak |

Payload aksi tulis **selalu divalidasi ulang** di `ActionExecutor` terhadap state router terkini. Jangan percaya angka dari model.

### 9.2 Implementasi aksi tulis dengan Wimb0x

**`limit_client`**
1. Cari sesi aktif `name` → `remoteAddress`. Tidak online → tolak dengan pesan "client offline, limit queue butuh IP aktif".
2. Cek queue `sw-<name>` yang sudah ada → kalau ada, `setQueueResult(id, QueueInput(upMaxBps, downMaxBps, comment))`; kalau tidak, `addQueueResult(QueueInput(name="sw-<name>", target="<ip>/32", upMaxBps=…, downMaxBps=…, comment="SmartWimbox until <ISO> by app"))`.
3. Baca ulang `getQueues()` → pastikan ada dan nilainya benar.
4. `commandPreview`: `/queue simple add name=sw-<name> target=<ip>/32 max-limit=<up>/<down> comment="..."`.
5. **[VERIFIKASI] urutan queue:** PPP membuat queue dinamis `<pppoe-<name>>` dari rate-limit profile. Queue simple diproses berurutan; queue baru di bawah queue dinamis mungkin **tidak berpengaruh**. Uji di hEX (v6) dan CCR/CHR (v7). Jika tidak efektif, opsi: (a) tambahkan dengan `place-before` lewat terminal `terminalExec("/queue simple add ... place-before=0")`, atau (b) ubah pendekatan ke mengganti profile sementara (`setPppSecretResult` profile lain + disconnect). Catat hasil di DECISIONS.md.

**`remove_limit`** → `getQueues()` cari `sw-<name>` → `removeQueueResult(rowId)`.

**`disconnect_client`** → **[VERIFIKASI]** Wimb0x belum punya fungsi khusus. Coba `removeRow(WinboxPaths.PPP_ACTIVE, active.rowId)`. Jika gagal, fallback terminal: `openTerminal()` → `terminalExec(sid, "/ppp active remove [find name=\"<escaped>\"]")` memakai `escapeTerminalArg`. Undo: tidak ada (client akan reconnect sendiri) → `reversible=false`.

**`enable_secret` / `disable_secret`** → `getPppSecrets()` cari → `setPppSecretResult(rowId, PppSecretInput(disabled=…))` atau `verifiedSet`. Undo = kebalikannya.

**Aturan Wimb0x yang wajib dipatuhi:**
- SET/REMOVE **harus** memakai `rowId` (`0xFE0001`) dari `getAllRows`. Menarget nama diam-diam tidak berefek.
- Pakai varian `*Result` untuk dapat `WriteResult.Ok/Err/Timeout`; tampilkan pesan `Err` apa adanya.

### 9.3 Pembatalan terjadwal
- Aksi dengan `durationMin` → simpan `expiresAt` di tabel `actions`.
- `WorkManager` OneTimeWork dengan delay = durasi menjalankan `undo`. Bila HP mati/tak terjangkau saat itu, jalankan saat app berikutnya terkoneksi ke router (cek `actions` yang kedaluwarsa saat connect).
- Comment queue memuat waktu kedaluwarsa, supaya admin di WinBox juga tahu.

### 9.4 Audit
Tabel `actions`: `id, routerId, type, target, paramsJson, commandPreview, status (pending|ok|err|timeout|undone), resultMessage, createdAt, executedAt, expiresAt, undoOf`.

---

## 10. Monitoring (S5)

### 10.1 Perilaku
- Dibuat dari chat ("pantau X selama Y") lewat `propose_action(type=start_monitor)` → user konfirmasi.
- Juga bisa dibuat dari tab Pantau (tombol "Pantau").
- Berjalan di **Foreground Service** (`foregroundServiceType="dataSync"`) dengan notifikasi tetap: "Memantau Core-1 · sisa 42 menit" + tombol Hentikan.
- Tetap jalan saat app ditutup. Satu monitor aktif per router di MVP.
- Durasi 1 menit–24 jam. Interval default 30 detik (min 10, maks 300).

### 10.2 Metrik per sampel
| Metrik | Sumber Wimb0x |
|---|---|
| `cpuLoad` | `getSystemInfo().cpuLoad` |
| `wanRxBps`, `wanTxBps` | interface WAN, withStats (rate atau delta bytes) |
| `pppActiveCount` | `getPppActive().size` |
| `topClients` (5) | seperti `top_clients`, tiap 5 sampel saja (hemat) |
| `pppDisconnects` | selisih daftar nama aktif antar sampel (hilang = putus, muncul = sambung) |

### 10.3 Penyimpanan
Room: `monitor_runs(id, routerId, metricsJson, intervalSec, startedAt, endsAt, status, reportJson)`, `monitor_samples(runId, t, cpu, wanRx, wanTx, pppActive, extraJson)`. Hapus sampel > 7 hari.

### 10.4 Laporan
- Disusun **deterministik di Kotlin** saat run selesai: rata-rata/puncak CPU dan WAN (dengan jam puncak), min/maks client aktif, total putus, 5 client paling sering putus, 5 client trafik tertinggi, celah data (koneksi router terputus berapa lama).
- Disimpan sebagai `reportJson`. Ditampilkan dengan template lokal `MonitorReport` (tanpa LLM).
- Notifikasi lokal "Laporan siap" → buka app ke laporan.
- Opsional: tombol "Jelaskan" di laporan → kirim `reportJson` ke LLM untuk ringkasan naratif + rekomendasi.

### 10.5 Ketahanan
- Router putus → reconnect dengan backoff 5s, 10s, 20s, maks 60s; tandai celah di sampel.
- Minta izin `POST_NOTIFICATIONS`. Tampilkan layar edukasi untuk mengecualikan optimasi baterai (MIUI/ColorOS/FuntouchOS) dengan tombol ke pengaturan sistem.

---

## 11. Layar non-chat (Compose biasa)

### 11.1 Router (setup)
- Form: nama, host/IP, port (default 8291), username, password, nama interface WAN (dropdown setelah login pertama).
- Tombol **Uji koneksi** → `WinboxSession.connect()` + `login()` → tampilkan `sessionMode` (EC-SRP5/AES atau legacy/MD5), versi, board.
- Discover (opsional Fase 6): `MndpDiscovery` untuk menemukan router di LAN.
- Password disimpan terenkripsi (Android Keystore + EncryptedFile/DataStore).
- Form multi-router dan form model AI: **lihat §25** (menggantikan butir ini). Referensi visual: `design/reference/router-ai-form.html`.

### 11.2 Pantau
- **Tab Pantau = dashboard aktif** (§22). App membawa satu dashboard bawaan "Ringkasan"; user bisa punya beberapa dashboard (pemilih di atas layar) dan mengubahnya lewat chat.
- **Urutan Ringkasan (V4, Prompt B/C):** Sistem (`system_info`: CPU + meter, memori, uptime "sejak", suhu bila board melaporkan; baris board · RouterOS · IP + salin) → Client & jaringan (`network_summary`: jumlah client online dari sesi PPP dinamis, total WAN, ping rata-rata dari kartu Ping) → Trafik terbesar (`traffic_live`: interface/VLAN tersibuk dengan histeresis 20 % × 2 bacaan, min. 10 dtk; kunci manual; grafik 60 dtk dari selisih counter byte) → Ping (`ping_live`: target per router di Room, maks 6, ping dari router tiap 10 dtk, 3 paket) → Brief. Kartu vonis "Jaringan stabil" dan daftar "Pemakaian teratas" tidak lagi ada di Pantau (VerdictHero tetap untuk Tanya dan laporan).
- Kartu alert (aturan lokal): CPU > 85% selama 1 menit, WAN > 90% kapasitas yang diisi user, client ≥ 90% batas > 10 menit, lonjakan putus > 2× rata-rata jam sebelumnya.
- Ringkasan `StatGrid` di-refresh tiap 5 detik saat layar terlihat (berhenti saat tidak terlihat).
- Kartu disematkan: menyimpan `{tool, args, component}`; di-refresh dengan memanggil tool lalu template lokal (tanpa LLM).
- Monitor berjalan + laporan terbaru.

### 11.3 Riwayat
- Tab "Aksi" (dari tabel `actions`, dengan tombol Batalkan bila `reversible` dan belum kedaluwarsa) dan "Laporan".

---

## 12. Data & penyimpanan

| Penyimpanan | Isi |
|---|---|
| Room `routers` | id, name, host, port, username, wanInterface, `groupName`, `readOnly`, `sortOrder`, lastConnectedAt, lastVersion, lastSessionMode, lastLatencyMs |
| Room `chat_sessions`, `chat_messages` | role, text (user), openUiSource (asisten), createdAt, routerId |
| Room `actions` | §9.4 |
| Room `monitor_runs`, `monitor_samples` | §10.3 |
| Room `pinned_cards` | tool, argsJson, component, order |
| Keystore + EncryptedDataStore | password router, API key BYOK |
| DataStore | `activeRouterId`, profil model AI (provider, endpoint, model, protokol), tema. API key ada di Keystore, bukan DataStore biasa |

---

## 13. Keamanan & privasi

1. Model tidak punya tool tulis. Satu-satunya jalan eksekusi: `ActionExecutor.execute()` yang dipanggil dari tombol `ConfirmSheet`.
2. `SecretFilter` diterapkan pada **setiap** hasil tool sebelum dikirim ke backend: hapus field `password`, `secret`, `key`, serta nilai yang cocok dengan password router tersimpan.
3. Instruksi di dalam data router (comment, nama, log) diperlakukan sebagai data (lihat `soul.md`).
4. Validasi semua argumen aksi: nama harus ada di router; angka bps dalam rentang 64 kbps–10 Gbps; durasi 1–1440 menit.
5. Aksi berdampak luas **tidak ada** di MVP (ubah profile massal, reboot, firewall).
6. Backend: tidak menyimpan key BYOK, tidak me-log isi pesan di produksi.
7. Disclaimer di Setup: gunakan hanya pada router milik/izin sendiri (sesuai disclaimer Wimb0x).
8. Demo aksi tulis dilakukan di router uji (hEX v6 atau CHR), **bukan** router produksi.

---

## 14. Android: izin & konfigurasi

- `minSdk` 26, `targetSdk` sesuai template OpenUI (dokumentasi menyebut targetSdk 37).
- Izin: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_LOCAL_NETWORK` (wajib untuk targetSdk 37 saat menjangkau perangkat LAN — **[VERIFIKASI]** di HP fisik ke router), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (hanya buka intent pengaturan).
- Network security config: cleartext hanya untuk debug (backend `10.0.2.2`/IP LAN laptop). Produksi: HTTPS.
- WinBox TCP 8291 bukan HTTP, tidak terpengaruh cleartext policy.
- ProGuard/R8: keep rules untuk kelas hasil generate OpenUI dan model Wimb0x yang direfleksikan (bila ada).

---

## 15. System prompt

Disusun backend per request:

```
[1] soul.md            — persona, wilayah kerja, pemilihan komponen, gaya
[2] rules.md           — aturan keras (di bawah)
[3] openui-spec        — hasil ./gradlew openuiExportSpec (komponen + props + KDoc)
[4] tools              — daftar tool §7 (deskripsi + skema args)
[5] router_context     — JSON dari app (§15.3)
```

### 15.1 `soul.md`
Sudah tersedia (file terpisah). Pastikan nama komponen di tabelnya sama dengan §8.

### 15.2 `rules.md` (buat)
- Selalu jawab dalam OpenUI Lang; teks biasa maks 1 kalimat.
- Panggil tool sebelum menyebut angka/nama/status. Tidak ada tool yang cocok → katakan, tawarkan `ChoiceChips`.
- Perubahan → hanya `propose_action` lalu `ActionProposal`. Jangan pernah menyatakan perubahan berhasil.
- Maksimal 3 komponen utama per jawaban; akhiri dengan 1–3 aksi lanjutan.
- Gunakan `status` sesuai ambang: `pct ≥ 90` CRITICAL, `70–89` WARN, lainnya NORMAL.
- Format angka Indonesia (1.482; 1,23 Gbps); satuan selalu ditulis.
- Di luar topik router MikroTik → tolak satu kalimat + `ChoiceChips` berisi 3 contoh pertanyaan yang didukung.

### 15.3 `router_context` (dikirim app setiap pesan)
```json
{
  "now": "2026-12-11T17:05:00+07:00",
  "router": {"name": "Core-1", "version": "7.16", "board": "CCR2116-12G-4S+", "ros": 7},
  "wanInterface": "sfp-sfpplus1",
  "profiles": ["PAKET-HEMAT", "STANDART", "VIP", "Vip++"],
  "activeMonitor": null,
  "locale": "id-ID"
}
```
Tidak ada kredensial. Daftar profile di-cache 10 menit.

---

## 16. Catatan teknis Wimb0x (wajib dibaca agent)

Sumber: README, `docs/ARCHITECTURE.md`, `docs/HANDLERS.md`, `ROADMAP.md`, `src/main/kotlin/tik/foundation/winbox/*`.

| Topik | Fakta | Konsekuensi untuk app |
|---|---|---|
| Koneksi | `WinboxSession(host, port).connect(); login(user, pass)`; EC-SRP5 dulu, fallback MD5 setelah ≥3 dtk diam | Login v6 lama bisa makan >3 dtk. Tampilkan progres. `sessionMode` bisa berbeda antar koneksi |
| Thread-safety | `WinboxSession` **tidak** thread-safe | Satu sesi per router di `RouterRepository`, semua akses lewat `Mutex` |
| Baca tabel | `getAllRows(path, withStats)` + typed: `getPppSecrets`, `getPppProfiles`, `getPppActive`, `getPppSessions`, `getInterfaces`, `getQueues`, `getLogs`, `getSystemInfo`, `getSystemHealth`, `getNeighbors` | Pakai typed reader bila ada |
| Counter trafik | `withStats=true` mengisi tx/rx bytes & rate interface | Tidak pernah di-push → poll |
| Arah trafik PPP | `PppSession.txBytes` = download klien, `rxBytes` = upload; `PppActive.bytesA/B` arah **belum terverifikasi** | Pakai `PppSession` |
| Resource | `[24,2]` singleton, tidak bisa subscribe | Poll 2–5 dtk saat dibutuhkan |
| Field unmapped | total memory, total/free HDD, last-logged-out secret | Jangan tampilkan / tulis "tidak tersedia" |
| Tulis | `add/set/remove*Result` → `WriteResult`; `verifiedSet` untuk SET terverifikasi | Pakai `*Result` |
| Target tulis | wajib `rowId` (`0xFE0001`) | Selalu cari row lewat getAllRows dulu |
| Subscribe | `WinboxSubscriber` + `liveTable` (koneksi TCP terpisah), hanya EC-SRP5 | Opsional untuk daftar secret/active; MVP cukup polling |
| Terminal | `openTerminal()`, `terminalExec(sid, cmd)`, `escapeTerminalArg` | Fallback untuk aksi tanpa typed API |
| Disconnect PPP | tidak ada fungsi khusus | §9.2 [VERIFIKASI] |
| Build | Kotlin JVM 2.1.20, JDK 17, nol dependensi | Masuk ke app sebagai modul |

### 16.1 Cara memasukkan Wimb0x ke proyek
Pilihan urut preferensi:
1. **Git submodule** di `libs/Wimb0x` + `includeBuild("libs/Wimb0x")` di `settings.gradle.kts`, dependensi `implementation("tik.foundation:Wimb0x")` (sesuaikan group/name dengan proyek library). **[VERIFIKASI]** plugin `kotlin("jvm")` library kompatibel dengan versi Kotlin/AGP app.
2. Bila konflik versi Kotlin: build JAR library (`./gradlew jar`) dan taruh di `app/libs/`.

---

## 17. Struktur proyek

```
SmartWimbox/
├── settings.gradle.kts         # includeBuild("libs/Wimb0x")
├── build.gradle.kts
├── libs/Wimb0x/                # git submodule
├── backend/                    # hasil openui create (Vercel AI SDK) + prompts/
│   └── prompts/{soul.md, rules.md, openui-spec.*}
├── docs/
│   ├── PRD.md                  # dokumen ini
│   ├── DECISIONS.md            # hasil [VERIFIKASI]
│   ├── LIB-REQUESTS.md
│   └── DEMO-SCRIPT.md
└── app/src/main/java/id/smartwimbox/
    ├── App.kt, MainActivity.kt
    ├── ui/
    │   ├── theme/ (Color.kt: StatusColor, Theme.kt terang+gelap)
    │   ├── nav/ (BottomBar: Pantau, Tanya, Riwayat, Router)
    │   ├── chat/ (ChatScreen, ChatViewModel, MessageBubble)
    │   ├── confirm/ (ConfirmSheet)
    │   ├── monitor/ (MonitorScreen, ReportScreen)
    │   ├── history/ ; setup/
    │   └── openui/
    │       ├── components/ (StatGrid.kt, TrafficTable.kt, … §8)
    │       ├── Library.kt   # OpenUILibrary(AppOpenUI, root = …)
    │       └── LocalScreens.kt
    ├── domain/
    │   ├── ChatOrchestrator.kt, ActionRouter.kt, ActionExecutor.kt
    │   ├── tools/ (RouterTools.kt: @OpenUITool + handler)
    │   ├── diagnose/ (Diagnoser.kt)
    │   ├── monitor/ (MonitorEngine.kt, ReportBuilder.kt)
    │   └── SecretFilter.kt
    ├── data/
    │   ├── router/ (RouterRepository.kt, RateCalculator.kt)
    │   ├── llm/ (BackendClient.kt: OkHttp SSE)
    │   ├── db/ (Room entities, DAO)
    │   └── secure/ (KeystoreStore.kt)
    └── service/ (MonitorService.kt — Foreground Service)
```

Dependensi utama: Compose BOM terbaru, Material 3, Navigation Compose, Room + KSP, DataStore, WorkManager, OkHttp (SSE), kotlinx-serialization, plugin `com.openui` (versi dari dokumentasi, mis. 1.3.0).

---

## 18. Rencana kerja

Tanggal WIB. Setiap fase punya **kriteria terima**; jangan lanjut sebelum lulus.

### Fase 0 — Persiapan (11 Des malam)
- [ ] `npx skills add thesysdev/skills`; `npx @openuidev/cli@latest generate-api-key`.
- [ ] Buat proyek Android dari template/dokumentasi OpenUI Compose; tambahkan Wimb0x sebagai submodule.
- [ ] Siapkan router uji (hEX v6) dan akses ke router v7 (CHR/x86 atau CCR) dengan user terbatas.
- **Terima:** app kosong ter-install di HP fisik; `./gradlew build` lulus.

### Fase 1 — Spike (12 Des)
- [ ] `OpenUIView` dengan source OpenUI Lang hardcode + 1 komponen `StatGrid` tampil.
- [ ] Backend `/api/chat` streaming ke app; teks bertahap ter-render.
- [ ] `RouterRepository` login ke hEX dan v7 dari HP fisik; `getSystemInfo()` tampil di layar debug.
- [ ] Jawab §5.3 (T1/T2), izin `ACCESS_LOCAL_NETWORK`, sintaks OpenUI Lang untuk template lokal. Tulis di DECISIONS.md.
- **Terima:** pertanyaan "kondisi router" → `StatGrid` berisi data asli dari router, ter-stream.

### Fase 2 — Tool baca + S1, S2 (13–14 Des)
- [ ] Tool §7.1, 7.2, 7.3, 7.5, 7.6 + `SecretFilter` + unit test perhitungan rate.
- [ ] Komponen `StatGrid`, `TrafficTable`, `ClientDetailCard`, `Notice`, `ChoiceChips`.
- [ ] `soul.md` + `rules.md` + spec di backend.
- [ ] Ukur waktu `top_clients` pada 1.500 sesi (CCR2116, baca saja).
- **Terima:** S1 dan S2 lulus di v6 dan v7; menolak pertanyaan di luar topik dengan `ChoiceChips`.

### Fase 3 — Aksi + S3 (15 Des)
- [ ] `ActionRouter`, `ActionExecutor`, `ConfirmSheet`, `ActionProposal`, `ActionResult`, tabel `actions`, undo, pembatalan terjadwal.
- [ ] `limit_client`, `remove_limit`, `enable/disable_secret`, `disconnect_client` + uji [VERIFIKASI] urutan queue dan disconnect di router uji.
- **Terima:** S3 lulus; batal mengembalikan kondisi; tidak ada jalur eksekusi tanpa ConfirmSheet (cek dengan test).

### Fase 4 — Diagnosa + monitoring, S4, S5 (16 Des)
- [ ] `diagnose_client`, `DiagnosisChecklist`.
- [ ] `MonitorService`, `MonitorEngine`, `ReportBuilder`, `MonitorCard`, `MonitorReport`, notifikasi.
- **Terima:** S4 lulus; S5 versi 2 menit lulus dengan app ditutup selama monitoring.

### Fase 5 — Pantau, Riwayat, Router, polish (17 Des)
- [ ] Tab Pantau (alert lokal, sematkan), Riwayat, Router (setup, BYOK + Uji).
- [ ] Tema gelap, skeleton saat streaming, state error/offline, ikon app, nama app.
- [ ] Bersihkan log debug; build release APK.
- **Terima:** seluruh checklist §19 lulus.

### Fase 6 — Demo & submit (18–19 Des)
- [ ] Rekam video ±60 dtk sesuai §20.
- [ ] README repo: deskripsi, arsitektur singkat, cara build, cara menjalankan backend, screenshot, video.
- [ ] Simpan build di situs, posting publik X/LinkedIn dengan **#BurnTheChat** dan tag **@openuidev**, isi nama, deskripsi satu kalimat, track Application, link repo, video.
- **Terima:** submit selesai 19 Des 23:00 WIB.

Cadangan: 20 Des (jangan direncanakan untuk fitur).

---

## 19. Definition of Done (MVP)

- [ ] S1–S5 lulus di HP fisik ke router v6 **dan** v7.
- [ ] Tidak ada data dummy di source set `main`.
- [ ] Tidak ada field UNMAPPED Wimb0x yang ditampilkan sebagai angka.
- [ ] Model tidak bisa mengubah router tanpa ConfirmSheet (dibuktikan test).
- [ ] Tidak ada password/secret di payload ke backend (dibuktikan test `SecretFilter`).
- [ ] Monitoring bertahan saat app ditutup dan saat router putus 30 detik.
- [ ] Tema terang & gelap rapi; target sentuh ≥ 48dp; tidak ada teks terpotong di layar 360dp.
- [ ] Error jaringan (router/backend) tampil sebagai `Notice`, bukan crash.
- [ ] APK release ter-build dan ter-install bersih.

---

## 20. Skrip video demo (±60 detik) — digantikan §24.8

| Detik | Adegan |
|---|---|
| 0–5 | Judul: "SmartWimbox — tanya router, dapat layar, bukan teks." |
| 5–15 | S1: "Gimana kondisi router?" → StatGrid muncul ter-stream |
| 15–28 | S2: "Siapa paling boros?" → TrafficTable merah/kuning → ketuk baris |
| 28–40 | S3: Batasi → ConfirmSheet menampilkan perintah RouterOS → Terapkan → ActionResult → (potong) Batalkan |
| 40–50 | S4: "Kenapa sari.h nggak konek?" → DiagnosisChecklist → tombol Enable |
| 50–58 | S5: "Pantau 2 menit lalu lapor" → tutup app → notifikasi → MonitorReport |
| 58–60 | Logo + "Wimb0x + OpenUI + Jetpack Compose" |

Rekam di router uji. Nama client disamarkan bila memakai data produksi.

---

## 21. Risiko & pertanyaan terbuka

| Risiko | Dampak | Mitigasi |
|---|---|---|
| Tool loop OpenUI klien↔backend tidak seperti dugaan (§5.3) | Tinggi | Spike Fase 1; cadangan Jalur T2 |
| Queue baru tidak efektif karena urutan queue dinamis PPP | Tinggi untuk S3 | Uji Fase 3; place-before via terminal atau ganti profile sementara |
| `getAllRows(INTERFACE, withStats)` lambat untuk 1.500 sesi | Sedang | Ukur Fase 2; cache 5 dtk; demo di router uji |
| `ACCESS_LOCAL_NETWORK`/OEM memblokir koneksi LAN | Sedang | Uji di HP fisik Fase 1; layar edukasi izin |
| Service latar dimatikan OEM | Sedang | FGS + edukasi baterai; laporan tetap disusun dari sampel yang ada |
| Peraturan lomba soal kode pra-lomba (Wimb0x) | Sedang | Baca panel "Read the rules" sebelum Fase 2; sebut Wimb0x sebagai library di README |
| Latensi LLM 2 kali per pertanyaan | Sedang | Streaming, skeleton, jalur cepat, prefetch intent umum |
| EC-SRP5 belum live-test di router modern (ROADMAP Wimb0x) | Rendah (user sudah konek v7) | Catat `sessionMode` saat Uji koneksi |

**Pertanyaan terbuka untuk pemilik produk:**
1. Nama interface WAN di router uji dan produksi.
2. Apakah demo boleh menampilkan nama client asli (anonimisasi)?
3. Backend demo dijalankan di laptop atau VPS?

---

## 22. Dashboard dan tampilan buatan AI (S6, S7)

AI bukan hanya menjawab. User bisa **memerintahkan AI menyusun dashboard** (widget apa, data apa, seberapa sering diperbarui) dan **menyesuaikan tampilan app**. Hasilnya disimpan di HP dan tetap ada setelah app ditutup.

### 22.1 Prinsip: simpan resep, bukan layar

- Yang disimpan adalah **DashboardSpec** (JSON): daftar widget, sumber data tiap widget (tool + argumen), interval refresh, ambang warna, urutan dan ukuran.
- **Jangan** menyimpan OpenUI Lang hasil model sebagai dashboard. Angka di dalamnya akan basi.
- Saat app dibuka, app membaca spec dari Room, memanggil tool per widget langsung ke router, lalu merender komponen. **Tidak ada panggilan LLM** untuk membuka atau me-refresh dashboard. LLM hanya dipakai saat membuat atau mengubah spec.

### 22.2 DashboardSpec

```json
{
  "id": "dash_7f3a",
  "name": "NOC Core-1",
  "routerId": "core-1",
  "version": 1,
  "widgets": [
    {
      "id": "w1",
      "type": "InterfaceTopList",
      "title": "Interface trafik tertinggi",
      "source": {"tool": "interface_traffic", "args": {"sort": "rx", "limit": 5, "excludePppoe": true}},
      "refreshSec": 5,
      "size": "full",
      "thresholds": {"warnPct": 70, "critPct": 90}
    },
    {
      "id": "w2",
      "type": "LatencyCard",
      "title": "Ping ke luar",
      "source": {"tool": "ping_host", "args": {"targets": ["8.8.8.8", "1.1.1.1"], "count": 3}},
      "refreshSec": 30,
      "size": "half",
      "thresholds": {"warnMs": 80, "critMs": 200, "critLossPct": 20}
    },
    {
      "id": "w3",
      "type": "UptimeCard",
      "title": "Uptime router",
      "source": {"tool": "router_overview", "args": {}},
      "refreshSec": 60,
      "size": "half"
    }
  ],
  "createdBy": "ai",
  "createdAt": "2026-12-11T22:05:00+07:00",
  "updatedAt": "2026-12-11T22:05:00+07:00"
}
```

Validasi `DashboardSpecValidator` (Kotlin) sebelum disimpan:
- `type` harus ada di katalog §22.3; `source.tool` harus tool baca §7 atau §22.4; argumen sesuai skema tool.
- Maks 12 widget per dashboard, maks 10 dashboard.
- `refreshSec` dibatasi 5–3600; ping minimal 15 detik.
- Spec tidak valid → kembalikan daftar kesalahan ke model agar ia memperbaiki, jangan simpan.

### 22.3 Katalog widget

Widget dirender dengan composable yang **sama** dengan komponen `@OpenUIComponent` (§8), dipanggil langsung dengan data dari tool. Jadi chat dan dashboard tampil seragam.

| `type` | Komponen dasar | Sumber yang cocok |
|---|---|---|
| `StatTiles` | `StatGrid` | `router_overview` |
| `InterfaceTopList` | `TrafficTable` | `interface_traffic` |
| `ClientTopList` | `TrafficTable` | `top_clients` |
| `TrafficTrend` | `TrendChart` | `interface_traffic` (riwayat lokal, §22.5) |
| `LatencyCard` | baru: daftar target, latency ms, loss %, sparkline | `ping_host` |
| `UptimeCard` | baru: uptime router + versi + reboot terakhir | `router_overview` |
| `HostStatusList` | baru: host up/down dari netwatch | `netwatch_status` |
| `PppEvents` | `TrafficTable` varian | `ppp_events` |
| `LogTail` | baru: 5–10 log terakhir per topik | `recent_logs` |
| `Notice` | `Notice` | aturan alert lokal |

Ukuran: `full` (lebar penuh) atau `half` (dua kolom di tablet/desktop, satu kolom di HP < 600dp).

### 22.4 Tool baca tambahan

**`ping_host`**
- **Args:** `targets` (1–5 IP/host), `count` (1–5, default 3).
- **Catatan Wimb0x:** handler `[77]` adalah **Ping Speed** (mengukur bps), **bukan** ping ICMP latency. Untuk latency pakai terminal: `openTerminal()` lalu `terminalExec(sid, "/ping address=<ip> count=<n>")`, parse kolom `time` dan baris ringkasan `sent/received/packet-loss/avg-rtt`. **[VERIFIKASI]** format output di v6 dan v7; buat parser dengan unit test dari output asli kedua versi.
- Ping dijalankan **dari router**, jadi yang diukur adalah jalur router ke luar, bukan jalur HP.
- **Return:** `[{target, sent, received, lossPct, minMs, avgMs, maxMs}]`.
- Satu terminal session dipakai ulang per router; jangan buka terminal baru tiap refresh.

**`netwatch_status`**
- **Wimb0x:** `getNetwatch()` → `[{host, status: up|down|unknown, since, comment}]`.
- Aksi turunan (di luar MVP): tambah host netwatch via `addNetwatchResult` lewat ConfirmSheet.

**`interface_traffic`** (perluasan §7.5): tambah args `sort` (`rx`|`tx`|`total`), `limit`, `excludePppoe`.

### 22.5 Riwayat lokal untuk grafik
- Widget tren butuh riwayat. Saat dashboard terlihat, setiap refresh disimpan ke Room `widget_samples(widgetId, t, valueJson)`; simpan 24 jam terakhir.
- Saat app ditutup, sampling dashboard **berhenti** (hemat baterai dan router). Grafik menampilkan celah. Untuk pemantauan saat app tertutup, pakai Monitor (§10). Dashboard boleh punya tombol "Pantau terus di latar" yang membuat monitor dari widget yang sama.

### 22.6 Penyesuaian tampilan app (S7)

**`AppPrefs`** (DataStore):
```json
{
  "theme": "system|light|dark",
  "accent": "navy|teal|green|purple|orange",
  "density": "comfortable|compact",
  "fontScale": 0.9,
  "startTab": "pantau|tanya",
  "defaultDashboardId": "dash_7f3a",
  "chatSuggestions": true
}
```
- Nilai hanya dari daftar di atas; `fontScale` 0,85–1,3. Warna status (biru/kuning/merah/hijau/abu) **tidak** bisa diubah, supaya arti warna tetap konsisten.
- Bisa diubah lewat layar Router → Tampilan, atau lewat chat.

### 22.7 Tool untuk model (tidak menyentuh router)

| Tool | Fungsi |
|---|---|
| `dashboard_list` | Daftar dashboard (id, nama, jumlah widget) |
| `dashboard_get(id)` | Spec lengkap, untuk diubah |
| `widget_catalog` | Katalog §22.3 + skema sumber data. Model wajib memakai ini, bukan mengarang tipe |
| `dashboard_propose(spec, mode: create|update)` | Validasi + isi data nyata untuk pratinjau. **Tidak menyimpan.** Kembalikan `{proposalId, errors[], preview}` |
| `prefs_get` | AppPrefs saat ini |
| `prefs_propose(patch)` | Validasi patch AppPrefs. **Tidak menyimpan** |

Penyimpanan hanya lewat tombol user:
- `Custom("save_dashboard", {proposalId})`, `Custom("discard_dashboard", …)`, `Custom("apply_prefs", {proposalId})`.
- Tidak perlu ConfirmSheet merah (tidak mengubah router), cukup tombol Simpan/Terapkan di kartu pratinjau. Simpan versi sebelumnya agar ada **Kembalikan** (satu langkah undo).

### 22.8 Alur S6

1. User: "Buatkan dashboard NOC: interface trafik tertinggi, ping ke 8.8.8.8 dan 1.1.1.1, latency, uptime."
2. Model memanggil `widget_catalog`, menyusun spec, memanggil `dashboard_propose`.
3. App memvalidasi, memanggil tool tiap widget sekali, mengembalikan pratinjau.
4. Model merender komponen `DashboardPreview` (nama, daftar widget dengan data asli) + tombol **Simpan**, **Ubah**, **Buang**.
5. User: "Ping-nya taruh paling atas, refresh tiap 10 detik." Model memakai `dashboard_get`/spec terakhir, mengubah, `dashboard_propose` lagi. App membatasi ping ke minimal 15 detik dan model menjelaskan batas itu.
6. **Simpan** → Room `dashboards`; tab Pantau berpindah ke dashboard baru.
7. App ditutup lalu dibuka → dashboard dibaca dari Room, data diambil langsung dari router.
8. Edit manual tanpa AI: tekan lama widget → pindah urutan, ubah ukuran, hapus.

### 22.9 Komponen OpenUI tambahan
| Komponen | Props | KDoc |
|---|---|---|
| `DashboardPreview` | `proposalId, name, widgets: List<{title, type, size, summary}>`, `errors?` | Pratinjau dashboard sebelum disimpan. Tombol Simpan/Ubah/Buang |
| `PrefsProposal` | `proposalId, changes: List<{label, from, to}>` | Pratinjau perubahan tampilan app |

### 22.10 Penyimpanan
Room `dashboards(id, routerId, name, specJson, previousSpecJson, isDefault, createdAt, updatedAt)`, `widget_samples` (§22.5). AppPrefs di DataStore.

### 22.11 Performa
- Satu sesi Wimb0x per router (Mutex). Gabungkan widget yang memanggil tool + args sama.
- Refresh hanya saat tab Pantau terlihat (lifecycle `STARTED`).
- Antrekan refresh; jika satu siklus belum selesai, lewati siklus berikutnya untuk widget itu.

### 22.12 Rencana
- Masuk **Fase 5 (17 Des)**: tab Pantau dibangun langsung sebagai renderer DashboardSpec dengan dashboard bawaan.
- `ping_host` diverifikasi di **Fase 2** (parser output terminal v6/v7).
- Bila waktu sempit: S6 dikerjakan, S7 cukup tema + aksen.
- Tambah adegan ke video demo: "Buatkan dashboard NOC…" → Simpan → tutup app → buka lagi, dashboard masih ada dan angkanya bergerak.

---

## 23. Multi-router, riwayat percakapan, dan analisa log

### 23.1 Multi-router: router sebagai "ruang kerja"

Admin memegang banyak router dan sering berpindah. Setiap router adalah ruang kerja sendiri:

| Milik per router | Milik global |
|---|---|
| Percakapan, dashboard, monitor, riwayat aksi, log tersimpan, catatan router (§23.3) | AppPrefs, model AI/API key, daftar router |

**Pemilih router (switcher)**
- Dibuka dari pill router di bagian atas (semua tab). Bottom sheet berisi: kolom cari, **Favorit**, **Terakhir dibuka**, lalu semua router dikelompokkan per **lokasi/grup** (field `group` di router, mis. "POP Utara").
- Setiap baris: nama, IP, versi, titik status (terhubung / siaga / gagal / tidak diketahui), "terakhir terlihat", CPU terakhir yang diketahui.
- Ganti router < 1 detik **secara visual**: layar langsung menampilkan data cache terakhir router itu (ditandai "data 3 menit lalu"), lalu diperbarui begitu sesi tersambung (stale-while-revalidate).

**Pengelola koneksi (`SessionPool`)**
- Simpan sesi `WinboxSession` yang **hangat** untuk maks 3 router terakhir dipakai; sesi lain ditutup.
- Sesi tidak dipakai > 5 menit → ditutup. Dibuka lagi secara malas saat dibutuhkan.
- Router dengan monitor aktif selalu punya sesi sendiri (milik `MonitorService`), di luar batas 3.
- Login lambat: router v6 bisa butuh ≥ 3 detik karena EC-SRP5 dicoba dulu sebelum fallback MD5. Simpan `lastSessionMode` per router. **[LIB-REQUEST]** tambahkan opsi `login(..., preferLegacy = true)` di Wimb0x agar router yang diketahui legacy langsung memakai MD5. Catat di `docs/LIB-REQUESTS.md`.
- Koneksi gagal → status "gagal" + alasan (timeout, login ditolak, host tidak terjangkau) + tombol coba lagi. Jangan memblokir UI.
- Semua tool menerima `routerId` opsional; default = router aktif.

**Pertanyaan lintas router (Fase lanjut, setelah MVP)**
- "Router mana yang CPU-nya tinggi?", "Di mana saja budi-rt03 terdaftar?"
- Tool `fleet_overview(routerIds?)` menjalankan `router_overview` paralel (maks 3 bersamaan), hasil sebagian tetap ditampilkan bila ada router gagal.
- Komponen `FleetTable`: satu baris per router, status warna, ketuk untuk pindah router.

**Kredensial**
- Per router di Keystore. Opsi "Buka kunci dengan sidik jari" sebelum login ke router bertanda `sensitive`.
- Impor/ekspor daftar router (tanpa password) lewat file JSON, untuk tim.

### 23.2 Riwayat percakapan yang tidak hilang

- Semua pesan disimpan di Room (sudah di §12), **per router**, per thread. Thread punya judul otomatis (kalimat pertama user).
- Daftar thread bisa dicari (FTS Room pada teks user dan ringkasan).
- **Membuka jawaban lama:** OpenUI Lang tersimpan dirender ulang apa adanya, dengan label "data per 11 Des 17:05" dan tombol **Perbarui**. Perbarui menjalankan ulang tool yang sama (disimpan bersama pesan: `toolCalls[]` tool + args) lalu merender dengan template lokal, tanpa LLM.
- **Konteks untuk LLM tidak dikirim utuh.** Setiap request berisi:
  1. `router_notes` (§23.3),
  2. ringkasan berjalan thread (`threadSummary`, diperbarui tiap 10 giliran oleh LLM, disimpan di Room),
  3. 8 giliran terakhir (teks user + ringkasan pendek jawaban asisten, bukan OpenUI Lang penuh).
- Pindah router di tengah thread → thread baru otomatis untuk router itu. Thread lama tetap di router asalnya.

### 23.3 Catatan router (memori per router)

- Fakta yang diajarkan user tentang router: "WAN di sfp-sfpplus1", "warnet-jaya pelanggan prioritas, jangan dibatasi", "gangguan biasa jam 19–22".
- Disimpan hanya bila user menyuruh ("ingat bahwa…") atau menekan **Simpan sebagai catatan** di kartu. Model memakai tool `router_note_propose(text)` → kartu konfirmasi kecil.
- Maks 30 catatan per router, bisa dilihat dan dihapus di layar Router.
- Dikirim ke LLM sebagai konteks di setiap pesan untuk router itu.
- Aturan keras di `ActionExecutor` boleh membaca catatan bertanda `protect` (mis. client yang tidak boleh dibatasi) dan menampilkan peringatan di ConfirmSheet.

### 23.4 Analisa log

**Masalah:** log RouterOS default tersimpan di memori router (buffer terbatas, hilang saat reboot). Ribuan baris juga terlalu mahal dan bising untuk dikirim mentah ke LLM.

**Pengumpulan**
- Saat app atau monitor aktif untuk router itu: `WinboxSubscriber.liveTable` pada `/log` (push log sudah terverifikasi live di Wimb0x) → simpan ke Room `router_logs(routerId, time, topics, message, hash)`; dedupe dengan hash.
- Saat router dibuka: ambil `getLogs()` untuk mengisi celah sejak terakhir dibuka.
- Simpan 7 hari / maks 50.000 baris per router (yang lebih dulu tercapai).
- Saran (di luar MVP): panduan remote syslog ke server sendiri untuk retensi panjang.

**Pra-proses deterministik di Kotlin (`LogAnalyzer`)**
1. Normalisasi menjadi **template**: ganti IP, MAC, angka, nama user PPP dengan placeholder. Contoh: `<pppoe-budi-rt03>: authentication failed` → `<pppoe-{user}>: authentication failed`.
2. Kelompokkan per template: jumlah, pertama/terakhir terlihat, nilai teratas per placeholder (5 user/IP terbanyak), histogram per 10 menit.
3. Deteksi pola bawaan (konstanta, mudah ditambah):
   - gagal login WinBox/SSH/API berulang dari IP yang sama → kemungkinan brute force;
   - PPPoE `authentication failed` per user;
   - link interface down/up berulang (flapping);
   - DHCP conflict / pool habis;
   - lonjakan jumlah log dibanding rata-rata 24 jam;
   - reboot / `router rebooted` / watchdog.
4. Saring rahasia (`SecretFilter`).

**Tool `log_analyze`**
- **Args:** `sinceMinutes` (default 60, maks 10.080), `topics?`, `contains?`, `routerId?`.
- **Return:** `{window, totalLines, clusters: [{template, count, first, last, topValues, trend}], findings: [{pattern, severity, summary, evidence[3]}], coverage: {from, to, gaps[]}}`.
- Model hanya menerima cluster dan temuan (maks ±4 KB), lalu menyusun penjelasan dan saran. `coverage.gaps` wajib disebut bila log tidak lengkap (mis. app tidak terbuka semalam).

**Komponen**
- `LogInsight`: daftar temuan (ikon severity, ringkasan, jumlah, mini histogram), tiap temuan bisa diketuk → `LogTail` berisi contoh baris asli.
- Aksi lanjutan per temuan, misalnya "Diagnosa client ini" (S4) atau "Lihat IP ini di firewall" (baca saja di MVP).

**Contoh pertanyaan**
- "Analisa log 24 jam terakhir, ada yang aneh?"
- "Kenapa semalam banyak yang putus?"
- "Ada yang coba login WinBox ke router ini?"

### 23.5 Prioritas (waktu tersisa terbatas)

| Fitur | Fase | Catatan |
|---|---|---|
| Switcher + SessionPool + cache terakhir | Fase 2–3 | Wajib, dasar semua fitur lain |
| Riwayat thread per router + Perbarui | Fase 3 | Murah, Room sudah ada |
| `log_analyze` (pengumpulan + LogAnalyzer + LogInsight) | Fase 4 | Masuk demo sebagai S8 |
| Catatan router | Fase 5 | Bila waktu cukup |
| Ringkasan berjalan thread | Fase 5 | Bila waktu cukup; tanpa ini kirim 8 giliran terakhir saja |
| Lintas router (`fleet_overview`) | Setelah lomba | |

Skenario demo tambahan:
- **S8:** "Ada yang aneh di log 24 jam terakhir?" → `LogInsight` menunjukkan gagal login berulang dari satu IP dan 1 client flapping.
- Di video: pindah dari Core-1 ke Lab-hEX lewat switcher (data cache langsung tampil, lalu segar), dan thread lama Core-1 masih ada saat kembali.

### 23.6 Tabel Room tambahan
`routers` + kolom `group, favorite, sensitive, lastSeenAt, lastSessionMode, lastOverviewJson`; `chat_threads(id, routerId, title, summary, updatedAt)`; `chat_messages` + kolom `threadId, toolCallsJson`; `router_notes(id, routerId, text, protect, createdAt)`; `router_logs` (§23.4).

---

## 24. Smart, mudah, dan bikin ingin kembali

Bagian ini **mengalahkan** bagian lain bila bertentangan. Tujuannya memenuhi tiga kriteria juri (kegunaan, kecocokan antarmuka, kerapian UX) dan membuat admin membuka app lagi besok.

### 24.1 Alasan membuka app setiap hari: "Sejak terakhir kamu buka"

Fitur ini paling penting untuk retensi, dan menjadi **pembuka video demo**.

- **Pengecekan latar ringan:** `WorkManager` periodik (default 30 menit, minimum 15 menit sesuai batas Android) untuk router favorit. Setiap cek: `router_overview`, `getPppActive().size`, dan `getLogs()` → simpan ke Room. Tidak memanggil LLM. Satu cek ≈ beberapa detik.
- Ini juga menutup celah log §23.4: buffer log router biasanya cukup menampung 30 menit, jadi log tetap terkumpul walau app tertutup.
- **Saat app dibuka**, kartu teratas tab Pantau adalah **Brief**:
  > **Sejak kemarin 22:10 · Core-1**
  > Puncak WAN 1,41 Gbps (20:31) · 37 sesi putus (normal: 20) · 1 IP mencoba login WinBox 214× · CPU aman
  > [Lihat IP itu] [Siapa yang putus?] [Tutup]
- Brief disusun **deterministik** dari data tersimpan + `LogAnalyzer`. Tombol "Jelaskan" opsional memanggil LLM.
- Kalau tidak ada yang penting: "Semua aman sejak 22:10" + satu angka menarik (mis. puncak trafik). Kalimat pendek, tidak menakut-nakuti.
- **Notifikasi** hanya untuk kritis (router tidak terjangkau > 5 menit, CPU > 90% > 5 menit, WAN down, lonjakan gagal login). Ada jam tenang (default 23:00–06:00) dan setiap notifikasi punya tombol aksi langsung (mis. "Buka diagnosa").

### 24.2 Smart = tahu konteks, bukan banyak bicara

1. **Saran yang hidup.** Chip di atas kolom chat dibangun dari kondisi router saat ini, bukan daftar tetap:
   - ada client ≥ 90% → "Batasi budi-rt03?";
   - putus melonjak → "Siapa yang putus-sambung?";
   - ada monitor selesai → "Lihat laporan tadi";
   - tidak ada masalah → 3 pertanyaan paling sering dipakai user.
2. **Jawaban dimulai dengan vonis.** Baris pertama setiap jawaban: Sehat / Waspada / Ada masalah + satu kalimat. Detail di bawahnya. (Tambahkan ke `rules.md`.)
3. **Paham bahasa sehari-hari.** Contoh yang wajib lulus: "yg boros siapa", "cek budi", "router aman ga", "si sari ga bisa konek", "limit warnet 50 mega sejam".
4. **Nama client toleran salah ketik.** `NameResolver`: cocok persis → awalan → mengandung → Levenshtein ≤ 2. Satu hasil → langsung dipakai dan disebut ("budi → budi-rt03"). Banyak hasil → `ChoiceChips`. Dipakai oleh semua tool yang menerima `name`.
5. **Belajar dari kebiasaan.** Pertanyaan yang sama ditanyakan ≥ 3 kali dalam seminggu → kartu kecil "Sematkan ke Pantau?" (sekali saja per pertanyaan).
6. **Ingat preferensi aksi.** Batas dan durasi terakhir yang dipilih di ConfirmSheet menjadi pilihan awal berikutnya.

### 24.3 Mudah: pertama kali pakai ≤ 60 detik sampai "wow"

1. Buka app → **Cari router di LAN** (MNDP) atau isi IP. Satu layar.
2. Login → app otomatis: deteksi versi, tebak WAN (interface non-PPPoE dengan rx terbesar, bisa diubah), baca daftar profile, buat dashboard bawaan.
3. Tanpa API key: pakai tier gratis OpenUI Cloud. BYOK disembunyikan di Pengaturan lanjutan.
4. Layar pertama setelah login **langsung berisi insight nyata**, bukan tutorial: "Core-1 sehat. 1.482 client online. Paling boros saat ini: warnet-jaya 148 Mbps." + 3 chip.
5. Tidak ada istilah AI ("prompt", "token", "model") di UI selain di Pengaturan model.

**Satu ketukan untuk hal yang paling sering:**
| Kebutuhan | Jalur |
|---|---|
| Kondisi router | Buka app (Pantau) |
| Siapa paling boros | Widget disematkan / chip |
| Batasi client | Ketuk baris → Batasi → Terapkan (pilihan awal = pilihan terakhir) |
| Cek client komplain | Chip "Cek client" → ketik 3 huruf nama |
| Pindah router | Pill router → ketuk |

**Input suara** (opsional, Fase 5): tombol mikrofon di composer memakai `SpeechRecognizer` bawaan Android, bahasa `id-ID`. Berguna di lapangan.

### 24.4 Interface fit: setiap jenis jawaban punya bentuk yang benar

| Jenis pertanyaan | Bentuk wajib | Bukan |
|---|---|---|
| Status / "aman?" | Vonis + `StatGrid` | Paragraf |
| Ranking / "siapa paling…" | `TrafficTable` + aksi per baris | Daftar bernomor teks |
| "Kenapa…" | `DiagnosisChecklist` dengan tombol perbaikan | Penjelasan panjang |
| Tren / "dari tadi…" | `TrendChart` | Angka berderet |
| Perubahan | `ActionProposal` → ConfirmSheet | "Sudah saya lakukan" |
| Log / "ada yang aneh?" | `LogInsight` | Tempelan baris log |
| Konsep RouterOS | Teks ≤ 3 kalimat + satu contoh perintah | Esai |

Pertanyaan yang jawabannya satu angka boleh dijawab satu kalimat + satu `StatGrid` kecil. Jangan memaksakan banyak komponen.

### 24.5 UX polish: checklist yang diuji sebelum rekam demo

**Kecepatan (diukur di HP kelas menengah)**
- Buka app → Pantau tampil dari cache < 1 detik; data segar < 3 detik.
- Kirim chat → skeleton < 150 ms; komponen pertama < 3 detik.
- Tombol aksi → umpan balik visual < 100 ms (ripple + state loading di tombol).

**Rasa**
- Haptic ringan saat Terapkan berhasil; haptic error saat gagal.
- Animasi: komponen masuk fade + geser 4dp, 150–200 ms. Angka live berganti tanpa lompatan tata letak (lebar tetap, `tabular-nums`).
- Tombol utama di bagian bawah layar (jangkauan satu tangan). ConfirmSheet dari bawah.
- Tarik ke bawah untuk menyegarkan di Pantau dan di setiap jawaban.

**Keadaan yang sering dilupakan (semua wajib punya desain dan teks)**
| Keadaan | Teks contoh | Aksi |
|---|---|---|
| Router tidak terjangkau | "Core-1 tidak bisa dihubungi sejak 17:02. Data di bawah dari 17:01." | Coba lagi · Ganti router |
| Login ditolak | "Username atau password ditolak router." | Perbarui kredensial |
| AI tidak tersedia | "AI sedang tidak bisa dihubungi. Dashboard dan tombol tetap berfungsi." | Coba lagi |
| Kuota gratis habis | "Kuota AI gratis bulan ini habis." | Pakai API key sendiri |
| Belum ada router | Ilustrasi sederhana + "Tambah router pertamamu" | Cari di LAN |
| Hasil kosong | "Tidak ada client yang di atas 70% batas sekarang." | Lihat semua client |
| Aksi gagal | Pesan `WriteResult.Err` asli dari router, tidak disamarkan | Coba lagi |

**Aksesibilitas & tata letak**
- Semua ikon punya `contentDescription`. Kontras teks ≥ 4.5:1 di kedua tema. Warna status selalu disertai teks/angka.
- Uji di lebar 360dp, ukuran font sistem 130%, tema gelap, dan tablet (dua kolom Pantau).

**Gaya bahasa (microcopy)**
- Bahasa Indonesia santai-profesional, kalimat aktif, tanpa "Mohon maaf atas ketidaknyamanannya".
- Angka selalu dengan satuan dan waktu data ("92 Mbps · 3 dtk lalu").
- Tombol memakai kata kerja spesifik: "Batasi 30 Mbps", bukan "OK".

### 24.6 Kepercayaan (alasan berani memakai di router produksi)
- Setiap angka bisa diketuk → tampil sumbernya (menu RouterOS + waktu ambil).
- Setiap perubahan menampilkan perintah RouterOS setara, tercatat di Riwayat, dan bisa dibatalkan bila memungkinkan.
- Mode **Baca saja** per router (toggle di setelan router): semua tombol tulis disembunyikan. Disarankan untuk router produksi saat awal pakai.

### 24.7 Yang dipotong / ditunda (supaya yang lain rapi)
- S7 penyesuaian tampilan lewat chat → **cukup tema + aksen** di Pengaturan; lewat chat ditunda.
- Lintas router (`fleet_overview`) → setelah lomba.
- Ringkasan berjalan thread → setelah lomba (kirim 8 giliran terakhir saja).
- Edit manual widget dengan tekan lama → ganti dengan "minta AI ubah" + tombol hapus widget.
- Input suara → hanya bila Fase 5 selesai lebih awal.

### 24.8 Skrip video demo (menggantikan §20)

| Detik | Adegan |
|---|---|
| 0–8 | Buka app pagi hari → kartu **Brief**: "Sejak kemarin 22:10: 1 IP coba login WinBox 214×, 37 putus" |
| 8–18 | Ketuk "Siapa yang putus?" → tabel → ketuk client → `DiagnosisChecklist` |
| 18–30 | Ketik "yg boros siapa" → `TrafficTable` → Batasi → ConfirmSheet dengan perintah RouterOS → Terapkan → Batalkan tersedia |
| 30–45 | "Buatkan dashboard NOC: interface paling sibuk, ping 8.8.8.8 dan 1.1.1.1, uptime" → pratinjau → Simpan |
| 45–52 | Tutup app, buka lagi → dashboard tetap ada, angka bergerak. Pindah ke router lain dalam 1 ketukan |
| 52–60 | Penutup: "SmartWimbox — router-mu menjawab dengan layar." |

### 24.9 Pengujian dengan orang sungguhan (17–18 Des)
- Minta 2 rekan admin memakai app 10 menit tanpa penjelasan. Catat di mana mereka bingung dan berapa ketukan untuk: cek kondisi, cari client boros, batasi, diagnosa client.
- Perbaiki 3 masalah teratas sebelum merekam video.


---

## 25. Multi-router, BYOK model AI, dan performa (MENGGANTIKAN §5 A2, §5.4, §11.1 bila bertentangan)

> Referensi visual dan interaksi: `design/reference/router-ai-form.html` (berjalan di browser: tambah router, uji koneksi bertahap, ganti router, form model AI). Tiru urutan, teks galat, dan perilaku validasinya.

### 25.1 Tab Router: kelola banyak router

**Daftar router** (satu modul, urut `sortOrder`, bisa diseret):
- Baris: LED status (ok/warn/siaga), nama, tag grup (Core/POP/Lab/Klien atau buatan user), `host:port · versi · mode login`, latensi terakhir (ms), status sesi (`hangat`/`dingin`/`siaga`).
- Router **aktif** ditandai tape "AKTIF" dan garis aksen kiri. Nama router aktif juga tampil di header semua tab.
- **Ketuk baris = jadikan aktif.** Sesi hangat: beralih < 300 ms. Sesi dingin: tampilkan "menyambung…" tanpa memblokir layar; layar langsung menampilkan data cache router itu (stale-while-revalidate, §25.4).
- Panah di kanan membuka aksi: **Uji koneksi**, **Ubah**, **Hapus**. Hapus langsung berlaku dengan toast **Batalkan** 5 detik (tidak memakai dialog konfirmasi).
- Tombol **Tambah router** di bawah daftar.

**Form tambah/ubah router** (bottom sheet di HP, dialog di layar lebar):
| Field | Aturan |
|---|---|
| Nama | Bebas. Default diisi dari identity router setelah uji koneksi bila kosong |
| IP atau host | Validasi saat mengetik: IPv4 harus benar; hostname boleh. Galat inline, bukan dialog |
| Port | Default 8291 |
| Username, Password | Password bisa diintip (ikon mata). Disimpan lewat Keystore |
| Grup | Chip pilih satu; user bisa menambah grup baru |
| Interface WAN | Dropdown, **muncul hanya setelah uji koneksi sukses**, diisi dari `getInterfaces()` |
| Mode hanya baca | Per router (juga ada sakelar global untuk router aktif). Jika aktif, `ActionExecutor` menolak semua aksi tulis |

Tombol: **Cari di LAN** (MNDP, mengisi host), **Uji koneksi**, **Simpan**. **Simpan nonaktif sampai uji koneksi sukses** (untuk router baru) atau sampai field kredensial diubah lalu diuji ulang.

**Uji koneksi bertahap** (tampilkan 3 langkah dengan LED dan waktu, semua di coroutine, tombol tetap responsif):
1. TCP terjangkau (waktu, batas 5 dtk).
2. Login (tampilkan `sessionMode` dan durasi). Untuk v6 yang memakai MD5: tampilkan keterangan "login lama, beberapa detik itu wajar".
3. Baca info sistem (board, versi).

**Pesan galat harus bisa ditindaklanjuti** (bukan "gagal"):
- Timeout: daftar cek berurutan: HP satu jaringan atau VPN dengan router; `/ip service` winbox aktif dan port benar; firewall tidak memblokir TCP port itu dari alamat HP; Android 17+ izinkan akses jaringan lokal.
- Login ditolak: "username atau password salah, atau user tidak punya akses winbox".

**Perilaku multi-router yang wajib:**
- Satu `WinboxSession` per router, dijaga `Mutex`. `SessionPool` menjaga maks 3 sesi hangat (LRU), sesi lain ditutup. Lihat §23.
- Ganti router **tidak** membatalkan monitoring yang berjalan di router lain.
- Percakapan, dashboard, catatan, dan log terikat `routerId`. Konteks yang dikirim ke model selalu berisi nama router aktif.
- Router tidak terjangkau tidak boleh membuat app macet atau crash: tampilkan status "tidak terjangkau" dan tombol Coba lagi.

### 25.2 BYOK: app memanggil LLM langsung

**Keputusan:** user mengisi **endpoint, API key, model** sendiri. App memanggil endpoint itu **langsung dari HP**. Tidak ada backend perantara untuk jalur BYOK.

Konsekuensi yang harus dikerjakan agent:
1. **`LlmClient`** (antarmuka) dengan dua implementasi:
   - `OpenAiCompatClient`: `POST {endpoint}/chat/completions`, `stream=true`, header `Authorization: Bearer <key>`. Melayani OpenAI, Gemini (lapisan kompatibel), OpenRouter, Groq, Ollama, LM Studio, LiteLLM, vLLM.
   - `AnthropicClient`: `POST {endpoint}/v1/messages`, `stream=true`, header `x-api-key` dan `anthropic-version`.
   - Parsing SSE sendiri (OkHttp). Hasil stream: aliran potongan teks OpenUI Lang ke `OpenUIView(source, isStreaming)`.
2. **System prompt dibuat saat build, bukan di app** (§26.8): `tools/gen-prompt.mjs` menggabungkan `soul.md`, `rules.md`, dan spec hasil `openuiExportSpec` menjadi `assets/openui-system-prompt.txt`. App hanya menambah konteks dinamis singkat. Build gagal bila file ini tidak ada.
3. **Tidak ada tool loop LLM** (§26.2). Data diambil renderer lewat `Query` ke tool lokal. Karena itu model BYOK **tidak perlu** mendukung function calling; cukup mengikuti instruksi dan menulis OpenUI Lang. Hapus kolom `supportsTools` dari profil model.
4. `OpenUIView` hanya butuh string OpenUI Lang yang terkumpul (README kotlin-lang). Backend tidak diperlukan.
5. **Mode gratis "OpenUI gratis"**: tetap opsional. Hanya bila route OpenUI Cloud bisa dipanggil langsung dari app; jika memerlukan backend, jadikan fitur Fase 6 dan jangan memblokir BYOK.

**Form Model AI** (bottom sheet), urutan field:
| Field | Aturan |
|---|---|
| Penyedia | Chip: OpenUI gratis, Anthropic, OpenAI, Gemini, OpenRouter, Groq, Ollama lokal, Lainnya. Memilih chip mengisi endpoint dan protokol |
| Endpoint | Base URL. Validasi: `https://` wajib untuk internet; `http://` hanya untuk jaringan privat (localhost, 10.x, 192.168.x, 172.16–31.x). Galat inline |
| API key | Masked, tombol **tempel** dan **intip**. Dinonaktifkan untuk penyedia tanpa key (Ollama). Disimpan Keystore |
| Model | Teks bebas dengan saran. Tautan **ambil daftar dari endpoint** (`GET /models`) mengisi saran; jika gagal, tetap bisa diketik manual |

Preset endpoint (di kode sebagai konstanta; **[VERIFIKASI]** tiap URL saat Fase 0 karena bisa berubah):
- Anthropic `https://api.anthropic.com`
- OpenAI `https://api.openai.com/v1`
- Gemini `https://generativelanguage.googleapis.com/v1beta/openai`
- OpenRouter `https://openrouter.ai/api/v1`
- Groq `https://api.groq.com/openai/v1`
- Ollama `http://<ip-lokal>:11434/v1`

Nama model **tidak** di-hardcode sebagai default (cepat usang). Kosong sampai user memilih atau mengambil daftar.

**Uji model** (tombol di form, 4 langkah dengan LED dan waktu):
1. Endpoint terjangkau.
2. Key diterima (200 vs 401/403).
3. Model merespons dengan streaming; catat waktu token pertama (TTFT) dan kecepatan token.
4. **Format OpenUI Lang valid**: kirim prompt kecil yang meminta satu komponen (mis. `Notice`), parse hasilnya dengan parser OpenUI. Gagal parse = peringatan "bisa dipakai, tapi kurang andal" (bukan blokir).
Simpan hasil ke profil: `supportsTools`, `ttftMs`, `formatOk`. Tombol **Simpan** nonaktif sampai Uji model lolos langkah 1–3.

**Status di tab Router:** modul Model AI menampilkan LED, "Siap · respons pertama X dtk", endpoint (tanpa skema), model, key tersamar (`sk-…••••a91f`), tombol **Ubah model** dan **Uji cepat**.

**Galat saat chat berjalan** (bahasa Indonesia, ada tindakan):
- 401/403: "API key ditolak" + tombol Buka pengaturan model.
- 429: "Kuota atau batas laju tercapai" + Coba lagi.
- 404 model: "Model tidak tersedia untuk key ini".
- Timeout atau jaringan: "Tidak bisa menghubungi model" + Coba lagi. **Layar non-AI tetap berfungsi penuh** (jalur cepat, §8.1).

**Privasi (wajib):** API key hanya dikirim ke endpoint yang diisi user, tidak pernah ke server lain, tidak ditulis ke log, tidak masuk backup (`android:allowBackup="false"` atau exclude rule). `SecretFilter` (§13) tetap memfilter data router sebelum dikirim ke model.

### 25.3 Gaya tidak bergantung model

Apa pun model BYOK yang dipilih, tampilan identik karena komponen `@OpenUIComponent` mengatur gaya (lihat `design/DESIGN.md`). Model hanya memilih komponen dan mengisi data. Model kecil yang salah format ditangani: parser OpenUI gagal → tampilkan teks biasa dalam `Module` "Jawaban" + chip "Coba lagi" (jangan tampilkan layar kosong atau mentah).

### 25.4 Performa: ringan, cepat, responsif (anggaran yang harus lolos)

Ukur di perangkat Android kelas menengah (RAM 4 GB). Angka ini bagian dari Definition of Done.

| Metrik | Target |
|---|---|
| Buka app sampai tab Pantau menampilkan data cache | < 1,2 detik (cold start) |
| Ketuk router lain sampai layar berganti (sesi hangat) | < 300 ms |
| Ketuk tombol sampai ada umpan balik visual | < 100 ms |
| Token pertama jawaban AI muncul (jaringan normal) | < 1,5 detik setelah kirim, ditambah waktu model |
| Frame | 60 fps saat scroll daftar dan saat jawaban AI di-stream; tidak ada frame > 32 ms pada layar utama |
| Ukuran APK rilis | < 25 MB |
| RAM latar belakang (Foreground Service monitor) | < 80 MB |
| Baterai | Polling hanya saat layar terlihat; tidak ada polling saat app di latar kecuali monitor aktif |

**Teknik wajib:**
1. **Cache dulu, segarkan kemudian:** setiap layar menggambar data terakhir dari Room seketika, lalu menyegarkan di latar. Tampilkan umur data ("3 dtk lalu").
2. **Tanpa spinner layar penuh.** Pakai kerangka (kotak `ledOff`) per modul. Aksi lama menampilkan progres di tombolnya.
3. **Semua I/O di `Dispatchers.IO`**; tidak ada kerja jaringan atau Room di main thread. Aktifkan StrictMode di debug.
4. `LazyColumn` dengan `key` stabil untuk daftar router, client, log. Hindari recomposition besar: state kecil, `remember`, `derivedStateOf`, tipe `@Immutable`/`@Stable` untuk model UI.
5. **Streaming AI:** kirim seluruh teks terkumpul ke `OpenUIView` pada tiap chunk. Parser sudah mem-parse sekali per frame, jadi tidak perlu throttle sendiri.
6. R8/ProGuard aktif di rilis, **Baseline Profile** untuk startup dan scroll, `largeHeap` tidak dipakai.
7. Tanpa gambar bitmap besar, tanpa animasi dekoratif. Animasi hanya transisi 150–220 ms; hormati pengaturan "kurangi animasi".
8. Router yang lambat atau mati tidak boleh menahan router lain: timeout per koneksi, sesi dibatalkan saat pindah router.
9. Poll terkoordinasi: gabungkan permintaan identik (tool + args sama) dalam satu jendela 1 detik.

### 25.5 Interaktif dan berguna (perilaku yang membuat app terasa hidup)

- Mengetuk nama router di header membuka pemilih cepat (sheet) dari tab mana pun.
- Setiap modul jawaban AI bisa diketuk untuk detail, disematkan ke Pantau, atau dibagikan sebagai teks ringkas.
- Setelah aksi apa pun muncul toast dengan **Batalkan** bila `reversible`.
- Chip saran bergaya perintah muncul di bawah jawaban dan menyesuaikan konteks router aktif.
- Haptic ringan pada konfirmasi aksi dan saat router tersambung.
- Mode hanya baca terlihat jelas (tape "HANYA BACA" di header) agar admin aman membuka router produksi.

### 25.6 Tugas tambahan (masuk rencana kerja §18)

- Fase 1: spike **OpenUIView tanpa backend** (25.2 butir 4) dan `OpenAiCompatClient` streaming ke satu endpoint.
- Fase 2: layar Router (daftar, form, uji bertahap) dan form Model AI sesuai referensi HTML.
- Fase 3: `AnthropicClient`, ambil daftar model, Uji model 4 langkah, galat saat chat.
- Fase 4: anggaran performa 25.4 diuji; Baseline Profile.

### 25.7 Kriteria selesai bagian ini

- [ ] Bisa menambah, mengubah, menghapus (dengan Batalkan), dan berpindah antar ≥ 3 router; router yang mati tidak membekukan app.
- [ ] Form router menolak IP salah secara inline dan hanya bisa Simpan setelah uji koneksi lolos.
- [ ] Form model AI: ganti penyedia mengisi endpoint; `http://` ke internet ditolak; Uji model menampilkan 4 langkah; Simpan hanya setelah lolos.
- [ ] Chat berjalan dengan minimal dua penyedia berbeda (satu kompatibel OpenAI, satu Anthropic) dengan tampilan komponen identik.
- [ ] API key tidak muncul di log, backup, atau request ke host lain (periksa dengan proxy).
- [ ] Semua angka anggaran di 25.4 tercatat hasil ukurnya di `docs/PERF.md`.


---

## 26. Temuan dari referensi resmi OpenUI Kotlin 1.3.0 (PRIORITAS TERTINGGI)

Sumber: dokumentasi `openui.com/docs/api-reference/kotlin-lang` dan README + kode `packages/kotlin-lang` (repo thesysdev/openui). Poin bertanda **(kode)** dibaca langsung dari source, bukan hanya dokumentasi. Belum ada yang dijalankan di perangkat.

### 26.1 Ringkasan perubahan terhadap rencana sebelumnya

| Asumsi lama | Fakta dari referensi | Dampak |
|---|---|---|
| Tool baca dipanggil model dalam "tool loop", perlu spike T1/T2 (§5.3) | `@OpenUITool` adalah **Query yang dieksekusi renderer di HP** saat layar digambar: model menulis `Query("top_clients", {limit: 5}, {rows: []}, 5)` di dalam OpenUI Lang | **Spike T1/T2 tidak diperlukan.** Tidak ada tool loop LLM. Data router tidak pernah lewat model |
| App menyusun system prompt (§25.2 butir 2) | Kotlin **tidak punya `prompt()`**. Prompt dibuat oleh `generateSystemPrompt` dari paket npm `@openuidev/lang-core` | Prompt dibuat **saat build** dengan skrip Node (`tools/gen-prompt.mjs`) lalu dibundel di `assets/`. HP tidak butuh Node. Tanpa backend |
| Backend wajib (§5.4) | README: "you supply the model transport"; `OpenUIView` hanya butuh string OpenUI Lang yang terkumpul | **BYOK langsung dari HP valid.** Backend hanya opsional |
| `Custom(name, payload)` untuk aksi (§9) | Ada `@OpenUIAction` bertipe dan `openUIActions { on(XAction) { ... } }` | Pakai aksi bertipe. Lihat 26.4 |
| Dashboard = `DashboardSpec` JSON buatan sendiri (§22) | Layar OpenUI = **source teks + state JSON**, dan Query bisa menyegarkan diri (`refreshInterval`) | Dashboard = source OpenUI Lang tersimpan. Lihat 26.5 |
| Status warna: string yang di-parse | Enum Kotlin menjadi union string di spec, nilai salah ditolak parser | `Status` jadi `enum class` (sudah di `design/kotlin/SwTheme.kt`) |

### 26.2 Peran baru: "tool lokal menghitung, LLM menyusun"

- Model **tidak melihat hasil Query**. Ia memilih tool, argumen, dan susunan komponen. Angka, vonis, dan status dihitung oleh **tool lokal** (mesin aturan di app) dan ditampilkan komponen.
- Konsekuensi untuk desain tool: **bentuk output tool = bentuk props komponen**. Contoh: `router_overview` mengembalikan `{verdict, status, facts[]}` yang langsung dipakai `VerdictHero`; `top_clients` mengembalikan `{rows: [{name, valueText, pct, status}]}` yang langsung dipakai `TrafficTable`. Rancang pasangan tool dan komponen bersama, dengan satu data class bersama.
- Diagnosa dan analisa log dihitung lokal (`diagnose_client`, `log_insight`), bukan oleh LLM. Ini lebih cepat, lebih murah, bisa dites, dan tidak membocorkan data.
- **Jalur "Jelaskan"**: bila user meminta penjelasan atas temuan, app mengirim **ringkasan terfilter** (lewat `SecretFilter`) sebagai pesan `ContinueConversation` berikutnya. Hanya saat itu model membaca data, dan hanya yang dikirim.
- **[VERIFIKASI] Spike utama Fase 1:** hasil `Query` mengalir ke props berjenis data class (mis. `data.rows` ke `List<TrafficRow>`). README menyebut nilai runtime yang salah tipe tidak dilaporkan dan prop jadi kosong, jadi cek bentuk JSON-nya persis sama, termasuk enum `status`.

### 26.3 Keamanan: model tidak boleh menulis ke router

- Prompt lang-core menyebut daftar tool dipakai untuk `Query()` **dan** `Mutation()`. Karena itu **hanya tool baca yang boleh didaftarkan sebagai `@OpenUITool`.** Tidak ada tool tulis, tanpa pengecualian. Tambah test yang gagal bila ada `@OpenUITool` yang menamai aksi tulis (nama diawali `set_`, `add_`, `remove_`, `disable_`, `enable_`, `disconnect_`, `reboot_`).
- Perubahan router: model menulis `Query("plan_action", {kind: "limit", client: "budi-rt03", limit: "30M", duration: "1h"}, {...})`. Tool `plan_action` **membaca** dan mengembalikan proposal lengkap: sebelum, sesudah, **perintah RouterOS yang disusun app**, dampak, `reversible`, `proposalId`. Model **tidak pernah menulis perintah RouterOS**, sehingga injeksi lewat model tidak mungkin.
- `ActionProposal` memakai prop `onApply: OpenUIActionPlan? = null` yang diisi model dengan `Action([@ApplyProposal("<proposalId>")])`. `ApplyProposal` adalah `@OpenUIAction` bertipe; handler-nya hanya **membuka ConfirmSheet native**. Eksekusi terjadi di tombol Terapkan pada sheet, lewat `ActionExecutor`, yang memeriksa `proposalId` terhadap proposal yang dibuat app (daftar di memori, kedaluwarsa 10 menit).
- `lang-core` menyuruh model memakai "data contoh" bila tool tidak ada. Itu melanggar aturan proyek, jadi `gen-prompt.mjs` **mengganti kalimat itu** dan gagal keras bila kalimatnya berubah saat versi naik. Pin `@openuidev/lang-core` ke `1.3.0`.

### 26.4 Aksi bertipe (`@OpenUIAction`)

| Aksi | Dipakai oleh | Handler |
|---|---|---|
| `ApplyProposal(proposalId)` | ActionProposal | buka ConfirmSheet |
| `UndoAction(actionId)` | ActionResult | batalkan lewat `ActionExecutor.undo` |
| `StartMonitor(planId)` | ActionProposal jenis monitor | buka sheet konfirmasi monitor |
| `SaveDashboard(name)` | DashboardPreview | simpan source layar ini sebagai dashboard |
| `PinCard()` | modul jawaban apa pun | sematkan ke Pantau |
| `OpenClient(name)`, `OpenRouterPicker()` | VerdictHero, TrafficTable | navigasi native |

Aksi bawaan yang dipakai: `@ToAssistant("teks")` (ChoiceChips, tombol saran), `@OpenUrl`, `@Set`, `@Reset`, `@Run`. `onAction` menerima `ContinueConversation(message, context)` untuk `@ToAssistant`; `OpenUrl` hanya http/https dan **app yang membukanya**.

### 26.5 Dashboard = source OpenUI Lang tersimpan (menggantikan §22 bagian penyimpanan)

- Dashboard disimpan di Room sebagai `{id, routerId, name, source: String, stateJson: String?, order}`. Membuka dashboard = `OpenUIView(source, isStreaming=false, ...)`. **Tidak memanggil LLM.** Query di dalam source menyegarkan data sendiri (`refreshInterval`).
- Mengubah dashboard lewat chat memakai **edit mode** lang-core (`editMode: true` di prompt): kirim source saat ini, model mengirim tambalan statement, app memakai `mergeStatements`. **[VERIFIKASI]** bahwa `mergeStatements` tersedia untuk dipanggil dari app atau lakukan penggabungan dengan menggantikan seluruh source.
- Persistensi state: `rememberOpenUIState(saved)` per layar dan `onStateUpdate { simpan state.toJson() }`. State di atas 4.096 karakter tidak masuk Bundle, jadi **selalu simpan ke Room sendiri**. `LazyColumn` wajib `key = message.id`.
- Batas dari library: maksimal **20 Query yang polling** per layar, interval polling minimal **1 detik** (pakai ≥ 5 detik sesuai §25.4), pesan maksimal 1 MiB, 10.000 komponen, kedalaman 128.
- Widget "ping", "uptime", "netwatch" dari §22 menjadi tool baca (`ping_host`, `netwatch_status`) dan komponen biasa. Daftar widget tidak lagi perlu skema JSON sendiri.
- **Monitoring latar belakang (Foreground Service) tidak bisa memakai `OpenUIView`** (tidak ada UI). `MonitorEngine` tetap kode Kotlin biasa yang menulis ke Room. Laporan hasilnya yang ditampilkan lewat komponen.

### 26.6 Aturan menulis komponen (dari kode KSP)

1. Anotasi: `com.openui.annotations.OpenUIComponent`. Runtime: `com.openui.compose.*`. Nilai: `com.openui.lang.*`. (Contoh lama yang mengimpor anotasi dari `com.openui.compose` salah.)
2. **Argumen model bersifat posisional**, urut sesuai parameter. Taruh parameter terpenting di depan, jaga ≤ 6 parameter, parameter opsional di belakang.
3. Tipe yang boleh: `String`, `Boolean`, `Int`, `Long`, `Float`, `Double`, enum, `List`, `Map`, data class biasa, sealed interface, `OpenUIChildren`, `OpenUIActionPlan?`. **Dilarang** `Date`, `Color`, `Pair`, `Set`, lambda (build error). Hanya `modifier: Modifier` yang boleh menjadi parameter non-prop.
4. Default harus **konstanta** (literal, enum, `emptyList()` dll). Selain itu `= null` lalu isi di dalam badan fungsi.
5. KDoc: kalimat ringkasan sampai baris kosong menjadi deskripsi untuk model; `@param x teks` menjelaskan prop. Tulis agar model tahu **kapan** memakainya.
6. Daftarkan nilai generated saja (`TrafficTableComponent`), bukan `::TrafficTable`. Modul `:app` menghasilkan `AppOpenUI`.
7. Komponen yang prop wajibnya kosong **tidak digambar**; jangan membuat prop wajib untuk data yang bisa belum tiba. Beri default aman.
8. Root: model selalu menulis `root = Answer([...])`. Buat komponen `Answer(children: OpenUIChildren)` sebagai root (contoh di `design/kotlin/Answer.kt`) dan `OpenUILibrary(AppOpenUI, root = AnswerComponent)`.
9. Handler `@OpenUITool` **berjalan di main thread** (boleh `suspend`). Pindah ke `Dispatchers.IO` dan lewat `Mutex` sesi router sebelum memanggil Wimb0x.
10. Gunakan ID string untuk argumen; angka di atas 2^53 kehilangan presisi.
11. Preview dan test: `XComponent.preview(...)`, `OpenUIActionPlan.preview {}`, `OpenUIChildren.preview({ ... })`.

### 26.7 Toolchain (versi yang diuji pembuat library)

Gradle 9.8.2 (JDK 17+), Kotlin dan compiler Compose 2.4.21, AGP 9.5.3, KSP 2.3.14, compileSdk 37 (37.1 bila Compose 1.13.1), minSdk 26, Compose BOM 2026.09.00 atau 2026.12.00. Plugin: `id("com.openui") version "1.3.0"` dan `openui { library = "AppLibrary" }`. `pluginManagement` perlu `mavenCentral()`. Tambah `google()` dan `gradlePluginPortal()`.
- **[VERIFIKASI]** Wimb0x (Kotlin JVM 2.1.20) sebagai `includeBuild` dengan toolchain di atas. Bila gagal, pakai artefak jar hasil `publishToMavenLocal` dari Wimb0x.
- **[VERIFIKASI]** minSdk 26: pastikan Wimb0x tidak memakai API di atas level itu.

### 26.8 Alur build prompt (wajib di Fase 0)

1. `./gradlew :app:openuiExportSpec` menulis `app/build/openui/openui-spec.json`.
2. `cd tools && npm ci && node gen-prompt.mjs ../app/build/openui/openui-spec.json ../prompts ../app/src/main/assets/openui-system-prompt.txt`.
3. App membaca `assets/openui-system-prompt.txt` sebagai system prompt dan menambah **konteks dinamis singkat** di pesan user (nama router aktif, versi RouterOS, waktu, mode hanya baca).
4. Tambah task Gradle `generateOpenUIPrompt` (Exec) yang bergantung pada `openuiExportSpec` dan dijalankan sebelum `mergeAssets`. Di CI: ekspor spec dan `git diff --exit-code` agar perubahan komponen terlihat di review (saran README).
5. Export spec berjalan di JVM, jadi file yang memuat `AppLibrary` tidak boleh punya deklarasi tingkat atas yang memakai kelas Android.

### 26.9 Penanganan galat dan perbaikan otomatis

- `onError(list)` dipanggil setelah streaming selesai. Tiap `OpenUIError` punya `message` dan `hint` ("untuk manusia atau model").
- Bila `unknown-component`, `missing-required`, atau `type-mismatch` fatal: kirim **satu** permintaan perbaikan ke model berisi `hint` (maksimal 1 kali per jawaban), lalu bila masih gagal tampilkan `Notice` + chip "Coba lagi". Jangan tampilkan layar kosong.
- Peringatan (`severity = Warning`) tidak memicu perbaikan.

### 26.10 Perubahan pada rencana kerja

- **Fase 0:** proyek Gradle dengan plugin `com.openui`, satu komponen `Answer` + `TrafficTable` + satu tool `top_clients` palsu **hanya di test/debug**, `OpenUIView` dengan source tertulis tangan, export spec, `gen-prompt.mjs` jalan. Ini sekaligus menjawab verifikasi 26.2.
- **Fase 1:** `OpenAiCompatClient` streaming ke `OpenUIView`; tool `top_clients` sungguhan lewat Wimb0x di `Dispatchers.IO` + Mutex.
- Hapus spike "tool loop T1/T2" (§5.3).
- Tambah di DoD: test bahwa tidak ada `@OpenUITool` bernama aksi tulis; test `gen-prompt.mjs` tidak menyisakan kalimat "mock data"; test bahwa tampilan identik untuk dua model berbeda.

## 27. Desain V4 (MENGGANTIKAN token warna §8/§24 dan aksen cobalt bila bertentangan)

Sumber visual: `design/reference/design-v4.html`; rincian token, ikon dan tata letak di `design/DESIGN.md` §9.

### 27.1 Yang berubah
- Palet: kertas krem #EFECE6, kartu putih, tinta #18181B, aksen pink #F694C1, empat pastel (biru, peach, mint, pink) untuk kategori. Tema gelap diturunkan dari palet yang sama (kertas #121214, tinta #F4F2EE), tanpa putih atau hitam murni.
- Aksen cobalt dan pemilih aksen dihapus. Pengaturan "Aksen" tidak lagi ditampilkan; nilai lama di DataStore diabaikan.
- Ikon garis dengan LED pink (`SwIcons.kt`), logo baru, ikon launcher baru.
- Kartu memakai radius 14dp dan bayangan satu tingkat yang tipis. Aturan "tanpa bayangan" di §8 dilonggarkan hanya untuk kartu.

### 27.2 Yang tetap
- Warna hanya berarti status lewat LED/teks dengan kata atau angka; pastel hanya kategori; pink hanya isi.
- Komponen OpenUI dan props-nya tidak berubah (model tetap hanya mengisi data dan `status`).
- Aksi tulis hanya lewat `plan_action` + ConfirmSheet; mode baca saja menyembunyikan Batasi/Putus.
- Semua data berasal dari router atau Room; tidak ada data contoh di app.

### 27.3 Kriteria selesai
- Screenshot keempat tab (terang dan gelap) berdampingan dengan `design-v4.html`.
- Tidak ada warna yang di-hardcode di luar `SwTheme.kt` (`ContrastTest`).
- Semua pasangan teks lolos kontras AA ≥ 4,5 di kedua tema (`ContrastTest`).
- PDF laporan tetap tema terang dengan token V4 (`ReportTest`).

## 28. Pembaruan 2026-12-13 (Bagian 0–6 dari docs/PROMPT-AGENT-MASTER.md)

Ringkas; rincian dan alasan di docs/DECISIONS.md ADR-009..015.
- Login = pilih router (layar pertama), kunci app, Ingat sandi, label router, Keluar (ADR-010).
- Tanpa pembacaan router di latar kecuali Monitoring aktif; DataHub satu poller per sumber; CollectWorker mati (ADR-011).
- Monitoring aktif dengan durasi/metrik pilihan, agregat per menit, peringatan dengan debounce (ADR-011).
- Riwayat chat: simpan+ringkas / hapus saat ditutup / jangan simpan; compact otomatis (ADR-012).
- ContextBuilder: konteks router tanpa rahasia + kosakata nyata; "Jelaskan" (ADR-013).
- Chip saran dari kebiasaan lokal (ADR-014).
- CRUD PPPoE/queue/hotspot (+voucher) dengan pratinjau → Terapkan (Aman, dead-man `sw-rb-*`) → OK (ADR-015).
  Menggantikan batasan "hanya aksi limit/putus/secret" di bagian sebelumnya untuk ketiga entitas ini.
