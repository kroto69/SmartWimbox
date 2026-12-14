package id.smartwimbox

import id.smartwimbox.data.router.PingParser
import id.smartwimbox.data.router.SecretLiteParser
import id.smartwimbox.domain.ClientSearch
import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.domain.live.CycleGate
import id.smartwimbox.domain.live.IfaceSelector
import id.smartwimbox.domain.live.PingRules
import id.smartwimbox.domain.live.TrafficLive
import id.smartwimbox.ui.components.ClientState
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import tik.foundation.winbox.M2Field
import tik.foundation.winbox.M2Message
import tik.foundation.winbox.M2Ns
import tik.foundation.winbox.M2Value
import tik.foundation.winbox.m2Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Prompt B: interface tersibuk dengan histeresis. */
class IfaceSelectorTest {
    @Test fun picksBusiestThenNeedsTwentyPercentForTwoReads() {
        val s = IfaceSelector()
        assertEquals("ether1", s.update(0, mapOf("ether1" to 100.0, "vlan10" to 90.0)))
        // 15% lebih besar: tidak pindah
        assertEquals("ether1", s.update(11_000, mapOf("ether1" to 100.0, "vlan10" to 115.0)))
        assertEquals("ether1", s.update(14_000, mapOf("ether1" to 100.0, "vlan10" to 115.0)))
        // >20% sekali: belum pindah; dua kali berturut-turut: pindah
        assertEquals("ether1", s.update(17_000, mapOf("ether1" to 100.0, "vlan10" to 130.0)))
        assertEquals("vlan10", s.update(20_000, mapOf("ether1" to 100.0, "vlan10" to 130.0)))
    }

    @Test fun challengerStreakResetsAndMinimumTenSeconds() {
        val s = IfaceSelector()
        s.update(0, mapOf("a" to 100.0, "b" to 10.0))
        s.update(1_000, mapOf("a" to 100.0, "b" to 200.0))
        // terlalu cepat sejak pilihan terakhir (< 10 dtk) walau sudah 2 kali
        assertEquals("a", s.update(2_000, mapOf("a" to 100.0, "b" to 200.0)))
        s.update(12_000, mapOf("a" to 100.0, "b" to 50.0)) // putus beruntun
        assertEquals("a", s.update(15_000, mapOf("a" to 100.0, "b" to 200.0)))
        assertEquals("b", s.update(18_000, mapOf("a" to 100.0, "b" to 200.0)))
    }

    @Test fun manualLockWinsUntilReleased() {
        val s = IfaceSelector()
        s.update(0, mapOf("a" to 100.0, "b" to 10.0))
        s.lock("b")
        assertEquals("b", s.update(30_000, mapOf("a" to 999.0, "b" to 1.0)))
        s.lock(null)
        s.update(60_000, mapOf("a" to 999.0, "b" to 1.0))
        assertEquals("a", s.update(63_000, mapOf("a" to 999.0, "b" to 1.0)))
    }

    @Test fun throughputFromByteDeltasAndKindsHideUnknown() {
        val t = TrafficLive()
        t.feed("r", 1_000, listOf(TrafficLive.Reading("ether1", "ether", true, 0, 0, null, null)))
        t.feed("r", 3_000, listOf(TrafficLive.Reading("ether1", "ether", true, 2_500_000, 500_000, null, null)))
        val info = t.info("r", 3_000, "x")
        assertEquals("ether1", info.name)
        assertEquals(10_000_000.0, info.rx.last(), 1.0) // 2,5 MB / 2 dtk = 10 Mbps
        assertEquals(2_000_000.0, info.tx.last(), 1.0)
        assertEquals("", TrafficLive.kindOf("enum-1"))
        assertEquals("", TrafficLive.kindOf("enum-99"))
    }
}

/** Prompt C: validasi target, ambang, siklus, DNS. */
class PingLiveTest {
    @Test fun targetValidationIsStrict() {
        assertEquals("8.8.8.8", PingParser.safeTarget("8.8.8.8"))
        assertEquals("tiktok.com", PingParser.safeTarget("TikTok.com"))
        assertEquals("2001:4860:4860::8888", PingParser.safeTarget("2001:4860:4860::8888"))
        for (bad in listOf("8.8.8.8 count=999", "a;reboot", "x\ny", "\$(id)", "google.com/../x", "", "   ", "a b", "[1.1.1.1]", "ex ample.com", "contoh_host.com"))
            assertNull(PingParser.safeTarget(bad), bad)
    }

    @Test fun thresholds() {
        assertEquals(Status.ok, PingRules.verdict(12.0, 0, false).status)
        assertEquals("Cepat", PingRules.verdict(12.0, 0, false).label)
        assertEquals("Stabil", PingRules.verdict(40.0, 0, false).label)
        assertEquals(Status.warn, PingRules.verdict(80.0, 0, false).status)
        assertEquals(Status.warn, PingRules.verdict(20.0, 5, false).status)
        assertEquals(Status.crit, PingRules.verdict(20.0, 20, false).status)
        assertEquals(Status.crit, PingRules.verdict(200.0, 0, false).status)
        assertEquals(Status.crit, PingRules.verdict(null, 100, false).status)
        assertEquals("DNS gagal", PingRules.verdict(null, 100, true).label)
    }

    @Test fun cycleIsSkippedWhilePreviousRuns() = runBlocking {
        val gate = CycleGate()
        val hold = CompletableDeferred<Unit>()
        val first = async { gate.runOrSkip { hold.await(); 1 } }
        yield()
        assertTrue(gate.running)
        assertNull(gate.runOrSkip { 2 })
        hold.complete(Unit)
        assertEquals(1, first.await())
        assertEquals(3, gate.runOrSkip { 3 })
    }

