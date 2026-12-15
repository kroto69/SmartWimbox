# Anggaran performa (PRD §25.4)

Pengukuran di sini **hanya dari emulator** (x86_64, render perangkat lunak swiftshader, tanpa router). Angka HP kelas menengah dan dengan router nyata **belum diukur**.

| Metrik | Target | Hasil | Catatan |
|---|---|---|---|
| Ukuran APK rilis | < 25 MB | **2,9 MB** (`app-release.apk`, R8 + shrinkResources) | T |
| Cold start sampai layar pertama | < 1,2 dtk | 2,2 dtk di emulator swiftshader (`am start -W`, TotalTime 2221 ms) | Emulator tanpa GPU; perlu ukur ulang di HP + Baseline Profile |
| Pindah router (sesi hangat) | < 300 ms | belum diukur | Cache overview di Room + `SessionPool` hangat maks 3 |
| Umpan balik tombol | < 100 ms | ripple/LED loading sinkron di UI | — |
| Token pertama AI | < 1,5 dtk + waktu model | belum diukur (tanpa API key) | Uji model mencatat TTFT ke profil |
| Frame | ≤ 32 ms | belum diukur | |
| RAM Foreground Service | < 80 MB | belum diukur | |

Teknik yang sudah dipasang: cache dulu (overview terakhir di Room, data `Query` default kosong), penggabungan permintaan identik 1 dtk di `RouterRepository`, timeout per koneksi dengan socket ditutup paksa, semua I/O di `Dispatchers.IO`, StrictMode di debug, `LazyColumn` dengan key stabil, R8. **Baseline Profile belum dibuat** (butuh perangkat untuk merekam).

---

# Pindah tab, streaming, chat (2026-12-13)

**Lingkungan ukur (baca dulu):** build **RELEASE** (R8 + shrinkResources) di **emulator** x86_64 dengan GPU
perangkat lunak (swiftshader), BUKAN HP nyata. Router sungguhan (RB5009, RouterOS 7.25.2, ±337 client) lewat
internet dari emulator. Model AI = **server SSE tiruan lokal** (OpenAI-compatible, token pertama 0,7 dtk, 4 karakter
tiap 15 ms; jawaban OpenUI tetap 563 karakter) karena tidak ada API key. Jadi angka streaming mengukur SISI APP
(penerimaan chunk, throttle, recomposition), bukan kecepatan model.

Pencatat (tag `SW_PERF`, hanya angka): `tab_return:pantau` (ketuk tab → komposisi pertama kartu berisi angka),
`fastpath_card` (kirim pertanyaan → kartu jalur cepat berisi angka), `llm_request/llm_ttft/llm_total/llm_gap/
llm_chunks/llm_prompt`, `recompose:*` (pengganti Layout Inspector di release: penghitung `SideEffect` per komposisi),
`ui_emit`, `ui_scroll`. Jank: `dumpsys gfxinfo` per skenario; skrip `measure.sh` (8× Pantau→Tanya→Pantau,
4× pertanyaan jalur cepat, 3× jawaban model, 12 swipe di chat).

**Catatan jank emulator:** di swiftshader hampir semua frame lambat karena "Slow issue draw commands" (rasterisasi
GPU di CPU host), bukan kerja app. Persentase janky di sini TIDAK bisa dibandingkan dengan target < 3 % di HP.
Yang bermakna di sini: angka `SW_PERF`, jumlah recomposition, dan `Slow UI thread`.

## Hasil sebelum / sesudah (emulator, build release, router RB5009 nyata, model = server tiruan)

