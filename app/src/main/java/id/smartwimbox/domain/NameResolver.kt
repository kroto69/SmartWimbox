package id.smartwimbox.domain

/**
 * Nama client toleran salah ketik (PRD §24.2.4): persis → awalan → mengandung → Levenshtein ≤ 2.
 * Dipakai semua tool yang menerima `name`.
 */
object NameResolver {
    sealed interface Result {
        data class Found(val name: String, val from: String, val exact: Boolean) : Result
        data class Ambiguous(val candidates: List<String>) : Result
        data class NotFound(val suggestions: List<String>) : Result
    }

    fun resolve(input: String, names: Collection<String>): Result {
        val q = input.trim()
        if (q.isEmpty()) return Result.NotFound(emptyList())
        names.firstOrNull { it == q }?.let { return Result.Found(it, q, true) }
        val ql = q.lowercase()
        names.firstOrNull { it.lowercase() == ql }?.let { return Result.Found(it, q, true) }
        val prefix = names.filter { it.lowercase().startsWith(ql) }
        pick(prefix, q)?.let { return it }
        val contains = names.filter { it.lowercase().contains(ql) }
        pick(contains, q)?.let { return it }
        val near = names.map { it to levenshtein(ql, it.lowercase()) }.filter { it.second <= 2 }.sortedBy { it.second }
        if (near.isNotEmpty()) {
            val best = near.first().second
            val bests = near.filter { it.second == best }.map { it.first }
            return if (bests.size == 1) Result.Found(bests[0], q, false) else Result.Ambiguous(bests.take(5))
        }
        return Result.NotFound(suggest(ql, names))
    }

    private fun pick(list: List<String>, q: String): Result? = when {
        list.size == 1 -> Result.Found(list[0], q, false)
        list.size > 1 -> Result.Ambiguous(list.sortedBy { it.length }.take(5))
        else -> null
    }

    /** 3 nama terdekat (PRD §7.3). */
    fun suggest(q: String, names: Collection<String>, n: Int = 3): List<String> =
        names.sortedBy { levenshtein(q.lowercase(), it.lowercase()) }.take(n)

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }
}