    @Test fun dnsFailureAndWrappedSummaryParse() {
        assertTrue(PingParser.isResolveFailure("  SEQ HOST  SIZE TTL TIME  STATUS\nfailure: resolve failed\n"))
        val out = """
              SEQ HOST                                     SIZE TTL TIME       STATUS
                0 57.144.192.1                               56  57 12ms404us
                1 57.144.192.1                               56  57 11ms900us
                2 57.144.192.1                               56  57 13ms1us
                sent=3 received=3 packet-loss=0% min-rtt=11ms900us avg-rtt=12ms435us
               max-rtt=13ms1us
        """.trimIndent()
        val r = PingParser.parse(out)!!
        assertEquals(0, r.lossPct)
        assertEquals("57.144.192.1", r.address)
        assertEquals(13.0, r.maxMs!!, 0.1)
        assertFalse(PingParser.isResolveFailure(out))
    }
}

/** Prompt D: pencarian client. */
class ClientSearchTest {
    private val entries = listOf(
        ClientSearch.Entry("budi-rt03", online = true, profile = "10M"),
        ClientSearch.Entry("nibudi", online = false),
        ClientSearch.Entry("budiono_melati", online = true),
        ClientSearch.Entry("BUDI", online = false),
        ClientSearch.Entry("sari-rt11", comment = "rumah pak budi melati", online = true),
        ClientSearch.Entry("andi", disabled = true),
    ) + (1..20).map { ClientSearch.Entry("budi$it", online = it % 2 == 0) }

    @Test fun substringFindsAllContaining() {
        val r = ClientSearch.search("budi", entries, limit = 50)
        val names = r.rows.map { it.name }
        for (n in listOf("budi-rt03", "nibudi", "budiono_melati", "BUDI", "sari-rt11")) assertTrue(n in names, "$n hilang: $names")
        assertEquals(25, r.total)
    }

    @Test fun rankingExactThenPrefixThenWordThenSubstring() {
        val r = ClientSearch.search("budi", entries, limit = 50).rows.map { it.name }
        assertEquals("BUDI", r.first())
        assertTrue(r.indexOf("budi-rt03") < r.indexOf("nibudi"))
        assertTrue(r.indexOf("budiono_melati") < r.indexOf("nibudi"))
        // online lebih dulu dalam rank yang sama
        assertTrue(r.indexOf("budi2") < r.indexOf("budi1"))
    }

    @Test fun multipleWordsAreAndAndSeparatorsIgnored() {
        val r = ClientSearch.search("budi melati", entries)
        assertEquals(setOf("budiono_melati", "sari-rt11"), r.rows.map { it.name }.toSet())
        assertEquals("komentar", r.rows.first { it.name == "sari-rt11" }.matchedIn)
        assertEquals(listOf("budi-rt03"), ClientSearch.search("budi rt03", entries).rows.map { it.name })
        assertEquals(listOf("budi-rt03"), ClientSearch.search("BUDIRT03", entries).rows.map { it.name })
        assertEquals(listOf("budiono_melati"), ClientSearch.search("budiono-melati", entries).rows.map { it.name })
    }

    @Test fun limitAndTotalAndHighlight() {
        val r = ClientSearch.search("budi", entries)
        assertEquals(8, r.rows.size)
        assertEquals(25, r.total)
        val ni = ClientSearch.search("budi", entries, limit = 50).rows.first { it.name == "nibudi" }
        assertEquals(listOf(2, 6), ni.hl)
    }

    @Test fun typoToleranceOnlyWhenNothingMatches() {
        val r = ClientSearch.search("budiomo", entries)
        assertTrue(r.didYouMean)
        assertTrue(r.rows.any { it.name == "budiono_melati" })
        assertFalse(ClientSearch.search("budi", entries).didYouMean)
        assertEquals(0, ClientSearch.search("zzzz", entries).total)
    }

    @Test fun onlineOnlyAndDisabledState() {
        assertTrue(ClientSearch.search("budi", entries, onlineOnly = true, limit = 50).rows.all { it.state == ClientState.online })
        assertEquals(ClientState.disabled, ClientSearch.search("andi", entries).rows.single().state)
    }

    @Test fun prefixFilter() {
        val r = ClientSearch.search("budi", entries, prefix = true, limit = 50).rows.map { it.name }
        assertFalse("nibudi" in r)
        assertTrue("budi-rt03" in r)
    }

    @Test fun passwordFieldIsNeverRead() {
        val row = M2Message(
            listOf(
                M2Field(m2Key(1, M2Ns.USER), M2Value.Str("budi-rt03")),
                M2Field(m2Key(2, M2Ns.USER), M2Value.Str("rahasia-xyz")),
                M2Field(0xFE0001, M2Value.U32(7)),
            ),
        )
        assertFalse(SecretLiteParser.READ_KEYS.contains(m2Key(2, M2Ns.USER)))
        val s = SecretLiteParser.parse(row, emptyMap())!!
        assertEquals("budi-rt03", s.name)
        assertFalse("rahasia" in s.toString())
        assertFalse("rahasia" in s.copy().let { listOf(it.name, it.comment, it.callerId, it.profile).joinToString() })
    }

    @Test fun searchTemplateCarriesQueryVerbatim() {
        val src = LocalScreens.searchClients("budi melati")
        assertTrue("query: \"budi melati\"" in src, src)
        assertTrue("ClientPicker(" in src)
    }
}
