# AGENTS.md — cara melanjutkan SmartWimbox

Dibaca PERTAMA oleh agent atau orang baru. Urutan baca: **AGENTS.md → docs/STATUS.md → docs/ROADMAP.md**,
lalu bagian yang sedang dikerjakan di `docs/PROMPT-AGENT-MASTER.md`.

## Apa ini
App Android native (Kotlin + Jetpack Compose + OpenUI Kotlin 1.3.0) untuk mengelola router MikroTik lewat
protokol WinBox (library `libs/Wimb0x`, submodule, TIDAK diubah). Tidak ada backend: HP bicara langsung ke
router dan langsung ke penyedia LLM milik pengguna (BYOK). Jawaban AI berupa OpenUI Lang yang dirender native;
data selalu diambil app lewat tool BACA (`Query`), bukan ditulis model.

## Aturan tetap (ringkas; versi lengkap di docs/PROMPT-AGENT-MASTER.md)
- Bukan WebView. Tanpa backend sendiri. Tanpa data dummy di app (hanya di `@Preview` dan test).
- Dua bahasa (ADR-026): teks UI baru WAJIB di `res/values/strings.xml` (Inggris) + `res/values-in/strings.xml`
  (Indonesia) dan dipanggil lewat `tr(R.string.x, args)`; `I18nTest` menolak kalimat UI yang ditulis langsung di `ui/`.
  Perintah RouterOS, pola keluaran router, dan teks untuk model tidak diterjemahkan.
- Jalur router utama = Wimb0x di balik `RouterRepository`/`SessionPool` (lihat docs/ARCHITECTURE.md).
  REST RouterOS v7 hanya untuk yang tidak bisa lewat Wimb0x. Klien API 8728: **dilarang** tanpa persetujuan pemilik.
- Sandi router, API key, sandi pelanggan TIDAK PERNAH masuk ke LLM, log, Room (kecuali Keystore), atau repo.
  Pembaca `/ppp secret` untuk daftar membuang field password (`SecretLiteParser`).
- Model tidak pernah menjalankan apa pun. Semua tulis: pratinjau (app yang menyusun perintah) → Terapkan (Aman)
  → OK. Hanya tool BACA yang didaftarkan sebagai `@OpenUITool`.
- Semua I/O di `Dispatchers.IO` dengan batas waktu. Tidak ada loading tanpa batas.
- Uji di build RELEASE di HP nyata; aksi tulis di router uji (hEX/CHR) dulu.

## Perintah yang terbukti jalan (mesin pengembang, Linux, JDK 17, 2026-12-13)
```
git submodule update --init
cd tools && npm ci && cd ..                       # sekali; gen-prompt.mjs butuh Node
./gradlew :app:testDebugUnitTest --offline         # unit test (Robolectric); lihat STATUS untuk jumlah
./gradlew :app:assembleDebug --offline             # APK debug
./gradlew :app:assembleRelease --offline           # membuat ulang system prompt + APK rilis (R8)
./gradlew :app:assembleRelease -Psw.skipPrompt=true  # tanpa Node: pakai prompt yang sudah ada di assets
adb install -r app/build/outputs/apk/release/app-release.apk
adb logcat -s SW_PERF                              # angka performa (tanpa isi data)
```

## Peta folder
```
app/src/main/java/id/smartwimbox/
  App.kt, AppGraph.kt      service locator (tanpa DI framework), WorkManager worker, Alerts
  MainActivity.kt          satu activity, Compose; kunci app sebelum UI
  data/router              SessionPool (1 sesi/router + sesi terminal), RouterRepository, RouterProbe, LaneLock,
                           RouterPerf (SW_PERF), PingParser, SecretLite, RouterScripts (terminal/scheduler)
  data/llm                 LlmClient OpenAI-kompatibel & Anthropic (SSE), EndpointPolicy, Providers
  data/db                  Room AppDb (skema di app/schemas)
  data/prefs               DataStore Prefs (AppPrefs, ModelProfile)
  data/secure              CredentialStore (Keystore AES-GCM)
  domain/                  SecretFilter, ClientSearch, NameResolver, Fmt/Units, LocalScreens (template OpenUI)
  domain/chat              ChatOrchestrator, IntentRouter (jalur cepat), ContextBuilder, ChatCompactor, Recommender
  domain/actions           aksi lama (limit/putus/secret) + crud/ (PPPoE/queue/hotspot, SafeApply) + script/ (Mode Script)
  domain/live, tools       Pantau live (trafik, ping), tool BACA OpenUI (RouterTools, LiveTools)
  domain/datahub           DataHub (poller bersama per router+sumber)
  service                  MonitorService (foreground), SafeApplyService (hitung mundur Terapkan Aman)
  ui/                      AppShell, AppViewModel, layar (screens/), komponen OpenUI (components/), tema (theme/)
app/src/test/              unit test JVM/Robolectric
prompts/                   soul.md, rules.md, examples.md → system prompt (tools/gen-prompt.mjs saat build)
design/                    DESIGN.md, reference/*.html (design-v4.html = acuan visual)
docs/                      STATUS, ROADMAP, ARCHITECTURE, DECISIONS (ADR), PERF, PERF-ROUTER, LIB-REQUESTS, EVAL, DEMO-SCRIPT
libs/Wimb0x                library WinBox (submodule, jangan diubah; kebutuhan → docs/LIB-REQUESTS.md)
```

## Dokumentasi WAJIB sebelum melapor selesai
Bagian dianggap BELUM selesai bila ini belum diperbarui:
1. `docs/STATUS.md` — apa yang jalan, apa yang rusak, commit/build terakhir, bagian berikutnya.
2. `docs/ROADMAP.md` — centang bagian, isi kolom **Bukti** (test, log, rekaman) dan **Belum diuji**.
3. `CHANGELOG.md` — entri baru di atas.
4. `docs/DECISIONS.md` — ADR bernomor lanjutan untuk setiap keputusan baru.
5. Bila ada field Wimb0x yang belum terpetakan atau fungsi yang kurang: `docs/LIB-REQUESTS.md`.

## Kebiasaan kerja
- Ukur dulu (tag `SW_PERF`), ubah, ukur lagi. Tulis angka sebelum/sesudah di docs/PERF.md.
- Jangan menulis "selesai" untuk hal yang belum diuji di HP/router nyata: tulis **[VERIFIKASI]** atau "Belum diuji".
- Commit per bagian, pesan dalam Bahasa Indonesia atau Inggris singkat. Jangan commit kredensial, rekaman berisi nama pelanggan, atau `local.properties`.
