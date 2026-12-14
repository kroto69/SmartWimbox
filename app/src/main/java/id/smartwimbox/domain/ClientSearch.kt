package id.smartwimbox.domain

import id.smartwimbox.ui.components.ClientMatch
import id.smartwimbox.ui.components.ClientState

/**
 * Pencarian akun PPP di cache lokal (Prompt D). Pure, tanpa jaringan; < 50 ms untuk ribuan akun.
 * - Tidak peka huruf besar/kecil, SUBSTRING di mana saja ("budi" cocok "nibudi" dan "budiono").
 * - Nama dan komentar dicocokkan. Beberapa kata = semua harus ada (AND), urutan bebas.
 * - Pemisah - _ . spasi diabaikan ("budi melati" cocok "budi-melati").
 * - Peringkat: sama persis > diawali kata > kata utuh > substring; lalu online dulu; lalu abjad.
 * - 0 cocok: toleransi salah ketik (jarak edit ≤ 1 untuk kata ≥ 4 huruf), ditandai "Mungkin maksud kamu".
 */
object ClientSearch {
    data class Entry(
        val name: String,
        val comment: String? = null,
        val profile: String = "",
        val online: Boolean = false,
        val disabled: Boolean = false,
        val address: String? = null,
    )

    data class Result(val rows: List<ClientMatch>, val total: Int, val didYouMean: Boolean, val words: List<String>)

    private val SEP = Regex("""[\s\-_.]+""")

    /** Huruf kecil, hanya huruf/angka. */
    fun norm(s: String): String = buildString { for (ch in s.lowercase()) if (ch.isLetterOrDigit()) append(ch) }

    /** Kata kueri yang sudah dinormalkan (pemisah dibuang, kata kosong dibuang). */
    fun words(query: String): List<String> = query.trim().split(Regex("""\s+""")).map(::norm).filter { it.isNotEmpty() }.distinct()

    private class Hay(val text: String) {
        val n = StringBuilder()
        val map = ArrayList<Int>()   // indeks karakter ternormalisasi → indeks di teks asli
        init { text.forEachIndexed { i, ch -> if (ch.isLetterOrDigit()) { n.append(ch.lowercaseChar()); map += i } } }
        val norm = n.toString()
        val tokens = text.split(SEP).map { norm(it) }.filter { it.isNotEmpty() }
        /** Rentang asli [awal, akhir) untuk kecocokan pertama kata [w]. */
        fun range(w: String): Pair<Int, Int>? {
            val i = norm.indexOf(w); if (i < 0) return null
            return map[i] to map[i + w.length - 1] + 1
        }
    }

    private fun rank(h: Hay, ws: List<String>, joined: String): Int = when {
        h.norm == joined -> 0
        h.norm.startsWith(ws.first()) || h.tokens.firstOrNull()?.startsWith(ws.first()) == true -> 1
        ws.all { w -> h.tokens.any { it == w } } -> 2
        else -> 3
    }

    fun search(query: String, entries: List<Entry>, onlineOnly: Boolean = false, limit: Int = 8, prefix: Boolean = false): Result {
        val ws = words(query)
        if (ws.isEmpty()) return Result(emptyList(), 0, false, ws)
        val joined = ws.joinToString("")
        val pool = if (onlineOnly) entries.filter { it.online } else entries
        data class Hit(val e: Entry, val rank: Int, val inComment: Boolean, val hay: Hay)
        val hits = ArrayList<Hit>()
        for (e in pool) {
            val hn = Hay(e.name)
            if (prefix) {
                // "Diawali 'budi'": nama (atau komentar) dimulai kata pertama, kata lain tetap harus ada.
                val hc = e.comment?.let { Hay(it) }
                fun ok(h: Hay) = h.norm.startsWith(ws.first()) && ws.all { h.norm.contains(it) }
                if (ok(hn)) hits += Hit(e, rank(hn, ws, joined), false, hn) else if (hc != null && ok(hc)) hits += Hit(e, 4 + rank(hc, ws, joined), true, hc)
                continue
            }
            if (ws.all { hn.norm.contains(it) }) { hits += Hit(e, rank(hn, ws, joined), false, hn); continue }
            val c = e.comment?.takeIf { it.isNotBlank() } ?: continue
            val hc = Hay(c)
            // Semua kata di komentar, atau gabungan nama+komentar (mis. "budi rembang": nama budi, komentar Rembang).
            if (ws.all { hc.norm.contains(it) || hn.norm.contains(it) }) hits += Hit(e, 4 + rank(hc, ws, joined), true, hc)
        }
        var didYouMean = false
        if (hits.isEmpty() && !prefix && ws.all { it.length >= 4 }) {
            for (e in pool) {
                val hn = Hay(e.name)
                if (ws.all { w -> near(w, hn) }) hits += Hit(e, 8, false, hn)
            }
            didYouMean = hits.isNotEmpty()
        }
        val sorted = hits.sortedWith(
            compareBy<Hit> { it.rank }.thenBy { if (it.e.online) 0 else 1 }.thenBy { it.e.name.lowercase() },
        )
        val rows = sorted.take(limit.coerceIn(1, 50)).map { h ->
            val hl = if (didYouMean) emptyList() else ws.mapNotNull { h.hay.range(it) }.flatMap { listOf(it.first, it.second) }
            ClientMatch(
                name = h.e.name,
                address = h.e.address.orEmpty(),
                state = when { h.e.disabled -> ClientState.disabled; h.e.online -> ClientState.online; else -> ClientState.offline },
                profile = h.e.profile,
                matchedIn = if (h.inComment) "komentar" else "nama",
                text = h.hay.text,
                hl = hl,
            )
        }
        return Result(rows, hits.size, didYouMean, ws)
    }

