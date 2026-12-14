package id.smartwimbox

import id.smartwimbox.data.router.RouterCreds
import id.smartwimbox.data.router.RouterPerf
import id.smartwimbox.data.router.SessionPool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pemakaian ulang sesi (docs/PERF-ROUTER.md). Login disimulasikan (tanpa router): yang diukur adalah
 * berapa kali SessionPool login ulang dan urutan antrean, bukan kecepatan router.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SessionReuseTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val logins = AtomicInteger(0)
    private val creds = RouterCreds("r1", "uji", "127.0.0.1", 9, "u", "p")
    private fun pool() = SessionPool(scope, { creds }, open = { _, _, step -> if (step == SessionPool.Phase2.Login) logins.incrementAndGet() })

    @After fun tearDown() = scope.cancel()

    @Test fun cancelledReadKeepsWarmSession() = runBlocking {
        RouterPerf.reset()
        val p = pool()
        p.use("r1") { }                                   // login #1
        // 5 pembaca dibatalkan di tengah jalan (mis. pindah tab saat Query berjalan)
        repeat(5) {
            val j = launch(Dispatchers.Default) { p.use("r1") { Thread.sleep(300) } }
            delay(100); j.cancelAndJoin()
        }
        p.use("r1") { }
        assertEquals(1, logins.get(), "pembatalan pembaca tidak boleh memaksa login ulang")
        assertEquals(0, RouterPerf.reconnectsLast10Min())
    }

    @Test fun lightReadsJumpAheadOfQueuedHeavyReads() = runBlocking {
        val p = pool()
        p.use("r1") { }
        val order = Collections.synchronizedList(mutableListOf<String>())
        val a = launch(Dispatchers.Default) { p.use("r1", heavy = true) { Thread.sleep(300); order += "heavy1" } }
        delay(50)
        val b = launch(Dispatchers.Default) { p.use("r1", heavy = true) { Thread.sleep(300); order += "heavy2" } }
        delay(50)
        val c = launch(Dispatchers.Default) { p.use("r1") { order += "light" } }
        a.join(); b.join(); c.join()
        assertEquals(listOf("heavy1", "light", "heavy2"), order.toList(), "ringan menunggu paling banyak satu operasi berat")
    }

    @Test fun abandonedWaiterDoesNotRun() = runBlocking {
        val p = pool()
        p.use("r1") { }
        val ran = AtomicInteger(0)
        val a = launch(Dispatchers.Default) { p.use("r1") { Thread.sleep(300) } }
        delay(50)
        val b = launch(Dispatchers.Default) { p.use("r1") { ran.incrementAndGet() } }
        delay(50); b.cancelAndJoin(); a.join()
        delay(100)
        assertEquals(0, ran.get(), "antrean yang ditinggal pemanggil tidak dijalankan")
    }

    @Test fun terminalSessionDoesNotBlockReads() = runBlocking {
        val p = pool()
        p.use("r1") { }
        val term = launch(Dispatchers.Default) { p.use(SessionPool.terminalKey("r1"), heavy = true) { Thread.sleep(800) } }
        delay(100)
        val t0 = System.nanoTime()
        p.use("r1") { }
        val waitedMs = (System.nanoTime() - t0) / 1e6
        term.join()
        assertTrue(waitedMs < 300, "bacaan tidak menunggu ping di sesi terminal (menunggu $waitedMs ms)")
        assertEquals(setOf("r1"), p.states.value.keys, "sesi terminal tidak tampil di status UI")
        assertEquals(2, logins.get(), "satu login untuk sesi bacaan, satu untuk sesi terminal")
    }
}
