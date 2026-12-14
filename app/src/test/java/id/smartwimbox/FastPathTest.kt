package id.smartwimbox

import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.domain.chat.ChatOrchestrator
import id.smartwimbox.domain.chat.IntentRouter
import id.smartwimbox.domain.chat.StreamBuffer
import id.smartwimbox.domain.tools.ToolResultCache
import id.smartwimbox.ui.openui.OpenUIValidator
import id.smartwimbox.ui.openui.QuerySeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IntentRouterTest {
    private fun intent(q: String) = IntentRouter.route(q)?.intent

    @Test fun matchesCommonQuestions() {
        assertEquals("kondisi_router", intent("Gimana kondisi router?"))
        assertEquals("kondisi_router", intent("status mikrotik"))
        assertEquals("kondisi_router", intent("router aman?"))
        assertEquals("client_terboros", intent("Siapa paling boros?"))
        assertEquals("client_terboros", intent("yg boros siapa"))
        assertEquals("client_terboros", intent("lihat upload terbesar"))
        assertEquals("trafik_interface", intent("trafik ether1"))
        assertEquals("trafik_interface", intent("Interface tersibuk"))
        assertEquals("trafik_30_menit", intent("trafik 30 menit terakhir"))
        assertEquals("trafik_30_menit", intent("grafik bandwidth 2 jam"))
        assertEquals("cek_log", intent("Ada yang aneh di log?"))
        assertEquals("log_terbaru", intent("log terbaru"))
        assertEquals("latensi_target", intent("ping google dan tiktok"))
        assertEquals("latensi_target", intent("cek latensi ke 1.1.1.1"))
        assertEquals("putus_sambung", intent("Siapa yang putus-sambung?"))
        assertEquals("diagnosa_client", intent("diagnosa sari"))
        assertEquals("cari_client", intent("cek budi"))
        assertEquals("cari_client", intent("cari budi melati"))
        assertEquals("cari_client", intent("budiono"))
        assertEquals("latensi_target", intent("Cek latensi ke target saya"))
        assertEquals("trafik_kenapa", intent("Kenapa trafik ether1 tinggi?"))
    }

    @Test fun argumentsGoIntoTemplate() {
        val p = IntentRouter.route("ping google dan 9.9.9.9")!!.source
        assertTrue("\"google.com\"" in p && "\"9.9.9.9\"" in p, p)
        assertTrue("minutes: 120" in IntentRouter.route("trafik 2 jam terakhir")!!.source)
        assertTrue("\"ether2\"" in IntentRouter.route("trafik ether2")!!.source)
        assertTrue("ping_live" in IntentRouter.route("cek latensi")!!.source)
        assertTrue("query: \"budi melati\"" in IntentRouter.route("cari budi melati")!!.source)
    }

    @Test fun doesNotGuessWeakOrAmbiguousOrActions() {
        // penalaran → model
        assertNull(intent("kenapa CPU naik terus?"))
        assertNull(intent("jelaskan kondisi router"))
        assertNull(intent("bandingkan trafik dengan kemarin"))
        // aksi tulis → model + plan_action + ConfirmSheet
        assertNull(intent("batasi budi 30 mega sejam"))
        assertNull(intent("putuskan sari"))
        assertNull(intent("tambah target ping 9.9.9.9"))
        // dua niat sekaligus
        assertNull(intent("kondisi router dan siapa yang boros"))
        // tidak jelas / di luar topik
        assertNull(intent("halo"))
        assertNull(intent("resep nasi goreng"))
        assertNull(intent("apa yang perlu aku cek dulu"))
        assertNull(intent("tolong buatkan dashboard untuk malam hari dengan trafik dan client"))
        assertNull(intent("cek"))
    }

    @Test fun everyTemplateParsesAndEveryChipUsesFastPath() {
        for ((name, src) in LocalScreens.all()) assertTrue(OpenUIValidator.check(src).ok, "$name: ${OpenUIValidator.check(src).errors}")
        val chipRe = Regex("""ChoiceChips\(\[(.*?)]""")
        val chips = LocalScreens.all().flatMap { (_, src) -> chipRe.findAll(src).flatMap { m -> Regex("\"([^\"]+)\"").findAll(m.groupValues[1]).map { it.groupValues[1] } } }
            .filter { it.trim().length >= 3 && it != "a" && '"' !in it && '\\' !in it } // contoh notice dan nama uji berkutip di all()
            .toSet() + setOf("Gimana kondisi router?", "Siapa paling boros?", "Ada yang aneh di log?", "Lihat laporan tadi", "Siapa yang putus-sambung?")
        for (c in chips) assertNotNull(IntentRouter.route(c), "chip tanpa jalur cepat: $c")
    }

    @Test fun minutes() {
        assertEquals(30, IntentRouter.minutesOf(IntentRouter.tokens("trafik 30 menit")))
        assertEquals(60, IntentRouter.minutesOf(IntentRouter.tokens("trafik sejam")))
        assertEquals(120, IntentRouter.minutesOf(IntentRouter.tokens("trafik 2jam")))
        assertNull(IntentRouter.minutesOf(IntentRouter.tokens("trafik wan")))
    }
}

