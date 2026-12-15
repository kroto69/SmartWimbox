package id.smartwimbox.domain.chat

import id.smartwimbox.domain.SecretFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Bagian 4: paket konteks per permintaan ke model. Disusun LOKAL dari cache (tanpa panggilan router tambahan),
 * dikirim SETELAH system prompt (yang di-cache), lewat SecretFilter, dan dibatasi [MAX_CHARS] (~1.500 token).
 *
 * Tidak pernah masuk: sandi, kunci API, isi /ppp secret, daftar nama pelanggan, IP pelanggan, log mentah.
 * Nama client yang sedang dibuka hanya ikut bila pengguna mengizinkan ([Inputs.allowClientName]).
 */
object ContextBuilder {
    const val MAX_CHARS = 6_000
    private const val VOCAB_MAX = 24

    /** Kosakata router: supaya model memakai nama yang benar, bukan mengarang. */
    data class Vocab(
        val interfaces: List<String> = emptyList(),
        val vlans: List<String> = emptyList(),
        val pppProfiles: List<String> = emptyList(),
        val hotspotProfiles: List<String> = emptyList(),
        val hotspotServers: List<String> = emptyList(),
        val queueParents: List<String> = emptyList(),
        val at: Long = 0,
    )

    /** Layar/entitas asal pertanyaan. kind: client|interface|chart|router. */
    data class Focus(val tab: String, val kind: String? = null, val name: String? = null)

    data class Inputs(
        val now: String,
        val routerName: String,
        val board: String?,
        val version: String?,
        val label: String,
        val readOnly: Boolean,
        val wan: String?,
        /** Baris "Label: nilai" dari cache tool (CPU, memori, uptime, client online, WAN, latensi). */
        val state: List<String> = emptyList(),
        val stateAge: String? = null,
        val alerts: List<String> = emptyList(),
        val monitor: String? = null,
        val vocab: Vocab? = null,
        val focus: Focus? = null,
        val allowClientName: Boolean = false,
        /** ADR-023: snapshot ringkas router (RouterSnapshot.toContext). */
        val snapshot: String? = null,
    )

