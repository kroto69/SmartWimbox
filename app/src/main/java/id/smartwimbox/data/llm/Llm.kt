package id.smartwimbox.data.llm

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.data.prefs.LlmProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.coroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Satu giliran ke model. Untuk asisten: OpenUI Lang yang pernah dikirim (diringkas). */
data class LlmMessage(val role: String, val content: String)

sealed interface LlmEvent {
    data class Delta(val text: String) : LlmEvent
    data class Done(val ttftMs: Long?, val totalMs: Long, val chars: Int) : LlmEvent
}

/** Galat model yang bisa ditindaklanjuti (ADR-021: pemetaan per kode HTTP asli). */
class LlmError(
    val kind: Kind,
    val code: Int?,
    detail: String,
    /** Detik tunggu dari Retry-After / retry-after-ms / pesan provider; null bila tidak ada. */
    val retryAfterSec: Int? = null,
    /** Potongan pesan galat dari provider (tanpa key), untuk ditampilkan dan dicatat. */
    val providerMessage: String = "",
    /** Header batas laju (x-ratelimit-*, anthropic-ratelimit-*) untuk log audit. */
    val rateHeaders: Map<String, String> = emptyMap(),
) : Exception(detail) {
    enum class Kind { Auth, BadRequest, Billing, RateLimit, TooLarge, ModelNotFound, NoTools, Network, Config, Server, Timeout }

    val userText: String
        get() = when (kind) {
            Kind.Auth -> tr(R.string.s_api_key_ditolak_401_de7f0)
            Kind.BadRequest -> tr(R.string.s_model_menolak_permintaan_400_6007e) + providerMessage.takeIf { it.isNotBlank() }?.let { ": ${it.take(120)}" }.orEmpty() + "."
            Kind.Billing -> tr(R.string.s_saldo_kuota_akun_ai_habis_f393d, code?.let { " ($it)" } ?: "")
            Kind.RateLimit -> tr(R.string.s_batas_laju_model_tercapai_429_a02b6) + (retryAfterSec?.let { tr(R.string.s_coba_lagi_dalam_dtk_a0efd, it) } ?: "") + "."
            Kind.TooLarge -> tr(R.string.s_permintaan_terlalu_besar_untuk_batas_d367c, code?.let { " ($it)" } ?: "")
            Kind.ModelNotFound -> tr(R.string.s_model_tidak_ditemukan_untuk_key_6a34b)
            Kind.NoTools -> tr(R.string.s_model_ini_tidak_mendukung_tool_cc56a)
            Kind.Network -> tr(R.string.s_tidak_bisa_menghubungi_model_cf950)
            Kind.Config -> tr(R.string.s_model_ai_belum_diatur_ab20d)
            Kind.Timeout -> tr(R.string.s_model_tidak_membalas_tepat_waktu_43b9c)
            Kind.Server -> tr(R.string.s_server_model_sedang_bermasalah_ee1cb, code?.let { " ($it)" } ?: "")
        }

    companion object {
        fun fromHttp(code: Int, body: String, headers: Map<String, String> = emptyMap()): LlmError = LlmErrors.map(code, body, headers)
    }
}

/** Pemetaan galat HTTP → [LlmError]. Murni supaya bisa dites (LlmErrorMapTest). */
object LlmErrors {
    private val keyLike = Regex("""(sk-[A-Za-z0-9_-]{8,}|sk-ant-[A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{20,}|gsk_[A-Za-z0-9]{10,}|Bearer\s+\S+)""")

    /** Buang apa pun yang mirip key dari teks galat. */
    fun scrub(s: String): String = keyLike.replace(s, "•••")

