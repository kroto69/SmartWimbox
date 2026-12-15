package id.smartwimbox.ui

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.CodeBlock
import id.smartwimbox.ui.components.KvRow
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.components.ActionKind
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/**
 * ConfirmSheet native (PRD §9.1, §26.3). Satu-satunya tempat tombol yang memicu tulis ke router.
 * Menampilkan sebelum/sesudah, perintah RouterOS setara, dampak; batas dan durasi bisa diubah.
 */
@Composable
fun ConfirmSheet(vm: AppViewModel, ui: ConfirmUi) {
    val p = ui.proposal
    val c = Sw.c
    val view = LocalView.current
    val danger = p.kind == ActionKind.disconnect || p.kind == ActionKind.disable_secret
    SwSheet(
        title = p.title,
        onDismiss = { vm.dismissConfirm() },
        footer = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwButton(tr(R.string.s_batal_14335), { vm.dismissConfirm() }, Modifier.weight(1f), enabled = !ui.running)
                SwButton(
                    applyLabel(ui), {
                        vm.applyConfirmed { ok ->
                            view.performHapticFeedback(if (ok) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT)
                        }
                    },
                    Modifier.weight(1.4f), kind = if (danger) BtnKind.Danger else BtnKind.Primary, loading = ui.running,
                )
            }
        },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            Tape(p.target.uppercase(), line = true)
            if (p.reversible) Tape(tr(R.string.s_bisa_dibatalkan_57ab7), status = Status.ok) else Tape(tr(R.string.s_tidak_bisa_dibatalkan_84374), status = Status.warn)
        }
        Spacer(Modifier.height(8.dp))
        KvRow(tr(R.string.s_sebelum_9a847), p.before)
        KvRow(tr(R.string.s_sesudah_79b83), afterText(ui))
        if (p.kind == ActionKind.limit) {
            SectionLabel(tr(R.string.s_batas_ef76d))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwField(tr(R.string.s_download_mbps_612aa), ui.downMbps, { v -> vm.editConfirm { it.copy(downMbps = v) } }, Modifier.weight(1f), mono = true, keyboard = KeyboardType.Text)
                SwField(tr(R.string.s_upload_mbps_8080a), ui.upMbps, { v -> vm.editConfirm { it.copy(upMbps = v) } }, Modifier.weight(1f), mono = true, keyboard = KeyboardType.Text)
            }
        }
        if (p.kind == ActionKind.monitor) {
            // Bagian 2.6: durasi + apa yang dipantau. Berjalan sebagai Foreground Service, hanya membaca.
            val M = id.smartwimbox.domain.monitor.MonitorMetrics
            SectionLabel(tr(R.string.s_pantau_selama_cc0eb))
            FlowChips {
                M.DURATIONS.forEach { m ->
                    val sel = if (m == null) ui.untilStopped else !ui.untilStopped && ui.durationMin == m
                    SelectChip(m?.let { Fmt.minutes(it) } ?: tr(R.string.s_sampai_dihentikan_819db), sel) { vm.editConfirm { it.copy(durationMin = m, untilStopped = m == null) } }
                }
            }
            SectionLabel(tr(R.string.s_yang_dipantau_01d8c))
            FlowChips {
                M.ALL.forEach { k ->
                    SelectChip(M.label(k), k in ui.metrics) { vm.editConfirm { it.copy(metrics = if (k in it.metrics) it.metrics - k else it.metrics + k) } }
                }
            }
            Text(
                tr(R.string.s_sampel_tiap_dtk_disimpan_per_afa28, M.intervalSec(if (ui.untilStopped) null else ui.durationMin)),
                style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (p.kind == ActionKind.limit) {
            SectionLabel(tr(R.string.s_durasi_b7d4c))
            FlowChips {
                listOf(30, 60, 120, 240, null).forEach { m ->
                    SelectChip(m?.let { Fmt.minutes(it) } ?: tr(R.string.s_sampai_dibatalkan_40822), ui.durationMin == m) { vm.editConfirm { it.copy(durationMin = m) } }
                }
            }
        }
        SectionLabel(tr(R.string.s_perintah_routeros_setara_daf53))
        CodeBlock(p.command)
        Text(p.impact, style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 8.dp))
        if (p.kind != ActionKind.monitor) {
            Text(
                tr(R.string.s_gunakan_hanya_pada_router_milikmu_ddba8),
                style = SwType.small, color = c.ink3, modifier = Modifier.padding(top = 6.dp),
            )
        }
        ui.error?.let { ResultBox(Status.crit, tr(R.string.s_belum_bisa_diterapkan_80cd7), it, Modifier.padding(top = 8.dp)) }
        Spacer(Modifier.height(8.dp))
    }
}

private fun applyLabel(ui: ConfirmUi): String = when (ui.proposal.kind) {
    ActionKind.limit -> tr(R.string.s_batasi_mbps_4bb29, ui.downMbps.trim().removeSuffix("M").removeSuffix("m"))
    ActionKind.remove_limit -> tr(R.string.s_hapus_batas_c84d6)
    ActionKind.disconnect -> tr(R.string.s_putuskan_sesi_bfdcf)
    ActionKind.enable_secret -> tr(R.string.s_aktifkan_secret_ad1c4)
    ActionKind.disable_secret -> tr(R.string.s_nonaktifkan_secret_1e0e1)
    ActionKind.monitor -> tr(R.string.s_mulai_pantau_73c28)
}

private fun afterText(ui: ConfirmUi): String = when (ui.proposal.kind) {
    ActionKind.limit -> tr(R.string.s_mbps_1030b, ui.downMbps.trim(), ui.upMbps.trim()) + (ui.durationMin?.let { Fmt.minutes(it) } ?: tr(R.string.s_sampai_dibatalkan_58ebf))
    ActionKind.monitor -> ui.metrics.joinToString(", ") { id.smartwimbox.domain.monitor.MonitorMetrics.label(it) } + " · " +
        (if (ui.untilStopped) tr(R.string.s_sampai_dihentikan_bdac8) else Fmt.minutes(ui.durationMin ?: 60))
    else -> ui.proposal.after
}
