# Skrip demo 60 detik (PRD §24.8)

Pakai **router uji**, bukan produksi. Siapkan: 1 router dengan beberapa sesi PPPoE aktif, model AI sudah diatur dan lolos Uji model, app dibuka minimal sekali kemarin (supaya Brief berisi).

| Detik | Adegan | Yang ditekan |
|---|---|---|
| 0–8 | Buka app → tab Pantau, kartu **Brief** di atas | — |
| 8–18 | Ketuk "Siapa yang putus-sambung?" → tabel → ketuk baris → Diagnosa | chip Brief, baris tabel, "Diagnosa" |
| 18–30 | Tab Tanya, ketik "yg boros siapa" → TrafficTable → Batasi → ConfirmSheet (perintah RouterOS) → Terapkan → toast Batalkan | "Batasi", "Batasi 30 Mbps" |
| 30–45 | Ketik "buatkan dashboard NOC: interface paling sibuk, ping 8.8.8.8 dan 1.1.1.1, uptime" → pratinjau → Simpan ke Pantau | "Simpan ke Pantau" |
| 45–52 | Tutup app, buka lagi → dashboard NOC ada di chip Pantau; ketuk nama router di header → pilih router lain | pill router |
| 52–60 | Penutup: "SmartWimbox — router-mu menjawab dengan layar." | — |

### Adegan tambahan: unduh laporan monitoring (± 10 detik, bisa disisipkan setelah detik 45)

Persiapan: satu monitor sedang berjalan atau baru selesai ("pantau trafik 1 jam" sebelum demo).

| Langkah | Yang ditekan | Yang terlihat |
|---|---|---|
| 1 | Tab Tanya, ketik "pantauan" | MonitorCard: progres, WAN/CPU/Online, tombol Hentikan · **Unduh** · Bagikan |
| 2 | **Unduh** → "Unduh PDF · untuk dibaca dan dikirim" | Lembar Unduh laporan, lalu pemilih file Android dengan nama `smartwimbox-<router>-monitor-<yyyyMMdd-HHmm>.pdf` |
| 3 | SIMPAN | Toast "Tersimpan: …pdf". Buka dari Files: halaman 1 ringkasan (pita tape, vonis LED + kata status, angka), halaman 2+ tabel sampel |
| 4 (opsional) | Unduh lagi → "Unduh CSV" | CSV yang langsung terbuka rapi di Excel (BOM UTF-8) |

Kalimat narasi: "Laporan ini dibuat dari data di HP, bukan dari AI, jadi tetap bisa dibuat tanpa internet."

Catatan: "yg boros siapa" dijawab jalur lokal (tanpa model) sehingga instan; pertanyaan dashboard memakai model.

**Belum dilakukan:** rekaman video dan uji dengan 2 admin (§24.9) — butuh router dan HP nyata.
