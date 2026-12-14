# Lag akses router: Wimb0x, cara app memakainya, atau jaringan?

## Kesimpulan (diukur 2026-12-12, RB5009UG+S+ RouterOS 7.25.2, 337 PPP aktif)

**Penyebab dominan ada di cara app memakai terminal Wimb0x untuk ping, bukan di reader Wimb0x dan bukan di jaringan.**

1. **Login terminal tidak pernah selesai di v7.25.** Sesudah password, RouterOS mengirim deteksi terminal
   (`ESC[9999B ESC Z ESC[6n`) dan menunggu balasan posisi kursor yang tidak dikirim Wimb0x.
   `terminalLogin` menunggu 10 dtk, gagal, lalu app membuang sesi WinBox utama. Akibatnya setiap ping
   Pantau memegang sesi **10,1–10,5 dtk**, bacaan lain menunggu sampai **10,6 dtk**, dan terjadi
   **2 reconnect** dalam ~4 menit.
2. **Terminal dipakai ulang menunggu prompt 10 dtk.** `terminalExec` menunggu prompt shell sebelum
   mengirim perintah, padahal prompt itu sudah terbaca oleh perintah sebelumnya. Ping kedua dst.
   butuh **12,0 dtk**.
3. Reader Wimb0x sendiri cepat: dari PC, PPP aktif 337 baris p50 48 ms dan `/system resource` 13 ms.
   Di app angkanya setara (55 ms, 20 ms). Parse semua reader < 10 ms.

Setelah perbaikan, ping memegang sesi terminalnya sendiri 2,1 dtk (sebagian besar ping count=3 itu
sendiri), bacaan tidak lagi menunggu ping, dan tidak ada reconnect.

## A. Tabel perbandingan

Router: RB5009UG+S+, RouterOS 7.25.2, EC-SRP5/AES. Harness PC = `RouterHarnessTest` di Linux, kabel/LAN
ISP yang sama (ICMP 1,4/3,8/8,3 ms). App = build rilis di emulator Android pada PC yang sama
(ICMP dari emulator 5,7/99,7/195 ms: NAT emulator, bukan jaringan nyata). Nilai p50 / p95 dalam ms.

| Operasi | Harness PC | App (emulator), sesudah perbaikan | WinBox resmi |
|---|---|---|---|
| tcp_connect | 8,9 | 361 (NAT emulator) | belum diukur |
| login EC-SRP5 | 507 | 700 | belum diukur |
| request ringan `light:identity` | 4,7 / 17,5 | 5,0 / 7,6 | — |
| `/system resource` | 12,8 / 29,3 | 19,7 / 33,9 | belum diukur |
| PPP aktif, 337 baris, 44 KB | 48,0 / 53,7 | 55,0 / 64,1 | belum diukur |
| interface + stats, 359 baris, 222 KB | 107,2 / 125,8 | 148,8 / 197,2 | belum diukur |
| log, 895 baris, 98 KB | 45,5 / 47,5 | 87,8 | belum diukur |
| parse (semua reader) | < 1 | < 10 | — |
| login terminal | gagal 10 000 → **1 473** dengan sufiks | **1 596** (sekali per sesi) | — |
| ping count=3 lewat terminal dipakai ulang | 12 033 → **2 093** | **2 049** | — |

### Antrean dan reconnect di app (3 menit di Pantau, build rilis)

| | sebelum | perbaikan terminal | + sesi terminal terpisah |
|---|---|---|---|
| `hold:terminal` p50 | 10 129 (gagal) | 2 084 | 2 073 (di sesi sendiri) |
| `mutex_wait:sys` p50 / p95 / maks | — / — / 1 413 | 9 / 1 157 / 2 106 | **25 / 220 / 1 463** |
| `mutex_wait` maks semua bacaan | **10 617** | 5 257 | 1 566 |
| reconnect | **2** (dalam ~4 mnt) | 0 | **0** |

