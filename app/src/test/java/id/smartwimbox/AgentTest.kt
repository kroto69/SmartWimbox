package id.smartwimbox

import id.smartwimbox.data.llm.AgentMsg
import id.smartwimbox.data.llm.LlmClient
import id.smartwimbox.data.llm.LlmError
import id.smartwimbox.data.llm.LlmErrors
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmGate
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.data.llm.ToolCall
import id.smartwimbox.data.llm.ToolChoice
import id.smartwimbox.data.llm.TurnEvent
import id.smartwimbox.data.llm.TurnRequest
import id.smartwimbox.domain.ClientSearch
import id.smartwimbox.domain.FuzzyClients
import id.smartwimbox.domain.agent.AgentAction
import id.smartwimbox.domain.agent.AgentLearning
import id.smartwimbox.domain.agent.AgentLoop
import id.smartwimbox.domain.agent.AgentPrompt
import id.smartwimbox.domain.agent.AgentToolSpecs
import id.smartwimbox.domain.agent.AgentTrace
import id.smartwimbox.domain.agent.AliasVault
import id.smartwimbox.domain.agent.CapabilityRegistry
import id.smartwimbox.domain.agent.EntityMemory
import id.smartwimbox.domain.agent.Features
import id.smartwimbox.domain.agent.ToolOutcome
import id.smartwimbox.domain.diagnose.ClientFacts
import id.smartwimbox.domain.diagnose.DiagnoseInput
import id.smartwimbox.domain.diagnose.Diagnoser
import id.smartwimbox.ui.theme.Status
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** Agent inti (ADR-018..021): kriteria selesai no. 10. */
class AgentTest {

    // ---------- EntityMemory ----------

    @Test fun entityMemoryResolvesDia() {
        val m = EntityMemory().merge(mapOf("client" to "raka-sukamaju", "sumber" to "radius", "keluhan" to "lemot"), 1)
        assertEquals("raka-sukamaju", m.client)
        assertTrue(EntityMemory.refersBack("batasi dia 5M"))
        assertTrue(EntityMemory.refersBack("cek lagi"))
        assertTrue(EntityMemory.refersBack("yang itu gimana"))
        assertFalse(EntityMemory.refersBack("kondisi router"))
        val h = EntityMemory.hint("batasi dia 5M", m)
        assertNotNull(h); assertTrue("raka-sukamaju" in h, h)
        assertNull(EntityMemory.hint("kondisi router", m))
        // JSON bolak-balik dan alias untuk privasi ketat.
        val back = EntityMemory.fromJson(m.toJson())
        assertEquals(m.client, back.client)
        assertEquals(m.complaint, back.complaint)
        val v = AliasVault().apply { strict = true }
        v.register("raka-sukamaju")
        val line = back.contextLine(v::alias)!!
        assertFalse("raka" in line, line)
        assertTrue(v.incoming("Batasi ${v.alias("raka-sukamaju")}").contains("raka-sukamaju"))
    }

    // ---------- Fuzzy search ----------

    private val entries = listOf(
        ClientSearch.Entry("raka-sukamaju", "rumah pak raka", "5M", online = true),
        ClientSearch.Entry("budi-rt02", null, "10M", online = true),
        ClientSearch.Entry("budi-melati", "warung", "10M", online = false),
        ClientSearch.Entry("siti", null, "5M", online = true),
    )

    @Test fun fuzzyFindsTypos() {
        val r1 = FuzzyClients.search("rka", entries, setOf("budi-rt02", "budi-melati", "siti"))
        assertEquals("raka-sukamaju", r1.candidates.firstOrNull()?.name, r1.toString())
        assertEquals("radius", r1.candidates.first().source)
        assertEquals("raka-sukamaju", r1.strong?.name, "satu kandidat mirip → langsung dipakai")
        val r2 = FuzzyClients.search("RAKA sukamaju", entries, emptySet())
        assertEquals("raka-sukamaju", r2.strong?.name, r2.toString())
        val r3 = FuzzyClients.search("budi", entries, emptySet())
        assertNull(r3.strong, "dua budi → ClientPicker")
        assertEquals(setOf("budi-rt02", "budi-melati"), r3.candidates.take(2).map { it.name }.toSet())
        val r4 = FuzzyClients.search("warung", entries, emptySet())
        assertEquals("budi-melati", r4.candidates.firstOrNull()?.name)
        assertEquals("comment", r4.candidates.first().matchedIn.lowercase().let { if ("koment" in it || "comment" in it) "comment" else it })
        val r5 = FuzzyClients.search("zzzz", entries, emptySet())
        assertTrue(r5.candidates.isEmpty())
    }

