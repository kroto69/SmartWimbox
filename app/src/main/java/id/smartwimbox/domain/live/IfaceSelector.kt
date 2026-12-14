package id.smartwimbox.domain.live

/**
 * Pemilih interface "Trafik terbesar" dengan histeresis (Prompt B §4): ganti hanya bila interface lain
 * melewati yang terpilih lebih dari [margin] selama [confirm] pembacaan berturut-turut, dan paling cepat
 * tiap [minSwitchMs]. Pilihan manual dikunci sampai dilepas. Pure, diuji tanpa router.
 */
class IfaceSelector(
    private val minSwitchMs: Long = 10_000,
    private val margin: Double = 0.20,
    private val confirm: Int = 2,
) {
    var current: String? = null; private set
    var locked: String? = null; private set
    private var lastSwitchAt = Long.MIN_VALUE / 2
    private var challenger: String? = null
    private var streak = 0

    fun lock(name: String?) {
        locked = name
        if (name != null) { current = name; streak = 0; challenger = null }
    }

    /** @param totals throughput rx+tx per interface pada pembacaan ini. */
    fun update(now: Long, totals: Map<String, Double>): String? {
        locked?.let { l -> if (l in totals) { current = l; return l } }
        if (totals.isEmpty()) return current
        val best = totals.maxByOrNull { it.value }!!
        val cur = current
        if (cur == null || cur !in totals) {
            current = best.key; lastSwitchAt = now; streak = 0; challenger = null
            return current
        }
        if (best.key == cur) { streak = 0; challenger = null; return cur }
        val curVal = totals[cur] ?: 0.0
        if (best.value > curVal * (1 + margin)) {
            if (challenger == best.key) streak++ else { challenger = best.key; streak = 1 }
        } else { streak = 0; challenger = null }
        if (streak >= confirm && now - lastSwitchAt >= minSwitchMs) {
            current = best.key; lastSwitchAt = now; streak = 0; challenger = null
        }
        return current
    }
}

/**
 * Urutan chip interface: dihitung ulang paling cepat tiap [everyMs] supaya chip tidak berpindah tempat
 * setiap pembacaan.
 */
class StableOrder(private val everyMs: Long = 10_000) {
    private var order: List<String> = emptyList()
    private var at = Long.MIN_VALUE / 2

    fun order(now: Long, totals: Map<String, Double>): List<String> {
        val known = order.filter { it in totals }
        if (now - at >= everyMs || known.size != totals.size) {
            order = totals.entries.sortedByDescending { it.value }.map { it.key }
            at = now
        }
        return order
    }
}
