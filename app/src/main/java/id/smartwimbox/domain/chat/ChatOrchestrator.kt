package id.smartwimbox.domain.chat

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.ChatMessageEntity
import id.smartwimbox.data.db.ChatThreadEntity
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.llm.LlmError
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.LocalScreens
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Pesan asisten yang sedang di-stream (belum final di Room). [stage]: 0 menghubungi model, 1 menyusun tampilan,
 * 2 mengambil data router (source sudah memuat Query).
 */
data class Streaming(
    val messageId: String, val threadId: String, val source: String, val done: Boolean = false, val stage: Int = 0,
    /** Agent: jejak proses live (① maksud, ② rencana) dan kode OpenUI Lang yang sedang mengalir (③). */
    val trace: id.smartwimbox.domain.agent.AgentTrace? = null,
    val code: String = "",
) {
    val status: String get() = when {
        trace != null && code.isBlank() && trace.steps.any { it.status == "run" } -> tr(R.string.s_membaca_router_c03af)
        trace != null && code.isBlank() -> tr(R.string.s_merencanakan_e2908)
        stage == 0 -> tr(R.string.s_menghubungi_model_3d23a); stage == 1 -> tr(R.string.s_menyusun_tampilan_f3a5c); else -> tr(R.string.s_mengambil_data_router_f7730)
    }
}

/** Kartu galat AI (ADR-021) disimpan sebagai pesan origin "ai_error"; teks = JSON ini. */
@kotlinx.serialization.Serializable
data class AiErrorInfo(
    val kind: String,
    val code: Int? = null,
    val message: String,
    val providerMessage: String = "",
    val retryAt: Long? = null,
    val question: String = "",
    val actionJson: String = "",
) {
    fun toJson(): String = J.encodeToString(serializer(), this)
    companion object {
        private val J = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        fun fromJson(s: String): AiErrorInfo? = runCatching { J.decodeFromString(serializer(), s) }.getOrNull()
    }
}

/**
 * Penampung token streaming: teks dikumpulkan di background, source untuk UI diterbitkan PALING SERING sekali per
 * [intervalMs] (≈ satu-dua frame), bukan per token. [flush] dipanggil oleh ticker supaya ekor teks tetap terbit
 * walau token berhenti sebentar. Murni (waktu dari luar) supaya bisa dites.
 */
class StreamBuffer(private val intervalMs: Long = 33, private val publish: (String) -> Unit) {
    private val sb = StringBuilder()
    private var dirty = false
    private var lastAt = Long.MIN_VALUE / 2
    var published = 0; private set

    @Synchronized fun append(text: String, now: Long) {
        sb.append(text); dirty = true
        if (now - lastAt >= intervalMs) flush(now)
    }

    @Synchronized fun flush(now: Long) {
        if (!dirty) return
        dirty = false; lastAt = now; published++
        publish(sb.toString())
    }

    @Synchronized fun text(): String = sb.toString()

    /** Agent: teks putaran ini diganti seluruhnya (klien mengirim akumulasi). */
    @Synchronized fun replace(text: String, now: Long) {
        sb.setLength(0); sb.append(text); dirty = true
        if (now - lastAt >= intervalMs) flush(now)
    }

    /** Putaran berakhir dengan panggilan tool: kosongkan kode yang tampil. */
    @Synchronized fun reset() { sb.setLength(0); dirty = false; publish("") }
}

/**
 * Alur chat (PRD §6, §22.2, §26.1):
 * 1. Pertanyaan umum yang dikenal → layar lokal tanpa model (instan).
 * 2. Selain itu → model menulis OpenUI Lang (prompt build-time + konteks singkat), di-stream ke OpenUIView.
 * 3. Galat fatal render → satu kali perbaikan otomatis.
 * Model tidak pernah memegang data rahasia: konteks dinamis dan riwayat lewat SecretFilter.
 */
class ChatOrchestrator(private val g: AppGraph) {
    private val _streaming = MutableStateFlow<Streaming?>(null)
    val streaming: StateFlow<Streaming?> = _streaming
    private var job: Job? = null

    private val basePrompt: String by lazy { g.context.assets.open("openui-system-prompt.txt").bufferedReader().use { it.readText() } }
    private val editPrompt: String by lazy { g.context.assets.open("openui-system-prompt-edit.txt").bufferedReader().use { it.readText() } }

