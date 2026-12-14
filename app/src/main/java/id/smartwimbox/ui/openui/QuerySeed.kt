package id.smartwimbox.ui.openui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Cache-first untuk layar OpenUI (docs/PERF.md, tab_return).
 *
 * OpenUI menampilkan nilai DEFAULT sebuah `Query(tool, args, default, detik)` sampai tool pertama kali
 * membalas, jadi layar yang baru dibuat selalu mulai dari skeleton. [seed] mengganti default itu dengan
 * hasil tool TERAKHIR yang tersimpan untuk tool + argumen yang sama, sehingga frame pertama sudah berisi
 * angka (dengan jam data di kolom source), lalu Query tetap mengambil data segar seperti biasa.
 *
 * Aman: hanya Query yang tool dan argumennya literal yang diganti. Ekspresi/referensi dibiarkan.
 */
object QuerySeed {
    private val json = Json { ignoreUnknownKeys = true }

    /** Kunci cache: nama tool + argumen JSON kanonik (kunci diurutkan, angka bulat tanpa ".0"). */
    fun key(tool: String, argsJson: String): String? = runCatching { tool + "|" + canonical(json.parseToJsonElement(argsJson)) }.getOrNull()

    fun canonical(e: JsonElement): String = when (e) {
        is JsonNull -> "null"
        is JsonObject -> e.entries.sortedBy { it.key }.joinToString(",", "{", "}") { (k, v) -> JsonPrimitive(k).toString() + ":" + canonical(v) }
        is JsonArray -> e.joinToString(",", "[", "]") { canonical(it) }
        is JsonPrimitive -> when {
            e.isString -> e.toString()
            e.booleanOrNull != null -> e.content
            else -> e.doubleOrNull?.let { d -> if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString() } ?: e.content
        }
    }

    /** Satu pemanggilan Query di source: posisi argumen default dan kuncinya. */
    data class Site(val key: String, val defaultStart: Int, val defaultEnd: Int)

    /** Cari semua `x = Query("tool", {literal}, default, ...)` di [source]. */
    fun sites(source: String): List<Site> {
        val out = ArrayList<Site>()
        var i = 0
        while (true) {
            val at = source.indexOf("Query(", i)
            if (at < 0) break
            i = at + 6
            // Harus berdiri sendiri (bukan bagian identifier lain).
            if (at > 0 && (source[at - 1].isLetterOrDigit() || source[at - 1] == '_' || source[at - 1] == '.')) continue
            val args = splitArgs(source, at + 6) ?: continue
            if (args.size < 3) continue
            val tool = stringLiteral(source.substring(args[0].first, args[0].second).trim()) ?: continue
            val argJson = literalToJson(source.substring(args[1].first, args[1].second)) ?: continue
            val k = key(tool, argJson) ?: continue
            out += Site(k, args[2].first, args[2].second)
        }
        return out
    }

    /**
     * Ganti default Query dengan hasil cache. [lookup] mengembalikan JSON hasil tool atau null.
     * Mengembalikan source asli bila tidak ada yang bisa diisi.
     */
    fun seed(source: String, lookup: (String) -> String?): String {
        val s = sites(source)
        if (s.isEmpty()) return source
        val sb = StringBuilder(source)
        // Dari belakang supaya indeks tetap benar.
        for (site in s.sortedByDescending { it.defaultStart }) {
            val v = lookup(site.key) ?: continue
            sb.replace(site.defaultStart, site.defaultEnd, " $v")
        }
        return sb.toString()
    }

    /** Rentang argumen tingkat atas sebuah pemanggilan yang dimulai tepat setelah '('. Null bila tak seimbang. */
    fun splitArgs(s: String, start: Int): List<Pair<Int, Int>>? {
        val out = ArrayList<Pair<Int, Int>>()
        var depth = 0
        var argStart = start
        var i = start
        while (i < s.length) {
            when (val c = s[i]) {
                '"', '\'' -> { i = skipString(s, i, c) ?: return null; continue }
                '(', '[', '{' -> depth++
                ')', ']', '}' -> {
                    if (depth == 0) {
                        if (c != ')') return null
                        if (s.substring(argStart, i).isNotBlank()) out += argStart to i
                        return out
                    }
                    depth--
                }
                ',' -> if (depth == 0) { out += argStart to i; argStart = i + 1 }
                '\n' -> if (depth == 0) return null
            }
            i++
        }
        return null
    }

    /** Indeks setelah string yang dimulai di [i] dengan kutip [q]. */
    private fun skipString(s: String, i: Int, q: Char): Int? {
        var j = i + 1
        while (j < s.length) {
            when (s[j]) {
                '\\' -> j += 2
                q -> return j + 1
                '\n' -> return null
                else -> j++
            }
        }
        return null
    }

    private fun stringLiteral(t: String): String? {
        if (t.length < 2 || t.first() != '"' || t.last() != '"') return null
        return runCatching { (json.parseToJsonElement(t) as JsonPrimitive).content }.getOrNull()
    }

    /**
     * Literal OpenUI Lang (objek/array/string/angka/boolean/null dengan kunci tanpa kutip) -> JSON.
     * Null bila berisi referensi, ekspresi, atau string berkutip tunggal.
     */
    fun literalToJson(src: String): String? {
        val sb = StringBuilder()
        var i = 0
        val s = src.trim()
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> { val e = skipString(s, i, '"') ?: return null; sb.append(s, i, e); i = e; continue }
                c.isWhitespace() -> {}
                c in "{}[],:" -> sb.append(c)
                c == '-' || c.isDigit() -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isDigit() || s[j] in ".eE+-")) j++
                    sb.append(s, i, j); i = j; continue
                }
                c.isLetter() || c == '_' -> {
                    var j = i + 1
                    while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                    val word = s.substring(i, j)
                    var k = j
                    while (k < s.length && s[k].isWhitespace()) k++
                    when {
                        k < s.length && s[k] == ':' -> sb.append('"').append(word).append('"')
                        word == "true" || word == "false" || word == "null" -> sb.append(word)
                        else -> return null // referensi atau ekspresi
                    }
                    i = j; continue
                }
                else -> return null
            }
            i++
        }
        val out = sb.toString()
        return if (runCatching { json.parseToJsonElement(out) }.isSuccess) out else null
    }
}
