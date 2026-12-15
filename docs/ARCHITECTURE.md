# Arsitektur SmartWimbox

Nama kelas di sini adalah nama SEBENARNYA di repo. Yang belum ada ditandai **(belum ada)**.

**Sudah ada (Bagian 0–6):** `DeviceAuth` + `LockScreen` (kunci app), `LoginScreen`, `KelolaSection` (Kelola di tab
Router), `DataHub`, `TimedToolProvider`, `ContextBuilder`, `ChatCompaction`/`ChatCompactor`, `AppGraph.chatDao`
(mode riwayat; pengganti "ChatStore"), `Recommender`, `FastActions`, `CrudParser`/`CrudValidator` (pengganti
"CrudPlanner"), `CrudExecutor` (berisi alur Terapkan Aman; pengganti "SafeApply"), `CrudSheet`, `DeadMan`
(pengganti "DeadManPlan"), `RouterScripts`, `RollbackPlanner`, `Vouchers`, `PasswordVault`, `SafeApplyService`.
**Bagian 10 (2026-12-13):** `domain/script/ScriptAnalyzer` (urai, risiko, anti-terkunci, pembatalan), `ScriptExecutor`, `ui/ScriptSheet` (ScriptPreviewSheet), `ui/components/ScriptComponents` (ScriptProposal), `ui/screens/ScriptLibrary`. **Agent inti (2026-12-14):** `domain/agent/` (`AgentLoop`/`AgentPrompt`/`AgentAction`/`AgentTrace` di Agent.kt, `AgentTools` + `AgentToolSpecs`, `EntityMemory`, `AliasVault`, `CapabilityRegistry` + `Features`, `AgentLearning`), `domain/diagnose/ClientFacts`, `FuzzyClients` (ClientSearch.kt), `data/llm/LlmTools` (ToolProtocol OpenAI/Anthropic), `data/llm/LlmGate`, `LlmErrors`/`LlmMonitor` (Llm.kt), `ui/components/AgentPanel` (ProcessPanel, AiErrorCard, FeedbackRow), `ui/components/AgentComponents` (FeatureButton), `ui/screens/AgentSettings`. **ADR-022:** `domain/agent/NetChecks` (NetChecks, ToolBudget, SharedCalls), `domain/tools/NetTools`, `domain/chat/SendGuard` (SendGuard, ChipGuard), `ui/components/InteractiveComponents` + `InteractiveModels`, `ui/screens/IfaceLiveSheet`. Daftar ini diperbarui tiap bagian.

## Gambaran besar

```
 ┌──────────── HP (satu proses) ─────────────────────────────────────────────┐
 │ MainActivity ─ AppLock ─ AppShell (Login | 4 tab) ─ AppViewModel           │
 │      │                                    │                                │
 │  OpenUIView (jawaban/dashboard)      ConfirmSheet / CrudSheet / ScriptPreviewSheet
 │      │ Query(tool, args)                  │ (satu-satunya jalur tulis)     │
 │  RouterTools / LiveTools (BACA)      CrudExecutor / ScriptExecutor / ActionExecutor
 │      │                                    │        └─ SafeApply (dead-man sw-rb-*)
 │  DataHub ── RouterRepository (cache+coalesce) ── SessionPool ── Wimb0x ──┼──► Router (TCP 8291)
 │                                    terminal: sesi kedua (ping, scheduler) │
 │  ChatOrchestrator ─ IntentRouter (jalur cepat) ─ ContextBuilder ─ SecretFilter
 │      └─ LlmClient (OpenAI-kompatibel / Anthropic, SSE) ──────────────────┼──► LLM pengguna (BYOK)
 │  Room AppDb · DataStore Prefs · CredentialStore (Keystore)                │
 │  MonitorService (foreground) · SafeApplyService · WorkManager (Collect/Undo)
 └───────────────────────────────────────────────────────────────────────────┘
```

## Lapisan

