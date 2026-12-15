package id.smartwimbox.domain.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Entitas aktif per percakapan (ADR-019): client (nama persis + sumber lokal/RADIUS), interface, target ping,
 * rentang waktu, keluhan. Diisi dari declare_plan dan hasil tool, dipakai untuk "dia/tadi/yang itu/cek lagi".
 * Murni dan serializable (disimpan di chat_threads.entitiesJson).
 */
@Serializable
data class EntityMemory(
    val client: String? = null,
    /** "lokal" (ada /ppp secret) | "radius" (tanpa secret lokal) | null. */
    val clientSource: String? = null,
    val iface: String? = null,
    val target: String? = null,
    val range: String? = null,
    val complaint: String? = null,
    val updatedAt: Long = 0,
) {
    val isEmpty get() = client == null && iface == null && target == null && range == null && complaint == null

    /** Baris konteks untuk model. [alias] mengganti nama client (Privasi ketat). */
    fun contextLine(alias: (String) -> String = { it }): String? {
        if (isEmpty) return null
        val parts = buildList {
            client?.let { add("client=${alias(it)}" + (clientSource?.let { s -> " ($s)" } ?: "")) }
            iface?.let { add("interface=$it") }
            target?.let { add("target=$it") }
            range?.let { add("rentang=$it") }
            complaint?.let { add("keluhan=$it") }
        }
        return "Entitas aktif percakapan ini: " + parts.joinToString(", ") + ". Kata \"dia/tadi/yang itu/cek lagi\" merujuk entitas ini."
    }

    /** Gabung entitas dari declare_plan (nilai baru menimpa; kosong diabaikan). */
    fun merge(e: Map<String, String>, now: Long): EntityMemory {
        fun v(vararg k: String) = k.firstNotNullOfOrNull { key -> e[key]?.trim()?.takeIf { it.isNotEmpty() && it != "null" } }
        val newClient = v("client", "pelanggan", "akun")
        return copy(
            client = newClient ?: client,
            clientSource = if (newClient != null && newClient != client) v("sumber", "source") else (v("sumber", "source") ?: clientSource),
            iface = v("interface", "iface") ?: iface,
            target = v("target", "host") ?: target,
            range = v("rentang", "range", "waktu") ?: range,
            complaint = v("keluhan", "complaint") ?: complaint,
            updatedAt = now,
        )
    }

    /** Client dipastikan oleh tool (nama persis + sumber). */
    fun withClient(name: String, source: String?, now: Long) = copy(client = name, clientSource = source ?: clientSource.takeIf { client == name }, updatedAt = now)
    fun withIface(name: String, now: Long) = copy(iface = name, updatedAt = now)

    fun toJson(): String = J.encodeToString(serializer(), this)

    companion object {
        private val J = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun fromJson(s: String?): EntityMemory = s?.takeIf { it.isNotBlank() }?.let { runCatching { J.decodeFromString(serializer(), it) }.getOrNull() } ?: EntityMemory()

        private val refWords = Regex("""(?i)\b(dia|dianya|ia|nya|tadi|yang itu|yg itu|itu tadi|cek lagi|lagi|tersebut|client itu|orangnya|akunnya|si dia|him|her|them|that one|that client|the same|check again|again)\b""")

        /** Apakah teks merujuk entitas sebelumnya ("batasi dia 5M", "cek lagi"). */
        fun refersBack(text: String): Boolean = refWords.containsMatchIn(text) || Regex("""(?i)\w+nya\b""").containsMatchIn(text.trim().split(Regex("\\s+")).firstOrNull().orEmpty())

        /**
         * Catatan untuk model bila teks merujuk balik: "(dia = Raka)". Tidak mengubah teks pengguna; ditempel di
         * akhir pesan user yang dikirim ke model saja.
         */
        fun hint(text: String, m: EntityMemory, alias: (String) -> String = { it }): String? {
            if (!refersBack(text) || m.isEmpty) return null
            val who = m.client?.let { "dia/client = ${alias(it)}" + (m.clientSource?.let { s -> " ($s)" } ?: "") }
            val parts = listOfNotNull(who, m.iface?.let { "interface = $it" }, m.target?.let { "target = $it" }, m.complaint?.let { "keluhan sebelumnya = $it" })
            return if (parts.isEmpty()) null else "(Rujukan: ${parts.joinToString("; ")})"
        }
    }
}