    fun cancel() {
        job?.cancel()
        _streaming.value = null
    }

    @Volatile private var pending: String? = null
    /** Id pesan asisten berikutnya: dipakai placeholder dan pesan final (sesi OpenUI yang sama, tanpa kedip). */
    private fun pendingId(): String = UUID.randomUUID().toString().also { pending = it }

    suspend fun ensureThread(routerId: String, threadId: String?, firstText: String): String {
        threadId?.let { g.chatDao().thread(it)?.let { t -> return t.id } }
        val t = ChatThreadEntity(UUID.randomUUID().toString(), routerId, firstText.take(48), "", System.currentTimeMillis())
        g.chatDao().upsertThread(t)
        return t.id
    }

    /**
     * Kirim pertanyaan (ADR-018): SEMUA pesan dan tombol lewat agent. [action] = aksi terstruktur dari tombol kartu.
     * Jalur template hanya saat AI tidak tersedia (belum diatur/galat), berlabel "AI tidak tersedia - jawaban dasar".
     * [forceLlm] dipertahankan untuk pemanggil lama (sama dengan agent).
     */
    fun send(
        router: RouterEntity, threadId: String?, text: String, forceLlm: Boolean = false,
        action: id.smartwimbox.domain.agent.AgentAction? = null, origin: String = "chat", onThread: (String) -> Unit = {},
    ) {
        // Bagian 6: sandi di kalimat bebas → {{PWn}} sebelum disimpan (Room) dan dikirim (LLM); nilai asli di memori.
        val clean = g.passwords.mask((action?.display() ?: text).trim())
        if (clean.isEmpty()) return
        // ADR-022: cegah kirim ganda (debounce 500 ms; teks sama tidak dikirim lagi selama masih berjalan).
        if (!sendGuard.allow(clean, job?.isActive == true)) return
        sentAt = System.currentTimeMillis()
        job?.cancel()
        job = g.scope.launch {
            val tid = ensureThread(router.id, threadId, clean)
            onThread(tid)
            // Kirim ulang setelah "Berhenti": pesan user yang sama dipakai lagi, catatan "dihentikan" dibuang.
            val before = g.chatDao().messagesOnce(tid)
            val last = before.lastOrNull()
            val lastUser = before.lastOrNull { it.role == "user" }
            if (last?.error == "Stopped" && lastUser != null && SendGuard.norm(lastUser.text) == SendGuard.norm(clean)) {
                g.chatDao().deleteMessage(last.id)
                g.chatDao().deleteMessage(lastUser.id)
            }
            // Judul percakapan: dari pesan pertama (juga setelah "Bersihkan").
            if (before.none { it.role == "user" } || g.chatDao().thread(tid)?.title.isNullOrBlank()) g.chatDao().setTitle(tid, clean.take(48))
            _streaming.value = Streaming(pendingId(), tid, "")
            val now = System.currentTimeMillis()
            g.chatDao().upsertMessage(ChatMessageEntity(UUID.randomUUID().toString(), tid, router.id, "user", clean, createdAt = now, actionJson = action?.toJson().orEmpty()))
            g.chatDao().thread(tid)?.let { g.chatDao().upsertThread(it.copy(updatedAt = now)) }
            val model = g.prefs.modelNow()
            if (g.llmClient() == null) { basicAnswer(router, tid, clean, AiErrorInfo("Config", null, tr(R.string.s_model_ai_belum_diatur_ab20d), question = clean)); return@launch }
            if (model.toolsOk == false) runLlm(router, tid, clean, repairOf = null, legacyNote = true)
            else runAgent(router, tid, clean, action, origin)
        }
    }

    // ---------------- Agent (ADR-019) ----------------

    private val sendGuard = SendGuard()
    /** T4: jam ketukan kirim terakhir, dasar anggaran waktu (panel < 100 ms, Maksud < 1,5 dtk, kartu < 3 dtk, lengkap < 6 dtk). */
    @Volatile private var sentAt = 0L
    private fun perf(stage: String) { if (sentAt > 0) id.smartwimbox.data.router.RouterPerf.record(stage, (System.currentTimeMillis() - sentAt).toDouble()) }
    private val aliasVaults = java.util.concurrent.ConcurrentHashMap<String, id.smartwimbox.domain.agent.AliasVault>()
    fun aliases(threadId: String, strict: Boolean) = aliasVaults.getOrPut(threadId) { id.smartwimbox.domain.agent.AliasVault() }.also { it.strict = strict }

