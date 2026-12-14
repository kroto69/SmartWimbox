package id.smartwimbox

import id.smartwimbox.domain.chat.FastAction
import id.smartwimbox.domain.chat.FastActions
import id.smartwimbox.domain.monitor.MinuteAggregator
import id.smartwimbox.domain.monitor.MonitorAlerts
import id.smartwimbox.domain.monitor.MonitorMetrics
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bagian 2.6: Monitoring aktif — agregat per menit, peringatan dengan debounce, pemicu dari chat. */
class MonitorActiveTest {
    private val json = Json { encodeDefaults = true }

    @Test fun samplesAggregatePerMinute() {
        val a = MinuteAggregator("run", json)
        val t0 = 1_700_000_040_000L - (1_700_000_040_000L % 60_000)
        assertNull(a.add(MinuteAggregator.In(t0 + 0, true, 10, 100, 10, 5, pingMs = 20.0)))
        assertNull(a.add(MinuteAggregator.In(t0 + 30_000, true, 30, 300, 30, 7, gone = listOf("budi"), pingMs = 40.0)))
        val row = a.add(MinuteAggregator.In(t0 + 60_000, false, null, null, null, null))
        assertNotNull(row)
        assertEquals(t0, row.t)
        assertEquals(20, row.cpu)
        assertEquals(200, row.wanRx)
        assertEquals(7, row.pppActive, "PPP = maksimum dalam menit")
        assertTrue(row.ok)
        assertTrue(row.extraJson!!.contains("budi"))
        assertEquals(30.0, a.lastPingAvg)
        val last = a.flush()!!
        assertEquals(false, last.ok, "menit berikutnya hanya sampel gagal")
        assertNull(a.flush(), "tidak ada baris kosong")
    }

    @Test fun alertNeedsTwoBreachesThenCooldownThenRecovery() {
        val al = MonitorAlerts(confirmSamples = 2, cooldownMs = 60_000)
        assertTrue(al.check(0, true, 95, null, null, "R").isEmpty(), "satu sampel tinggi belum peringatan")
        val a = al.check(30_000, true, 96, null, null, "R")
        assertEquals(listOf("cpu"), a.map { it.kind })
        assertTrue(al.check(40_000, true, 97, null, null, "R").isEmpty(), "tidak spam selama masih tinggi")
        val rec = al.check(50_000, true, 20, null, null, "R")
        assertTrue(rec.single().recovered)
        al.check(60_000, true, 95, null, null, "R")
        assertTrue(al.check(70_000, true, 95, null, null, "R").isEmpty(), "jeda 60 dtk sejak peringatan terakhir (30 dtk) belum lewat")
        assertEquals(listOf("cpu"), al.check(95_000, true, 95, null, null, "R").map { it.kind }, "setelah jeda lewat, peringatan boleh lagi")
    }

    @Test fun downAndPppDropAlerts() {
        val al = MonitorAlerts(confirmSamples = 2, cooldownMs = 0)
        al.check(0, true, 10, null, 100, "R")
        al.check(1, true, 10, null, 70, "R")
        val kinds = al.check(2, true, 10, null, 70, "R").map { it.kind }
        assertTrue("ppp" in kinds, "turun 30 % dua kali = peringatan, nyata $kinds")
        al.check(3, false, null, null, null, "R")
        assertEquals(listOf("down"), al.check(4, false, null, null, null, "R").map { it.kind })
    }

    @Test fun chatMonitorCommandFillsForm() {
        val a = FastActions.parse("pantau trafik 1 jam") as FastAction.Monitor
        assertEquals(60, a.minutes)
        assertEquals(setOf(MonitorMetrics.WAN), a.metrics)
        val b = FastActions.parse("pantau cpu sampai dihentikan") as FastAction.Monitor
        assertTrue(b.untilStopped)
        assertEquals(setOf(MonitorMetrics.CPU), b.metrics)
        val c = FastActions.parse("monitor ping 15 menit") as FastAction.Monitor
        assertEquals(15, c.minutes)
        assertNull(FastActions.parse("pantauan"), "status pantauan bukan perintah mulai")
        assertNull(FastActions.parse("pantau"), "tanpa durasi/metrik tidak ditebak")
        assertNull(FastActions.parse("siapa paling boros"))
    }

    @Test fun intervalAndDurations() {
        assertEquals(15, MonitorMetrics.intervalSec(15))
        assertEquals(30, MonitorMetrics.intervalSec(60))
        assertEquals(30, MonitorMetrics.intervalSec(null))
        assertEquals(listOf(15, 60, 120, 360, null), MonitorMetrics.DURATIONS)
    }
}
