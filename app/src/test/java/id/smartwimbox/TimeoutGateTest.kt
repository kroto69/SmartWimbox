package id.smartwimbox

import com.openui.compose.OpenUIToolProvider
import com.openui.lang.OpenUIValue
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.domain.tools.TimedToolProvider
import id.smartwimbox.domain.tools.TimedToolProvider.Outcome
import id.smartwimbox.ui.components.*
import id.smartwimbox.util.TickGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bagian 0: setiap Query berakhir sukses | kosong | galat | timeout; tick yang belum selesai dilewati. */
class TimeoutGateTest {
    private fun provider(block: suspend (String) -> OpenUIValue) = object : OpenUIToolProvider {
        override suspend fun call(name: String, args: OpenUIValue): OpenUIValue = block(name)
    }

    @Test fun hangingToolEndsAsTimeoutDataWithinBudget() = runBlocking {
        val hang = provider { delay(60_000); OpenUIValue.of("tidak pernah") }
        val p = TimedToolProvider(hang, budgetMs = { 300 })
        val t0 = System.nanoTime()
        val v = p.call("system_info", OpenUIValue.NULL)
        val ms = (System.nanoTime() - t0) / 1e6
        assertTrue(ms < 1_000, "harus berhenti dekat batas 300 ms, nyata $ms ms")
        assertEquals(Outcome.Error, TimedToolProvider.outcomeOf(v))
        assertTrue(v.toJson().contains("tidak menjawab"), v.toJson())
    }

    @Test fun routerErrorBecomesActionableText() = runBlocking {
        val fail = provider { throw RouterError(RouterError.Kind.Auth, "denied") }
        val v = TimedToolProvider(fail).call("traffic_live", OpenUIValue.NULL)
        assertTrue(v.toJson().contains("ditolak router"), v.toJson())
    }

    @Test fun successPassesThroughAndEmptyIsClassified() = runBlocking {
        val ok = provider { OpenUIValue.fromJson("""{"rows":[{"name":"a"}],"error":""}""") }
        val v = TimedToolProvider(ok).call("top_clients", OpenUIValue.NULL)
        assertEquals(Outcome.Success, TimedToolProvider.outcomeOf(v))
        assertEquals(Outcome.Empty, TimedToolProvider.outcomeOf(OpenUIValue.fromJson("""{"rows":[],"error":""}""")))
    }

    @Test fun budgets() {
        assertEquals(8_000, TimedToolProvider.budgetFor("system_info"))
        assertEquals(20_000, TimedToolProvider.budgetFor("ping_live"))
        assertEquals(20_000, TimedToolProvider.budgetFor("ping_host"))
    }

    /** Field galat yang dipakai harus benar-benar ada di tipe hasil tool (kalau tidak, galat tidak tampil). */
    @Test fun errorFieldExistsOnEveryResultType() {
        val types = mapOf(
            "router_overview" to RouterOverview::class, "top_clients" to TrafficList::class, "client_detail" to ClientInfo::class,
            "diagnose_client" to Diagnosis::class, "interface_traffic" to TrafficList::class, "recent_logs" to LogList::class,
            "ppp_events" to PppEventList::class, "log_insight" to LogInsightInfo::class, "ping_host" to LatencyList::class,
            "netwatch_status" to HostList::class, "traffic_trend" to TrendInfo::class, "monitor_status" to MonitorInfo::class,
            "monitor_report" to ReportInfo::class, "brief" to BriefInfo::class, "plan_action" to ProposalInfo::class,
            "system_info" to SystemCardInfo::class, "network_summary" to NetworkInfo::class, "traffic_live" to TrafficLiveInfo::class,
            "ping_live" to PingLiveInfo::class, "search_clients" to ClientSearchResult::class,
        )
        for ((tool, k) in types) {
            val f = TimedToolProvider.errorField(tool)
            assertTrue(k.java.declaredFields.any { it.name == f }, "$tool: ${k.simpleName} tidak punya field $f")
        }
    }

    @Test fun unfinishedTickIsSkippedNotQueued() = runBlocking {
        val gate = TickGate()
        val release = CompletableDeferred<Unit>()
        var runs = 0
        val first = async { gate.runOrSkip { runs++; release.await(); "a" } }
        delay(50)
        assertNull(gate.runOrSkip { runs++; "b" }, "tick kedua harus dilewati selama tick pertama berjalan")
        assertNull(gate.runOrSkip { runs++; "c" })
        release.complete(Unit)
        assertEquals("a", first.await())
        assertEquals(1, runs)
        assertEquals(2, gate.skipped)
        assertEquals("d", gate.runOrSkip { "d" }, "setelah selesai, tick berikutnya jalan")
    }
}