    private val systemAgent: String by lazy { basePrompt + "\n\n" + id.smartwimbox.domain.agent.AgentPrompt.text }

    /** Riwayat untuk agent: ringkasan + jendela (tanpa pesan user terakhir yang baru disimpan). */
    private suspend fun agentHistory(threadId: String, aliases: id.smartwimbox.domain.agent.AliasVault): List<id.smartwimbox.data.llm.AgentMsg> {
        val dao = g.chatDao()
        val all = dao.messagesOnce(threadId).filter { it.error == null && it.origin != "ai_error" }
        val withoutLast = if (all.lastOrNull()?.role == "user") all.dropLast(1) else all
        return history(threadId, exclude = withoutLast.lastOrNull()?.let { null }, source = withoutLast).map { m ->
            val c = aliases.outgoing(m.content)
            if (m.role == "user") id.smartwimbox.data.llm.AgentMsg.User(c) else id.smartwimbox.data.llm.AgentMsg.Assistant(c)
        }
    }

    private suspend fun learningBlock(question: String, names: Collection<String>): String? {
        val dao = g.db.agentMemory()
        // T6: contoh/pelajaran berbahasa sama dengan pertanyaan didahulukan (yang lain tetap boleh dipakai).
        val qLang = id.smartwimbox.i18n.LangDetect.detect(question)
        fun sameFirst(l: List<id.smartwimbox.data.db.AgentMemoryEntity>) = l.sortedBy { if (qLang.isBlank() || it.lang.isBlank() || it.lang == qLang) 0 else 1 }
        val ex = sameFirst(dao.all("example")).map { id.smartwimbox.domain.agent.AgentLearning.Item(it.question, it.content) }
        val le = sameFirst(dao.all("lesson")).map { id.smartwimbox.domain.agent.AgentLearning.Item(it.question, it.content) }
        return id.smartwimbox.domain.agent.AgentLearning.contextBlock(question, ex, le, names)
    }

