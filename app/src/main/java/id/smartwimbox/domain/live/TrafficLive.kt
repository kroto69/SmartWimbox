package id.smartwimbox.domain.live

import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.IfaceChip
import id.smartwimbox.ui.components.TrafficLiveInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * Trafik live per router (Prompt B §4). Diberi makan satu pembacaan tabel interface (counter byte semua
 * interface sekaligus) oleh tool `traffic_live`; throughput dihitung di sini dari selisih counter antar-
 * pembacaan, bukan dari angka rate mentah router. Menyimpan 60 detik terakhir per interface, jadi saat
 * interface terpilih berganti grafiknya langsung berisi.
 */
class TrafficLive(private val windowMs: Long = 60_000) {
    /** Satu interface pada satu pembacaan: counter byte (null bila tidak ada) dan rate cadangan. */
    data class Reading(val name: String, val type: String?, val running: Boolean?, val rxBytes: Long?, val txBytes: Long?, val rxRateBps: Long?, val txRateBps: Long?)

    private data class Sample(val at: Long, val rx: Double, val tx: Double)

    private class State {
        val rings = HashMap<String, ArrayDeque<Sample>>()
        val lastBytes = HashMap<String, Triple<Long, Long, Long>>()
        val kinds = HashMap<String, String>()
        val selector = IfaceSelector()
        val order = StableOrder()
        var lastFeedAt = 0L
    }

    private val states = ConcurrentHashMap<String, State>()
    private fun st(routerId: String) = states.getOrPut(routerId) { State() }

    fun lock(routerId: String, name: String?) = synchronized(st(routerId)) { st(routerId).selector.lock(name) }
    fun locked(routerId: String): String? = st(routerId).selector.locked
    fun clear(routerId: String) { states.remove(routerId) }

    /** Masukkan satu pembacaan. Pembacaan dengan waktu sama (snapshot cache) diabaikan. */
    fun feed(routerId: String, at: Long, readings: List<Reading>) {
        val s = st(routerId)
        synchronized(s) {
            if (at <= s.lastFeedAt) return
            s.lastFeedAt = at
            for (r in readings) {
                s.kinds[r.name] = kindOf(r.type)
                val prev = s.lastBytes[r.name]
                var rx: Double? = null
                var tx: Double? = null
                if (r.rxBytes != null && r.txBytes != null) {
                    if (prev != null) {
                        val dt = (at - prev.first) / 1000.0
                        val drx = r.rxBytes - prev.second
                        val dtx = r.txBytes - prev.third
                        // Counter direset (reboot, interface dibuat ulang) → titik dilewati, bukan nilai negatif.
                        if (dt in 0.5..120.0 && drx >= 0 && dtx >= 0) { rx = drx * 8 / dt; tx = dtx * 8 / dt }
                    }
                    s.lastBytes[r.name] = Triple(at, r.rxBytes, r.txBytes)
                } else if (r.rxRateBps != null || r.txRateBps != null) {
                    // Tipe tanpa counter byte: pakai rate dari router sebagai cadangan.
                    rx = (r.rxRateBps ?: 0).toDouble(); tx = (r.txRateBps ?: 0).toDouble()
                }
                if (rx != null && tx != null) {
                    val ring = s.rings.getOrPut(r.name) { ArrayDeque() }
                    ring.addLast(Sample(at, rx, tx))
                    while (ring.isNotEmpty() && at - ring.first().at > windowMs) ring.removeFirst()
                }
            }
            val present = readings.map { it.name }.toSet()
            s.rings.keys.retainAll(present)
            s.lastBytes.keys.retainAll(present)
        }
    }

    /** Snapshot untuk kartu. [now] dipakai untuk sumbu waktu (detik sebelum sekarang). */
    fun info(routerId: String, now: Long, source: String): TrafficLiveInfo {
        val s = st(routerId)
        synchronized(s) {
            val latest = s.rings.mapNotNull { (n, ring) -> ring.lastOrNull()?.let { n to it } }.toMap()
            if (latest.isEmpty()) return TrafficLiveInfo(source = source)
            val totals = latest.mapValues { it.value.rx + it.value.tx }
            val chosen = s.selector.update(now, totals) ?: return TrafficLiveInfo(source = source)
            val ring = s.rings[chosen].orEmpty()
            val last = ring.lastOrNull()
            val order = s.order.order(now, totals)
            fun chip(n: String): IfaceChip {
                val l = latest[n]
                return IfaceChip(n, s.kinds[n].orEmpty(), l?.let { Fmt.bps(it.rx.toLong()) } ?: "", l?.let { Fmt.bps(it.tx.toLong()) } ?: "", totals[n] ?: 0.0)
            }
            return TrafficLiveInfo(
                name = chosen,
                kind = s.kinds[chosen].orEmpty(),
                locked = s.selector.locked != null,
                rxText = last?.let { Fmt.bps(it.rx.toLong()) } ?: "",
                txText = last?.let { Fmt.bps(it.tx.toLong()) } ?: "",
                rxPeakText = ring.maxOfOrNull { it.rx }?.let { Fmt.bps(it.toLong()) } ?: "",
                txPeakText = ring.maxOfOrNull { it.tx }?.let { Fmt.bps(it.toLong()) } ?: "",
                t = ring.map { ((now - it.at) / 1000.0).coerceIn(0.0, windowMs / 1000.0) },
                rx = ring.map { it.rx },
                tx = ring.map { it.tx },
                top = order.take(4).map(::chip),
                all = order.map(::chip),
                source = source,
            )
        }
    }

    companion object {
        private val KNOWN = setOf(
            "ether", "vlan", "bridge", "pppoe-out", "pppoe-in", "l2tp-out", "l2tp-in", "sstp-out", "ovpn-out", "ovpn-in",
            "wg", "wireguard", "lte", "wlan", "wifi", "bond", "bonding", "veth", "eoip", "gre", "ipip", "vrrp", "vxlan", "6to4", "pptp-out",
        )

        /** Jenis interface yang dikenal; nilai mentah ("enum-1") atau tak dikenal → kosong (disembunyikan). */
        fun kindOf(type: String?): String {
            val t = type?.trim()?.lowercase() ?: return ""
            if (t.startsWith("enum")) return ""
            return if (t in KNOWN) t else ""
        }
    }
}
