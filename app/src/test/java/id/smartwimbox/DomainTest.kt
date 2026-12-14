package id.smartwimbox

import id.smartwimbox.data.router.PingParser
import id.smartwimbox.data.router.RateCalculator
import id.smartwimbox.domain.NameResolver
import id.smartwimbox.domain.SecretFilter
import id.smartwimbox.domain.Units
import id.smartwimbox.domain.diagnose.DiagnoseInput
import id.smartwimbox.domain.diagnose.Diagnoser
import id.smartwimbox.domain.logs.LogAnalyzer
import id.smartwimbox.domain.logs.LogRow
import id.smartwimbox.ui.theme.Status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import tik.foundation.winbox.InterfaceInfo
import tik.foundation.winbox.M2Field
import tik.foundation.winbox.M2Value
import tik.foundation.winbox.PppService
import tik.foundation.winbox.PppSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecretFilterTest {
    private val f = SecretFilter { listOf("Rah4sia!", "sk-abcdef123456") }

    @Test fun masksKnownSecretsAndInline() {
        val out = f.text("login admin pass Rah4sia! key sk-abcdef123456 password=hunter22 token: xyz")
        assertFalse(out.contains("Rah4sia!")); assertFalse(out.contains("sk-abcdef123456"))
        assertFalse(out.contains("hunter22")); assertFalse(out.contains("xyz"))
    }

    @Test fun dropsSecretKeysFromJson() {
        val j = Json.parseToJsonElement("""{"name":"budi","password":"x","nested":{"secret":"y","api_key":"z","ok":"Rah4sia!"}}""")
        val o = f.json(j).jsonObject
        assertEquals(setOf("name", "nested"), o.keys)
        assertEquals(setOf("ok"), o["nested"]!!.jsonObject.keys)
        assertFalse(o.toString().contains("Rah4sia!"))
    }

    @Test fun dropsPasswordLogLines() {
        assertFalse(f.keepLogLine("user admin changed password"))
        assertTrue(f.keepLogLine("<pppoe-budi>: connected"))
    }
}

class UnitsTest {
    @Test fun rates() {
        assertEquals(30_000_000L, Units.parseRate("30M"))
        assertEquals(30_000_000L, Units.parseRate("30"))
        assertEquals(30_000_000L, Units.parseRate("30 mega"))
        assertEquals(512_000L, Units.parseRate("512k"))
        assertEquals(1_500_000_000L, Units.parseRate("1,5G"))
        assertNull(Units.parseRate("banyak"))
        assertEquals(30_000_000L to 10_000_000L, Units.parseRatePair("30M/10M"))
    }

    @Test fun durations() {
        assertEquals(60, Units.parseDurationMin("1h"))
        assertEquals(60, Units.parseDurationMin("sejam"))
        assertEquals(30, Units.parseDurationMin("30m"))
        assertEquals(90, Units.parseDurationMin("1,5 jam"))
        assertEquals(45, Units.parseDurationMin("45"))
        assertNull(Units.parseDurationMin("nanti"))
    }
}

class NameResolverTest {
    private val names = listOf("budi-rt03", "budi-rt04", "sari", "warnet-jaya", "andi.rt01")

    @Test fun exactAndCaseInsensitive() {
        assertEquals("sari", (NameResolver.resolve("sari", names) as NameResolver.Result.Found).name)
        assertEquals("sari", (NameResolver.resolve("SARI", names) as NameResolver.Result.Found).name)
    }

    @Test fun prefixUniqueAndAmbiguous() {
        assertEquals("warnet-jaya", (NameResolver.resolve("warnet", names) as NameResolver.Result.Found).name)
        val amb = NameResolver.resolve("budi", names)
        assertIs<NameResolver.Result.Ambiguous>(amb)
        assertEquals(setOf("budi-rt03", "budi-rt04"), amb.candidates.toSet())
    }

    @Test fun typoWithinTwo() {
        assertEquals("warnet-jaya", (NameResolver.resolve("warnet-jaay", names) as NameResolver.Result.Found).name)
        assertIs<NameResolver.Result.NotFound>(NameResolver.resolve("zzzzzz", names))
    }
}

class DiagnoserTest {
    private fun input(
        exists: Boolean = true, disabled: Boolean = false, profile: String? = "10M", online: Boolean = false,
        logs: List<String> = emptyList(), queue: String? = null,
    ) = DiagnoseInput("sari", exists, disabled, profile, setOf("10M", "20M"), online, null, null, logs, queue)

    @Test fun disabledSecretSuggestsEnable() {
        val d = Diagnoser.run(input(disabled = true))
        val c = d.checks.first { it.status == Status.crit }
        assertEquals("enable_secret", c.fixAction)
        assertEquals(Status.crit, d.status)
    }

    @Test fun missingProfileIsCritical() {
        val d = Diagnoser.run(input(profile = "50M"))
        assertTrue(d.checks.any { it.status == Status.crit && it.label.contains("rofile", true) })
    }