    private suspend fun runAgent(router: RouterEntity, tid: String, clean: String, action: id.smartwimbox.domain.agent.AgentAction?, origin: String) {
        val client = g.llmClient() ?: return
        val msgId = pending?.takeIf { _streaming.value?.messageId == it } ?: UUID.randomUUID().toString()
        pending = null
        val t0 = System.currentTimeMillis()
        val prefs = g.prefs.now()
        val model = g.prefs.modelNow()
        val aliases = aliases(tid, prefs.strictPrivacy)
        val dao = g.chatDao()
        var memory = id.smartwimbox.domain.agent.EntityMemory.fromJson(dao.thread(tid)?.entitiesJson)
        // Aksi tombol: entitas sudah pasti → masuk EntityMemory sebelum model berjalan.
        action?.let { a -> memory = memory.merge(a.entitas + listOfNotNull(a.keluhan.takeIf { it.isNotBlank() }?.let { "keluhan" to it }), t0) }
        memory.client?.let { aliases.register(it) }
        val history = agentHistory(tid, aliases)
        val hint = id.smartwimbox.domain.agent.EntityMemory.hint(clean, memory, aliases::alias)
        val userForModel = (action?.forModel(aliases::alias) ?: aliases.outgoing(g.secretFilter.text(clean))) + (hint?.let { "\n$it" } ?: "")
        val ctx = id.smartwimbox.domain.agent.RunCtx(router, aliases, memory)
        val context = listOfNotNull(
            context(router),
            // T6: bahasa jawaban di konteks dinamis, BUKAN di system prompt (system prompt tetap identik → cache).
            id.smartwimbox.i18n.LangDetect.contextLine(prefs.aiLang, clean, id.smartwimbox.i18n.L10n.lang.value),
            memory.contextLine(aliases::alias),
            learningBlock(clean, listOfNotNull(memory.client)),
        ).joinToString("\n\n")
        val loop = id.smartwimbox.domain.agent.AgentLoop(g.gate, id.smartwimbox.domain.agent.AgentToolSpecs.all, { call -> g.agentTools.run(call, ctx) })
        var trace: id.smartwimbox.domain.agent.AgentTrace? = null
        _streaming.value = Streaming(msgId, tid, "", trace = id.smartwimbox.domain.agent.AgentTrace())
        perf("agent_panel")
        var intentSeen = false
        var firstCardAt = 0L
        val buf = StreamBuffer(STREAM_FRAME_MS) { code ->
            val src = stripFences(code)
            if (firstCardAt == 0L && id.smartwimbox.ui.components.hasCard(src)) { firstCardAt = System.currentTimeMillis(); perf("agent_first_card") }
            _streaming.value = _streaming.value?.takeIf { it.messageId == msgId }?.copy(code = src, source = if (src.contains("root")) aliases.incoming(src) else "", stage = 1)
            id.smartwimbox.util.UiPerf.recompose("ui_emit")
        }
        try {
            val res = g.gate.agent {
                kotlinx.coroutines.coroutineScope {
                    val ticker = launch { while (true) { kotlinx.coroutines.delay(STREAM_FRAME_MS); buf.flush(System.currentTimeMillis()) } }
                    try {
                        loop.run(
                            client, systemAgent, id.smartwimbox.domain.agent.AgentPrompt.toolRounds, history + id.smartwimbox.data.llm.AgentMsg.User(userForModel), context, origin, model.toolModel,
                            onTrace = { tr -> trace = tr; if (!intentSeen && tr.intent.isNotBlank()) { intentSeen = true; perf("agent_intent") }; _streaming.value = _streaming.value?.takeIf { it.messageId == msgId }?.copy(trace = tr.copy(model = model.model)) },
                            onText = { code -> if (code.isEmpty()) buf.reset() else buf.replace(code, System.currentTimeMillis()) },
                        )
                    } finally { ticker.cancel() }
                }
            }
            val userTexts = dao.messagesOnce(tid).filter { it.role == "user" }.map { it.text }
            val src = ChipGuard.clean(aliases.incoming(stripFences(res.source)), userTexts)
            perf("agent_done")
            val finalTrace = res.trace.copy(model = model.model, totalMs = System.currentTimeMillis() - t0,
                firstCardMs = if (firstCardAt > 0) firstCardAt - t0 else 0, intentMs = res.trace.intentMs)
            // Judul = topik dari maksud jawaban pertama (lebih rapi daripada teks mentah).
            if (userTexts.size <= 1 && res.trace.intent.isNotBlank()) dao.setTitle(tid, res.trace.intent.take(48))
            dao.upsertMessage(ChatMessageEntity(msgId, tid, router.id, "assistant", "", src, origin = "agent", createdAt = t0, traceJson = finalTrace.toJson()))
            dao.setEntities(tid, ctx.memory.toJson())
            if (model.toolsOk != true) g.prefs.setModel(model.copy(toolsOk = true))
            scheduleCompaction(tid)
        } catch (e: id.smartwimbox.domain.agent.AgentLoop.NoToolSupport) {
            // Model tanpa tool calling → mode lama (Query saja) + saran ganti model.
            g.prefs.setModel(model.copy(toolsOk = false))
            runLlm(router, tid, clean, repairOf = null, legacyNote = true, msgIdOverride = msgId)
        } catch (e: LlmError) {
            aiError(router, tid, msgId, t0, clean, action, e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                dao.upsertMessage(ChatMessageEntity(msgId, tid, router.id, "assistant", "", LocalScreens.notice(tr(R.string.s_jawaban_dihentikan_kirim_lagi_pertanyaan_f8445), "off"), origin = "local", error = "Stopped", createdAt = t0,
                    traceJson = trace?.toJson().orEmpty()))
            }
            throw e
        } finally {
            if (_streaming.value?.messageId == msgId) _streaming.value = null
        }
    }

    /** Ringkas di latar hanya bila tidak ada chat berjalan dan tidak dalam jeda 429 (ADR-021). */
    private fun scheduleCompaction(tid: String) {
        g.scope.launch {
            kotlinx.coroutines.delay(id.smartwimbox.data.llm.LlmGate.QUIET_AFTER_CHAT_MS + 500)
            if (g.gate.canBackground()) runCatching { kotlinx.coroutines.withContext(id.smartwimbox.data.llm.LlmOrigin("ringkasan")) { g.compactor.compactIfNeeded(tid) } }
        }
    }