    /** Kata [w] berjarak edit ≤ 1 dari salah satu token nama atau potongan nama sepanjang w-1..w+1. */
    private fun near(w: String, h: Hay): Boolean {
        if (h.tokens.any { NameResolver.levenshtein(w, it) <= 1 }) return true
        val n = h.norm
        for (len in (w.length - 1)..(w.length + 1)) {
            if (len <= 0 || len > n.length) continue
            for (i in 0..(n.length - len)) if (NameResolver.levenshtein(w, n.substring(i, i + len)) <= 1) return true
        }
        return false
    }
}

/**
 * Agent (ADR-019): kandidat client berskor untuk tool `search_clients`. Toleran: abaikan huruf besar dan pemisah,
 * substring, cocokkan komentar, fuzzy (jarak edit ≤ 2, ≤ 1 untuk kata ≤ 4 huruf) + kemiripan trigram.
 * Agent yang memutuskan: 1 kandidat kuat → pakai; beberapa → ClientPicker; 0 → tawarkan nama mirip.
 */
object FuzzyClients {
    data class Candidate(
        val name: String,
        val score: Double,
        val matchedIn: String,
        val online: Boolean,
        val profile: String,
        /** "lokal" (ada secret di router) | "radius" (sesi tanpa secret lokal). */
        val source: String,
        val address: String?,
        val disabled: Boolean,
    )

    data class Result(val candidates: List<Candidate>, val strong: Candidate?)

    const val STRONG = 0.85
    const val MIN = 0.45
    const val SINGLE_OK = 0.6

    fun trigrams(s: String): Set<String> {
        val t = "  $s "
        return (0..t.length - 3).map { t.substring(it, it + 3) }.toSet()
    }

    fun trigramSim(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val x = trigrams(a); val y = trigrams(b)
        return x.intersect(y).size.toDouble() / x.union(y).size
    }

    /** Kemiripan satu kata dengan nama (token atau potongan), 0..1. */
    private fun wordSim(w: String, norm: String, tokens: List<String>): Double {
        if (norm.contains(w)) return 1.0
        val maxD = if (w.length <= 4) 1 else 2
        var best = 0.0
        val pieces = tokens + (maxOf(1, w.length - 2)..(w.length + 2)).flatMap { len -> if (len > norm.length) emptyList() else (0..norm.length - len).map { norm.substring(it, it + len) } }
        for (p in pieces) {
            val d = NameResolver.levenshtein(w, p)
            if (d <= maxD) best = maxOf(best, 1.0 - d.toDouble() / maxOf(w.length, p.length))
        }
        return best
    }

    fun score(query: String, name: String, comment: String?): Pair<Double, String> {
        val ws = ClientSearch.words(query)
        if (ws.isEmpty()) return 0.0 to "nama"
        val q = ws.joinToString("")
        val n = ClientSearch.norm(name)
        val tokens = name.split(Regex("""[\s\-_.]+""")).map(ClientSearch::norm).filter { it.isNotEmpty() }
        if (n == q) return 1.0 to "nama"
        if (n.startsWith(q)) return 0.93 to "nama"
        if (ws.all { n.contains(it) }) return (if (ws.all { w -> tokens.contains(w) }) 0.9 else 0.86) to "nama"
        val c = comment?.let(ClientSearch::norm).orEmpty()
        if (c.isNotEmpty() && ws.all { c.contains(it) || n.contains(it) }) return 0.78 to "komentar"
        val sims = ws.map { wordSim(it, n, tokens) }
        if (sims.any { it == 0.0 }) {
            // Satu kata tidak mirip sama sekali: hanya trigram keseluruhan (mis. urutan terbalik/typo berat).
            val tri = trigramSim(q, n)
            return (if (tri >= 0.5) tri * 0.8 else 0.0) to "mirip"
        }
        // Kemiripan kata dominan ("rka" ≈ "raka" pada raka-sukamaju); trigram keseluruhan hanya penyeimbang.
        val s = 0.8 * sims.average() + 0.2 * trigramSim(q, n)
        return s.coerceAtMost(0.84) to "mirip"
    }

    fun search(query: String, entries: List<ClientSearch.Entry>, localNames: Set<String>, limit: Int = 8): Result {
        val scored = entries.mapNotNull { e ->
            val (s, where) = score(query, e.name, e.comment)
            if (s < MIN) null else Candidate(e.name, Math.round(s * 100) / 100.0, where, e.online, e.profile,
                if (e.name in localNames) "lokal" else "radius", e.address, e.disabled)
        }.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { if (it.online) 0 else 1 }.thenBy { it.name.lowercase() })
        val top = scored.firstOrNull()
        val second = scored.getOrNull(1)
        val strong = top?.takeIf {
            (it.score >= STRONG && (second == null || second.score < STRONG || it.score - second.score >= 0.07)) ||
                // Satu-satunya kandidat yang cukup mirip (salah ketik): pakai langsung, tanpa ClientPicker.
                (second == null && it.score >= SINGLE_OK)
        }
        return Result(scored.take(limit.coerceIn(1, 20)), strong)
    }
}
