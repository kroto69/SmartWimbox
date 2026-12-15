package id.smartwimbox

import id.smartwimbox.data.router.IfaceRate
import id.smartwimbox.data.router.IfaceSnapshot
import id.smartwimbox.data.router.RouterCreds
import id.smartwimbox.data.router.RouterGateway
import id.smartwimbox.data.router.RouterGateway.Live
import id.smartwimbox.data.router.RouterGateway.LiveMode
import id.smartwimbox.data.router.SessionPool
import id.smartwimbox.domain.snapshot.RouterSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tik.foundation.winbox.InterfaceInfo
import tik.foundation.winbox.M2Field
import tik.foundation.winbox.M2Message
import tik.foundation.winbox.M2Value
import tik.foundation.winbox.SystemInfo
import tik.foundation.winbox.WinboxException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-023: RouterGateway (3 jalur, push, fallback MD5) dan snapshot. */
class GatewayTest {
    private fun row(id: Long, name: String) = M2Message(listOf(M2Field(0xFE0001, M2Value.U32(id)), M2Field(0x10006, M2Value.Str(name))))
    private val creds = RouterCreds("r1", "lab", "10.0.0.1", 8291, "admin", "x")

    private class FakePush(override val mode: String = "EC-SRP5") : RouterGateway.PushClient {
        val subs = CopyOnWriteArrayList<List<Int>>()
        val unsubs = CopyOnWriteArrayList<List<Int>>()
        val cbs = java.util.concurrent.ConcurrentHashMap<List<Int>, (List<M2Message>) -> Unit>()
        var closed = false
        override fun subscribe(path: List<Int>, withStats: Boolean, onUpdate: (List<M2Message>) -> Unit) { subs += path; cbs[path] = onUpdate }
        override fun unsubscribe(path: List<Int>) { unsubs += path }
        override fun close() { closed = true }
    }

    private fun gateway(scope: CoroutineScope, open: (RouterCreds) -> RouterGateway.PushClient, initial: List<M2Message>, opens: AtomicInteger = AtomicInteger()) =
        RouterGateway(scope, SessionPool(scope, { creds }), { creds }, { c -> opens.incrementAndGet(); open(c) }, { _, _, _ -> initial }, releaseDelayMs = 100)

    @Test fun pushTableReceivesInitialAndUpdates() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val push = FakePush(); val opens = AtomicInteger()
        val gw = gateway(scope, { push }, listOf(row(1, "ether1"), row(2, "ether2")), opens)
        val versions = CopyOnWriteArrayList<Long>()
        val job = scope.launch { gw.watch("r1", Live.Interface).collect { versions += it } }
        val ppp = scope.launch { gw.watch("r1", Live.PppActive).collect { } }
        withTimeout(3_000) { while (gw.rows("r1", Live.Interface) == null) delay(20) }
        assertEquals(LiveMode.Push, gw.mode("r1"))
        assertEquals(2, gw.rows("r1", Live.Interface)!!.second.size)
        // Perubahan dari router (push) → baris baru + versi naik, tanpa memanggil sesi baca.
        push.cbs[Live.Interface.path]!!(listOf(row(3, "ether3")))
        withTimeout(2_000) { while (gw.rows("r1", Live.Interface)!!.second.size < 3) delay(20) }
        delay(400)
        assertEquals(2L, versions.last(), "versi terbaru memancar (perubahan berdekatan digabung, maks 4×/dtk): $versions")
        withTimeout(3_000) { while (gw.rows("r1", Live.PppActive) == null) delay(20) }
        assertEquals(1, opens.get(), "satu koneksi push melayani banyak path")
        assertEquals(setOf(Live.Interface.path, Live.PppActive.path), push.subs.toSet())
        // Penonton terakhir pergi → berhenti berlangganan setelah jeda.
        job.cancel(); ppp.cancel()
        withTimeout(2_000) { while (push.unsubs.size < 2) delay(20) }
        assertNull(gw.rows("r1", Live.Interface))
        gw.stop("r1")
        delay(100); assertTrue(push.closed)
    }

    @Test fun md5RouterFallsBackToPolling() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val gw = gateway(scope, { throw WinboxException("subscribe hanya didukung di jalur terenkripsi (EC-SRP5)") }, emptyList())
        val job = scope.launch { gw.watch("r1", Live.Interface).collect { } }
        withTimeout(3_000) { while (gw.mode("r1") != LiveMode.Polling) delay(20) }
        assertNull(gw.rows("r1", Live.Interface), "MD5: repo membaca lewat sesi baca (polling)")
        job.cancel()
    }

    @Test fun networkFailureBacksOff() {
        assertEquals(2_000, RouterGateway.backoffMs(1)); assertEquals(4_000, RouterGateway.backoffMs(2)); assertEquals(60_000, RouterGateway.backoffMs(20))
        assertTrue(RouterGateway.isMd5Only(RuntimeException("x", WinboxException("hanya EC-SRP5"))))
        assertFalse(RouterGateway.isMd5Only(RuntimeException("connection reset")))
        // Jalur alat (terminal) memakai kunci sesi lain dari jalur baca.
        assertNotEquals("r1", SessionPool.terminalKey("r1")); assertTrue(SessionPool.isAux(SessionPool.terminalKey("r1")))
    }

    private fun iface(name: String, type: String = "ether", running: Boolean? = true, disabled: Boolean = false, rx: Long? = 0, tx: Long? = 0, bps: Long? = null) =
        IfaceRate(InterfaceInfo(M2Field(0xFE0001, M2Value.U32(1)), name, null, type, null, disabled, running, rxBytes = rx, txBytes = tx), bps, bps)

    @Test fun snapshotExplainsDownLinksWithoutCustomerData() {
        val ifs = IfaceSnapshot(1_000, listOf(
            iface("ether1", bps = 8_000_000), iface("ether4", running = false), iface("ether5", running = false, rx = 900, tx = 900),
            iface("ether9", disabled = true), iface("<pppoe-raka-sukamaju>", type = "pppoe-in", bps = 1_000_000),
        ), emptyList())
        val sys = SystemInfo(uptimeSec = 3600, freeMemKb = 512_000, cpuLoad = 91, board = "RB5009", arch = null, version = "7.16", identity = "lab")
        val s = RouterSnapshot.build("r1", 5_000, sys, ifs, "push", "ether1", 120, 300, 14.0, RouterSnapshot.Vocab(), "Push")
        assertEquals(listOf("ether4", "ether5"), s.down.map { it.name })
        assertFalse(s.down.first { it.name == "ether4" }.relevant, "port kosong tidak relevan")
        assertTrue(s.down.first { it.name == "ether5" }.relevant, "pernah ada trafik = relevan")
        assertEquals(listOf("ether9"), s.disabled)
        assertTrue(s.warnings.any { "CPU" in it })
        val ctx = s.toContext(10_000)
        assertTrue("ether5" in ctx && "relevan YA" in ctx, ctx)
        assertFalse("raka" in ctx, "sesi PPP pelanggan tidak masuk konteks: $ctx")
        assertNotNull(s.wan); assertTrue("PPP aktif 120" in ctx)
    }
}