| Ukuran | Sebelum | Sesudah | Target |
|---|---|---|---|
| `tab_return:pantau` (8× Tanya→Pantau), rata-rata | **303 ms** (205–554), selalu lewat skeleton | **18 ms** (9–31), angka di frame pertama | < 100 ms |
| Jalur cepat: kirim → kartu berisi angka (`fastpath_card`) | (hanya frasa persis; tidak diukur) | **38–123 ms** (boros, kondisi, ping, trafik interface) | < 300 ms |
| Prompt per permintaan model (`llm_prompt`) | 38–41 rb karakter (~10 rb token), **naik ±600 karakter/giliran** (source jawaban lama penuh) | ~40 rb karakter, **tetap** (6 pesan, jawaban lama diringkas) | — |
| Awalan prompt identik antar-permintaan | **tidak** (jam per menit di dalam system prompt) | **ya** (konteks berubah di akhir) | caching aktif |
| Chunk SSE diterima app (`llm_gap`) | 15,4 ms rata (= laju server) | 15,4 ms | lancar |
| Source diterbitkan ke UI per jawaban (`ui_emit`) | 33–34 (tiap 60 ms) | 65–66 (tiap 33 ms, lebih mulus) | ≤ 1/frame |
| Recompose **layar Tanya** per jawaban (`tanya_screen`) | **58–94** | **3–28** | hanya item live |
| Recompose item live (`msg_live`) | 34–35 | 65–67 (= jumlah terbit) | |
| Auto-scroll per jawaban | `animateScrollToItem` tiap update | 9–39 `scrollBy` tanpa animasi, hanya bila di bawah | |
| `Slow UI thread` saat streaming (3 jawaban) | **118** | **16** | |
| `Slow UI thread` saat scroll chat (12 swipe) | **96** | **1** | |
| Janky frame scroll chat (gfxinfo) | 73 % | **7,5 %** (run lain 3,9 %) | < 3 % di HP |
| Janky frame streaming (gfxinfo) | 57 % | 41 % — hampir semuanya "Slow issue draw commands" (GPU emulasi) | < 3 % di HP |

Penyebab dominan tiap gejala (dari angka di atas):

1. **Pantau → Tanya → Pantau memuat ulang** = masalah STATE, bukan router/jaringan. Router membalas cepat
   (baca interface 120–290 ms, sistem 16–27 ms), tetapi `when (tab)` membuang sesi OpenUI beserta hasil Query
   sehingga setiap kembali mulai dari skeleton (303 ms rata di emulator, lebih lama di HP + router jauh). Diperbaiki
   dengan state OpenUI milik ViewModel + isi default Query dari cache (`docs/DECISIONS.md` D-INSTANT). Lapisan redup
   bawaan OpenUI saat Query menyegarkan juga dimatikan (rekaman: angka penuh sejak frame pertama).
2. **Streaming tersendat** = APP, bukan model/jaringan: chunk datang rata tiap 15 ms, tetapi tiap terbitan
   me-recompose SELURUH layar Tanya dan memicu `animateScrollToItem`. Sekarang hanya item live yang recompose
   dan scroll tanpa animasi. TTFT model sungguhan belum bisa diukur (tanpa API key); pencatat `llm_ttft` siap.
3. **Chat lag** = APP: input di dalam layar yang sama (mengetik me-recompose daftar), semua riwayat dimuat,
   auto-scroll beranimasi. Sekarang input terpisah, 20 pesan + paginasi, `contentType` per jenis.
   Ditemukan saat ukur: jendela 20 pesan membuat jumlah pesan tetap sehingga auto-scroll tidak terpicu
   (kartu baru tertinggal di bawah, 2–7 dtk) → kunci diganti id pesan terakhir.

**Belum diukur (tandai jelas):** HP nyata (jank < 3 %, tab_return di HP), TTFT dan tokens/s model sungguhan per
provider dengan/tanpa prompt caching, Layout Inspector (diganti penghitung `recompose:*`), rekaman streaming.
Rekaman 10 dtk pindah tab ada di mesin pengembang (tidak di-commit karena memuat nama pelanggan router uji).

---

# Bagian 0 (2026-12-13): batas waktu tool

Pencatat baru `SW_PERF tool:<nama>:<hasil>` (ms per panggilan tool OpenUI, termasuk antre Mutex). Anggaran:
baca 8 dtk, ping 20 dtk, tool gabungan 15 dtk (ADR-009). Diuji unit test, **belum diukur di HP/router nyata**:
jalankan `adb logcat -s SW_PERF | grep tool:` saat router dimatikan; setiap kartu harus menulis `:timeout` atau
`:error` ≤ anggarannya.

# Bagian 2 (2026-12-13): interval saat terlihat