    // ---------- diagnose: lokal vs RADIUS ----------

    @Test fun radiusIsNeverRed() {
        val radius = DiagnoseInput("raka", false, false, null, setOf("5M"), true, 3600, "10.0.0.5", emptyList(), null)
        val d = Diagnoser.run(radius)
        assertTrue(d.checks.none { it.status == Status.crit }, d.checks.toString())
        val facts = ClientFacts.build(ClientFacts.Input("raka", localSecret = false, online = true, uptimeSec = 3600))
        assertTrue(facts.lines.any { "RADIUS" in it.second && "NORMAL" in it.second }, facts.toString())
        assertFalse("secret_disabled" in facts.flags)
        // Lokal yang dinonaktifkan tetap ditandai.
        val local = ClientFacts.build(ClientFacts.Input("budi", localSecret = true, secretDisabled = true, online = false))
        assertTrue("secret_disabled" in local.flags)
        assertTrue("offline" in local.flags)
    }

    @Test fun lemotFactsFlagFullLimit() {
        val f = ClientFacts.build(ClientFacts.Input(
            "raka", localSecret = false, online = true, uptimeSec = 7200,
            downBps = 4_900_000, queueName = "<pppoe-raka>", queueMaxDownBps = 5_000_000, queueMaxUpBps = 5_000_000,
            pingAvgMs = 180.0, pingLossPct = 12,
        ))
        assertTrue("limit_penuh" in f.flags, f.toString())
        assertTrue("loss_tinggi" in f.flags || "latensi_tinggi" in f.flags, f.toString())
    }

    // ---------- CapabilityRegistry ----------

