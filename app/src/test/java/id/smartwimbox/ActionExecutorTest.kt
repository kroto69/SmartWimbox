package id.smartwimbox

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import id.smartwimbox.data.db.AppDb
import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.RouterRepository
import id.smartwimbox.data.router.SessionPool
import id.smartwimbox.domain.actions.ActionExecutor
import id.smartwimbox.domain.actions.ActionParams
import id.smartwimbox.domain.actions.Limits
import id.smartwimbox.domain.actions.Proposal
import id.smartwimbox.domain.actions.ProposalStore
import id.smartwimbox.ui.components.ActionKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ActionExecutorTest {
    private lateinit var db: AppDb
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = ProposalStore()
    private var scheduled = 0
    private var terminalCalls = 0
    private var connectAttempts = 0
    private lateinit var exec: ActionExecutor

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        // Tidak ada kredensial: setiap upaya menyambung ke router tercatat dan gagal.
        val pool = SessionPool(scope, { connectAttempts++; null })
        val repo = RouterRepository(pool) { null }
        exec = ActionExecutor(repo, db.routers(), db.actions(), store, { _, _ -> scheduled++ }) { _, _ -> terminalCalls++; "" }
    }

    @After fun tearDown() { db.close(); scope.cancel() }

    private fun proposal(routerId: String, kind: ActionKind = ActionKind.limit, params: ActionParams = ActionParams("budi", "10.0.0.2", 30_000_000, 10_000_000, 60), createdAt: Long = System.currentTimeMillis()) =
        Proposal("p-${System.nanoTime()}", routerId, kind, "budi", params, "Batasi budi", "-", "-", "-", "-", true, createdAt = createdAt)

    @Test fun unknownProposalIsRejectedWithoutTouchingRouter() = runBlocking {
        val out = exec.execute("buatan-model-123")
        assertFalse(out.ok)
        assertTrue(out.message.contains("kedaluwarsa"))
        assertEquals(0, connectAttempts)
        assertEquals(0, db.actions().expired("r", Long.MAX_VALUE).size)
    }

    @Test fun readOnlyRouterRejectsWrites() = runBlocking {
        db.routers().upsert(RouterEntity("r", "Core-1", "10.0.0.1", 8291, "admin", readOnly = true))
        val p = store.put(proposal("r"))
        val out = exec.execute(p.id)
        assertFalse(out.ok)
        assertTrue(out.message.contains("hanya baca"))
        assertEquals(0, connectAttempts)
    }

    @Test fun invalidBandwidthAndDurationRejected() = runBlocking {
        db.routers().upsert(RouterEntity("r", "Core-1", "10.0.0.1", 8291, "admin"))
        val low = exec.execute(store.put(proposal("r")).id, ActionExecutor.Override(downBps = 1_000))
        assertFalse(low.ok); assertTrue(low.message.contains("64 kbps"))
        val long = exec.execute(store.put(proposal("r")).id, ActionExecutor.Override(durationMin = 5000))
        assertFalse(long.ok); assertTrue(long.message.contains("1440"))
        assertEquals(0, connectAttempts)
    }

    @Test fun proposalIsSingleUse() = runBlocking {
        db.routers().upsert(RouterEntity("r", "Core-1", "10.0.0.1", 8291, "admin", readOnly = true))
        val p = store.put(proposal("r"))
        exec.execute(p.id)
        assertNull(store.get(p.id))
    }

    @Test fun proposalsExpireAfterTenMinutes() {
        val old = store.put(proposal("r", createdAt = System.currentTimeMillis() - Limits.PROPOSAL_TTL_MS - 1))
        assertNull(store.get(old.id))
    }

    @Test fun unreachableRouterIsAuditedAsError() = runBlocking {
        db.routers().upsert(RouterEntity("r", "Core-1", "10.0.0.1", 8291, "admin"))
        val out = exec.execute(store.put(proposal("r", ActionKind.remove_limit, ActionParams("budi"))).id)
        assertFalse(out.ok)
        assertTrue(connectAttempts > 0)
        assertEquals(0, scheduled)
        val a = db.actions().get(out.actionId)!!
        assertEquals("err", a.status)
        assertTrue(a.commandPreview.startsWith("/queue simple remove"))
    }
}
