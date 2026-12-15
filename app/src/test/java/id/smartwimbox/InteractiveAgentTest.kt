package id.smartwimbox

import id.smartwimbox.data.llm.AgentMsg
import id.smartwimbox.data.llm.LlmClient
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmGate
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.data.llm.ToolCall
import id.smartwimbox.data.llm.ToolChoice
import id.smartwimbox.data.llm.TurnEvent
import id.smartwimbox.data.llm.TurnRequest
import id.smartwimbox.domain.agent.AgentLoop
import id.smartwimbox.domain.agent.AgentToolSpecs
import id.smartwimbox.domain.agent.CapabilityRegistry
import id.smartwimbox.domain.agent.NetChecks
import id.smartwimbox.domain.agent.SharedCalls
import id.smartwimbox.domain.agent.ToolBudget
import id.smartwimbox.domain.agent.ToolOutcome
import id.smartwimbox.domain.chat.ChipGuard
import id.smartwimbox.domain.chat.SendGuard
import id.smartwimbox.ui.components.hasCard
import id.smartwimbox.ui.components.wordClamp
import id.smartwimbox.ui.openui.OpenUIValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-022: kecepatan (paralel, batas per tool, dedup), cegah kirim ganda, check_block, komponen interaktif. */
class InteractiveAgentTest {

    private class FakeClient(val script: (Int, TurnRequest) -> List<TurnEvent>) : LlmClient {
        var calls = 0
        override fun stream(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Flow<LlmEvent> = flow { }
        override fun turn(r: TurnRequest): Flow<TurnEvent> = flow { calls++; script(calls, r).forEach { emit(it) } }
        override suspend fun listModels(): List<String> = emptyList()
    }

    private val plan = ToolCall("p", "declare_plan", """{"intent":"Cek WA error","kind":"app_error","steps":["check_dns","check_block","get_ping_results"]}""")

    // ---------- Paralel + batas per tool ----------

    @Test fun toolsInOneRoundRunInParallel() = runBlocking {
        val inside = AtomicInteger(0); var peak = 0
        val client = FakeClient { n, r ->
            when {
                r.choice == ToolChoice.None || n > 2 -> listOf(TurnEvent.Text("root = Answer([])"))
                n == 1 -> listOf(TurnEvent.Call(plan), TurnEvent.Call(ToolCall("a", "check_dns", """{"hosts":["facebook.com"]}""")),
                    TurnEvent.Call(ToolCall("b", "check_block", """{"hosts":["facebook.com"]}""")), TurnEvent.Call(ToolCall("c", "get_conn_stats", "{}")))
                else -> listOf(TurnEvent.Text("root = Answer([])"))
            }
        }
        val t0 = System.currentTimeMillis()
        val res = AgentLoop(LlmGate(), AgentToolSpecs.all, { c ->
            if (c.name == "declare_plan") ToolOutcome("{}", "Cek WA error", true)
            else { val now = inside.incrementAndGet(); synchronized(this) { peak = maxOf(peak, now) }; delay(300); inside.decrementAndGet(); ToolOutcome("{}", "ok", true) }
        }).run(client, "sys", null, listOf(AgentMsg.User("wa error")), "", "chat")
        val ms = System.currentTimeMillis() - t0
        assertEquals(3, peak, "3 tool baca berjalan bersamaan")
        assertTrue(ms < 800, "paralel: $ms ms (berurutan = 900+)")
        assertEquals(listOf("declare_plan", "check_dns", "check_block", "get_conn_stats"), res.trace.steps.map { it.name })
    }