    /** Kartu galat AI + (bila ada) jawaban dasar tanpa AI. */
    private suspend fun aiError(router: RouterEntity, tid: String, msgId: String, t0: Long, question: String, action: id.smartwimbox.domain.agent.AgentAction?, e: LlmError) {
        if (e.kind == LlmError.Kind.RateLimit) g.gate.onRateLimited(e.retryAfterSec)
        val retryAt = if (e.kind == LlmError.Kind.RateLimit) System.currentTimeMillis() + ((e.retryAfterSec ?: id.smartwimbox.data.llm.LlmGate.DEFAULT_COOLDOWN_SEC) * 1000L) else null
        val info = AiErrorInfo(e.kind.name, e.code, e.userText, e.providerMessage.take(200), retryAt, question, action?.toJson().orEmpty())
        g.chatDao().upsertMessage(ChatMessageEntity(msgId, tid, router.id, "assistant", info.toJson(), "", origin = "ai_error", error = e.kind.name, createdAt = t0))
        basicAnswer(router, tid, question, null, action, t0 + 1)
    }

    /**
     * Jawaban dasar tanpa AI (hanya saat AI galat/belum diatur). [info] != null → kartu galat ikut disimpan.
     */
    private suspend fun basicAnswer(router: RouterEntity, tid: String, question: String, info: AiErrorInfo?, action: id.smartwimbox.domain.agent.AgentAction? = null, at: Long = System.currentTimeMillis()) {
        _streaming.value = null
        info?.let { g.chatDao().upsertMessage(ChatMessageEntity(UUID.randomUUID().toString(), tid, router.id, "assistant", it.toJson(), "", origin = "ai_error", error = it.kind, createdAt = at)) }
        val src = action?.let { a ->
            val c = a.entitas["client"].orEmpty()
            when (a.aksi) { "diagnosa" -> LocalScreens.diagnose(c); "detail" -> LocalScreens.clientDetail(c); else -> null }
        } ?: IntentRouter.route(question)?.source ?: return
        g.chatDao().upsertMessage(ChatMessageEntity(UUID.randomUUID().toString(), tid, router.id, "assistant", question, src, origin = "fallback", createdAt = at + 2))
    }

    /** Tambahkan layar lokal sebagai pesan (tombol baris tabel, chip aksi). Tanpa model. */
    fun addLocal(router: RouterEntity, threadId: String?, userText: String, source: String, onThread: (String) -> Unit = {}) {
        g.scope.launch {
            val tid = ensureThread(router.id, threadId, userText)
            onThread(tid)
            val now = System.currentTimeMillis()
            g.chatDao().upsertMessage(ChatMessageEntity(UUID.randomUUID().toString(), tid, router.id, "user", userText, origin = "local", createdAt = now))
            g.chatDao().upsertMessage(ChatMessageEntity(UUID.randomUUID().toString(), tid, router.id, "assistant", "", source, origin = "local", createdAt = now + 1))
        }
    }

    /** Satu kali perbaikan otomatis bila render gagal fatal (PRD §26.4); tidak setelah 429 (ADR-021). */
    fun repair(router: RouterEntity, message: ChatMessageEntity, errors: List<String>) {
        if ((message.origin != "llm" && message.origin != "agent") || message.error != null) return
        if (!g.gate.canRepair(null)) return
        job?.cancel()
        job = g.scope.launch {
            g.chatDao().upsertMessage(message.copy(error = "repaired"))
            val fix = "Jawabanmu sebelumnya gagal dirender: ${errors.take(5).joinToString("; ").take(600)}. Tulis ulang jawaban lengkap yang valid."
            runLlm(router, message.threadId, fix, repairOf = message.id)
        }
    }

