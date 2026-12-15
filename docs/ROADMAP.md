# Roadmap

Sumber tugas: `docs/PROMPT-AGENT-MASTER.md`. Deadline lomba: **19 Des 2026 23.00 WIB**.
Prioritas: WAJIB 0–6 · BAGUS 7, 8, 10 · BOLEH MENYUSUL 9. Tag `v-lomba` setelah demo stabil (± 17 Des).

Tanda: `[x]` selesai dan terbukti di lingkungan pengembang (unit test/build) · `[~]` kode ada, bagian yang butuh
HP/router nyata belum diuji · `[ ]` belum.

| Bagian | Status | Bukti | Belum diuji (butuh HP/router nyata) |
|---|---|---|---|
| D Dokumentasi | [x] | AGENTS.md, STATUS.md, ROADMAP.md, ARCHITECTURE.md, DECISIONS.md (indeks ADR), README.md | – |
| 0 Ukur + loading menggantung | [~] | `TimeoutGateTest` (6), `ThreadingTest` (8); grep CircularProgressIndicator = 0; ADR-009 | Router dimatikan → galat < 10 dtk di HP; animator scale 0; gfxinfo HP |
| 1 Login = pilih router | [~] | `LoginLogicTest` (5); LoginScreen, SessionPool.login, DeviceAuth; ADR-010 | Cold start < 1,2 dtk; biometrik; login MD5 v6; MNDP Wi-Fi |
| 2 DataHub + Monitoring aktif | [~] | `DataHubTest` (7), `MonitorActiveTest` (5); ADR-011; PERF.md interval | Log SW_PERF/menit di HP; Monitoring 15 m dengan app ditutup |
| 3 Riwayat chat | [~] | `ChatCompactionTest` (5): pemicu >12 pesan / >6000 token, jendela 6 pesan, SecretFilter; Room v5; ADR-012 | Ringkasan dengan model nyata (tanpa API key); geser hapus di HP |
| 4 ContextBuilder | [~] | `ContextBuilderTest` (6); rules.md; EVAL.md 15 pertanyaan + harness; ADR-013 | EVAL 15/15 dengan model nyata; pemeriksaan permintaan di HP |
| 5 Jalur cepat, pencarian, rekomendasi | [~] | `RecommenderTest` (5), `IntentRouterTest` (5), pencarian di `PantauLiveTest`; ADR-014 | Waktu < 300 ms di HP; intent buat/ubah/hapus di Bagian 6 |
| 6 CRUD + Terapkan (Aman) | [~] | `CrudTest` (7), `CrudChatRouteTest` (1); CrudSheet, Kelola, SafeApplyService, dead-man; ADR-015; LIB-REQUESTS #19–22 | SEMUA kriteria router uji 1–9 (tidak ada router uji yang bisa ditulis) |
| 7 Desain V4 | [~] | Token/ikon/tata letak dari commit 397d5f1; `ContrastTest` (3) kini juga menolak int ARGB literal; filter Riwayat "Perubahan", Kelola di Router; DESIGN.md §10, PRD §28 | Screenshot 4 tab terang+gelap berdampingan dengan design-v4.html (tidak ada HP/emulator di lingkungan ini) |
| 8 Pantau + Ping | [~] | Dari commit 4d004a7 + DataHub; `PantauLiveTest` (histeresis 20 %/2 kali/10 dtk, kunci manual, throughput, validasi target, ambang, skip siklus, DNS); ping ke Room per menit + retensi 7 hari (dipulihkan di App.onCreate setelah CollectWorker mati) | Ping bergerak tiap 10 dtk tanpa tersendat di HP; ping v6 lewat terminal belum diuji |
| 9 Laporan & ekspor | [~] | PDF A4 tema terang (hal. 1 vonis+metrik+grafik+kejadian; hal. 2 tabel + **pola log** + **perubahan yang dilakukan** dari audit Bagian 6/10, tanpa perintah); CSV UTF-8 BOM (juga voucher); nama `SmartWimbox_<router>_<jenis>_<yyyyMMdd-HHmm>`; SAF + FileProvider/ACTION_SEND; ReportSanitizer; ekspor voucher dengan konfirmasi; `ReportTest` (8) | Unduh & bagikan dari HP nyata; isi PDF dibandingkan dengan data tersimpan di HP |
| 10 Mode Script | [~] | `ScriptAnalyzer` (parser \\/blok/komentar/;, klasifikasi, DITOLAK, anti-terkunci, sanitasi, validasi data router, rencana pembatalan dari snapshot) — `ScriptAnalyzerTest` (8, kriteria 3, 4, 8, 9b); `ScriptExecutor` (CapabilitySet saat login, backup `sw-pre-<id>`, snapshot, dead-man 90 dtk, per baris berhenti di galat, remove = disable lalu hapus saat OK, cek kesehatan); ScriptPreviewSheet, komponen `ScriptProposal`, Pustaka script + ekspor .rsc; rules.md; ADR-016 | Kriteria 1, 2, 5, 6, 7 butuh router uji + API key (belum ada); jalur eksekusi terminal belum dibuktikan di v6/v7; snapshot `:put [get]` belum dicek untuk menu yang nilainya berupa list |