    @Test fun capabilityRegistryCoversEveryToolAndFeature() {
        val via = CapabilityRegistry.all.flatMap { it.via }.toSet()
        AgentToolSpecs.all.map { it.name }.filter { it != "declare_plan" }.forEach { t ->
            assertTrue("tool:$t" in via, "tool $t belum didaftarkan di CapabilityRegistry")
        }
        Features.ids.forEach { f ->
            val cap = CapabilityRegistry.all.firstOrNull { "feature:$f" in it.via } ?: fail("fitur $f belum didaftarkan")
            assertTrue(cap.example.contains("root = Answer("), "fitur $f wajib punya contoh few-shot")
        }
        CapabilityRegistry.all.forEach { c ->
            assertTrue(c.ask.isNotBlank() && c.example.startsWith("root = "), "contoh ${c.id}")
        }
        // Contoh FeatureButton hanya memakai id fitur yang dikenal VM.
        Regex("""FeatureButton\("([a-z_]+)"""").findAll(CapabilityRegistry.promptText()).forEach { assertTrue(it.groupValues[1] in Features.ids, it.value) }
        // Istilah lapangan + RADIUS ada di prompt agent.
        listOf("down", "lemot", "boros", "RADIUS", "declare_plan").forEach { assertTrue(it in AgentPrompt.text, it) }
        // Kriteria 5: "cek traffik apakah down" dipetakan ke find_down_links, bukan search.
        val down = CapabilityRegistry.all.first { it.ask.contains("down") }
        assertTrue("tool:find_down_links" in down.via)
    }

    // ---------- Pemetaan galat ----------

    @Test fun errorMappingByHttpCode() {
        assertEquals(LlmError.Kind.Auth, LlmErrors.map(401, """{"error":{"message":"Invalid API key"}}""").kind)
        assertEquals(LlmError.Kind.BadRequest, LlmErrors.map(400, """{"error":{"message":"bad param"}}""").kind)
        assertEquals(LlmError.Kind.ModelNotFound, LlmErrors.map(404, """{"error":{"message":"model not found"}}""").kind)
        assertEquals(LlmError.Kind.Billing, LlmErrors.map(402, "{}").kind)
        assertEquals(LlmError.Kind.Billing, LlmErrors.map(403, "{}").kind)
        assertEquals(LlmError.Kind.Server, LlmErrors.map(503, "{}").kind)
        assertEquals(LlmError.Kind.TooLarge, LlmErrors.map(413, "{}").kind)
        val rl = LlmErrors.map(429, """{"error":{"message":"Rate limit reached. Please try again in 7.5s"}}""", mapOf("retry-after" to "12", "x-ratelimit-remaining-tokens" to "0"))
        assertEquals(LlmError.Kind.RateLimit, rl.kind)
        assertEquals(12, rl.retryAfterSec)
        assertTrue(rl.rateHeaders.isNotEmpty())
        val rl2 = LlmErrors.map(429, """{"error":{"message":"Rate limit reached. Please try again in 7.5s"}}""")
        assertEquals(8, rl2.retryAfterSec)
        val quota = LlmErrors.map(429, """{"error":{"message":"You exceeded your current quota, please check your plan and billing"}}""")
        assertEquals(LlmError.Kind.Billing, quota.kind)
        // Pesan berbeda untuk kunci salah / model salah / batas laju.
        val texts = setOf(LlmErrors.map(401, "{}").userText, LlmErrors.map(404, "{}").userText, rl.userText)
        assertEquals(3, texts.size)
        // Kunci tidak pernah ikut di pesan provider.
        val leaked = LlmErrors.map(401, """{"error":{"message":"Incorrect API key provided: sk-abcdefghijklmnopqrstuvwxyz123456"}}""")
        assertFalse("abcdefghijklmnop" in leaked.providerMessage, leaked.providerMessage)
    }

    // ---------- Pembatas laju ----------

    @Test fun gateCooldownAndBackground() {
        var now = 1_000_000L
        val g = LlmGate { now }
        assertTrue(g.canBackground())
        g.onRequest(); g.onRequest()
        assertEquals(2, g.perMinute())
        g.onRateLimited(10)
        assertEquals(10, g.cooldownLeftSec())
        assertFalse(g.canBackground(), "latar ditunda setelah 429")
        assertFalse(g.canRepair(LlmError.Kind.RateLimit), "perbaikan tidak setelah 429")
        now += 11_000
        assertEquals(0, g.cooldownLeftSec())
        now += LlmGate.QUIET_AFTER_CHAT_MS
        assertTrue(g.canBackground())
        now += 61_000
        assertEquals(0, g.perMinute())
        // Coba ulang otomatis hanya untuk tunggu pendek.
        assertNotNull(g.autoRetryDelayMs(LlmError(LlmError.Kind.RateLimit, 429, "x", retryAfterSec = 2)))
        assertNull(g.autoRetryDelayMs(LlmError(LlmError.Kind.RateLimit, 429, "x", retryAfterSec = 60)))
    }

    @Test fun gateRunsOneAgentAtATime() = runBlocking {
        val g = LlmGate()
        var inside = 0; var maxInside = 0
        val jobs = (1..3).map {
            async(kotlinx.coroutines.Dispatchers.Default) {
                g.agent { inside++; maxInside = maxOf(maxInside, inside); kotlinx.coroutines.delay(20); inside-- }
            }
        }
        jobs.forEach { it.await() }
        assertEquals(1, maxInside)
    }

    // ---------- Loop agent: batas putaran, declare_plan, 429, tanpa tool ----------

    /** Klien palsu: tiap putaran memanggil [script] (nomor putaran, request) → event. */
    private class FakeClient(val script: (Int, TurnRequest) -> List<TurnEvent>) : LlmClient {
        var calls = 0
        val choices = mutableListOf<ToolChoice>()
        override fun stream(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Flow<LlmEvent> = flow { }
        override fun turn(r: TurnRequest): Flow<TurnEvent> = flow {
            calls++; choices += r.choice
            script(calls, r).forEach { emit(it) }
        }
        override suspend fun listModels(): List<String> = emptyList()
    }

    private val plan = ToolCall("p1", "declare_plan", """{"intent":"Cek kesehatan Raka (lemot)","kind":"diagnose","entities":{"client":"raka"},"steps":["search_clients","diagnose_client"]}""")
    private fun exec(c: ToolCall) = ToolOutcome("""{"ok":true}""", if (c.name == "declare_plan") "Cek kesehatan Raka (lemot)" else "ok", true)

    @Test fun loopStopsAfterMaxRounds() = runBlocking {
        val client = FakeClient { n, r ->
            if (r.choice == ToolChoice.None) listOf(TurnEvent.Text("root = Answer([n])\nn = Notice(\"x\", \"ok\")"))
            else listOf(TurnEvent.Call(if (n == 1) plan else ToolCall("c$n", "get_system_status", "{}")))
        }
        val loop = AgentLoop(LlmGate(), AgentToolSpecs.all, { exec(it) })
        val res = loop.run(client, "sys", null, listOf(AgentMsg.User("cek raka lemot")), "", "chat")
        assertEquals(AgentLoop.MAX_ROUNDS + 1, client.calls, "4 putaran tool + 1 jawaban akhir")
        assertEquals(ToolChoice.Required, client.choices.first(), "putaran pertama wajib tool (declare_plan)")
        assertEquals(ToolChoice.None, client.choices.last())
        assertEquals("Cek kesehatan Raka (lemot)", res.trace.intent)
        assertEquals("raka", res.trace.entities["client"])
        assertTrue(res.source.startsWith("root"))
        assertEquals(AgentLoop.MAX_ROUNDS - 1, res.trace.toolCount, "putaran 1 hanya declare_plan")
    }

    @Test fun loopAnswersAfterToolsWhenModelStops() = runBlocking {
        val client = FakeClient { n, _ ->
            when (n) {
                1 -> listOf(TurnEvent.Call(plan), TurnEvent.Call(ToolCall("s", "diagnose_client", """{"name":"raka"}""")))
                else -> listOf(TurnEvent.Text("root = Answer([n])\nn = Notice(\"Raka lemot karena limit penuh\", \"warn\")"))
            }
        }
        val res = AgentLoop(LlmGate(), AgentToolSpecs.all, { exec(it) }).run(client, "sys", null, listOf(AgentMsg.User("x")), "", "chat")
        assertEquals(2, client.calls)
        assertTrue("limit penuh" in res.source)
        assertEquals(listOf("declare_plan", "diagnose_client"), res.trace.steps.map { it.name })
    }

    @Test fun loopRetriesOnceOnShortRateLimit() = runBlocking {
        var fails = 0
        val client = FakeClient { n, _ ->
            if (n == 1) { fails++; throw LlmError(LlmError.Kind.RateLimit, 429, "rl", retryAfterSec = 0) }
            if (n == 2) listOf(TurnEvent.Call(plan)) else listOf(TurnEvent.Text("root = Answer([])"))
        }
        val gate = LlmGate()
        AgentLoop(gate, AgentToolSpecs.all, { exec(it) }).run(client, "sys", null, listOf(AgentMsg.User("x")), "", "chat")
        assertEquals(1, fails)
        // Kedua kali 429 → dilempar (kartu galat + hitung mundur).
        val always = FakeClient { _, _ -> throw LlmError(LlmError.Kind.RateLimit, 429, "rl", retryAfterSec = 0) }
        val e = runCatching { AgentLoop(LlmGate(), AgentToolSpecs.all, { exec(it) }).run(always, "sys", null, listOf(AgentMsg.User("x")), "", "chat") }.exceptionOrNull()
        assertTrue(e is LlmError && e.kind == LlmError.Kind.RateLimit, e.toString())
        assertEquals(2, always.calls)
    }

    @Test fun loopDetectsNoToolSupport() = runBlocking {
        val client = FakeClient { _, _ -> throw LlmError(LlmError.Kind.NoTools, 400, "tools not supported") }
        val e = runCatching { AgentLoop(LlmGate(), AgentToolSpecs.all, { exec(it) }).run(client, "sys", null, listOf(AgentMsg.User("x")), "", "chat") }.exceptionOrNull()
        assertTrue(e is AgentLoop.NoToolSupport, e.toString())
    }

    // ---------- Aksi terstruktur & belajar ----------

    @Test fun structuredActionRoundTrip() {
        val a = AgentAction("diagnosa", mapOf("client" to "raka-sukamaju", "sumber" to "radius"), "lemot")
        assertEquals(a, AgentAction.fromJson(a.toJson()))
        assertEquals("Diagnosa raka-sukamaju (lemot)", a.display())
        assertTrue(a.forModel().startsWith("AKSI dari tombol"))
        val t = AgentTrace("Cek Raka", steps = listOf(AgentTrace.Step("declare_plan"), AgentTrace.Step("diagnose_client", status = "ok")), totalMs = 3100)
        assertEquals("Maksud: Cek Raka · 1 tool · 3,1 dtk", t.summaryLine())
        assertEquals(t, AgentTrace.fromJson(t.toJson()))
    }

    @Test fun learningStripsNumbersAndNames() {
        val s = AgentLearning.sanitize("batasi Raka-Sukamaju 5M ke 10.0.0.5", listOf("raka-sukamaju"))
        assertFalse("raka" in s, s); assertFalse("5" in s, s); assertFalse("10.0" in s, s)
        val block = AgentLearning.contextBlock(
            "cek raka lemot",
            listOf(AgentLearning.Item("cek {client} lemot", "maksud: diagnosa; tool: diagnose_client"), AgentLearning.Item("buat voucher {n}", "x")),
            emptyList(), listOf("raka"),
        )
        assertNotNull(block); assertTrue("diagnose_client" in block)
    }
}

class AgentPromptSizeTest {
    /** ADR-021: putaran alat memakai prompt ringkas; spesifikasi OpenUI penuh hanya di putaran akhir. */
    @Test fun toolRoundsUseSmallPrompt() = kotlinx.coroutines.runBlocking {
        val small = id.smartwimbox.domain.agent.AgentPrompt.toolRounds
        assertTrue(small.length < 12_000, "prompt putaran alat ${small.length} karakter")
        val systems = mutableListOf<String>()
        val client = object : id.smartwimbox.data.llm.LlmClient {
            var n = 0
            override fun stream(system: String, messages: List<id.smartwimbox.data.llm.LlmMessage>, maxTokens: Int, context: String) = kotlinx.coroutines.flow.flow<id.smartwimbox.data.llm.LlmEvent> { }
            override fun turn(r: id.smartwimbox.data.llm.TurnRequest) = kotlinx.coroutines.flow.flow {
                n++; systems += r.system
                if (n == 1) emit(id.smartwimbox.data.llm.TurnEvent.Call(id.smartwimbox.data.llm.ToolCall("p", "declare_plan", "{}")))
                else if (n == 2) emit(id.smartwimbox.data.llm.TurnEvent.Text("SIAP"))
                else emit(id.smartwimbox.data.llm.TurnEvent.Text("root = Answer([])"))
            }
            override suspend fun listModels() = emptyList<String>()
        }
        val res = id.smartwimbox.domain.agent.AgentLoop(id.smartwimbox.data.llm.LlmGate(), id.smartwimbox.domain.agent.AgentToolSpecs.all, { id.smartwimbox.domain.agent.ToolOutcome("{}", "", true) })
            .run(client, "FULL", small, listOf(id.smartwimbox.data.llm.AgentMsg.User("x")), "", "chat")
        assertEquals(listOf(small, small, "FULL"), systems, "SIAP di putaran alat → jawaban akhir dengan prompt penuh")
        assertEquals("root = Answer([])", res.source)
    }
}
