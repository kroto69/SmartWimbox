package id.smartwimbox.data.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/*
 * Agent inti (ADR-019): function calling untuk dua protokol (OpenAI-kompatibel & Anthropic). Semua pembangun
 * request dan pengurai stream di sini MURNI (tanpa jaringan) supaya bisa dites.
 */

/** Definisi tool untuk model. [schema] = JSON Schema objek parameter. */
data class ToolSpec(val name: String, val description: String, val schema: JsonObject)

data class ToolCall(val id: String, val name: String, val argsJson: String) {
    fun args(json: Json = Json): JsonObject = runCatching { json.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrDefault(JsonObject(emptyMap()))
}

/** Pesan agent: teks user, giliran asisten (teks + panggilan tool), atau hasil tool. */
sealed interface AgentMsg {
    data class User(val text: String) : AgentMsg
    data class Assistant(val text: String, val calls: List<ToolCall> = emptyList()) : AgentMsg
    data class ToolResult(val callId: String, val name: String, val content: String) : AgentMsg
}

/** none = jawaban akhir (tanpa tool), auto = bebas, required = wajib memanggil tool (putaran pertama). */
enum class ToolChoice { Auto, Required, None }

data class TurnRequest(
    val system: String,
    val messages: List<AgentMsg>,
    val tools: List<ToolSpec>,
    val choice: ToolChoice = ToolChoice.Auto,
    val context: String = "",
    val maxTokens: Int = 1500,
    /** Model lain untuk putaran ini (opsi "Model cepat untuk putaran alat"); kosong = model utama. */
    val modelOverride: String = "",
)

sealed interface TurnEvent {
    data class Text(val delta: String) : TurnEvent
    data class Call(val call: ToolCall) : TurnEvent
    data class Done(val ttftMs: Long?, val totalMs: Long, val stop: String?) : TurnEvent
}

/** Asal permintaan LLM untuk log (chat, chip, tombol, ringkasan, perbaikan, uji). Dibawa lewat coroutine context. */
class LlmOrigin(val name: String, val round: Int = 0) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<LlmOrigin>
}

object ToolProtocol {
    // ---------------- OpenAI-kompatibel ----------------