    fun build(i: Inputs, filter: SecretFilter): String {
        val sb = StringBuilder()
        sb.append("\n\n## Konteks saat ini (disusun app, bukan dari pengguna)\n")
        sb.append("- Waktu: ${i.now} (WIB perangkat)\n")
        sb.append("- Router aktif: ${i.routerName}")
        i.board?.let { sb.append(" · $it") }
        i.version?.let { sb.append(" · RouterOS $it") }
        sb.append(" · label ${i.label}\n")
        if (i.readOnly) sb.append("- Mode HANYA BACA aktif: jangan usulkan perubahan; jelaskan bahwa mode hanya baca aktif.\n")
        i.wan?.let { sb.append("- Interface WAN: $it\n") }
        if (i.state.isNotEmpty()) {
            sb.append("- Keadaan terakhir").append(i.stateAge?.let { " ($it)" } ?: "").append(": ")
            sb.append(i.state.take(10).joinToString("; ")).append('\n')
        }
        i.snapshot?.let { sb.append(it) }
        if (i.alerts.isNotEmpty()) sb.append("- Peringatan aktif: ").append(i.alerts.take(5).joinToString("; ")).append('\n')
        i.monitor?.let { sb.append("- Monitor berjalan: $it\n") }
        i.focus?.let { f ->
            sb.append("- Ditanyakan dari tab ${f.tab}")
            when {
                f.kind == "client" && f.name != null && i.allowClientName -> sb.append(", sedang membuka detail client \"${f.name}\"")
                f.kind == "client" -> sb.append(", sedang membuka detail satu client (nama tidak dibagikan; minta pengguna menyebutnya bila perlu)")
                f.kind != null && f.name != null -> sb.append(", sedang membuka ${f.kind} \"${f.name}\"")
            }
            sb.append('\n')
        }
        i.vocab?.let { v ->
            fun line(label: String, xs: List<String>) {
                if (xs.isEmpty()) return
                val shown = xs.take(VOCAB_MAX)
                sb.append("- $label: ").append(shown.joinToString(", "))
                if (xs.size > shown.size) sb.append(" (+${xs.size - shown.size} lagi, cari lewat tool)")
                sb.append('\n')
            }
            sb.append("- Nama nyata di router (pakai persis, jangan mengarang):\n")
            line("  Interface", v.interfaces)
            line("  VLAN", v.vlans)
            line("  Profil PPP", v.pppProfiles)
            line("  Profil user hotspot", v.hotspotProfiles)
            line("  Server hotspot", v.hotspotServers)
            line("  Queue induk", v.queueParents)
        }
        var out = filter.text(sb.toString())
        if (out.length > MAX_CHARS) out = out.take(MAX_CHARS - 40).substringBeforeLast('\n') + "\n- (konteks dipotong)\n"
        return out
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Baris keadaan dari hasil tool `system_info`/`network_summary` yang tersimpan (sel label+nilai+unit). */
    fun stateFromCells(resultJson: String?): List<String> = runCatching {
        val o = json.parseToJsonElement(resultJson ?: return emptyList()).jsonObject
        o["cells"]?.jsonArray?.mapNotNull { c ->
            val m = c.jsonObject
            val label = m["label"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val value = m["value"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() && it != "–" } ?: return@mapNotNull null
            val unit = m["unit"]?.jsonPrimitive?.content.orEmpty()
            "$label $value${if (unit.isNotBlank()) " $unit" else ""}".trim()
        } ?: emptyList()
    }.getOrDefault(emptyList())

    /** Rata-rata latensi dari hasil `ping_live` tersimpan. */
    fun latencyFrom(resultJson: String?): String? = runCatching {
        val o = json.parseToJsonElement(resultJson ?: return null).jsonObject
        val avg = o["avgMs"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return null
        if (avg < 0) null else "Latensi rata-rata ${avg.toInt()} ms"
    }.getOrNull()

    // ---------------- Jalur "Jelaskan" ----------------

    private val ipLike = Regex("""\b\d{1,3}(\.\d{1,3}){3}(/\d{1,2})?\b""")
    private val macLike = Regex("""\b[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}\b""")
    private val dropKeys = Regex("(?i)^(address|ip|ips|remote|remoteAddress|callerId|caller|mac|host|log|lines|raw|password|secret)$")
    private val nameKeys = setOf("name", "user", "username", "client", "label")

    /**
     * Ringkasan data hasil Query untuk "Jelaskan": hanya dikirim saat pengguna menekan Jelaskan. Tanpa IP/MAC,
     * tanpa log mentah, daftar dipotong 8 baris, nama client diganti "client-1…" kecuali diizinkan.
     */
    fun explainData(results: Map<String, String>, allowNames: Boolean, filter: SecretFilter, maxChars: Int = 2_400): String {
        val names = LinkedHashMap<String, String>()
        fun alias(n: String) = if (allowNames) n else names.getOrPut(n) { "client-${names.size + 1}" }
        fun clean(e: JsonElement, depth: Int, inRow: Boolean): JsonElement? = when (e) {
            is JsonObject -> JsonObject(e.entries.mapNotNull { (k, v) ->
                if (dropKeys.matches(k) || filter.isSecretKey(k)) return@mapNotNull null
                if (k in setOf("source", "error", "t", "series") && v is JsonArray) return@mapNotNull null
                val cv = if (inRow && k in nameKeys && v is JsonPrimitive && v.isString) JsonPrimitive(alias(v.content)) else clean(v, depth + 1, inRow)
                cv?.let { k to it }
            }.toMap())
            is JsonArray -> JsonArray(e.take(8).mapNotNull { clean(it, depth + 1, inRow = true) })
            is JsonPrimitive -> if (e.isString) JsonPrimitive(macLike.replace(ipLike.replace(e.content, "[ip]"), "[mac]").take(160)) else e
        }
        val sb = StringBuilder("Data yang sedang ditampilkan (ringkas, sudah disaring app):\n")
        results.forEach { (tool, raw) ->
            val e = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return@forEach
            sb.append("- ").append(tool).append(": ").append(clean(e, 0, false).toString().take(900)).append('\n')
        }
        return filter.text(sb.toString()).take(maxChars)
    }
}
