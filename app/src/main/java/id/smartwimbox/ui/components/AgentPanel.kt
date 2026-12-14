package id.smartwimbox.ui.components

import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.smartwimbox.domain.agent.AgentTrace
import id.smartwimbox.domain.chat.AiErrorInfo
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.delay

private val toolLabels = mapOf(
    "declare_plan" to "Rencana",
    "get_system_status" to "Status router",
    "list_interfaces" to "Daftar interface",
    "get_interface_traffic" to "Trafik interface",
    "find_down_links" to "Cek link down",
    "get_ping_results" to "Hasil ping",
    "search_clients" to "Cari client",
    "get_client_detail" to "Detail client",
    "diagnose_client" to "Fakta diagnosis",
    "get_log_summary" to "Ringkasan log",
    "list_profiles" to "Daftar profil",
    "list_queues" to "Daftar queue",
    "list_hotspot" to "Hotspot",
)

fun toolLabel(name: String) = toolLabels[name] ?: name.replace('_', ' ')

private fun secs(ms: Long) = "%.1f dtk".format(ms / 1000.0).replace('.', ',')

/**
 * Panel proses agent (ADR-019 §6): ① Maksud + chip entitas → ② Rencana (langkah tool, status, hasil singkat, ms)
 * → ③ kode OpenUI Lang yang mengalir. Live: terbuka. Selesai: menciut jadi satu baris "Maksud: … · 2 tool · 3,1 dtk".
 * Tidak menampilkan "thinking" mentah. Recompose dibatasi oleh StreamBuffer (sekali per frame).
 */
