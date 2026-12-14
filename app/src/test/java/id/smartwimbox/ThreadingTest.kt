package id.smartwimbox

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.openui.compose.OpenUIToolProvider
import com.openui.lang.OpenUIValue
import id.smartwimbox.data.router.RouterCreds
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.data.router.RouterProbe
import id.smartwimbox.data.router.SessionPool
import id.smartwimbox.data.secure.CredentialStore
import id.smartwimbox.util.IoToolProvider
import id.smartwimbox.util.MainThreadGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Bukti perbaikan "app beku saat menambah/menguji/menyimpan router" (docs/DECISIONS.md, D-HANG):
 * - panggilan Wimb0x selalu selesai dalam batas waktu, juga saat router menerima TCP tapi diam;
 * - uji koneksi bisa dibatalkan dan socket setengah jadi ditutup;
 * - SessionPool.close tidak menunggu Mutex yang sedang dipegang sambungan macet;
 * - handler tool OpenUI tidak pernah berjalan di main thread;
 * - Keystore/Room tidak diakses dari main thread.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ThreadingTest {
    /** Server TCP yang menerima sambungan tapi tidak pernah membalas: kasus router "setengah hidup". */
    private lateinit var silent: ServerSocket
    private val accepted = Collections.synchronizedList(mutableListOf<Socket>())

    @Before fun setUp() {
        MainThreadGuard.strict = true
        silent = ServerSocket(0)
        thread(isDaemon = true) { runCatching { while (true) accepted += silent.accept() } }
    }

    @After fun tearDown() {
        MainThreadGuard.strict = false
        runCatching { silent.close() }
        accepted.forEach { runCatching { it.close() } }
    }

    private val port get() = silent.localPort

    @Test fun loginToSilentRouterTimesOutInsteadOfHanging() = runBlocking<Unit> {
        val probe = RouterProbe("127.0.0.1", port, tcpMs = 2_000, loginMs = 1_500, readMs = 1_000)
        probe.tcp()
        val t0 = System.currentTimeMillis()
        val e = assertFailsWith<RouterError> { probe.login("admin", "x") }
        val took = System.currentTimeMillis() - t0
        assertEquals(RouterError.Kind.Timeout, e.kind)
        assertEquals(RouterError.Phase.Login, e.phase)
        // Tanpa watchdog, EC-SRP5 menunggu 3 dtk lalu menyambung ulang untuk MD5 dan menunggu lagi.
        assertTrue(took < 2_900, "login harus berhenti di batas 1,5 dtk, nyatanya $took ms")
        assertTrue(e.userText.contains("coba lagi", ignoreCase = true))
        probe.close()
    }

    @Test fun cancellingTestClosesHalfOpenSessionPromptly() = runBlocking<Unit> {
        val probe = RouterProbe("127.0.0.1", port, loginMs = 30_000)
        probe.tcp()
        val job = async(Dispatchers.Default) { probe.login("admin", "x") }
        delay(300)
        val t0 = System.currentTimeMillis()
        job.cancel()
        withTimeout(2_000) { runCatching { job.await() } }
        assertTrue(System.currentTimeMillis() - t0 < 2_000)
        // Socket di sisi server ikut tertutup (read() = -1), bukan dibiarkan menggantung.
        val server = accepted.first()
        server.soTimeout = 2_000
        val eof = runCatching { val inp = server.getInputStream(); var b: Int; do { b = inp.read() } while (b >= 0); b }
        assertTrue(eof.isSuccess, "socket uji tidak ditutup setelah dibatalkan: ${eof.exceptionOrNull()}")
    }

    @Test fun unreachableHostFailsWithinTcpBudget() = runBlocking<Unit> {
        // Alamat yang tidak dirutekan; boleh gagal cepat (no route) atau timeout, tapi tidak boleh lewat batas.
        val probe = RouterProbe("10.255.255.99", 8291, tcpMs = 1_500)
        val t0 = System.currentTimeMillis()
        val e = assertFailsWith<RouterError> { probe.tcp() }
        assertTrue(System.currentTimeMillis() - t0 < 2_500)
        assertTrue(e.kind == RouterError.Kind.Timeout || e.kind == RouterError.Kind.Unreachable)
        probe.close()
    }

    @Test fun poolCloseDoesNotWaitForStuckConnection() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SessionPool(scope, { id -> RouterCreds(id, "r", "127.0.0.1", port, "admin", "x") })
        val use = async(Dispatchers.Default) { runCatching { pool.use("r1") { } } }
        delay(500) // sedang login ke server diam, Mutex router dipegang
        val t0 = System.currentTimeMillis()
        pool.close("r1")
        assertTrue(System.currentTimeMillis() - t0 < 500, "close() tidak boleh menunggu Mutex")
        val r = withTimeout(3_000) { use.await() }
        assertTrue(r.isFailure)
        scope.cancel()
    }

    @Test fun toolHandlersNeverRunOnMainThread() = runBlocking<Unit> {
        assertTrue(Looper.getMainLooper().thread === Thread.currentThread(), "test harus berjalan di main thread")
        var ran: Thread? = null
        val inner = object : OpenUIToolProvider {
            override suspend fun call(name: String, args: OpenUIValue): OpenUIValue {
                ran = Thread.currentThread()
                return OpenUIValue.NULL
            }
        }
        IoToolProvider(inner).call("router_overview", OpenUIValue.NULL)
        assertNotSame(Looper.getMainLooper().thread, ran)
    }

    @Test fun appToolProviderIsWrappedForIo() {
        val g = AppGraph(ApplicationProvider.getApplicationContext())
        val p = g.tools.provider
        val inner = (p as? id.smartwimbox.domain.tools.CachingToolProvider)?.inner ?: p
        assertTrue(inner is IoToolProvider, "RouterTools.provider harus membungkus IoToolProvider")
        val f = IoToolProvider::class.java.getDeclaredField("inner").apply { isAccessible = true }
        assertTrue(f.get(inner) is id.smartwimbox.domain.tools.TimedToolProvider, "setiap tool harus dibatasi waktu (Bagian 0)")
    }

    @Test fun keystoreAccessOnMainThreadFails() {
        val store = CredentialStore(ApplicationProvider.getApplicationContext())
        assertFailsWith<IllegalStateException> { store.get("router.x.password") }
        assertFailsWith<IllegalStateException> { store.put("router.x.password", "secret") }
    }

    @Test fun roomIsNeverQueriedOnMainThread() {
        val main = File("src/main/java")
        val all = main.walkTopDown().filter { it.extension == "kt" }.toList()
        val allow = all.filter { "allowMainThreadQueries" in it.readText() }
        if (allow.isNotEmpty()) fail("allowMainThreadQueries dipakai di ${allow.map { it.name }}")
        // Setiap fungsi DAO harus suspend atau Flow, supaya Room sendiri menolak akses sinkron di main thread.
        val db = File(main, "id/smartwimbox/data/db/Db.kt").readText()
        val daoFun = Regex("""@(Query|Insert|Upsert|Update|Delete)\b[^\n]*?\n?\s*(suspend\s+)?fun\s+(\w+)\([^)]*\)\s*(:\s*([\w<>, ?]+))?""")
        val bad = daoFun.findAll(db).filter { m -> m.groupValues[2].isBlank() && !m.groupValues[5].trim().startsWith("Flow<") }.map { it.groupValues[3] }.toList()
        assertTrue(bad.isEmpty(), "DAO sinkron (bisa dipanggil di main thread): $bad")
    }
}
