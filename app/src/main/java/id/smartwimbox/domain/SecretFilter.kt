package id.smartwimbox.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Saring rahasia dari SETIAP data yang keluar dari HP ke model (PRD §13.2, §19):
 * - hapus field bernama password/secret/key/token/passphrase,
 * - samarkan nilai yang sama dengan rahasia tersimpan (password router, API key),
 * - samarkan pola "password=..." / "secret=..." di teks bebas (log, comment).
 */
class SecretFilter(private val knownSecrets: () -> List<String>) {
    private val keyPattern = Regex("(?i)(pass(word|wd)?|secret|api[-_]?key|token|passphrase|private[-_]?key|^key$)")
    private val inline = Regex("""(?i)\b(password|passwd|secret|api[-_]?key|token)\s*[=:]\s*("[^"]*"|\S+)""")

    fun isSecretKey(name: String) = keyPattern.containsMatchIn(name)

    fun text(s: String): String {
        var out = inline.replace(s) { m -> "${m.groupValues[1]}=$MASK" }
        for (k in knownSecrets()) if (k.length >= 4 && out.contains(k)) out = out.replace(k, MASK)
        return out
    }

    fun json(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.filterKeys { !isSecretKey(it) }.mapValues { json(it.value) })
        is JsonArray -> JsonArray(e.map { json(it) })
        is JsonPrimitive -> if (e.isString) JsonPrimitive(text(e.content)) else e
    }

    /** Log yang menyebut kata password dibuang seluruhnya (PRD §7.6). */
    fun keepLogLine(message: String): Boolean = !message.contains("password", ignoreCase = true)

    companion object { const val MASK = "••••" }
}