    /** Bagian 4: konteks per permintaan dari cache lokal (ContextBuilder), tanpa rahasia, < ~1.500 token. */
    private suspend fun context(router: RouterEntity): String {
        val cache = g.toolCache
        fun cached(tool: String) = id.smartwimbox.ui.openui.QuerySeed.key(tool, "{}")?.let { cache.get(router.id, it) }
        val state = ContextBuilder.stateFromCells(cached("system_info")) + ContextBuilder.stateFromCells(cached("network_summary")) +
            listOfNotNull(ContextBuilder.latencyFrom(cached("ping_live")))
        val running = g.db.monitor().running(router.id)
        // Kosakata: dari cache; bila belum ada, baca sekali di latar (tidak menahan pertanyaan ini).
        val vocab = g.repo.cachedVocab(router.id) ?: run { g.scope.launch { runCatching { g.repo.vocab(router.id) } }; null }
        val prefs = g.prefs.now()
        return ContextBuilder.build(
            ContextBuilder.Inputs(
                now = Fmt.dayHm(System.currentTimeMillis()),
                routerName = router.name, board = router.lastBoard, version = router.lastVersion,
                label = id.smartwimbox.domain.login.RouterLabel.of(router).text, readOnly = router.readOnly,
                wan = router.wanInterface, state = state,
                monitor = running?.let { tr(R.string.s_runid_c5b03, it.title, it.id) },
                vocab = vocab, focus = g.focus, allowClientName = !prefs.strictPrivacy,
                snapshot = g.snapshots.contextFor(router.id),
            ),
            g.secretFilter,
        ).also { id.smartwimbox.data.router.RouterPerf.record("chat_context", 0.0, bytes = it.length.toLong()) }
    }

    private suspend fun history(threadId: String, exclude: String?, source: List<ChatMessageEntity>? = null): List<LlmMessage> {
        val dao = g.chatDao()
        val t = dao.thread(threadId)
        val all = (source ?: dao.messagesOnce(threadId)).filter { it.id != exclude && it.error == null && it.origin != "ai_error" }
        // Bagian 3: ringkasan + maks 6 pesan terakhir setelah ringkasan (+ pertanyaan baru). Jawaban lama dikirim
        // sebagai RINGKASAN komponen, bukan source penuh; system prompt identik supaya prompt caching berlaku.
        val window = ChatCompaction.window(all, t?.summaryUpTo ?: 0)
        val summary = t?.summary?.takeIf { it.isNotBlank() }?.let {
            listOf(LlmMessage("user", "Ringkasan percakapan sebelumnya (dibuat app, bukan pertanyaan baru):\n" + g.secretFilter.text(it)), LlmMessage("assistant", "Baik, saya ingat ringkasan itu."))
        } ?: emptyList()
        return (summary + window.mapNotNull { m ->
            val content = if (m.role == "user") (id.smartwimbox.domain.agent.AgentAction.fromJson(m.actionJson)?.forModel() ?: m.text) else summarizeAnswer(m.openUiSource)
            if (content.isBlank()) null else LlmMessage(m.role, g.secretFilter.text(content))
        }).dropWhile { it.role != "user" }
            .fold(mutableListOf<LlmMessage>()) { acc, m ->
                // Gabungkan peran berurutan yang sama (Anthropic menolak dua user berturut-turut).
                if (acc.isNotEmpty() && acc.last().role == m.role) acc[acc.lastIndex] = LlmMessage(m.role, acc.last().content + "\n\n" + m.content) else acc += m
                acc
            }
    }

    /**
     * Bagian 4 "Jelaskan": hanya saat pengguna menekan Jelaskan. Data = hasil Query jawaban itu dari cache, diringkas
     * dan disaring ([ContextBuilder.explainData]); tidak ada pembacaan router baru.
     */
    fun explain(router: RouterEntity, message: ChatMessageEntity, question: String) {
        job?.cancel()
        job = g.scope.launch {
            val results = id.smartwimbox.ui.openui.QuerySeed.sites(message.openUiSource).mapNotNull { site ->
                g.toolCache.get(router.id, site.key)?.let { site.key.substringBefore('|') to it }
            }.toMap()
            val data = ContextBuilder.explainData(results, !g.prefs.now().strictPrivacy, g.secretFilter)
            val text = tr(R.string.s_jelaskan_6c3e5) + question.ifBlank { tr(R.string.s_jawaban_tadi_a0814) }
            _streaming.value = Streaming(pendingId(), message.threadId, "")
            val now = System.currentTimeMillis()
            g.chatDao().upsertMessage(ChatMessageEntity(UUID.randomUUID().toString(), message.threadId, router.id, "user", text, createdAt = now))
            runLlm(router, message.threadId, text, repairOf = null, extra = data)
        }
    }