    @Test fun loginFailuresAndFlapping() {
        val fails = List(3) { "<pppoe-sari>: authentication failed" }
        assertTrue(Diagnoser.run(input(logs = fails)).checks.any { it.status != Status.ok && it.detail.contains("3") })
        val flaps = List(6) { "<pppoe-sari>: disconnected" }
        assertTrue(Diagnoser.run(input(online = true, logs = flaps)).checks.any { it.status == Status.warn })
    }

    @Test fun healthyClientAllOk() {
        val d = Diagnoser.run(input(online = true))
        assertTrue(d.checks.none { it.status == Status.crit })
    }
}

class LogAnalyzerTest {
    private val t0 = 1_700_000_000_000L

    @Test fun bruteForceDetected() {
        val rows = List(12) { LogRow(t0 + it * 1000, "system", "login failure for user admin from 203.0.113.9 via winbox") }
        val f = LogAnalyzer.findings(rows)
        val b = f.first { it.pattern == "brute_force" }
        assertEquals("203.0.113.9", b.key)
        assertEquals(Status.crit, b.severity)
    }

    @Test fun clustersNormalizeVariableParts() {
        val rows = listOf(
            LogRow(t0, "ppp", "<pppoe-budi>: disconnected"),
            LogRow(t0 + 1, "ppp", "<pppoe-sari>: disconnected"),
            LogRow(t0 + 2, "dhcp", "dhcp1 assigned 10.0.0.5 to AA:BB:CC:DD:EE:FF"),
        )
        val c = LogAnalyzer.clusters(rows, t0, t0 + 60_000)
        assertEquals(2, c.size)
        assertEquals(2, c.first().count)
    }

    @Test fun flappingClient() {
        val rows = List(6) { LogRow(t0 + it * 60_000, "ppp", "<pppoe-budi>: disconnected") }
        assertTrue(LogAnalyzer.findings(rows).any { it.pattern == "ppp_flap" && it.key == "budi" })
    }
}

class PingParserTest {
    @Test fun parsesRouterOsOutput() {
        val out = """
              SEQ HOST                                     SIZE TTL TIME       STATUS
                0 8.8.8.8                                    56 117 13ms354us
                1 8.8.8.8                                    56 117 12ms900us
                2 8.8.8.8                                                    timeout
                sent=3 received=2 packet-loss=33% min-rtt=12ms900us avg-rtt=13ms127us max-rtt=13ms354us
        """.trimIndent()
        val r = assertNotNull(PingParser.parse(out))
        assertEquals(3, r.sent); assertEquals(2, r.received); assertEquals(33, r.lossPct)
        assertEquals(13.127, r.avgMs!!, 0.001)
    }

    @Test fun timeTokens() {
        assertEquals(13.354, PingParser.parseTime("13ms354us")!!, 1e-6)
        assertEquals(1002.0, PingParser.parseTime("1s2ms")!!, 1e-6)
    }

    @Test fun rejectsUnsafeTargets() {
        assertNull(PingParser.safeTarget("8.8.8.8; /system reboot"))
        assertNull(PingParser.safeTarget("\"x\""))
        assertEquals("1.1.1.1", PingParser.safeTarget("1.1.1.1"))
        assertEquals("google.com", PingParser.safeTarget("google.com"))
    }
}

class RateCalculatorTest {
    private val id = M2Field(0xFE0001, M2Value.U32(1))
    private fun iface(name: String, rx: Long, tx: Long) = InterfaceInfo(id, name, null, "ether", null, false, running = true, rxBytes = rx, txBytes = tx)
    private fun sess(rx: Long, tx: Long, traffic: Boolean = true) = PppSession(PppService.PPPOE, "budi", "<pppoe-budi>", tx, rx, id, traffic)

    @Test fun computesFromDeltas() {
        val rc = RateCalculator()
        val a = rc.apply("r", 0, listOf(iface("ether1", 0, 0)), listOf(sess(0, 0)))
        assertNull(a.ifaces.first().rxBps)
        val b = rc.apply("r", 2_000, listOf(iface("ether1", 2_000_000, 1_000_000)), listOf(sess(250_000, 500_000)))
        assertEquals(8_000_000L, b.ifaces.first().rxBps)
        assertEquals(4_000_000L, b.ifaces.first().txBps)
        // tx PPP = download client.
        assertEquals(2_000_000L, b.sessions.first().downBps)
        assertEquals(1_000_000L, b.sessions.first().upBps)
    }

    @Test fun counterResetAndNoTrafficAreUnknown() {
        val rc = RateCalculator()
        rc.apply("r", 0, listOf(iface("ether1", 5_000, 5_000)), listOf(sess(0, 0, traffic = false)))
        val b = rc.apply("r", 2_000, listOf(iface("ether1", 100, 100)), listOf(sess(10, 10, traffic = false)))
        assertNull(b.ifaces.first().rxBps)
        assertNull(b.sessions.first().downBps)
    }

    @Test fun staleSampleIgnored() {
        val rc = RateCalculator(maxGapMs = 60_000)
        rc.apply("r", 0, listOf(iface("ether1", 0, 0)), emptyList())
        val b = rc.apply("r", 120_000, listOf(iface("ether1", 1_000, 1_000)), emptyList())
        assertNull(b.ifaces.first().rxBps)
    }
}