| Sumber (DataHub) | Interval | Siapa yang memakai | Catatan |
|---|---|---|---|
| `system` (/system resource + identity) | 5 dtk | Kartu Sistem | 2 singleton, 16–27 ms di RB5009 (ADR-005) |
| `iface` (tabel interface + stats, semua interface sekaligus) | 3 dtk | Sistem/Client/Trafik | 359 baris, 130–220 ms di RB5009 (ADR-007); client online dari interface `<pppoe-…>` |
| `ping` (terminal, 4 target × 3 paket) | 10 dtk | Kartu Ping | ±2,2 dtk per siklus, sesi terminal terpisah (ADR-008) |
| Router tab interface | 10 dtk (Query) | Tab Router | |
| Daftar PPP penuh / secret | tidak di-poll | Pencarian, detail | cache 20 dtk / 45 dtk |
| Monitoring aktif | 15 dtk (≤15 m) / 30 dtk | MonitorService | satu-satunya di latar |

Target panggilan per menit saat Pantau terlihat: system 12, iface 20, ping 6 siklus. **Belum diukur di HP**:
`adb logcat -s SW_PERF | grep hub:` selama 60 dtk, lalu pindah tab → harus berhenti ≤ 5 dtk; tekan Home → 0.


---

# Agent cepat & interaktif (ADR-022, 2026-12-14): BELUM DIUKUR
Butuh HP + build release + router produksi + API key; tidak ada di lingkungan pengembangan.

| Metrik | Target | Sebelum (bukti HP 14 Des 12.25) | Sesudah |
|---|---|---|---|
| Panel proses mulai | < 300 ms | – | belum diukur |
| Kartu pertama | < 3 dtk | ±15 dtk (ping 12.001 ms ×2) | belum diukur |
| Jawaban lengkap (di luar yang menyusul) | < 6 dtk | ±15+ dtk | belum diukur |
| Janky frame (streaming / panel terbuka / scroll) | < 3% | – | belum diukur |

Cara ukur: `adb shell dumpsys gfxinfo id.smartwimbox reset` → kirim pertanyaan #16 EVAL → `dumpsys gfxinfo`;
waktu dari logcat `SW_PERF` (`llm_request`, `tool:*`, `ui_emit`) dan jejak panel (`traceJson`: ms per langkah).
Rekaman sebelum/sesudah: `adb shell screenrecord` (tanpa nama pelanggan asli).
Batas yang bisa dihitung dari kode: tool paralel → waktu putaran ≈ tool terlambat (maks 4–6 dtk, ping detached
maks 5 dtk lalu menyusul), bukan jumlahnya.

# Revisi 15 Des (T4, ADR-025): anggaran waktu, BELUM DIUKUR
Semua tahap kini dicatat ke logcat `SW_PERF` (ms sejak ketukan kirim) dan ke jejak panel (`intentMs`, `firstCardMs`,
token, cache hit; tampil saat "Lihat proses" dibuka). Butuh HP + build release + router + API key.

| Tahap | Kunci SW_PERF | Target | Hasil |
|---|---|---|---|
| Kirim → gelembung + panel | `agent_panel` | < 100 ms | belum diukur |
| ① Maksud tampil | `agent_intent` | < 1,5 dtk | belum diukur |
| Kartu pertama | `agent_first_card` | < 3 dtk | belum diukur |
| Jawaban lengkap | `agent_done` | < 6 dtk | belum diukur |
| Aksi kartu (Ping ulang, Tes lagi) | `tool:*` | < 1 dtk (di luar ping itu sendiri) | belum diukur |
| Pindah tab | – (dari cache DataHub) | instan | belum diukur |
| Data live setelah router berubah | push `sample(250)` | ≤ 1 dtk | belum diukur |
| Janky frame | gfxinfo | < 3% | belum diukur |

Yang sudah dilakukan untuk jank: `app/compose-stability.conf` (model UI + List/Map stabil), Baseline Profile
tulisan tangan (`src/main/baseline-prof.txt`, dipasang ProfileInstaller), R8 full mode (bawaan AGP 9), update live
maks 4×/dtk (sample 250 ms), panel proses throttle satu frame.