Maks 1,4–1,6 dtk di kolom terakhir terjadi sekali saat app baru dibuka, ketika bacaan pertama menunggu
TCP + login. Sisa antrean p95 (~220 ms) adalah bacaan interface yang sedang berjalan (359 baris, 150–200
ms). Memindahkan interface ke jalur berat diuji dan **tidak** membantu (p95 274 ms, dalam derau),
jadi dikembalikan. Perbaikannya adalah membaca satu interface saja (LIB-REQUESTS #13).

### Target

| Target | Hasil |
|---|---|
| request ringan < 150 ms setelah sesi hangat | p50 ~45 ms (antre 25 + baca 20) **tercapai**; p95 ~250 ms **belum** (antre di belakang bacaan interface) |
| Pantau tidak menunggu lebih dari satu operasi berat | **tercapai** (ping di sesi sendiri; antrean dua jalur) |
| tidak ada login ulang selama sesi normal | **tercapai** di 3 × 3 menit (reconnect 0) |
| pindah router < 300 ms | **belum diukur** (hanya satu router) |

### Belum diukur

- **HP fisik.** Semua angka "app" berasal dari emulator di PC. RTT dan TCP connect emulator jauh lebih
  buruk daripada jaringan nyata karena NAT emulator.
- **WinBox resmi.** Tidak ada WinBox di lingkungan ini.
- **hEX v6.** Hanya satu router (v7) yang tersedia.

### Cara membaca hasilnya

| Pola angka | Artinya |
|---|---|
| Harness PC juga lambat | masalah di Wimb0x atau router |
| PC cepat, HP lambat, RTT HP ≈ RTT PC | masalah di app/HP (lihat `mutex_wait`, `parse:*`) |
| PC cepat, HP lambat, RTT HP jauh lebih besar | jaringan HP (Wi-Fi/VPN) |
| `login_*` besar, request kecil, reconnect > 0 | reuse sesi/keepalive |
| `read:*` kecil tetapi UI tetap lag | sisi UI (parse/recomposition), bukan koneksi |

### Cara mengukur

**1. Harness PC** (Wimb0x dan reader yang sama dengan app: `RouterReads`). Buat file di LUAR repo:

```
~/.config/smartwimbox/harness.properties
r1.label=ccr-v7
r1.host=<ip router>
r1.user=<user baca>
r1.password_env=SW_R1_PASS      # password dari variabel lingkungan, tidak ditulis di file
r2.label=hex-v6
...
```

```
SW_R1_PASS=... ./gradlew :app:testDebugUnitTest --tests '*RouterHarnessTest*' --rerun
```

Isi: login sekali, identity 31×, `/system resource` 30×, PPP aktif 10×, interface 10×, log 5×. Hasilnya ada
di `app/build/reports/router-harness.md`: hanya label, mode sesi, dan angka, plus ICMP dari PC
(`ping -c 10`). Host dan kredensial tidak dicetak.

**2. App di HP.** Pakai build rilis. Buka tab Router, modul **DIAGNOSTIK KONEKSI**, ketuk **Uji kecepatan**.
Urutannya sama dengan harness tetapi lewat `SessionPool`, jadi termasuk antre kunci sesi. Lalu ketuk
**Salin angka** dan tempel ke tabel. Untuk pemakaian normal, ketuk **Reset**, pakai app 10 menit (Pantau,
pindah tab, Tanya), lalu salin lagi. Baris `reconnect 10 mnt terakhir` adalah angka kriteria 3. Angka yang
sama juga mengalir di logcat:

```
adb logcat -s SW_PERF:I
```

Contoh baris: `op=read:ppp_active ms=812.4 rows=1493 bytes=301220 rows_per_s=1838`.

**3. RTT HP.** Di Termux: `ping -c 20 <ip router>`. Catat juga jaringannya.

**4. WinBox resmi.** Pada waktu yang sama, buka PPP › Active Connections dan hitung kasar detiknya sampai
daftar penuh.

### Apa yang dicatat SW_PERF (Langkah 1)

| Kunci | Arti |
|---|---|
| `tcp_connect` | `WinboxSession.connect()` |
| `login_ecsrp5` / `login_md5` | login. `login_md5` **termasuk** tunggu EC-SRP5 3 dtk di dalam Wimb0x (`recvHandshake(3000)`). Dari luar library keduanya tidak bisa dipisah, lihat LIB-REQUESTS #8. |
| `light:identity` | permintaan teringan (satu singleton). Yang pertama setelah login = first_request. |
| `read:<reader>` / `parse:<reader>` | waktu jaringan dan dekode frame vs waktu parse ke objek; `rows`, `bytes` (M2 di-encode ulang, perkiraan), `rows_per_s` |
| `mutex_wait:<op>` | lama menunggu giliran sesi |
| `hold:<op>` | lama memegang sesi (termasuk sambung/login bila sesi dingin) |
| `reconnect` | sambungan ke-2 dst. ke router yang sama dalam satu proses |
| `connect_fail:<tahap>:<jenis>` | sambung/login gagal |

Yang tidak pernah dicatat: isi data router, host/IP, nama pengguna, password, dan API key.

## B. Yang sudah diukur tanpa router

### B1. Sesi dibuang setiap kali bacaan dibatalkan (penyebab di app, terbukti dengan test)

Sebelum perbaikan, `SessionPool.use` menjalankan bacaan di coroutine pemanggil. Bila pemanggil batal
(pindah tab, Query OpenUI dievaluasi ulang, sheet ditutup), watchdog menutup socket dan sesi dibuang.
Bacaan berikutnya harus TCP + login lagi; di v6 itu minimal 3 dtk karena tunggu EC-SRP5 (konstanta di Wimb0x).

`SessionReuseTest.cancelledReadKeepsWarmSession` (login disimulasikan, 5 pembaca dibatalkan di tengah):

| | login |
|---|---|
| sebelum | **6** (1 + 1 per pembatalan) |
| sesudah | **1** |

Seberapa sering ini terjadi di HP belum diketahui. Angka `reconnect` dari Langkah 2.2 yang akan menjawabnya.

### B2. Bacaan ringan antre di belakang bacaan berat (penyebab di app, terbukti dengan test)

Kunci sesi sebelumnya Mutex FIFO. Satu ping terminal (memegang sesi beberapa detik) atau satu daftar PPP
aktif besar diikuti bacaan berat lain berarti CPU/trafik menunggu keduanya.
`SessionReuseTest.lightReadsJumpAheadOfQueuedHeavyReads`:

| | urutan |
|---|---|
| sebelum | heavy1 → heavy2 → light |
| sesudah | heavy1 → **light** → heavy2 |

### B3. Dekode frame di Wimb0x (biaya kecil, tercatat untuk library)

`FrameDecodeBenchTest`: frame dibuat dengan encoder Wimb0x dan dikirim lewat loopback, JVM desktop
(bukan HP). Wimb0x membaca socket tanpa buffer dan menyalin ulang seluruh payload di setiap chunk 255 byte.

| ukuran frame | Wimb0x ms/frame | buffer 64 KB + perakitan linear ms/frame |
|---|---|---|
| 4.000 B | 0,040 | 0,021 |
| 16.000 B | 0,172 | 0,035 |
| 65.000 B | 1,168 | 0,055 |

Kalau daftar PPP aktif sekitar 300 KB (5 frame penuh), kodenya kuadratik tetapi totalnya masih sekitar 6 ms di
PC. Di HP mungkin beberapa kali lipat, tetapi kemungkinan tetap jauh di bawah RTT dan waktu router. **Bukan
kandidat penyebab dominan.** Dicatat sebagai LIB-REQUESTS #10, library tidak diubah.

### B4. Diperiksa dari kode, bukan masalah

- `TCP_NODELAY` sudah aktif (`WinboxSession.connect`).
- Loop baca tidak memakai sleep atau polling aktif; `requestRawBlocking` memblokir di `read()`.
- Permintaan identik yang bersamaan sudah digabung (`RouterRepository.cached` + `inflight`).
- Jeda 2 dtk untuk sampel trafik kedua terjadi **di luar** kunci sesi.

### B5. Kandidat lain

- **Tabel interface.** Terukur 359 baris / 222 KB, 107 ms dari PC dan 149 ms di app. Ini sisa antrean
  p95 yang terbesar, jadi perlu bacaan per interface di library (LIB-REQUESTS #13).
- **Login v6.** Belum diukur (tidak ada router v6). Kalau `login_md5` sekitar 3,x dtk dan `reconnect` > 0,
  minta LIB-REQUESTS #8 (preferLegacy).
- **Idle 5 menit.** Sesi ditutup app setelah 5 menit tanpa pemakaian. Login berikutnya terukur 700 ms
  ditambah TCP. Keepalive belum dikerjakan karena belum terbukti mengganggu.

## C. Perubahan yang dibuat

| Perubahan | Bukti |
|---|---|
| Login terminal memakai sufiks konsol RouterOS `+cetw511h4098` (tanpa warna, mode dumb, tanpa deteksi terminal) | login terminal: gagal 10 dtk → 1,5 dtk (PC dan app) |
| Sebelum perintah di terminal yang dipakai ulang, kirim `\r` supaya prompt baru muncul | ping: 12,0 → 2,1 dtk |
| Galat terminal tidak lagi membuang sesi WinBox utama | reconnect 2 → 0 |
| Sesi kedua khusus terminal per router (`SessionPool.terminalKey`), dibuka saat terminal pertama dipakai, tidak tampil di status UI | `mutex_wait:sys` p95 1 157 → 220 ms; `terminalSessionDoesNotBlockReads` |
| `SessionPool.use` menjalankan bacaan di scope pool. Pembatalan pemanggil tidak lagi menutup sesi. | B1 (6 login → 1 di test) |
| `LaneLock`: bacaan ringan didahulukan dari bacaan berat yang antre | B2 |
| Daftar PPP aktif di-cache 20 dtk | permintaan tugas sebelumnya §2.3 |
| Instrumen SW_PERF, `RouterReads` bersama, harness PC (`measure`, `terminalReuse`, `terminalLoginTrace`), modul DIAGNOSTIK KONEKSI | Langkah 1 dan 2 |

Diuji dan **tidak** dipakai: memindahkan bacaan interface ke jalur berat (tanpa perbaikan terukur).

## D. Langkah 4 (RouterOS API 8728)

**Tidak diajukan.** Angka harness PC menunjukkan reader Wimb0x sudah cepat (`/system resource` 13 ms,
PPP aktif 337 baris 48 ms). Lag datang dari jalur terminal, dan itu sudah diperbaiki tanpa klien lain.
Perbandingan dengan WinBox resmi tetap perlu diisi untuk memastikan.