## Revisi 15 Des: fondasi, agent, interaktif, kecepatan, dua bahasa (ADR-023..026, 2026-12-15)

| Tahap | Status | Bukti | Belum diuji (butuh HP/router/API key) |
|---|---|---|---|
| T1 Fondasi | [~] | `RouterGateway` 3 jalur (baca / push WinboxSubscriber + fallback MD5→polling, backoff / terminal `/ping count=3`, `:resolve`), push berhenti 5 dtk tanpa penonton, `SnapshotStore` (memori + Room); pingStart tidak dipakai; `GatewayTest` (4); ADR-023; LIB-REQUESTS #25–26 | Push di router v7 nyata; MD5 v6 → polling; Safe Mode Ctrl+X (belum diuji; jaring pengaman utama tetap scheduler `sw-rb-*`, lihat ADR-023) |
| T2 Agent | [~] | Snapshot di konteks; tool mulai saat panggilannya lengkap di stream (`Acc.ready`); maks 3 putaran; dedup; DNS 4 dtk; VerdictHero paling awal; `InteractiveAgentTest` (+2) | Model nyata memanggil tool paralel dan menulis vonis lebih dulu |
| T3 Interaktif | [~] | Few-shot 10 contoh (7 ID + 3 EN): kondisi router, aplikasi error, client lemot, lanjutan "dia", cek nama sebagian, buat pppoe, menolak, link down, boros, latensi; contoh bergaya laporan dihapus; test kelengkapan | Model benar-benar memakai komponen live/aksi |
| T4 Panel, kecepatan, lag | [~] | Mode Demo; SW_PERF `agent_panel/intent/first_card/done`; prefetch snapshot saat mengetik; `compose-stability.conf`; Baseline Profile; R8 full; ADR-025 | Semua angka anggaran waktu dan jank (PERF.md) |
| T5 Diagnostik | [~] | Per pesan: waktu Maksud/kartu pertama, putaran & tool, sumber data per langkah (snapshot/push/router/terminal/cache), token + cache hit; per router: mode push (`gateway.modes`), log permintaan AI (ADR-021) | Angka token/cache dari penyedia nyata |
| T6 Dua bahasa | [~] | 1.100 teks EN/ID (`values`, `values-in`), `tr()` di UI/laporan/notifikasi; Ikuti sistem/ID/EN di Router dan tombol ID/EN di Login, tanpa restart; bahasa per-app Android 13+; angka/tanggal sesuai locale; prompt Inggris + glosarium; `Answer language:` di konteks dinamis + pengaturan "Bahasa jawaban AI"; belajar lokal menyimpan bahasa (Room v7); EVAL 5 pertanyaan EN; `I18nTest` (7); ADR-026 | Tampilan EN di HP (teks lebih panjang), ganti bahasa di Android 8–12 vs 13+, model mengikuti `Answer language:` |
| Selesai keseluruhan | [~] | 196 test lulus, release + lint lulus, EVAL 22 pertanyaan | EVAL dengan model nyata, rekaman demo 60 dtk |

## Agent cepat & interaktif (ADR-022, 2026-12-14)