    /** Ambil error.message dari body JSON (OpenAI/Anthropic/Gemini), atau body mentah dipotong. */
    fun message(body: String): String {
        val m = Regex(""""message"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(body)?.groupValues?.get(1)?.replace("\\n", " ")?.replace("\\\"", "\"")
        return scrub((m ?: body).trim()).take(240)
    }

    /** Retry-After (detik atau tanggal HTTP), retry-after-ms, Gemini retryDelay "17s", atau "try again in 6.5s". */
    fun retryAfter(headers: Map<String, String>, body: String, now: Long = System.currentTimeMillis()): Int? {
        val h = headers.mapKeys { it.key.lowercase() }
        h["retry-after-ms"]?.toDoubleOrNull()?.let { return kotlin.math.ceil(it / 1000).toInt().coerceAtLeast(1) }
        h["retry-after"]?.let { v ->
            v.trim().toDoubleOrNull()?.let { return kotlin.math.ceil(it).toInt().coerceAtLeast(1) }
            runCatching { java.time.ZonedDateTime.parse(v.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
                ?.let { return ((it - now) / 1000).toInt().coerceAtLeast(1) }
        }
        Regex(""""retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"""").find(body)?.let { return kotlin.math.ceil(it.groupValues[1].toDouble()).toInt().coerceAtLeast(1) }
        Regex("""(?i)try again in\s+(?:(\d+)m)?\s*(\d+(?:\.\d+)?)(ms|s)""").find(body)?.let { m ->
            val min = m.groupValues[1].toIntOrNull() ?: 0
            val v = m.groupValues[2].toDouble()
            val sec = if (m.groupValues[3] == "ms") v / 1000 else v
            return (min * 60 + kotlin.math.ceil(sec).toInt()).coerceAtLeast(1)
        }
        return null
    }

    fun rateHeaders(headers: Map<String, String>): Map<String, String> =
        headers.filterKeys { k -> val l = k.lowercase(); l.startsWith("x-ratelimit") || l.startsWith("anthropic-ratelimit") || l == "retry-after" || l == "retry-after-ms" }
            .mapKeys { it.key.lowercase() }.toSortedMap()

    fun map(code: Int, body: String, headers: Map<String, String> = emptyMap()): LlmError {
        val msg = message(body)
        val low = body.lowercase()
        val ra = retryAfter(headers, body)
        val rh = rateHeaders(headers)
        val tooLarge = code == 413 || ((code == 429 || code == 400) && ("request too large" in low || ("requested" in low && "limit" in low && "token" in low) || "context_length" in low || "maximum context" in low))
        val quota = "insufficient_quota" in low || "exceeded your current quota" in low || "credit balance" in low || "billing" in low
        val noTools = code == 400 && "tool" in low && ("not support" in low || "unsupported" in low || "does not support" in low)
        val kind = when {
            tooLarge -> LlmError.Kind.TooLarge
            noTools -> LlmError.Kind.NoTools
            code == 401 -> LlmError.Kind.Auth
            code == 402 -> LlmError.Kind.Billing
            code == 403 -> LlmError.Kind.Billing
            code == 429 && quota -> LlmError.Kind.Billing
            code == 429 -> LlmError.Kind.RateLimit
            code == 404 -> LlmError.Kind.ModelNotFound
            code == 400 || code == 422 -> LlmError.Kind.BadRequest
            code >= 500 -> LlmError.Kind.Server
            else -> LlmError.Kind.BadRequest
        }
        return LlmError(kind, code, "$code ${msg.take(200)}", ra, msg, rh)
    }
}

/** Satu permintaan LLM untuk log audit (ADR-021). Tanpa key, tanpa isi prompt. */
data class LlmCallRecord(
    val at: Long,
    val origin: String,
    val round: Int,
    val provider: String,
    val model: String,
    val httpCode: Int?,
    val retryAfterSec: Int?,
    val rateHeaders: String,
    val error: String,
    val ms: Long,
    val promptChars: Int,
    val tools: Int,
)

/** Pendengar log LLM global (dipasang AppGraph → Room). */
object LlmMonitor {
    @Volatile var listener: ((LlmCallRecord) -> Unit)? = null
    fun record(r: LlmCallRecord) { runCatching { listener?.invoke(r) } }
}

interface LlmClient {
    /**
     * Stream potongan teks. [system] = prompt build-time yang TETAP (boleh di-cache provider);
     * [context] = konteks yang berubah (jam, router), dikirim SETELAH bagian tetap; [messages] = riwayat ringkas.
     */
    fun stream(system: String, messages: List<LlmMessage>, maxTokens: Int = 1200, context: String = ""): Flow<LlmEvent>
    /** Satu putaran agent dengan function calling (ADR-019). */
    fun turn(r: TurnRequest): Flow<TurnEvent>
    suspend fun listModels(): List<String>
}

/** Penyedia preset (PRD §25.2). [VERIFIKASI] URL di Fase 0; nama model TIDAK di-hardcode. */
data class Provider(val id: String, val label: String, val endpoint: String, val protocol: LlmProtocol, val needsKey: Boolean = true)

object Providers {
    val all = listOf(
        Provider("anthropic", "Anthropic", "https://api.anthropic.com", LlmProtocol.ANTHROPIC),
        Provider("openai", "OpenAI", "https://api.openai.com/v1", LlmProtocol.OPENAI),
        Provider("gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", LlmProtocol.OPENAI),
        Provider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", LlmProtocol.OPENAI),
        Provider("groq", "Groq", "https://api.groq.com/openai/v1", LlmProtocol.OPENAI),
        Provider("ollama", tr(R.string.s_ollama_lokal_b59f4), "http://192.168.1.10:11434/v1", LlmProtocol.OPENAI, needsKey = false),
        Provider("other", tr(R.string.s_lainnya_844f8), "", LlmProtocol.OPENAI),
    )
    fun byId(id: String) = all.firstOrNull { it.id == id }
}

/** https wajib untuk internet; http hanya untuk jaringan privat (PRD §25.2). */
object EndpointPolicy {
    fun isPrivateHost(host: String): Boolean {
        val h = host.lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan")) return true
        val parts = h.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return parts[0] == 10 || parts[0] == 127 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 100 && parts[1] in 64..127) // CGNAT/Tailscale
    }

    /** Null bila valid; selain itu pesan galat inline. */
    fun validate(endpoint: String): String? {
        val e = endpoint.trim()
        if (e.isEmpty()) return tr(R.string.s_endpoint_wajib_diisi_b1811)
        val url = e.toHttpUrlOrNull() ?: return tr(R.string.s_bukan_url_yang_valid_contoh_bf0ab)
        if (url.scheme == "http" && !isPrivateHost(url.host)) return "http:// hanya untuk jaringan privat (localhost, 10.x, 192.168.x, 172.16–31.x). Pakai https:// untuk internet."
        return null
    }

    /** Interceptor: tolak http ke host publik, dan pastikan request hanya ke host endpoint yang diisi user. */
    fun guard(allowedHost: () -> String?): Interceptor = Interceptor { chain ->
        val u = chain.request().url
        if (u.scheme == "http" && !isPrivateHost(u.host)) throw IOException("http ke host publik ditolak")
        val allowed = allowedHost()
        if (allowed != null && !u.host.equals(allowed, true)) throw IOException(tr(R.string.s_host_tidak_diizinkan_d0a28))
        chain.proceed(chain.request())
    }
}

/** Pembaca SSE sederhana (baris `data:`), dipakai kedua protokol. Pure supaya bisa dites. */
object Sse {
    fun events(lines: Sequence<String>): Sequence<String> = sequence {
        val buf = StringBuilder()
        for (raw in lines) {
            val line = raw.trimEnd('\r')
            if (line.isEmpty()) {
                if (buf.isNotEmpty()) { yield(buf.toString()); buf.clear() }
                continue
            }
            if (line.startsWith(":")) continue
            if (line.startsWith("data:")) {
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
        if (buf.isNotEmpty()) yield(buf.toString())
    }

    /** Ambil teks dari satu event OpenAI chat.completions chunk. */
    fun openAiDelta(json: Json, data: String): String? {
        if (data == "[DONE]") return null
        val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        o["error"]?.let { throw LlmError(LlmError.Kind.Server, null, it.toString().take(300)) }
        val choice = o["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        return choice["delta"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
    }

    /** Ambil teks dari satu event Anthropic messages stream. */
    fun anthropicDelta(json: Json, data: String): String? {
        val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        return when (o["type"]?.jsonPrimitive?.contentOrNull) {
            "content_block_delta" -> o["delta"]?.jsonObject?.let { d -> if (d["type"]?.jsonPrimitive?.contentOrNull == "text_delta") d["text"]?.jsonPrimitive?.contentOrNull else null }
            "error" -> throw LlmError(LlmError.Kind.Server, null, o["error"].toString().take(300))
            else -> null
        }
    }
}

abstract class BaseClient(
    protected val http: OkHttpClient,
    protected val endpoint: String,
    protected val apiKey: String?,
    protected val model: String,
) : LlmClient {
    protected val json = Json { ignoreUnknownKeys = true }
    protected val base = endpoint.trimEnd('/')

    protected abstract fun request(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Request
    protected abstract fun delta(data: String): String?
    protected abstract fun turnRequest(r: TurnRequest): Request
    protected abstract val providerLabel: String

    /** Catat satu permintaan (berhasil/galat) ke [LlmMonitor]. */
    protected fun log(origin: LlmOrigin?, code: Int?, err: LlmError?, ms: Long, promptChars: Int, tools: Int, modelUsed: String = model) {
        LlmMonitor.record(
            LlmCallRecord(
                System.currentTimeMillis(), origin?.name ?: "lain", origin?.round ?: 0, providerLabel, modelUsed, code ?: err?.code,
                err?.retryAfterSec, err?.rateHeaders?.entries?.joinToString(";") { "${it.key}=${it.value}" }.orEmpty(),
                err?.let { "${it.kind}: ${it.providerMessage.ifBlank { it.message.orEmpty() }}".take(240) }.orEmpty(), ms, promptChars, tools,
            )
        )
    }

    protected fun headersOf(r: Response): Map<String, String> = r.headers.names().associateWith { r.headers[it].orEmpty() }

    override fun turn(r: TurnRequest): Flow<TurnEvent> = callbackFlow {
        val used = r.modelOverride.ifBlank { model }
        if (used.isBlank()) throw LlmError(LlmError.Kind.Config, null, tr(R.string.s_model_kosong_95e39))
        val origin = coroutineContext[LlmOrigin]
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000
        val promptChars = r.system.length + r.context.length + r.messages.sumOf { m ->
            when (m) { is AgentMsg.User -> m.text.length; is AgentMsg.Assistant -> m.text.length + m.calls.sumOf { it.argsJson.length }; is AgentMsg.ToolResult -> m.content.length }
        }
        val call = http.newCall(turnRequest(r))
        val stop = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { call.cancel() }
        val resp = try { call.await() } catch (e: IOException) {
            val err = LlmError(LlmError.Kind.Network, null, e.message ?: "io")
            log(origin, null, err, ms(), promptChars, r.tools.size, used); throw err
        }
        resp.use { rs ->
            if (!rs.isSuccessful) {
                val err = LlmError.fromHttp(rs.code, rs.body.string().take(800), headersOf(rs))
                log(origin, rs.code, err, ms(), promptChars, r.tools.size, used); throw err
            }
            var ttft: Long? = null
            val src = rs.body.source()
            val lines = generateSequence { if (src.exhausted()) null else src.readUtf8Line() }
            val acc = accumulator()
            try {
                for (ev in Sse.events(lines)) {
                    val d = acc.feed(ev)
                    // ADR-024: panggilan tool yang sudah lengkap dikirim sekarang, tidak menunggu akhir stream.
                    acc.ready().forEach { send(TurnEvent.Call(it)) }
                    if (d.isNullOrEmpty()) continue
                    if (ttft == null) ttft = ms()
                    send(TurnEvent.Text(d))
                }
            } catch (e: IOException) {
                val err = LlmError(LlmError.Kind.Network, null, e.message ?: tr(R.string.s_stream_putus_d1228))
                log(origin, rs.code, err, ms(), promptChars, r.tools.size, used); throw err
            } catch (e: LlmError) {
                log(origin, rs.code, e, ms(), promptChars, r.tools.size, used); throw e
            }
            val (calls, stopReason) = acc.rest()
            calls.forEach { send(TurnEvent.Call(it)) }
            log(origin, rs.code, null, ms(), promptChars, r.tools.size, used)
            send(TurnEvent.Done(ttft, ms(), stopReason, acc.usage.input, acc.usage.output, acc.usage.cacheRead))
        }
        stop?.dispose()
        close()
        awaitClose { call.cancel() }
    }.flowOn(Dispatchers.IO)

    /** (feed, selesai→(calls, stop)) untuk protokol ini. */
    protected abstract fun accumulator(): ToolProtocol.Acc

    /** Label untuk SW_PERF: protokol + nama model (bukan host, bukan key). */
    protected abstract val perfLabel: String

    override fun stream(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Flow<LlmEvent> = callbackFlow {
        if (model.isBlank()) throw LlmError(LlmError.Kind.Config, null, tr(R.string.s_model_kosong_95e39))
        val t0 = System.nanoTime()
        fun ms() = (System.nanoTime() - t0) / 1_000_000.0
        val promptChars = system.length + context.length + messages.sumOf { it.content.length }
        LlmPerf.start(perfLabel, promptChars, maxTokens)
        val call = http.newCall(request(system, messages, maxTokens, context))
        // Batalkan HTTP SEGERA saat kolektor dibatalkan (tombol Berhenti). awaitClose di bawah
        // baru tercapai setelah body habis dibaca, jadi tidak cukup untuk memutus stream yang berjalan.
        val stop = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { call.cancel() }
        val origin = coroutineContext[LlmOrigin]
        val resp = try { call.await() } catch (e: IOException) {
            val err = LlmError(LlmError.Kind.Network, null, e.message ?: "io"); log(origin, null, err, ms().toLong(), promptChars, 0); throw err
        }
        LlmPerf.record("llm_request", ms())
        resp.use { r ->
            if (!r.isSuccessful) {
                val err = LlmError.fromHttp(r.code, r.body.string().take(800), headersOf(r)); log(origin, r.code, err, ms().toLong(), promptChars, 0); throw err
            }
            var ttft: Double? = null
            var chars = 0
            var chunks = 0
            var lastChunk = 0.0
            var gapSum = 0.0
            val src = r.body.source()
            val lines = generateSequence { if (src.exhausted()) null else src.readUtf8Line() }
            try {
                for (ev in Sse.events(lines)) {
                    val d = delta(ev) ?: continue
                    if (d.isEmpty()) continue
                    val now = ms()
                    if (ttft == null) { ttft = now; LlmPerf.record("llm_ttft", now) } else gapSum += now - lastChunk
                    lastChunk = now
                    chunks++
                    chars += d.length
                    send(LlmEvent.Delta(d))
                }
            } catch (e: IOException) {
                throw LlmError(LlmError.Kind.Network, null, e.message ?: tr(R.string.s_stream_putus_d1228))
            }
            val total = ms()
            log(origin, r.code, null, total.toLong(), promptChars, 0)
            LlmPerf.finish(total, ttft, chunks, if (chunks > 1) gapSum / (chunks - 1) else null, chars)
            send(LlmEvent.Done(ttft?.toLong(), total.toLong(), chars))
        }
        stop?.dispose()
        close()
        awaitClose { call.cancel() }
    }.flowOn(Dispatchers.IO)

    protected suspend fun getJson(url: String, headers: Map<String, String>): JsonObject {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.get().build()
        val resp = try { http.newCall(req).await() } catch (e: IOException) { throw LlmError(LlmError.Kind.Network, null, e.message ?: "io") }
        resp.use { r ->
            if (!r.isSuccessful) throw LlmError.fromHttp(r.code, r.body.string().take(800), headersOf(r))
            return json.parseToJsonElement(r.body.string()).jsonObject
        }
    }
}

class OpenAiCompatClient(http: OkHttpClient, endpoint: String, apiKey: String?, model: String) : BaseClient(http, endpoint, apiKey, model) {
    override val perfLabel get() = "openai-compat/$model"
    override val providerLabel get() = runCatching { base.toHttpUrlOrNull()?.host }.getOrNull() ?: "openai-compat"

    override fun turnRequest(r: TurnRequest): Request = Request.Builder().url("$base/chat/completions")
        .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
        .header("Accept", "text/event-stream")
        .header("Accept-Encoding", "identity")
        .post(ToolProtocol.openAiBody(r.modelOverride.ifBlank { model }, r).toString().toRequestBody(JSON_MT)).build()

    override fun accumulator(): ToolProtocol.Acc = ToolProtocol.OpenAiAcc(json)
    override fun request(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Request {
        val body = buildJsonObject {
            put("model", model)
            put("stream", true)
            put("max_tokens", maxTokens)
            put("temperature", 0.2)
            put("messages", buildJsonArray {
                // Awalan identik byte-per-byte (system tetap, lalu riwayat) → prefix caching otomatis di provider.
                add(buildJsonObject { put("role", "system"); put("content", system) })
                messages.forEachIndexed { i, m ->
                    // Konteks berubah ditempel di AKHIR pesan user terakhir supaya awalan tidak berubah.
                    val text = if (i == messages.lastIndex && context.isNotBlank()) m.content + "\n\n" + context.trim() else m.content
                    add(buildJsonObject { put("role", m.role); put("content", text) })
                }
            })
        }
        return Request.Builder().url("$base/chat/completions")
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .header("Accept", "text/event-stream")
            .header("Accept-Encoding", "identity")
            .post(body.toString().toRequestBody(JSON_MT)).build()
    }

    override fun delta(data: String) = Sse.openAiDelta(json, data)

    override suspend fun listModels(): List<String> {
        val o = getJson("$base/models", if (!apiKey.isNullOrBlank()) mapOf("Authorization" to "Bearer $apiKey") else emptyMap())
        return o["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }?.sorted() ?: emptyList()
    }
}

class AnthropicClient(http: OkHttpClient, endpoint: String, apiKey: String?, model: String) : BaseClient(http, endpoint, apiKey, model) {
    override val perfLabel get() = "anthropic/$model"
    override val providerLabel get() = "anthropic"
    private val headers get() = mapOf("x-api-key" to (apiKey ?: ""), "anthropic-version" to "2023-06-01")

    override fun turnRequest(r: TurnRequest): Request = Request.Builder().url(base.removeSuffix("/v1") + "/v1/messages")
        .apply { headers.forEach { (k, v) -> header(k, v) } }
        .header("Accept", "text/event-stream")
        .header("Accept-Encoding", "identity")
        .post(ToolProtocol.anthropicBody(r.modelOverride.ifBlank { model }, r).toString().toRequestBody(JSON_MT)).build()

    override fun accumulator(): ToolProtocol.Acc = ToolProtocol.AnthropicAcc(json)

    override fun request(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Request {
        val body = buildJsonObject {
            put("model", model)
            put("stream", true)
            put("max_tokens", maxTokens)
            put("temperature", 0.2)
            // System prompt besar & tetap → prompt caching (hemat biaya dan TTFT). Konteks berubah di blok kedua,
            // SETELAH titik cache, supaya tidak membatalkan cache.
            put("system", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text"); put("text", system)
                    put("cache_control", buildJsonObject { put("type", "ephemeral") })
                })
                if (context.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", context.trim()) })
            })
            put("messages", buildJsonArray {
                messages.forEach { m -> add(buildJsonObject { put("role", m.role); put("content", m.content) }) }
            })
        }
        return Request.Builder().url(base.removeSuffix("/v1") + "/v1/messages")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .header("Accept", "text/event-stream")
            .header("Accept-Encoding", "identity")
            .post(body.toString().toRequestBody(JSON_MT)).build()
    }

    override fun delta(data: String) = Sse.anthropicDelta(json, data)

    override suspend fun listModels(): List<String> {
        val o = getJson(base.removeSuffix("/v1") + "/v1/models?limit=100", headers)
        return o["data"]?.jsonArray?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull } ?: emptyList()
    }
}

private val JSON_MT = "application/json".toMediaType()

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

object LlmFactory {
    fun http(allowedHost: () -> String?): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .addInterceptor(EndpointPolicy.guard(allowedHost))
        .build()

    fun create(http: OkHttpClient, protocol: LlmProtocol, endpoint: String, key: String?, model: String): LlmClient = when (protocol) {
        LlmProtocol.OPENAI -> OpenAiCompatClient(http, endpoint, key, model)
        LlmProtocol.ANTHROPIC -> AnthropicClient(http, endpoint, key, model)
    }

    /** Untuk uji langkah 1 (endpoint terjangkau): resolusi DNS + TCP. */
    fun reachable(endpoint: String): Boolean = runCatching {
        val u = endpoint.toHttpUrlOrNull() ?: return false
        java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(InetAddress.getByName(u.host), u.port), 5000) }
        true
    }.getOrDefault(false)
}