    @Test fun budgetTimesOutWithoutHoldingAnswer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val t0 = System.currentTimeMillis()
        var finished = false
        val r = ToolBudget.run(scope, 200, detached = true) { delay(600); finished = true; "pong" }
        assertNull(r, "lewat batas → null (agent menulis status lambat/timeout)")
        assertTrue(System.currentTimeMillis() - t0 < 450)
        delay(700)
        assertTrue(finished, "tool detached tetap selesai di latar (hasil menyusul ke kartu)")
        var cancelledDone = false
        assertNull(ToolBudget.run(scope, 100, detached = false) { delay(400); cancelledDone = true; 1 })
        delay(500); assertFalse(cancelledDone, "tool biasa dibatalkan saat lewat batas")
        assertEquals(5_000, ToolBudget.timeoutFor("get_ping_results"))
        assertEquals(4_000, ToolBudget.timeoutFor("list_interfaces"))
        assertEquals(6_000, ToolBudget.timeoutFor("diagnose_client"))
        assertTrue("PingPanel" in ToolBudget.followUp("get_ping_results"))
    }

    @Test fun sharedCallsCoalesceAndHandOff() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sc = SharedCalls(scope)
        val n = AtomicInteger(0)
        val a = async { sc.run("ping|r|g") { n.incrementAndGet(); delay(200); "x" } }
        val b = async { sc.run("ping|r|g") { n.incrementAndGet(); delay(200); "y" } }
        assertEquals(a.await(), b.await()); assertEquals(1, n.get(), "panggilan sama yang sedang jalan digabung")
        // Kartu Query pertama memakai hasil agent (sekali), panggilan berikutnya (Ping ulang) membaca baru.
        assertEquals("x", sc.run("ping|r|g") { n.incrementAndGet(); "z" })
        assertEquals("z", sc.run("ping|r|g") { n.incrementAndGet(); "z" })
    }

    @Test fun toolStartsWhileModelIsStillStreaming() = runBlocking {
        var streamEnd = 0L; var toolStart = 0L
        val client = object : LlmClient {
            var n = 0
            override fun stream(system: String, messages: List<LlmMessage>, maxTokens: Int, context: String): Flow<LlmEvent> = flow { }
            override fun turn(r: TurnRequest): Flow<TurnEvent> = flow {
                n++
                if (n == 1) {
                    emit(TurnEvent.Call(plan)); emit(TurnEvent.Call(ToolCall("a", "check_dns", """{"hosts":["facebook.com"]}""")))
                    delay(300) // model masih menulis panggilan lain
                    streamEnd = System.currentTimeMillis()
                } else emit(TurnEvent.Text("root = Answer([])"))
            }
            override suspend fun listModels() = emptyList<String>()
        }
        val res = AgentLoop(LlmGate(), AgentToolSpecs.all, { c ->
            if (c.name == "check_dns") { toolStart = System.currentTimeMillis(); delay(50) }
            ToolOutcome("{}", if (c.name == "declare_plan") "Cek WA error" else "ok", true)
        }).run(client, "sys", null, listOf(AgentMsg.User("wa error")), "", "chat")
        assertTrue(toolStart in 1 until streamEnd, "tool mulai ${streamEnd - toolStart} ms sebelum stream selesai")
        assertEquals("Cek WA error", res.trace.intent)
        assertEquals(1, res.trace.steps.count { it.name == "check_dns" }, "langkah tidak dobel: ${res.trace.steps}")
        assertEquals(3, AgentLoop.MAX_ROUNDS)
    }

    // ---------- Dedup ----------

    @Test fun duplicateToolCallsRunOnce() = runBlocking {
        val runs = AtomicInteger(0)
        val ping = """{"targets":["8.8.8.8"]}"""
        val client = FakeClient { n, r ->
            when {
                r.choice == ToolChoice.None -> listOf(TurnEvent.Text("root = Answer([])"))
                n == 1 -> listOf(TurnEvent.Call(plan), TurnEvent.Call(ToolCall("a", "get_ping_results", ping)), TurnEvent.Call(ToolCall("b", "get_ping_results", ping)))
                n == 2 -> listOf(TurnEvent.Call(ToolCall("c", "get_ping_results", """{ "targets" : ["8.8.8.8"] }""")))
                else -> listOf(TurnEvent.Text("root = Answer([])"))
            }
        }
        val res = AgentLoop(LlmGate(), AgentToolSpecs.all, { c ->
            if (c.name != "declare_plan") runs.incrementAndGet(); ToolOutcome("{}", "ok", true)
        }).run(client, "sys", null, listOf(AgentMsg.User("ping")), "", "chat")
        assertEquals(1, runs.get(), "ping dengan argumen sama hanya dijalankan sekali per pesan")
        assertEquals(2, res.trace.steps.count { it.status == "skip" })
        assertEquals(AgentLoop.dedupKey(ToolCall("x", "a", """{"b":1,"a":"X"}""")), AgentLoop.dedupKey(ToolCall("y", "a", """{"a":"x","b":1}""")))
    }

    // ---------- Kirim ganda & chip ----------

    @Test fun sendGuardDebouncesAndBlocksRunningDuplicate() {
        var now = 1_000L
        val g = SendGuard(500) { now }
        assertTrue(g.allow("cek raka", running = false))
        now += 200; assertFalse(g.allow("cek raka", running = false), "ketukan ganda < 500 ms")
        now += 400; assertFalse(g.allow("Cek  Raka", running = true), "teks sama saat permintaan masih berjalan")
        assertTrue(g.allow("cek raka", running = false), "setelah selesai/Berhenti boleh kirim ulang")
        now += 600; assertTrue(g.allow("kondisi router", running = true), "pertanyaan lain boleh (yang lama dibatalkan)")
    }

    @Test fun chipsNeverRepeatUserQuestion() {
        val src = "root = Answer([n, next])\nnext = ChoiceChips([\"pantau traffik, apakah down?\", \"Cek DNS router\", \"Cek DNS router\", \"A\", \"B\", \"C\"])"
        val out = ChipGuard.clean(src, listOf("Pantau traffik, apakah down?"))
        assertFalse("apakah down" in out, out)
        assertTrue("ChoiceChips([\"Cek DNS router\", \"A\", \"B\", \"C\"]" in out, out)
    }

    @Test fun processPanelHelpers() {
        assertFalse(hasCard("root = Answer([hero])\nd = Query(\"dns_check\", {}, {})"))
        assertTrue(hasCard("root = Answer([hero])\nhero = VerdictHero(\"x\""))
        val w = wordClamp("Memeriksa trafik WAN dan akses WhatsApp serta Facebook yang dikeluhkan error", 40)
        assertTrue(w.endsWith("…") && w.length <= 41, w)
        assertFalse(w.removeSuffix("…").endsWith("Whats"), "tidak memotong di tengah kata: $w")
    }

    // ---------- check_block ----------

    @Test fun checkBlockFindsAddressListFirewallLayer7AndDnsStatic() {
        val hosts = listOf("facebook.com", "web.whatsapp.com", "google.com")
        val resolved = mapOf("facebook.com" to listOf("157.240.1.35"), "web.whatsapp.com" to listOf("31.13.70.50"), "google.com" to listOf("142.250.4.100"))
        val t = NetChecks::terse
        val filter = listOf(
            t("0 chain=forward action=drop dst-address-list=blok-sosmed"),
            t("1 X chain=forward action=drop dst-address=142.250.0.0/16"), // disabled → diabaikan
            t("2 chain=forward action=reject layer7-protocol=wa"),
        )
        val addr = listOf(t("0 list=blok-sosmed address=157.240.0.0/16"))
        val l7 = listOf(t("0 name=wa regexp=\"whatsapp\"")).map { it + ("regexp" to "whatsapp") }
        val dns = emptyList<Map<String, String>>()
        val b = NetChecks.findBlocks(hosts, resolved, filter, emptyList(), addr, l7, dns)
        assertTrue(b.any { it.host == "facebook.com" && "address-list" in it.where + it.detail }, b.toString())
        assertTrue(b.any { it.host == "web.whatsapp.com" }, b.toString())
        assertFalse(b.any { it.host == "google.com" }, "aturan disabled tidak dihitung: $b")
        val sink = NetChecks.findBlocks(listOf("tiktok.com"), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), listOf(t("0 name=tiktok.com address=127.0.0.1")))
        assertEquals(1, sink.size, sink.toString())
        assertTrue(NetChecks.ipMatches("10.1.2.3", "10.1.0.0/16")); assertTrue(NetChecks.ipMatches("10.0.0.5", "10.0.0.1-10.0.0.9")); assertFalse(NetChecks.ipMatches("10.2.0.1", "10.1.0.0/16"))
    }

    @Test fun netParsersAndReadOnlyCommands() {
        assertEquals(listOf("157.240.1.35"), NetChecks.parseResolve("facebook.com", "OK 157.240.1.35", 40).ips)
        assertEquals("nama tidak ada (NXDOMAIN)", NetChecks.parseResolve("x.invalid", "ERR failure: name does not exist", 30).error)
        val conn = NetChecks.parseConn(NetChecks.sections("##TRACK\n  enabled: auto\n  total-entries: 900\n  max-entries: 1000\n##NAT 3"))
        assertEquals(900, conn.total); assertEquals(1000, conn.max)
        for (c in listOf(NetChecks.Cmd.BLOCK, NetChecks.Cmd.CONN, NetChecks.Cmd.DNS_SERVERS, NetChecks.Cmd.resolve("facebook.com"), NetChecks.Cmd.tcp443("facebook.com")))
            assertTrue(NetChecks.Cmd.isReadOnly(c), "perintah tool baca harus read-only: $c")
        assertFalse(NetChecks.Cmd.isReadOnly("/ip firewall filter remove 0"))
        val (role, rel) = NetChecks.role(NetChecks.Link("ether5", "ether", false, false, 0, 0, null), "ether1")
        assertFalse(rel, role); assertTrue("kosong" in role, role)
        assertTrue(NetChecks.role(NetChecks.Link("ether1", "ether", false, false, 10, 10, null), "ether1").second, "WAN down = relevan")
    }

    // ---------- Contoh interaktif ----------

    @Test fun interactiveExamplesAreValidAndTappable() {
        val ex = CapabilityRegistry.APP_ERROR
        assertTrue(OpenUIValidator.check(ex).ok, OpenUIValidator.check(ex).errors.toString())
        for (k in listOf("VerdictHero", "DiagnosisChecklist", "ActionRow", "PingPanel", "DnsCheck", "@Run(pg)", "ChoiceChips")) assertTrue(k in ex, k)
        // Semua contoh registry valid terhadap spesifikasi library.
        CapabilityRegistry.all.forEach { c -> assertTrue(OpenUIValidator.check(c.example).ok, "${c.id}: ${OpenUIValidator.check(c.example).errors}") }
    }

    /** T3/T6: 8 kasus interaktif, ≥ 3 English dan ≥ 5 Indonesia; jawaban diagnosis punya aksi + elemen yang bisa diketuk. */
    @Test fun fewShotExamplesAreInteractiveAndBilingual() {
        val blocks = java.io.File("../prompts/examples.md").readText().split(Regex("""(?m)^---\s*$""")).map { it.trim() }.filter { it.isNotBlank() }
        val en = blocks.count { it.startsWith("# User:") }
        val id = blocks.count { it.startsWith("# Pengguna:") }
        assertTrue(blocks.size >= 8, "${blocks.size} contoh"); assertTrue(en >= 3, "English $en"); assertTrue(id >= 5, "Indonesia $id")
        val interactive = listOf("ActionRow(", "Action([@Run(", "InterfaceList(", "PingPanel(", "DnsCheck(", "DiagnosisChecklist(", "LiveMetric(", "MiniTrend(", "feature: ")
        for (b in blocks.filter { "VerdictHero(" in it }) assertTrue(interactive.count { it in b } >= 2, "contoh vonis kurang interaktif:\n$b")
        assertFalse(blocks.any { "DashboardPreview(" in it || "TrendChart(" in it }, "contoh bergaya laporan sudah dihapus")
    }
}