| Langkah | Status | Bukti | Belum diuji (butuh HP/router/API key) |
|---|---|---|---|
| 1 Kecepatan | [~] | `AgentLoop.runReads` paralel, `ToolBudget`, `SharedCalls`, dedup; INVESTIGASI-PING; `InteractiveAgentTest` (paralel, timeout, gabung, dedup) | Panel < 300 ms, kartu pertama < 3 dtk, lengkap < 6 dtk di build release |
| 2 Konsisten & keluhan aplikasi | [~] | check_dns/check_block/check_reachability/get_conn_stats, peran interface di find_down_links, aturan konsistensi di prompt; `checkBlockFindsAddressListFirewallLayer7AndDnsStatic` | Keluaran `:resolve`/`/tool fetch`/print terse di v6 & v7 nyata |
| 3 Jawaban interaktif | [~] | ActionRow, PingPanel, DnsCheck, BlockCheck, InterfaceList + IfaceLiveSheet, LiveMetric, MiniTrend, Segmented, Expandable; contoh few-shot interaktif (aplikasi error, down, client lemot, kondisi router, gagal konek) lolos validator | Model benar-benar memakai komponen ini; "Ping ulang" memperbarui kartu di HP |
| 4 UI lag & bug | [~] | `SendGuard`, `ChipGuard`, panel menciut saat kartu pertama, maks 6 langkah, Maksud 2 baris batas kata, "Lihat proses" 48 dp, judul otomatis | Jank < 3% (gfxinfo) dan rekaman sebelum/sesudah di PERF.md |

## Agent inti (REVISI BESAR, 2026-12-14)

AI (LLM) + OpenUI menjadi jalur utama; jalur cepat hanya cadangan saat AI galat (ADR-018..021, AUDIT-AGENT).

| Langkah | Status | Bukti | Belum diuji (butuh HP/router/API key) |
|---|---|---|---|
| 0 Audit + log LLM | [~] | AUDIT-AGENT di DECISIONS; `llm_requests` + logcat `SW_LLM` + lembar "Log permintaan AI"; analisis 429 (prompt 13–15 rb token tiap putaran vs TPM, ringkasan paralel, pemetaan galat) | Konfirmasi penyebab 429 dari log HP dengan penyedia yang dipakai |
| 1 Login tiap buka app | [~] | `autoLogin` bawaan mati (kunci baru `autoLogin2`); router terakhir paling atas + disorot "TERAKHIR"; dihangatkan saat di Login; "Tes & simpan" | Tutup paksa → buka → 1 ketukan di HP |
| 2 Semua lewat agent | [~] | `AgentLoop` (declare_plan wajib, maks 4 putaran/25 dtk, putaran akhir OpenUI), 12 tool baca `AgentTools`, `AgentAction` dari tombol, mode lama bila tanpa tool calling, Uji model langkah 5; `AgentTest` loop (5 test) | Jawaban nyata dengan model + router |
| 3 Konteks & ejaan | [~] | `EntityMemory`, `FuzzyClients` ("rka", "RAKA sukamaju", "budi" ganda, komentar), RADIUS normal di `Diagnoser`/`ClientFacts`/`diagnoseInner`; istilah down/lemot/boros di prompt | Kriteria 2–6 di router produksi |
| 4 diagnose_client = fakta | [~] | `ClientFacts` (sesi, reconnect 24 j, limit %, ping 5 paket, CPU, caller-id) + flag; `AgentTest.lemotFactsFlagFullLimit`, `radiusIsNeverRed` | Ping ke IP client lewat terminal di v6/v7; error/drop interface tidak tersedia di Wimb0x (dilaporkan sebagai tidak tersedia) |
| 5 CapabilityRegistry | [x] | 17 kemampuan + contoh, `FeatureButton`, test kelengkapan | – |
| 6 Panel proses | [~] | `ProcessPanel` live + ringkas "Lihat proses", jejak di `traceJson` | Kelancaran (jank) di HP |
| 7 Galat/biaya/batas laju | [~] | `LlmErrors.map`, `LlmGate`, `AiErrorCard` (hitung mundur), prompt ringkas putaran alat, cache_control, model cepat; `AgentTest` (galat, gate, 429) | Pesan berbeda untuk kunci salah/model salah/429 di HP |
| 8 Belajar lokal | [~] | 👍/👎/"Bukan ini maksud saya", `agent_memory` (200/50), few-shot 3 termirip, lembar lihat/hapus; `AgentTest.learningStripsNumbersAndNames` | – |
| 9 Privasi | [~] | Privasi ketat (`AliasVault`), search maks 20 tanpa IP, SecretFilter di tiap hasil tool; ADR-020 | Kriteria 8: periksa isi permintaan dari build uji (proxy/log) |
| 10 Kemudahan | [~] | Aksi 1 ketukan (Tes & simpan, login 1 ketuk, tombol kartu), tiap galat AI punya tombol perbaikan, ellipsis di panel/kartu | Periksa tiap layar di HP |
| Kriteria 9 EVAL | [ ] | Tabel 15 pertanyaan agent di EVAL.md | Jalankan di HP |
| Kriteria 11 Rekaman 60 dtk | [ ] | – | Rekam di HP (tanpa nama pelanggan asli) |