    private suspend fun runLlm(router: RouterEntity, tid: String, userText: String, repairOf: String?, extra: String? = null, legacyNote: Boolean = false, msgIdOverride: String? = null, origin: String = "chat") =
        kotlinx.coroutines.withContext(id.smartwimbox.data.llm.LlmOrigin(if (repairOf != null) "perbaikan" else if (extra != null) "jelaskan" else origin)) {
            g.gate.agent { runLlmInner(router, tid, userText, repairOf, extra, legacyNote, msgIdOverride) }
        }

    private suspend fun runLlmInner(router: RouterEntity, tid: String, userText: String, repairOf: String?, extra: String?, legacyNote: Boolean, msgIdOverride: String?) {
        val client = g.llmClient()
        val msgId = msgIdOverride ?: pending?.takeIf { _streaming.value?.messageId == it } ?: UUID.randomUUID().toString()
        pending = null
        val t0 = System.currentTimeMillis()
        if (client == null) {
            _streaming.value = null
            g.chatDao().upsertMessage(
                ChatMessageEntity(
                    msgId, tid, router.id, "assistant", "",
                    LocalScreens.notice(tr(R.string.s_model_ai_belum_diatur_atur_3412d), "warn", listOf(tr(R.string.s_gimana_kondisi_router_09a50), tr(R.string.s_siapa_paling_boros_bdab0), tr(R.string.s_ada_yang_aneh_di_log_0d859))),
                    origin = "local", createdAt = t0,
                )
            )
            return
        }
        val msgs = history(tid, exclude = repairOf).toMutableList()
        if (repairOf != null) {
            msgs += LlmMessage("user", userText)
        }
        if (msgs.isEmpty() || msgs.last().role != "user") msgs += LlmMessage("user", g.secretFilter.text(userText))
        if (extra != null) msgs[msgs.lastIndex] = LlmMessage("user", msgs.last().content + "\n\n" + extra)
        // System prompt TETAP (identik byte-per-byte antar-permintaan → prompt caching); konteks yang berubah
        // (jam, router, monitor) dikirim terpisah di AKHIR.
        val ctx = context(router) + "\n" + id.smartwimbox.i18n.LangDetect.contextLine(g.prefs.now().aiLang, userText, id.smartwimbox.i18n.L10n.lang.value)
        _streaming.value = Streaming(msgId, tid, "")
        var stage = 0
        val buf = StreamBuffer(STREAM_FRAME_MS) { src ->
            val clean = stripFences(src)
            if (stage < 2 && clean.contains("Query(")) stage = 2
            _streaming.value = Streaming(msgId, tid, clean, stage = stage)
            id.smartwimbox.util.UiPerf.recompose("ui_emit")
        }
        try {
            kotlinx.coroutines.coroutineScope {
                // Token pertama wajib datang dalam FIRST_TOKEN_TIMEOUT_MS.
                val watchdog = launch {
                    kotlinx.coroutines.delay(FIRST_TOKEN_TIMEOUT_MS)
                    throw LlmError(LlmError.Kind.Timeout, null, tr(R.string.s_token_pertama_dtk_e14f8, FIRST_TOKEN_TIMEOUT_MS / 1000))
                }
                val ticker = launch {
                    while (true) { kotlinx.coroutines.delay(STREAM_FRAME_MS); buf.flush(System.currentTimeMillis()) }
                }
                client.stream(basePrompt, msgs, MAX_TOKENS, ctx).collect { ev ->
                    when (ev) {
                        is LlmEvent.Delta -> {
                            if (stage == 0) { stage = 1; watchdog.cancel() }
                            buf.append(ev.text, System.currentTimeMillis())
                        }
                        is LlmEvent.Done -> {}
                    }
                }
                watchdog.cancel(); ticker.cancel()
            }
            val src = stripFences(buf.text())
            val trace = if (legacyNote) id.smartwimbox.domain.agent.AgentTrace(mode = "legacy", totalMs = System.currentTimeMillis() - t0,
                note = tr(R.string.s_model_ini_tidak_mendukung_tool_1909b)).toJson() else ""
            g.chatDao().upsertMessage(ChatMessageEntity(msgId, tid, router.id, "assistant", "", src, origin = "llm", createdAt = t0, traceJson = trace))
            // Ringkas di latar bila percakapan sudah panjang (tidak menahan jawaban berikutnya).
            scheduleCompaction(tid)
        } catch (e: LlmError) {
            aiError(router, tid, msgId, t0, userText, null, e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Tombol Berhenti: HTTP sudah diputus oleh klien; catat agar percakapan tidak menggantung.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                g.chatDao().upsertMessage(
                    ChatMessageEntity(msgId, tid, router.id, "assistant", "", LocalScreens.notice(tr(R.string.s_jawaban_dihentikan_kirim_lagi_pertanyaan_f8445), "off"), origin = "local", error = "Stopped", createdAt = t0)
                )
            }
            throw e
        } finally {
            if (_streaming.value?.messageId == msgId) _streaming.value = null
            // Komposisi ulang selama stream ini (jawaban terakhir dirender sekali lagi setelah selesai).
            g.scope.launch { kotlinx.coroutines.delay(1500); id.smartwimbox.util.UiPerf.flushCounters("recompose") }
        }
    }