class StreamBufferTest {
    @Test fun publishesAtMostOncePerIntervalAndKeepsTail() {
        val out = mutableListOf<String>()
        val b = StreamBuffer(33) { out += it }
        // 100 token tiap 5 ms = 500 ms
        for (i in 0 until 100) b.append("x", now = i * 5L)
        // ~500/33 ≈ 16 terbit, jauh lebih sedikit dari 100 token
        assertTrue(out.size in 14..17, "terbit ${out.size}")
        // ekor belum terbit sampai ticker flush
        b.flush(now = 1000)
        assertEquals(100, out.last().length)
        val before = out.size
        b.flush(now = 2000) // tidak ada yang baru → tidak terbit lagi
        assertEquals(before, out.size)
    }

    @Test fun firstTokenPublishedImmediately() {
        val out = mutableListOf<String>()
        val b = StreamBuffer(33) { out += it }
        b.append("root", now = 10_000)
        assertEquals(listOf("root"), out)
    }
}

class QuerySeedTest {
    private val src = LocalScreens.overview()

    @Test fun findsLiteralQueriesWithCanonicalKeys() {
        val s = QuerySeed.sites(LocalScreens.defaultDashboard())
        assertEquals(5, s.size)
        assertTrue(s.any { it.key == "system_info|{}" }, s.toString())
        // Kunci dari args OpenUI (toJson provider) sama dengan dari literal source, walau urutan/format beda.
        val t = QuerySeed.sites(LocalScreens.overview() + "\n" + LocalScreens.topClients())
        assertEquals(QuerySeed.key("top_clients", """{"limit":5.0,"direction":"download"}"""), t.first { it.key.startsWith("top_clients") }.key)
    }

    @Test fun seededSourceStillParsesAndShowsCachedValue() {
        val cached = """{"verdict":"RB sehat. 12 client online.","status":"ok","summary":"","facts":[{"label":"CPU","value":"9%","status":"ok"}],"stats":[],"source":"/system resource · 17:11"}"""
        val seeded = QuerySeed.seed(src) { k -> if (k.startsWith("router_overview|")) cached else null }
        assertTrue("RB sehat" in seeded)
        assertTrue(OpenUIValidator.check(seeded).ok, OpenUIValidator.check(seeded).errors.toString())
        // tool + interval tetap: Query tetap menyegarkan
        assertTrue("Query(\"router_overview\", {}, " in seeded && ", 10)" in seeded, seeded)
    }

    @Test fun leavesExpressionsAndUnknownAlone() {
        val dyn = "root = Answer([t])\nn = \$name\nc = Query(\"client_detail\", {name: n}, {name: \"\"})\nt = Notice(c.name, \"ok\")"
        assertEquals(dyn, QuerySeed.seed(dyn) { "{}" })
        assertEquals(src, QuerySeed.seed(src) { null })
        assertNull(QuerySeed.literalToJson("{a: b.c}"))
        assertEquals("""{"a":[1,"x,y",true,null]}""", QuerySeed.literalToJson("""{a: [1, "x,y", true, null]}"""))
    }

    @Test fun cacheSkipsPlanActionAndExpires() {
        val c = ToolResultCache(null, CoroutineScope(Dispatchers.Unconfined))
        c.put("r1", "plan_action", "{}", "{\"proposalId\":\"p\"}")
        c.put("r1", "router_overview", "{}", "{\"verdict\":\"v\"}", now = 0)
        assertNull(c.get("r1", QuerySeed.key("plan_action", "{}")!!))
        assertEquals("{\"verdict\":\"v\"}", c.get("r1", QuerySeed.key("router_overview", "{}")!!, now = 1000))
        assertNull(c.get("r1", QuerySeed.key("router_overview", "{}")!!, now = ToolResultCache.MAX_AGE_MS + 1))
        assertNull(c.get("r2", QuerySeed.key("router_overview", "{}")!!))
    }
}

class HistoryTest {
    @Test fun oldAnswersAreSummarizedWithoutData() {
        val s = ChatOrchestrator.summarizeAnswer(LocalScreens.defaultDashboard())
        assertTrue(s.startsWith("[Jawaban sebelumnya menampilkan: SystemCard, NetworkCard, TrafficLiveCard, PingChartCard"), s)
        assertTrue("system_info" in s && "ping_live" in s)
        assertTrue(s.length < 300)
    }
}
