package id.smartwimbox

import id.smartwimbox.ui.openui.AppLibrary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Bukti aturan keamanan PRD §26.3 dan §13.1:
 * - hanya tool baca yang didaftarkan ke model;
 * - ConfirmSheet satu-satunya jalur eksekusi tulis.
 */
class SafetyTest {
    private val forbidden = listOf("set_", "add_", "remove_", "disable_", "enable_", "disconnect_", "reboot_", "delete_", "update_", "write_", "apply_", "exec_", "run_")

    private fun toolNames(): List<String> {
        val spec = Json.parseToJsonElement(AppLibrary.specJson).jsonObject
        val tools = spec["tools"] ?: fail("spec tanpa tools")
        return tools.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
    }

    @Test fun noWriteToolsRegistered() {
        val names = toolNames()
        assertTrue(names.isNotEmpty())
        val bad = names.filter { n -> forbidden.any { n.startsWith(it) } }
        assertTrue(bad.isEmpty(), "Tool tulis terdaftar ke model: $bad")
    }

    @Test fun toolSetIsTheKnownReadOnlySet() {
        assertEquals(
            setOf(
                "router_overview", "top_clients", "client_detail", "diagnose_client", "interface_traffic", "recent_logs",
                "ppp_events", "log_insight", "ping_host", "netwatch_status", "traffic_trend", "monitor_status", "monitor_report",
                "brief", "plan_action", "system_info", "network_summary", "traffic_live", "ping_live", "search_clients", "dns_check", "block_check", "reach_check", "conn_stats", "interface_list",
            ),
            toolNames().toSet(),
        )
    }

    private val src = File("src/main/java/id/smartwimbox")
    private fun files() = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test fun executeIsOnlyCalledFromConfirmedPath() {
        assertTrue(src.isDirectory, "jalankan dari modul app")
        val callers = files().filter { Regex("""executor\.execute\(""").containsMatchIn(it.readText()) }.map { it.name }
        assertEquals(listOf("AppViewModel.kt"), callers, "ActionExecutor.execute hanya boleh dipanggil dari AppViewModel.applyConfirmed")
        val vm = File(src, "ui/AppViewModel.kt").readText()
        val fn = vm.substringAfter("fun applyConfirmed(").substringBefore("\n    fun ")
        assertTrue(fn.contains("executor.execute("), "execute berada di dalam applyConfirmed")
        assertEquals(1, Regex("""executor\.execute\(""").findAll(vm).count())
        val appliers = files().filter { Regex("""applyConfirmed\s*[({]""").containsMatchIn(it.readText()) }.map { it.name }.toSet()
        assertEquals(setOf("AppViewModel.kt", "ConfirmSheet.kt"), appliers, "applyConfirmed hanya dipicu tombol di ConfirmSheet")
    }

    @Test fun toolsAndComponentsHaveNoWritePath() {
        for (f in listOf("domain/tools/RouterTools.kt", "ui/components/Components.kt", "ui/AnswerView.kt", "domain/chat/ChatOrchestrator.kt")) {
            val t = File(src, f).readText()
            for (w in listOf("executor.", "Result(QueueInput", "setPppSecretResult", "removeRow(", "addQueueResult", "terminalExec")) {
                assertTrue(!t.contains(w), "$f menyentuh jalur tulis: $w")
            }
        }
        // Aksi @ApplyProposal hanya membuka sheet.
        val av = File(src, "ui/AnswerView.kt").readText()
        assertTrue(av.contains("on(ApplyProposalAction) { vm.openConfirm(it.proposalId) }"))
    }

    @Test fun autoUndoOnlyFromScheduledOrCatchUp() {
        val callers = files().filter { it.readText().contains("autoUndo(") }.map { it.name }.toSet()
        assertEquals(setOf("Actions.kt", "AppGraph.kt"), callers)
    }

    @Test fun backupDisabledAndKeyNeverLogged() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        for (f in files()) {
            val t = f.readText()
            assertTrue(!Regex("""Log\.[dviwe]\([^)]*(apiKey|password)""").containsMatchIn(t), "log rahasia di ${f.name}")
        }
    }
}
