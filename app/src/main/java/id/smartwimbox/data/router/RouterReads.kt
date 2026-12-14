package id.smartwimbox.data.router

import tik.foundation.winbox.M2Message
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WinboxSession
import tik.foundation.winbox.getAllRows
import tik.foundation.winbox.getSingleton
import tik.foundation.winbox.parseInterfaceRow
import tik.foundation.winbox.parseLogRow
import tik.foundation.winbox.parsePppActiveRow
import tik.foundation.winbox.parseSystemInfo
import tik.foundation.winbox.SystemInfo

/**
 * Reader yang dipisah read vs parse, dipakai app (RouterRepository) DAN harness PC (RouterHarnessTest),
 * supaya keduanya mengukur kode Wimb0x yang sama persis.
 */
object RouterReads {
    private val LOG = listOf(3, 4)
    private val RESOURCE = listOf(24, 2)
    private val IDENTITY = listOf(24, 1)

    /** Byte M2 diperkirakan dengan meng-encode ulang baris (Wimb0x tidak punya penghitung byte, LIB-REQUESTS). */
    private fun bytes(rows: List<M2Message>): Long = rows.sumOf { runCatching { it.encode().size.toLong() }.getOrDefault(0L) }

    fun <R : Any> rows(s: WinboxSession, name: String, path: List<Int>, withStats: Boolean = false, parse: (M2Message) -> R?): List<R> {
        val t0 = RouterPerf.now()
        val raw = s.getAllRows(path, withStats)
        val readMs = RouterPerf.msSince(t0)
        val t1 = RouterPerf.now()
        val parsed = raw.mapNotNull(parse)
        val parseMs = RouterPerf.msSince(t1)
        RouterPerf.record("read:$name", readMs, raw.size, if (RouterPerf.enabled) bytes(raw) else null)
        RouterPerf.record("parse:$name", parseMs, raw.size)
        return parsed
    }

    /** Permintaan paling ringan: satu singleton identity (1 round-trip). */
    fun identity(s: WinboxSession): String? {
        val t0 = RouterPerf.now()
        val m = s.getSingleton(IDENTITY)
        RouterPerf.record("light:identity", RouterPerf.msSince(t0), 1, m?.let { bytes(listOf(it)) })
        return m?.str(0xc)
    }

    fun systemInfo(s: WinboxSession): SystemInfo {
        val t0 = RouterPerf.now()
        val res = s.getSingleton(RESOURCE)
        val ident = s.getSingleton(IDENTITY)
        val readMs = RouterPerf.msSince(t0)
        val t1 = RouterPerf.now()
        val info = parseSystemInfo(res, ident)
        RouterPerf.record("read:system_resource", readMs, 2, bytes(listOfNotNull(res, ident)))
        RouterPerf.record("parse:system_resource", RouterPerf.msSince(t1), 2)
        return info
    }

    fun interfaceRows(s: WinboxSession): List<M2Message> {
        val t0 = RouterPerf.now()
        val raw = s.getAllRows(WinboxPaths.INTERFACE, withStats = true)
        RouterPerf.record("read:interface", RouterPerf.msSince(t0), raw.size, bytes(raw))
        return raw
    }

    fun pppActive(s: WinboxSession) = rows(s, "ppp_active", WinboxPaths.PPP_ACTIVE) { parsePppActiveRow(it) }
    fun logs(s: WinboxSession) = rows(s, "log", LOG) { parseLogRow(it) }
    fun interfaces(s: WinboxSession) = rows(s, "interface_parsed", WinboxPaths.INTERFACE, withStats = true) { parseInterfaceRow(it) }
}
