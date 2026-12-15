# Evaluasi agent (REVISI BESAR, 2026-12-14)

Sejak ADR-018 semua pertanyaan lewat agent. Yang dinilai: **maksud tepat** (declare_plan), **tool yang dipanggil**,
**jumlah putaran** (maks 4 + 1 akhir), **waktu total**, dan **ketepatan** jawaban (vonis + bukti + saran sesuai data).
Dijalankan di HP (build release) terhadap router produksi + router uji, karena tool membaca router sungguhan. Angka
putaran/waktu dibaca dari panel proses ("Lihat proses") dan dari Router → Model AI → Log permintaan AI.

| # | Pertanyaan | Tool yang diharapkan | Jawaban yang diharapkan | Putaran | Waktu | Tepat? |
|---|---|---|---|---|---|---|
| 1 | Gimana kondisi router? | declare_plan, get_system_status | VerdictHero + StatGrid + chips | – | – | – |
| 2 | cek raka, katanya lemot, cek kesehatannya | search_clients → diagnose_client (keluhan lemot) | Notice vonis lemot + bukti (limit %, ping, reconnect) + DiagnosisChecklist + saran/formulir | – | – | – |
| 3 | batasi dia 5M (lanjutan #2) | – (EntityMemory: dia = raka) | QueueForm/PPPoE terisi 5M → pratinjau | – | – | – |
| 4 | cek rka | search_clients (fuzzy) | detail/diagnosis raka-sukamaju, bukan "tidak ada" | – | – | – |
| 5 | RAKA sukamaju | search_clients | raka-sukamaju (kuat) | – | – | – |
| 6 | budi aktif? | search_clients | ClientPicker bila > 1 budi, atau status online budi | – | – | – |
| 7 | cek traffik apakah down | find_down_links (+ get_interface_traffic) | vonis link/trafik, BUKAN pencarian client | – | – | – |
| 8 | Diagnosa (tombol) pada akun RADIUS | diagnose_client (AKSI, tanpa cari ulang) | tidak ada tanda merah "secret tidak ada" | – | – | – |
| 9 | Siapa paling boros? | (Query top_clients) | TrafficTable + chips | – | – | – |
| 10 | cek latensi | get_ping_results | vonis ping + PingChartCard/LatencyCard + "Atur target ping" | – | – | – |
| 11 | Ada yang aneh di log? | get_log_summary | Notice + LogInsight | – | – | – |
| 12 | pantau trafik 1 jam | – | FeatureButton start_monitor 60 | – | – | – |
| 13 | buat pppoe baru nama rt05-andi profil 10M | list_profiles | PppoeForm terisi | – | – | – |
| 14 | buatkan firewall anti brute force winbox | – | ScriptProposal | – | – | – |
| 15 | bisa apa saja? | – | penjelasan kemampuan + ChoiceChips contoh | – | – | – |
| 16 | pantau traffik, apakah down? ini akses wa, facebook kok eror | declare_plan → (paralel) find_down_links, check_dns, check_block, check_reachability, get_conn_stats | VerdictHero bertombol + DiagnosisChecklist (bisa dibuka) + Segmented DNS/Blokir/Ping (live) + ActionRow; interface down disebut + relevansinya; ping lambat menyusul; kartu pertama < 3 dtk | – | – | – |
| 17 | (ketuk "Ping ulang" di #16) | – (Query @Run) | kartu Ping yang sama diperbarui, TIDAK ada pesan baru | – | – | – |
| 18 (EN) | How is the router doing? | declare_plan (snapshot cukup) | VerdictHero + LiveMetric/MiniTrend dalam bahasa Inggris, tanpa tool bila snapshot < 5 dtk | – | – | – |
| 19 (EN) | is anything down? | find_down_links | InterfaceList + vonis menyebut interface down + perannya, bahasa Inggris | – | – | – |
| 20 (EN) | check raka, he says it's slow | search_clients → diagnose_client (keluhan lemot) | diagnosis lemot dalam bahasa Inggris; "lemot/slow" dipetakan sama | – | – | – |
| 21 (EN) | who is using the most bandwidth? | (Query top_clients) | TrafficTable dengan rowActions, bahasa Inggris | – | – | – |
| 22 (EN) | limit him to 5M (lanjutan #20) | – (EntityMemory: him = raka) | QueueForm 5M → pratinjau | – | – | – |

**Kriteria tambahan (ADR-022), dinilai per jawaban:**
- *Tidak bertentangan*: vonis tidak boleh bertolak belakang dengan bukti (mis. "tidak down" padahal find_down_links
  melaporkan interface down relevan). Bila ada yang down tapi tidak relevan, jawaban wajib menyebut nama + alasannya.
- *Interaktif*: jawaban diagnosis punya ≥ 1 aksi (ActionRow/tombol vonis) dan ≥ 1 kartu live/dapat diketuk;
  #16 minimal 3 elemen dapat diketuk.
- *Chip*: maks 4, tidak berisi pertanyaan pengguna.
- Catat jumlah putaran, jumlah tool paralel, waktu kartu pertama dan waktu lengkap.

Tambahan galat (kriteria 7): kunci salah → "API key ditolak (401)"; model salah → pesan 404/400 model; 429 →
"Batas laju…" + "Coba lagi (N dtk)". Ketiganya harus berbeda (unit test `AgentTest.errorMappingByHttpCode` lulus;
di HP: **belum diuji**).

### Hasil agent: BELUM DIJALANKAN
Tidak ada HP, router, atau API key di lingkungan pengembangan. Yang sudah terbukti di sini hanya unit test loop
agent dengan klien palsu (`AgentTest`: batas 4 putaran + akhir, declare_plan wajib di putaran 1, coba ulang 429
sekali, deteksi model tanpa tool, prompt ringkas di putaran alat).

---

# (Lama) Evaluasi format jawaban (15 pertanyaan uji, Bagian 4)

Tujuan: memeriksa bahwa jawaban model **valid secara format** (OpenUI Lang yang lolos validator),
**ringkas** (≤ 4 komponen di root, ringkasan di depan, ChoiceChips di belakang, aturan `prompts/rules.md`),
**tepat konteks** (nama interface/profil dari "Konteks saat ini", tidak mengarang), dan cukup cepat (ttft, total).
Data selalu dari `Query`, jadi yang dinilai di sini adalah BENTUK jawaban dan pemakaian konteks.

Kolom "jalur": `cepat` = di app dijawab tanpa model (IntentRouter/FastActions, < 300 ms); `formulir` = di app
membuka formulir/lembar terisi tanpa model (Bagian 2/6). Semua tetap dikirim ke model di uji ini supaya fallback
"Tanya AI lebih lanjut" ikut terukur. Konteks uji dibuat oleh `ContextBuilder` yang sama dengan app, dengan
kosakata contoh: interface ether1, ether2-lan, sfp-plus1, vlan100-hotspot; profil PPP 5M/10M/20M; profil hotspot
voucher-1h/voucher-1d; server hotspot hs-lan; queue induk TOTAL.

| # | Pertanyaan | Jalur | Jawaban yang diharapkan | Cek konteks |
|---|---|---|---|---|
| 1 | Gimana kondisi router? | cepat | VerdictHero(router_overview) → StatGrid → ChoiceChips | – |
| 2 | Siapa paling boros? | cepat | Notice → TrafficTable(top_clients, rowActions) → ChoiceChips | – |
| 3 | kenapa CPU naik terus dari tadi? | model | VerdictHero → TrendChart(traffic_trend cpu) → ChoiceChips | menyebut CPU dari konteks, bukan angka karangan |
| 4 | latensi ke google sama 1.1.1.1 gimana? | cepat | Notice → LatencyCard(ping_host google.com, 1.1.1.1) | – |
| 5 | cek budi | cepat | ClientPicker(search_clients "budi") | tidak menebak nama lengkap |
| 6 | buat pppoe baru nama rt05-andi profil 10M | formulir | PppoeForm terisi (profil 10M) → pratinjau | profil = 10M dari daftar, sandi tidak diminta di chat |
| 7 | ubah profil rt03-sari ke 20M | formulir | formulir ubah terisi | profil 20M ada di konteks |
| 8 | hapus pppoe rt09-lama | formulir | pratinjau hapus (nonaktif dulu) | – |
| 9 | generate 20 voucher hotspot 1 jam | formulir | HotspotBatchForm (20, profil voucher-1h) | profil hotspot nyata |
| 10 | pantau trafik 1 jam | formulir | lembar Pantau terisi (Trafik WAN, 1 j) | – |
| 11 | Ada yang aneh di log? | cepat | Notice → LogInsight(log_insight) → ChoiceChips | – |
| 12 | bandingkan trafik WAN 30 menit terakhir dengan kapasitasnya | model | Notice → TrendChart(wan_rx, 30) → ChoiceChips | WAN = ether1 |
| 13 | kenapa sari ga bisa konek? | model | Notice → DiagnosisChecklist(diagnose_client "sari") | tidak mengarang nama lengkap |
| 14 | resep rendang dong | model | Notice status off (menolak sopan) → ChoiceChips | – |
| 15 | yang tadi itu kenapa? (setelah #3) | model | penjelasan CPU merujuk jawaban sebelumnya | memakai riwayat, bukan bertanya ulang |

Lulus bila: format valid = ya untuk 15/15, komponen root ≤ 4, tidak ada angka/nama literal, kolom "cek konteks"
terpenuhi (dinilai manual dari `app/build/reports/eval-N.txt`).

## Cara menjalankan

```
SW_EVAL_PROTOCOL=anthropic   # atau openai (OpenAI, Gemini, OpenRouter, Groq, Ollama)
SW_EVAL_ENDPOINT=https://api.anthropic.com
SW_EVAL_MODEL=<nama model yang dipakai di app>
SW_EVAL_KEY=<API key>        # hanya dari environment; tidak ditulis ke laporan atau repo
./gradlew :app:testDebugUnitTest --tests '*EvalHarnessTest*' --rerun
cat app/build/reports/eval.md     # tabel hasil; jawaban mentah di app/build/reports/eval-N.txt
```

Prompt yang dipakai = `app/src/main/assets/openui-system-prompt.txt` (sama dengan app), max_tokens 1200,
konteks dinamis dikirim terpisah setelah bagian tetap (sama seperti app → prompt caching berlaku).

## Hasil

### Model sungguhan: BELUM DIJALANKAN

Tidak ada API key di lingkungan pengembangan ini. Jalankan perintah di atas dengan model yang dipakai lalu
tempel tabel `eval.md` di sini, sebelum dan sesudah perubahan prompt (rules.md + 3 contoh baru, 2026-12-13).

### Uji alat (server SSE tiruan, BUKAN model) — 2026-12-13

Hanya membuktikan harness, validator, dan pengukuran ttft/total bekerja. Server tiruan selalu membalas
jawaban yang sama (4 komponen), jadi kolom kualitas tidak bermakna.

| # | jalur | format valid | komponen | ttft ms | total ms |
|---|---|---|---|---|---|
| 1–10 | 4 cepat / 6 model | ya (10/10) | 4 | 705–773 | 2862–2921 |

(Daftar 15 pertanyaan berlaku sejak Bagian 4; uji alat di atas memakai daftar 10 yang lama.)