| Lapisan | Kelas | Catatan |
|---|---|---|
| Sesi router | `SessionPool`, `LaneLock`, `blockingCall`, `RouterProbe` | 1 sesi WinBox per router (+ sesi terminal `terminalKey`). Mutex dua jalur (ringan didahulukan). Batas TCP 5 dtk, login 10 dtk, baca 8 dtk; socket ditutup paksa saat habis. |
| Akses baca | `RouterRepository`, `RouterReads`, `RateCalculator`, `SecretLiteParser` | Cache per kunci + penggabungan permintaan identik. Secret tanpa password. |
| Tulis (Wimb0x) | `ActionExecutor` (limit/putus/secret), `CrudExecutor` (PPPoE/queue/hotspot), `ScriptExecutor` (Mode Script) | Dipanggil hanya dari tombol Terapkan di sheet pratinjau. |
| Jaring pengaman | `SafeApply`, `DeadManPlan`, `RouterScripts` (`/system scheduler` lewat terminal) | Lihat ADR-012. Safe Mode asli tidak tersedia di Wimb0x. |
| Data bersama | `DataHub` | Satu poller per (router, sumber), refcount, lewati tick, backoff, berhenti saat ON_STOP. |
| Tool BACA OpenUI | `RouterTools`, `LiveTools`, `TimedToolProvider`, `IoToolProvider`, `CachingToolProvider` | Hanya baca. Setiap panggilan di IO, dibatasi waktu, hasil galat berupa data (kartu menampilkan "Coba lagi"). |
| Chat | `ChatOrchestrator`, `IntentRouter`, `ContextBuilder`, `ChatCompactor`, `ChatStore`, `Recommender` | Jalur cepat lokal; LLM hanya bila perlu; riwayat diringkas; mode penyimpanan (Room / memori). |
| Keamanan | `SecretFilter` (+ placeholder `{{PWn}}`), `CredentialStore`, `EndpointPolicy`, `AppLock` | Tidak ada rahasia ke LLM/log. |
| UI | `AppShell`, `LoginScreen`, `PantauScreen`, `TanyaScreen`, `RiwayatScreen`, `RouterScreen`, `KelolaScreen`, komponen di `ui/components` | Compose + OpenUI. Token warna hanya di `SwTheme`. |
| Latar | `MonitorService`, `SafeApplyService`, `CollectWorker`, `UndoWorker` | Monitoring = satu-satunya pembacaan di latar. Tidak ada tulis di latar selain pembatalan yang sudah dikonfirmasi. |

## Alur penting

**Login (Bagian 1, diubah Agent inti).** "Masuk otomatis" bawaan MATI: cold start → `LoginScreen`, router terakhir paling atas dan dihangatkan (`SessionPool.warm`). App dibuka → `AppLock` (bila aktif) → jika "Masuk otomatis" dan ada router terakhir:
langsung Pantau dari cache, `SessionPool.warm` di latar; jika tidak, `LoginScreen`. Login 3 langkah
(TCP, login, baca info) dengan pesan galat per tahap (`RouterError.userText`).

