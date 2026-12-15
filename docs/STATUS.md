# Status

Diperbarui: 2026-12-15 (Revisi 15 Des T1–T6, ADR-023..026: RouterGateway 3 jalur + snapshot, agent lebih cepat, few-shot interaktif, Mode Demo + diagnostik, dua bahasa ID/EN; sebelumnya ADR-022 Agent cepat & interaktif). AI + OpenUI kini jalur utama untuk semua pesan, chip, dan tombol (ADR-018..021). Semua bagian D, 0–10 dan Agent inti sudah dikerjakan di kode; yang tersisa adalah uji di HP nyata, router uji, dan dengan API key (lihat kolom "Belum diuji" di ROADMAP).

## Build dan test terakhir (mesin pengembang, Linux, JDK 17, Gradle 9.8.2)
| Perintah | Hasil |
|---|---|
| `./gradlew :app:testDebugUnitTest --offline` | LULUS: 196 test, 0 gagal, 6 dilewati (revisi 15 Des: +4 `GatewayTest`, +2 `InteractiveAgentTest`, +7 `I18nTest`; ADR-022: +10 di `InteractiveAgentTest`; Agent inti: +15 di `AgentTest`/`AgentPromptSizeTest`; Bagian 9: 158; sebelum Bagian 0: 101) (harness yang butuh router/API key dari environment: `RouterHarnessTest`, `EvalHarnessTest`) |
| `./gradlew :app:assembleDebug --offline` | LULUS (app-debug.apk 17 MB) |
| `app-release.apk` terakhir | 4,0 MB (4.007.383 B), dibuat 2026-12-15 12:10 (T6: 1.100 teks × 2 bahasa; prompt 60.238 karakter, 38 komponen, 25 tool; lintVital lulus) |
| Commit terakhir sebelum Bagian D | 4d004a7 "Pantau V4 layout, router ping chart, client search, on-demand secret password" |

## Revisi 15 Des (2026-12-15, unit test + build; belum di HP)
- T1: `RouterGateway` 3 jalur (baca / push WinboxSubscriber / terminal), push berhenti saat tak ada yang melihat, MD5 → polling, `SnapshotStore` (ADR-023).
- T2–T3: snapshot di konteks agent, tool mulai saat panggilan lengkap di stream, maks 3 putaran, few-shot 7 ID + 3 EN (ADR-024).
- T4–T5: Mode Demo, SW_PERF per tahap, prefetch snapshot saat mengetik, stabilitas Compose, Baseline Profile, diagnostik token/cache/sumber (ADR-025).
- T6: dua bahasa ID/EN untuk UI, laporan, notifikasi, angka; prompt Inggris + glosarium; bahasa jawaban AI mengikuti pesan (ADR-026).
- Belum diuji di HP: semua angka waktu/jank, push di router nyata, tampilan bahasa Inggris, model mengikuti bahasa.

## Yang jalan (terbukti di emulator + router RB5009 v7.25.2 nyata, lihat DECISIONS ADR-004..008)
- Tambah/uji/simpan router tanpa beku; galat per tahap (ADR-002).
- Pantau V4: Sistem, Client & Jaringan, Trafik terbesar (60 dtk), Ping multi-target dari router.
- Jalur cepat tanpa LLM untuk pertanyaan umum; pencarian client substring ("cek budi").
- Laporan PDF/CSV dari data lokal; Monitor (foreground service) dengan laporan.
- Aksi tulis lama lewat ConfirmSheet: batasi (queue), hapus batas, putus sesi, aktif/nonaktif secret.

## Bagian 0–3 (2026-12-13, hanya unit test; belum di HP)
- Semua tool dibungkus batas waktu; hasil akhir selalu sukses/kosong/galat/timeout (ADR-009).
- Layar Login sebagai layar pertama, kunci app, Ingat sandi, label Uji/Produksi/Baca saja, Keluar (ADR-010).
- DataHub: satu poller per sumber, berhenti saat tak terlihat/latar/layar mati; CollectWorker mati (ADR-011).
- Monitoring aktif: durasi + metrik, agregat per menit, peringatan dengan debounce, "pantau trafik 1 jam".
- Riwayat chat: mode simpan/memori/jangan simpan, Baru/Bersihkan/Riwayat + Urungkan, ringkas otomatis (ADR-012).
- AI paham konteks: ContextBuilder (router, keadaan dari cache, kosakata nyata, asal pertanyaan), Jelaskan (ADR-013).
- Chip saran dari kebiasaan lokal (peluruhan 7 hari, jam, router), tahan = sembunyikan (ADR-014).
- CRUD PPPoE/queue/hotspot (+voucher) dengan pratinjau → Terapkan (Aman) → OK, dead-man `sw-rb-*` di router (ADR-015). **Belum pernah dijalankan ke router.**
- Room versi 5 (tabel action_events, safe_actions, scripts disiapkan untuk Bagian 5/6/10).
- Bagian 7–8 diperiksa: token warna (juga PDF voucher), histeresis Pantau, ping per menit; retensi data dipulihkan.
- Mode Script: ScriptProposal → ScriptAnalyzer → ScriptPreviewSheet → Terapkan (Aman) lewat terminal Wimb0x, pustaka + .rsc (ADR-016). **Belum pernah dijalankan ke router.**
- Laporan: halaman 2 + pola log + perubahan, nama file `SmartWimbox_…`, CSV voucher ber-BOM, konfirmasi ekspor voucher (ADR-017).