@Composable
fun ProcessPanel(trace: AgentTrace, code: String = "", live: Boolean = false) {
    val c = Sw.c
    var open by rememberSaveable { mutableStateOf(false) }
    if (!live && trace.mode == "legacy") {
        Text(trace.note, style = SwType.small, color = c.ink3, modifier = Modifier.padding(horizontal = 4.dp))
        return
    }
    // ADR-022: panel menciut begitu kartu pertama muncul di kode (bukan setelah semua selesai).
    val firstCard = live && remember(code.length / 64) { hasCard(code) }
    if ((!live || firstCard) && !open) {
        Row(
            Modifier.fillMaxWidth().clip(SwShapes.chip).clickable(onClickLabel = "Lihat proses") { open = true }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (live) Led(Status.normal, blink = true)
            Text(if (live) "Menyusun jawaban · ${trace.toolCount} tool" else trace.summaryLine(), style = SwType.monoSmall, color = c.ink2,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            // Kontras ≥ 4.5:1: ink2 di atas paper/card + garis bawah; area sentuh 48 dp (baris penuh).
            Text("Lihat proses", style = SwType.monoSmall.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), color = c.ink)
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().clip(SwShapes.module).background(c.card).border(1.dp, c.rule, SwShapes.module).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // ① Maksud
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("① MAKSUD", style = SwType.label, color = c.ink3)
            Spacer(Modifier.weight(1f))
            if (!live || open) {
                Text("Tutup", style = SwType.monoSmall.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), color = c.ink,
                    modifier = Modifier.clip(SwShapes.chip).clickable { open = false }.heightIn(min = 48.dp).padding(horizontal = 12.dp).wrapContentHeight())
            }
        }
        Text(wordClamp(trace.intent.ifBlank { "Memahami pertanyaan…" }, 140), style = SwType.title, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (trace.entities.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                trace.entities.forEach { (k, v) ->
                    Text("$k: $v", style = SwType.chip, color = c.tapeInk, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(SwShapes.chip).background(c.tapeBg).padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
        }
        // ② Rencana
        val steps = trace.steps.filter { it.name != "declare_plan" }
        if (steps.isNotEmpty()) {
            Text("② RENCANA", style = SwType.label, color = c.ink3)
            if (steps.size > 6) Text("+${steps.size - 6} langkah sebelumnya", style = SwType.monoSmall, color = c.ink3)
            steps.takeLast(6).forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Led(when (s.status) { "ok" -> Status.ok; "err", "slow" -> Status.warn; "skip" -> Status.off; else -> Status.normal }, blink = s.status == "run")
                    Text(toolLabel(s.name) + (s.args.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), style = SwType.small, color = c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (s.status != "run") Text("${s.ms} ms", style = SwType.monoSmall, color = c.ink3)
                }
                if (s.summary.isNotBlank()) Text(s.summary, style = SwType.monoSmall, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp))
            }
        }
        // ③ Kode OpenUI Lang (hanya ekor terakhir supaya ringan)
        if (code.isNotBlank()) {
            Text("③ MENYUSUN TAMPILAN", style = SwType.label, color = c.ink3)
            Text(
                code.takeLast(420).lines().takeLast(6).joinToString("\n"), style = SwType.code, color = c.codeInk, maxLines = 6, overflow = TextOverflow.Clip,
                modifier = Modifier.fillMaxWidth().clip(SwShapes.chip).background(c.code).padding(8.dp),
            )
        }
        if (!live) Text("${trace.toolCount} tool · ${trace.rounds} putaran · ${secs(trace.totalMs)}" + (trace.model.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
            style = SwType.monoSmall, color = c.ink3)
    }
}

/** Kode sudah memuat komponen tampilan (selain Answer/Query) → kartu pertama siap dirender. */
internal fun hasCard(code: String): Boolean =
    Regex("""(?m)^\s*\w+\s*=\s*([A-Z]\w*)\(""").findAll(code).any { it.groupValues[1] !in setOf("Answer", "Query", "Action") }

/** Potong di batas kata (bukan di tengah kata) dengan elipsis. */
internal fun wordClamp(s: String, max: Int): String {
    val t = s.trim().replace(Regex("""\s+"""), " ")
    if (t.length <= max) return t
    val cut = t.take(max).substringBeforeLast(' ').ifBlank { t.take(max) }
    return cut.trimEnd(',', '.', ';', ':') + "…"
}

/**
 * Kartu galat AI (ADR-021): pesan per jenis galat (kunci salah, model salah, saldo, batas laju, server…), tombol
 * perbaikan "Uji model" + "Pengaturan Model AI", dan "Coba lagi (N dtk)" yang menghitung mundur setelah 429.
 */
@Composable
fun AiErrorCard(info: AiErrorInfo, onRetry: () -> Unit, onTest: () -> Unit, onSettings: () -> Unit) {
    val c = Sw.c
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val left = info.retryAt?.let { ((it - now + 999) / 1000).coerceAtLeast(0) } ?: 0
    LaunchedEffect(info.retryAt) {
        while ((info.retryAt ?: 0) > System.currentTimeMillis()) { delay(1000); now = System.currentTimeMillis() }
        now = System.currentTimeMillis()
    }
    val status = when (info.kind) { "RateLimit", "Timeout", "Network", "Server" -> Status.warn; else -> Status.crit }
    Column(
        Modifier.fillMaxWidth().clip(SwShapes.module).background(if (status == Status.crit) c.critBg else c.warnBg).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Led(status)
            Text(info.message, style = SwType.title, color = c.ink, modifier = Modifier.weight(1f))
        }
        val detail = listOfNotNull(info.code?.let { "HTTP $it" }, info.providerMessage.takeIf { it.isNotBlank() }).joinToString(" · ")
        if (detail.isNotBlank()) Text(detail, style = SwType.monoSmall, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (info.kind != "Config") SwButton(if (left > 0) "Coba lagi ($left dtk)" else "Coba lagi", onRetry, small = true, kind = BtnKind.Primary, enabled = left <= 0, icon = SwIcon.refresh)
            if (info.kind != "Config") SwButton("Uji model", onTest, small = true, icon = SwIcon.check)
            SwButton("Pengaturan Model AI", onSettings, small = true, icon = SwIcon.settings)
        }
        Text("Di bawah ini jawaban dasar tanpa AI.", style = SwType.small, color = c.ink3)
    }
}

/** 👍/👎 + "Bukan ini maksud saya" (ADR-019 §8). Disimpan lokal. */
@Composable
fun FeedbackRow(current: Int, onFeedback: (Int, String?) -> Unit) {
    val c = Sw.c
    var correcting by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SwButton(if (current > 0) "👍 Membantu" else "👍", { onFeedback(1, null) }, small = true, kind = if (current > 0) BtnKind.Ink else BtnKind.Default)
            SwButton("👎", { onFeedback(-1, null); correcting = true }, small = true, kind = if (current < 0) BtnKind.Ink else BtnKind.Default)
            SwButton("Bukan ini maksud saya", { correcting = !correcting }, small = true)
        }
        if (correcting) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                androidx.compose.foundation.layout.Box(
                    Modifier.weight(1f).heightIn(min = 40.dp).clip(SwShapes.button).background(c.card).border(1.dp, c.rule, SwShapes.button).padding(horizontal = 10.dp, vertical = 9.dp),
                ) {
                    if (text.isEmpty()) Text("Maksud saya…", style = SwType.body, color = c.ink3)
                    BasicTextField(text, { text = it }, Modifier.fillMaxWidth(), textStyle = SwType.body.copy(color = c.ink), cursorBrush = SolidColor(c.ink), maxLines = 3)
                }
                SwButton("Kirim", { if (text.isNotBlank()) { onFeedback(-1, text.trim()); correcting = false; text = "" } }, small = true, kind = BtnKind.Primary, enabled = text.isNotBlank())
            }
        }
    }
}