**Jawaban AI (agent, ADR-018/019).**
```
pesan / chip / tombol (AgentAction JSON)
  → ChatOrchestrator.send → LlmGate.agent (satu sekaligus)
  → konteks: ContextBuilder (router, keadaan, kosakata, asal layar) + EntityMemory + contoh/pelajaran (AgentLearning)
  → AgentLoop
       putaran 1: tool_choice wajib → declare_plan (+ tool baca)          ┐ system = AgentPrompt.toolRounds
       putaran 2..3: tool baca PARALEL (AgentLoop.runReads; dedup     │ (≈2,5 rb token; model cepat opsional)
                     nama+argumen) → AgentTools → RouterTools/NetTools, │ batas total 25 dtk
                     SecretFilter, AliasVault, ≤2.400 krkt,             │
                     ToolBudget baca 4 / ping 5 / diagnose 6 dtk;       │
                     lewat batas = "menyusul" (tool detached jalan terus,┘ hasil ke kartu via SharedCalls)
       putaran akhir: tool_choice none → OpenUI Lang di-stream         ← system = prompt OpenUI + AgentPrompt
  → ProcessPanel (① maksud ② rencana ③ kode; menciut saat kartu pertama) → OpenUIView ④ → Query (data live)
  → ChipGuard (maks 4 chip, tanpa pertanyaan pengguna); SendGuard mencegah kirim ganda di depan
kartu interaktif (ADR-022): "Ping ulang/Tes lagi/Cek lagi" = Action([@Run(q)]) → Query yang sama dimuat ulang;
  ActionRow/VerdictHero.buttons → SwHost.feature (start_monitor, make_report, ping_now, open_tab, open_iface, ask);
  InterfaceList → IfaceLiveSheet (ifaceSnapshot tiap 2 dtk, 60 dtk)
  → simpan: chat_messages(traceJson), chat_threads(entitiesJson)
galat: LlmErrors.map → AiErrorCard (+ jawaban dasar IntentRouter/LocalScreens berlabel)
model tanpa tool calling → runLlm lama (Query saja) + saran ganti model
```
Setiap permintaan dicatat `LlmMonitor` → `llm_requests` (asal, kode HTTP, Retry-After, header batas laju).

**Jalur router (revisi 15 Des, ADR-023).** `RouterGateway` memisahkan 3 jalur per router:
```
ReadSession   SessionPool (WinboxSession + LaneLock) → baca sekali / polling DataHub
LiveSubscriber WinboxSubscriber push (EC-SRP5) → LiveTable (interface, ppp active)
               callbackFlow → conflate → sample(250 ms) → DataHub.kick; berhenti 5 dtk setelah tak ada yang melihat;
               router MD5 → Polling; galat jaringan → backoff 2→60 dtk
ToolSession   sesi terminal terpisah: /ping <ip> count=3, :resolve, /tool fetch; tulis HANYA lewat SafeApply
```
`SnapshotStore` (memori + Room `tool_cache`) memperbarui ringkasan router tiap 15 dtk selama router aktif (CPU, PPP
aktif, link down + perannya, WAN, kosakata) dan disisipkan ke konteks agent; `get_system_status` memakainya bila < 5 dtk.
Mengetik ≥ 3 huruf memicu penyegaran snapshot (400 ms, tanpa LLM). Tool dimulai begitu panggilannya lengkap di
stream (`ToolProtocol.Acc.ready`), maks 3 putaran.

**Bahasa (T6, ADR-026).** `L10n` memilih `Resources` sesuai "Ikuti sistem / ID / EN"; `tr(R.string.x)` di seluruh UI,
laporan, dan notifikasi; `MainActivity` membungkus UI dengan `key(lang)`. Bahasa jawaban AI ditentukan di konteks
dinamis (`LangDetect.contextLine` → `Answer language:`), bukan di system prompt yang di-cache.

**Tulis (Bagian 6/10).** Formulir/skrip → `CrudPlanner`/`ScriptAnalyzer` (validasi + perintah dibangun app) →
pratinjau → biometrik/PIN → `SafeApply`: baca jam router → pasang scheduler `sw-rb-<id>` berisi pembatalan →
baca ulang terpasang → terapkan → verifikasi baca ulang → hitung mundur → OK (hapus scheduler) atau Urungkan.

## Data (Room `AppDb`, skema di `app/schemas`)
routers, chat_threads, chat_messages, actions (audit), monitor_runs/samples, dashboards, metric_samples,
router_logs, tool_cache, ping_targets, action_events (kebiasaan, Bagian 5), safe_actions (jaring pengaman,
Bagian 6), scripts (pustaka script, Bagian 10), llm_requests + agent_memory (Agent inti, v6).
