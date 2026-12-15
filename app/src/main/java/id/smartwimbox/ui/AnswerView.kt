package id.smartwimbox.ui

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.openui.compose.OpenUIActionEvent
import com.openui.compose.OpenUIView
import com.openui.compose.openUIActions
import com.openui.compose.rememberOpenUIState
import com.openui.lang.OpenUIErrorCode
import id.smartwimbox.domain.actions.ApplyProposalAction
import id.smartwimbox.domain.actions.OpenClientAction
import id.smartwimbox.domain.actions.OpenRouterPickerAction
import id.smartwimbox.domain.actions.PinCardAction
import id.smartwimbox.domain.actions.SaveDashboardAction
import id.smartwimbox.domain.actions.UndoActionAction
import id.smartwimbox.ui.components.CmdRow
import id.smartwimbox.ui.components.LocalSwHost
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.RowAction
import id.smartwimbox.ui.components.SwHost
import id.smartwimbox.ui.openui.AppLibrary
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/**
 * Satu jawaban OpenUI (chat atau dashboard). Aksi dari komponen hanya membuka layar/ConfirmSheet;
 * tidak ada jalur dari sini ke router selain tool baca (PRD §26.3).
 */
@Composable
fun AnswerView(
    vm: AppViewModel,
    source: String,
    streaming: Boolean,
    modifier: Modifier = Modifier,
    savedState: String? = null,
    onState: (String) -> Unit = {},
    dashboardMode: Boolean = false,
    readOnly: Boolean = false,
    onFatal: (List<String>) -> Unit = {},
    onDiscard: () -> Unit = {},
    onSaveDashboard: (String) -> Unit = {},
    /** Bila diisi: sesi OpenUI disimpan di ViewModel (tidak dibuat ulang saat tab/scroll kembali). */
    keepKey: String? = null,
) {
    val kept = keepKey?.let { k -> remember(k) { vm.kept.obtain(k, savedState, source) { vm.g.toolCache.seed(vm.g.activeRouterId, it) } } }
    val state = kept?.state ?: rememberOpenUIState(savedState)
    val shown = kept?.display(source) ?: remember(source, streaming) { if (streaming) source else vm.g.toolCache.seed(vm.g.activeRouterId, source) }
    var fatal by remember(source) { mutableStateOf<List<String>?>(null) }
    val host = remember(vm, dashboardMode, readOnly, source) {
        object : SwHost {
            override fun ask(text: String) = vm.ask(text, source = "chip")
            override fun feature(feature: String, value: String) = vm.feature(feature, value)
            override fun agentAction(action: id.smartwimbox.domain.agent.AgentAction) = vm.agentAction(action)
            override fun rowAction(action: RowAction, name: String) = vm.rowAction(action, name)
            override fun pin(question: String) = vm.pin(question)
            override fun fix(action: String, target: String) = vm.fix(action, target)
            override fun applyProposal(proposalId: String) = vm.openConfirm(proposalId)
            override fun undo(actionId: String) = vm.undo(actionId)
            override fun openCrud(form: id.smartwimbox.domain.crud.CrudForm) = vm.openCrud(vm.g.passwords.restoreForm(form))
            override fun openScript(title: String, purpose: String, script: String, rollbackHint: String, notes: String) = vm.openScript(title, purpose, script, rollbackHint, notes)
            override fun stopMonitor(runId: String) = vm.stopMonitor(runId)
            override fun openReport(runId: String) = vm.local(tr(R.string.s_laporan_pantauan_9364a), id.smartwimbox.domain.LocalScreens.report(runId))
            override fun saveDashboard(title: String) = onSaveDashboard(title)
            override fun exportReport(req: id.smartwimbox.domain.report.ReportRequest, share: Boolean) {
                vm.export.value = id.smartwimbox.ui.report.ExportRequest(req, share)
            }
            override fun discard() = onDiscard()
            override fun selectIface(name: String?) = vm.selectIface(name)
            override fun editPingTargets() { vm.pingTargetsOpen.value = true }
            override fun pingNow() = vm.pingNow()
            override fun retry() = vm.retryRouter()
            override fun searchClients(query: String, onlineOnly: Boolean, prefix: Boolean) =
                vm.local(if (prefix) tr(R.string.s_cari_yang_diawali_c4527, query) else tr(R.string.s_cari_online_daa04, query), id.smartwimbox.domain.LocalScreens.searchClients(query, onlineOnly, prefix))
            override fun prefill(text: String) { vm.prefill.value = text }
            override fun revealSecret(name: String, onResult: (String?) -> Unit) = vm.revealSecret(name, onResult)
            override val dashboardMode = dashboardMode
            override val readOnly = readOnly
        }
    }
    val actions = remember(vm, source) {
        openUIActions {
            on(ApplyProposalAction) { vm.openConfirm(it.proposalId) }
            on(UndoActionAction) { vm.undo(it.actionId) }
            on(SaveDashboardAction) { onSaveDashboard(it.name) }
            on(OpenClientAction) { vm.rowAction(RowAction.detail, it.name) }
            on(OpenRouterPickerAction) { vm.pickerOpen.value = true }
            on(PinCardAction) { onSaveDashboard(tr(R.string.s_disematkan_57b7b)) }
        }
    }
    val bad = fatal
    if (bad != null && !streaming) {
        // Model kecil yang salah format: jangan tampilkan layar kosong atau teks mentah (PRD §25.3).
        Module("JAWABAN", modifier = modifier) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(tr(R.string.s_jawaban_ini_tidak_bisa_ditampilkan_b6598), style = SwType.body, color = Sw.c.ink)
                Text(bad.take(2).joinToString("; ").take(160), style = SwType.monoSmall, color = Sw.c.ink3, modifier = Modifier.padding(top = 4.dp))
                CmdRow(listOf(tr(R.string.s_coba_lagi_3a4d2)), { onFatal(bad) }, Modifier.padding(top = 8.dp))
            }
        }
        return
    }
    CompositionLocalProvider(LocalSwHost provides host) {
        OpenUIView(
            source = shown,
            isStreaming = streaming,
            library = AppLibrary,
            modifier = modifier.fillMaxWidth(),
            state = state,
            tools = vm.g.tools.provider,
            actions = actions,
            onAction = { ev ->
                when (ev) {
                    is OpenUIActionEvent.ContinueConversation -> vm.ask(ev.message, source = "chip")
                    else -> {}
                }
            },
            onError = { errs ->
                val fatalCodes = setOf(OpenUIErrorCode.NoRoot, OpenUIErrorCode.ParseFailed, OpenUIErrorCode.ParseException, OpenUIErrorCode.UnknownComponent)
                val f = errs.filter { it.code in fatalCodes && it.severity == null }
                if (f.isNotEmpty() && !streaming) fatal = f.map { it.toString() }
            },
            onStateUpdate = { onState(state.toJson()) },
        ) {
            // Tanpa lapisan redup bawaan saat Query menyegarkan: angka terakhir tetap tampil penuh
            // (jamnya ada di kolom sumber), lalu diganti nilai baru. Skeleton hanya saat belum ada data.
            Content(Modifier)
        }
    }
}