    private fun hint(e: LlmError) = when (e.kind) {
        LlmError.Kind.Auth -> tr(R.string.s_periksa_api_key_di_model_94393)
        LlmError.Kind.RateLimit -> tr(R.string.s_tunggu_sebentar_lalu_coba_lagi_80743)
        LlmError.Kind.ModelNotFound -> tr(R.string.s_pilih_model_lain_di_model_fe7e1)
        LlmError.Kind.Network -> tr(R.string.s_periksa_koneksi_internet_data_router_a9b44)
        LlmError.Kind.Timeout -> tr(R.string.s_coba_lagi_atau_pilih_model_a7a0a)
        else -> tr(R.string.s_coba_lagi_c0c9c)
    }

    companion object {
        const val HISTORY_MAX = 6
        const val MAX_TOKENS = 1200
        const val STREAM_FRAME_MS = 33L
        const val FIRST_TOKEN_TIMEOUT_MS = 20_000L

        private val compRe = Regex("""(?m)^\s*\w+\s*=\s*([A-Z]\w*)\(""")
        private val toolRe = Regex("""Query\(\s*"([a-z_]+)"""")

        /** Ringkasan jawaban lama untuk riwayat: komponen + tool yang dipakai, tanpa data. */
        fun summarizeAnswer(src: String): String {
            val comps = compRe.findAll(src).map { it.groupValues[1] }.filter { it != "Answer" && it != "Query" && it != "Mutation" }.distinct().toList()
            val tools = toolRe.findAll(src).map { it.groupValues[1] }.distinct().toList()
            if (comps.isEmpty()) return ""
            return "[Jawaban sebelumnya menampilkan: ${comps.joinToString(", ")}" + (if (tools.isNotEmpty()) tr(R.string.s_data_dari_tool_75a37, tools.joinToString(", ")) else "") + "]"
        }
    }

    /** Model kadang membungkus jawaban dengan ``` ; buang pembungkusnya. */
    fun stripFences(s: String): String {
        var t = s.trimStart()
        if (t.startsWith("```")) {
            t = t.substringAfter('\n', "")
            val end = t.lastIndexOf("```")
            if (end >= 0) t = t.substring(0, end)
        }
        return t
    }

    // ---------- Dashboard: buat dan ubah (PRD §24.1, editMode) ----------

    /** Ubah dashboard dengan instruksi bahasa biasa. Model mengirim patch; digabung dengan mergeStatements. */
    suspend fun editDashboard(router: RouterEntity, current: String, instruction: String, onDelta: (String) -> Unit): Result<String> {
        val client = g.llmClient() ?: return Result.failure(LlmError(LlmError.Kind.Config, null, "model"))
        val system = editPrompt
        val msgs = listOf(
            LlmMessage("user", "Dashboard saat ini:\n```\n$current\n```"),
            LlmMessage("assistant", "OK"),
            LlmMessage("user", g.secretFilter.text(instruction)),
        )
        val sb = StringBuilder()
        return try {
            client.stream(system, msgs, 2000, context(router)).collect { ev -> if (ev is LlmEvent.Delta) { sb.append(ev.text); onDelta(sb.toString()) } }
            Result.success(com.openui.lang.mergeStatements(current, stripFences(sb.toString())))
        } catch (e: LlmError) {
            Result.failure(e)
        }
    }
}