## Agent cepat & interaktif (ADR-022, 2026-12-14, hanya unit test; belum di HP/model nyata)
- Tool dalam satu putaran berjalan paralel; batas per tool (baca 4, ping 5, diagnose 6 dtk); lewat batas = "menyusul" di kartu live, tidak menahan jawaban; tool+argumen sama tidak dipanggil dua kali.
- Tool baca baru untuk "WA/Facebook error": check_dns, check_block, check_reachability (ping + TCP 443), get_conn_stats; find_down_links memberi peran + relevansi.
- Komponen interaktif: ActionRow, PingPanel, DnsCheck, BlockCheck, InterfaceList (ketuk = grafik live 60 dtk), LiveMetric, MiniTrend, Segmented, Expandable; VerdictHero bertombol; checklist bisa dibuka + "Cek lagi". Ulang = muat ulang kartu yang sama.
- Cegah kirim ganda, chip tanpa pertanyaan pengguna (maks 4), panel menciut saat kartu pertama muncul, "Lihat proses" kontras tinggi 48 dp, judul percakapan otomatis.
- Investigasi ping timeout: lihat INVESTIGASI-PING di DECISIONS (12.001 ms = batas agent lama + antre di sesi terminal).

## Agent inti (2026-12-14, hanya unit test; belum di HP/model nyata)
- Semua pesan/chip/tombol → `AgentLoop`: declare_plan → maks 4 putaran tool baca (25 dtk) → jawaban OpenUI. Template lokal hanya "AI tidak tersedia - jawaban dasar".
- Panel proses (Maksud → Rencana → kode → UI), menciut jadi "Maksud: … · N tool · X dtk · Lihat proses".
- EntityMemory ("dia" = client aktif), pencarian toleran salah ketik, RADIUS tidak pernah merah, diagnose_client = fakta.
- Galat AI per kode HTTP asli + kartu "Coba lagi (N dtk)" / "Uji model" / "Pengaturan Model AI"; satu permintaan sekaligus; log permintaan AI.
- Penyebab 429 yang ditemukan dari kode: prompt OpenUI ±13–15 rb token dikirim di tiap putaran; kini putaran alat memakai prompt ±2,5 rb token (AUDIT-AGENT).
- Login setiap buka app (masuk otomatis bawaan mati), router terakhir di atas + dihangatkan; "Tes & simpan".
- 👍/👎 + "Bukan ini maksud saya" → contoh/pelajaran lokal; Privasi ketat (alias).

## Yang belum / rusak / belum diverifikasi
- **Tidak ada HP fisik dan tidak ada router uji yang bisa ditulis** di lingkungan agent. Semua bukti HP/router
  di dokumen ini berasal dari sesi sebelumnya (emulator + RB5009 baca saja).
- Model AI sungguhan belum pernah diuji (tidak ada API key): TTFT, format jawaban, EVAL, dan seluruh agent (tool calling OpenAI/Anthropic hanya diuji dengan klien palsu, bukan dengan server penyedia).
- Penyebab 429 di HP belum dikonfirmasi dari log nyata; perbaikan berdasarkan analisis ukuran prompt.
- Aksi tulis (lama, CRUD Bagian 6, dan Mode Script Bagian 10) belum pernah diuji di router nyata. Uji di hEX/CHR sebelum router produksi.
- Baseline Profile belum dibuat; cold start emulator 2,2 dtk (target 1,2 dtk).

## Catatan untuk yang melanjutkan
- Lingkungan agent tidak punya `adb` device. Bagian yang butuh rekaman layar/HP ditandai "Belum diuji" di ROADMAP.