    fun openAiBody(model: String, r: TurnRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        put("max_tokens", r.maxTokens)
        put("temperature", 0.2)
        put("messages", buildJsonArray {
            add(buildJsonObject { put("role", "system"); put("content", r.system) })
            val lastUser = r.messages.indexOfLast { it is AgentMsg.User }
            r.messages.forEachIndexed { i, m ->
                when (m) {
                    is AgentMsg.User -> add(buildJsonObject {
                        put("role", "user")
                        put("content", if (i == lastUser && r.context.isNotBlank()) m.text + "\n\n" + r.context.trim() else m.text)
                    })
                    is AgentMsg.Assistant -> add(buildJsonObject {
                        put("role", "assistant")
                        if (m.text.isNotBlank() || m.calls.isEmpty()) put("content", m.text) else put("content", JsonPrimitive(null as String?))
                        if (m.calls.isNotEmpty()) put("tool_calls", buildJsonArray {
                            m.calls.forEach { c ->
                                add(buildJsonObject {
                                    put("id", c.id); put("type", "function")
                                    put("function", buildJsonObject { put("name", c.name); put("arguments", c.argsJson.ifBlank { "{}" }) })
                                })
                            }
                        })
                    })
                    is AgentMsg.ToolResult -> add(buildJsonObject { put("role", "tool"); put("tool_call_id", m.callId); put("content", m.content) })
                }
            }
        })
        if (r.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                r.tools.forEach { t ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject { put("name", t.name); put("description", t.description); put("parameters", t.schema) })
                    })
                }
            })
            put("tool_choice", when (r.choice) { ToolChoice.Auto -> "auto"; ToolChoice.Required -> "required"; ToolChoice.None -> "none" })
        }
    }

    /** Akumulator stream OpenAI: potongan tool_calls per index digabung sampai selesai. */
    class OpenAiAcc(private val json: Json) {
        private class Partial(var id: String = "", var name: String = "", val args: StringBuilder = StringBuilder())
        private val calls = sortedMapOf<Int, Partial>()
        var finish: String? = null; private set

        /** Kembalikan teks delta (bila ada). Galat di event → LlmError. */
        fun feed(data: String): String? {
            if (data == "[DONE]") return null
            val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
            o["error"]?.let { throw LlmError(LlmError.Kind.Server, null, it.toString().take(300)) }
            val choice = o["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
            choice["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finish = it }
            val delta = choice["delta"]?.jsonObject ?: return null
            delta["tool_calls"]?.jsonArray?.forEach { tc ->
                val t = tc.jsonObject
                val idx = t["index"]?.jsonPrimitive?.intOrNull ?: 0
                val p = calls.getOrPut(idx) { Partial() }
                t["id"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotEmpty()) p.id = it }
                t["function"]?.jsonObject?.let { f ->
                    f["name"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotEmpty()) p.name = it }
                    f["arguments"]?.jsonPrimitive?.contentOrNull?.let { p.args.append(it) }
                }
            }
            return delta["content"]?.jsonPrimitive?.contentOrNull
        }

        fun calls(): List<ToolCall> = calls.entries.filter { it.value.name.isNotBlank() }.map { (i, p) -> ToolCall(p.id.ifBlank { "call_$i" }, p.name, p.args.toString()) }
    }

    // ---------------- Anthropic ----------------

    fun anthropicBody(model: String, r: TurnRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        put("max_tokens", r.maxTokens)
        put("temperature", 0.2)
        if (r.tools.isNotEmpty()) {
            put("tools", buildJsonArray {
                r.tools.forEachIndexed { i, t ->
                    add(buildJsonObject {
                        put("name", t.name); put("description", t.description); put("input_schema", t.schema)
                        // Titik cache: tools + system identik antar-permintaan (prompt caching).
                        if (i == r.tools.lastIndex) put("cache_control", buildJsonObject { put("type", "ephemeral") })
                    })
                }
            })
            put("tool_choice", buildJsonObject { put("type", when (r.choice) { ToolChoice.Auto -> "auto"; ToolChoice.Required -> "any"; ToolChoice.None -> "none" }) })
        }
        put("system", buildJsonArray {
            add(buildJsonObject {
                put("type", "text"); put("text", r.system)
                put("cache_control", buildJsonObject { put("type", "ephemeral") })
            })
            if (r.context.isNotBlank()) add(buildJsonObject { put("type", "text"); put("text", r.context.trim()) })
        })
        put("messages", anthropicMessages(r.messages))
    }

    /** Hasil tool berurutan digabung jadi satu pesan user; peran sama berurutan digabung (Anthropic menolaknya). */
    fun anthropicMessages(msgs: List<AgentMsg>): JsonArray {
        data class M(val role: String, val blocks: MutableList<JsonObject>)
        val out = ArrayList<M>()
        fun push(role: String, b: JsonObject) { if (out.isNotEmpty() && out.last().role == role) out.last().blocks += b else out += M(role, mutableListOf(b)) }
        val json = Json
        for (m in msgs) when (m) {
            is AgentMsg.User -> push("user", buildJsonObject { put("type", "text"); put("text", m.text) })
            is AgentMsg.Assistant -> {
                if (m.text.isNotBlank()) push("assistant", buildJsonObject { put("type", "text"); put("text", m.text) })
                m.calls.forEach { c ->
                    push("assistant", buildJsonObject {
                        put("type", "tool_use"); put("id", c.id); put("name", c.name)
                        put("input", runCatching { json.parseToJsonElement(c.argsJson.ifBlank { "{}" }) }.getOrDefault(JsonObject(emptyMap())))
                    })
                }
            }
            is AgentMsg.ToolResult -> push("user", buildJsonObject { put("type", "tool_result"); put("tool_use_id", m.callId); put("content", m.content) })
        }
        return JsonArray(out.map { m -> buildJsonObject { put("role", m.role); put("content", JsonArray(m.blocks)) } })
    }

    class AnthropicAcc(private val json: Json) {
        private class Partial(val id: String, val name: String, val args: StringBuilder = StringBuilder())
        private val blocks = sortedMapOf<Int, Partial>()
        var stop: String? = null; private set

        fun feed(data: String): String? {
            val o = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
            return when (o["type"]?.jsonPrimitive?.contentOrNull) {
                "content_block_start" -> {
                    val idx = o["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val b = o["content_block"]?.jsonObject
                    if (b?.get("type")?.jsonPrimitive?.contentOrNull == "tool_use") {
                        blocks[idx] = Partial(b["id"]?.jsonPrimitive?.contentOrNull ?: "tu_$idx", b["name"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    }
                    null
                }
                "content_block_delta" -> {
                    val idx = o["index"]?.jsonPrimitive?.intOrNull ?: 0
                    val d = o["delta"]?.jsonObject
                    when (d?.get("type")?.jsonPrimitive?.contentOrNull) {
                        "text_delta" -> d["text"]?.jsonPrimitive?.contentOrNull
                        "input_json_delta" -> { blocks[idx]?.args?.append(d["partial_json"]?.jsonPrimitive?.contentOrNull.orEmpty()); null }
                        else -> null
                    }
                }
                "message_delta" -> { o["delta"]?.jsonObject?.get("stop_reason")?.jsonPrimitive?.contentOrNull?.let { stop = it }; null }
                "error" -> throw LlmError(LlmError.Kind.Server, null, o["error"].toString().take(300))
                else -> null
            }
        }

        fun calls(): List<ToolCall> = blocks.values.filter { it.name.isNotBlank() }.map { ToolCall(it.id, it.name, it.args.toString().ifBlank { "{}" }) }
    }

    // ---------------- Skema sederhana ----------------

    /** Bangun skema objek: [props] = nama → (tipe, deskripsi); [required] = wajib. */
    fun schema(props: List<Triple<String, String, String>>, required: List<String> = emptyList(), extra: Map<String, JsonElement> = emptyMap()): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            props.forEach { (n, type, desc) ->
                put(n, extra[n] ?: buildJsonObject { put("type", type); put("description", desc) })
            }
        })
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }
}
