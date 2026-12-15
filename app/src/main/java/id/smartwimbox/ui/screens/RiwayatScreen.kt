package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.db.ActionEntity
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SectionLabel
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.CodeBlock
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.Led
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.components.Tape
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Category
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.SelectChip
import id.smartwimbox.ui.components.BigValue
import id.smartwimbox.ui.components.IconBox
import id.smartwimbox.ui.components.IconTone
import id.smartwimbox.ui.components.Lbl
import id.smartwimbox.ui.components.Pill
import id.smartwimbox.ui.components.SegmentMeter
import id.smartwimbox.ui.components.Skeleton
import id.smartwimbox.ui.components.SkeletonRows
import id.smartwimbox.ui.components.SwIcon
import id.smartwimbox.ui.components.SwIconView
import id.smartwimbox.domain.report.LogPattern
import id.smartwimbox.domain.report.RangeSummary
import id.smartwimbox.domain.report.ReportFormat
import id.smartwimbox.domain.report.ReportRequest
import id.smartwimbox.ui.report.ExportRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType

/**
 * Tab Riwayat (V4): chip filter Semua/Laporan/Pola log, kartu laporan dengan rentang 2J/24J/7H dari sampel
 * tersimpan, pola log yang bisa dibuka, daftar pantauan, dan audit aksi ke router.
 * Semua angka dari Room (tanpa baca router baru, tanpa LLM). Cache per (router, rentang) di VM supaya
 * kembali ke tab ini langsung terisi.
 */
@Composable
fun RiwayatScreen(vm: AppViewModel) {
    val c = Sw.c
    val actions by vm.actions.collectAsStateWithLifecycle()
    val runs by vm.runs.collectAsStateWithLifecycle()
    val routers by vm.routers.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val names = routers.associate { it.id to it.name }
    var filter by rememberSaveable { mutableStateOf("all") }
    var hours by rememberSaveable { mutableIntStateOf(2) }
    val rid = active?.id
    val summary by produceState(rid?.let { vm.rangeCache[it to hours] }, rid, hours, runs.size) {
        if (rid != null) value = vm.g.history.summary(rid, hours).also { vm.rangeCache[rid to hours] = it }
    }
    val patterns by produceState(rid?.let { vm.patternCache[it to hours] }, rid, hours) {
        if (rid != null) value = vm.g.history.logPatterns(rid, hours).also { vm.patternCache[rid to hours] = it }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "filter", contentType = "filter") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to tr(R.string.s_semua_42c76), "report" to tr(R.string.s_laporan_4ea25), "log" to tr(R.string.s_pola_log_bfa75), "change" to tr(R.string.s_perubahan_90837)).forEach { (k, l) -> SelectChip(l, filter == k) { filter = k } }
            }
        }
        if (rid != null && filter != "log" && filter != "change") item(key = "report", contentType = "report") {
            RangeReportCard(summary, hours, onHours = { hours = it }, onExport = { fmt, share ->
                vm.export.value = ExportRequest(ReportRequest.Range(hours), share, format = fmt)
            })
        }
        if (rid != null && filter != "report" && filter != "change") item(key = "logs", contentType = "logs") { LogPatternCard(patterns, hours) }
        if (filter != "log" && filter != "change") item(key = "mon", contentType = "mon") {
            Module(tr(R.string.s_pantauan_d2a33), source = "${runs.size} sesi", contentPadding = false) {
                if (runs.isEmpty()) Text(
                    tr(R.string.s_belum_ada_pantauan_coba_pantau_e516b),
                    style = SwType.small, color = c.ink2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
                runs.take(20).forEachIndexed { i, r ->
                    if (i > 0) HRule()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = r.reportJson != null, role = Role.Button) {
                            vm.local(tr(R.string.s_laporan_acf40, r.title), LocalScreens.report(r.id))
                        }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Led(when (r.status) { "running" -> Status.warn; "done" -> Status.ok; "failed" -> Status.crit; else -> Status.off }, blink = r.status == "running")
                        Column(Modifier.weight(1f)) {
                            Text(r.title, style = SwType.title, color = c.ink, maxLines = 1)
                            Text("${names[r.routerId] ?: "?"} · ${Fmt.dayHm(r.startedAt)}–${Fmt.hm(r.endsAt)}", style = SwType.monoSmall, color = c.ink3)
                        }
                        when (r.status) {
                            "running" -> SwButton(tr(R.string.s_hentikan_90f95), { vm.stopMonitor(r.id) }, small = true, kind = BtnKind.Danger, icon = SwIcon.stop)
                            else -> if (r.reportJson != null) SwButton(tr(R.string.s_laporan_4ea25), { vm.local(tr(R.string.s_laporan_acf40, r.title), LocalScreens.report(r.id)) }, small = true, icon = SwIcon.report)
                        }
                    }
                }
            }
        }
        if (filter == "all" || filter == "change") {
            item(key = "act-h") { SectionLabel(tr(R.string.s_perubahan_ke_router_audit_lokal_07bda)) }
            if (actions.isEmpty()) item(key = "act-empty") {
                Text(tr(R.string.s_belum_ada_perubahan_setiap_perubahan_32886), style = SwType.small, color = c.ink2)
            }
            items(actions, key = { it.id }, contentType = { "action" }) { a -> ActionRow(vm, a, names[a.routerId] ?: tr(R.string.s_router_terhapus_52f64)) }
        }
    }
}

/** Kartu "Laporan monitoring" V4. [s] null = belum dimuat (kerangka setinggi isi akhir). */
@Composable
private fun RangeReportCard(s: RangeSummary?, hours: Int, onHours: (Int) -> Unit, onExport: (ReportFormat?, Boolean) -> Unit) {
    val c = Sw.c
    Module(tr(R.string.s_laporan_monitoring_e7c58), source = s?.lastT?.let { tr(R.string.s_data_s_d_8e02e, Fmt.hm(it)) }, contentPadding = false) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Led(s?.status ?: Status.off, size = 14.dp)
            if (s == null) Skeleton(height = 22.dp, widthFraction = 0.5f)
            else Text(s.verdict + (s.reasons.firstOrNull()?.let { ", " + it.second } ?: ""), style = SwType.hero, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    s == null -> tr(R.string.s_memuat_4f4ae)
                    s.samples == 0 -> tr(R.string.s_belum_ada_sampel_terakhir_sampel_c801c, RangeSummary.spanText(hours))
                    else -> tr(R.string.s_dipantau_sampel_cc186, RangeSummary.spanText(hours), Fmt.hm(s.firstT ?: s.from), Fmt.hm(s.lastT ?: s.to), Fmt.int(s.samples.toLong()))
                },
                style = SwType.body, color = c.ink2, modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Segmented(RangeSummary.RANGES.map { it.second }, RangeSummary.RANGES.indexOfFirst { it.first == hours }) { onHours(RangeSummary.RANGES[it].first) }
        }
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricBox(tr(R.string.s_puncak_wan_9beaa), SwIcon.traffic, Category.traffic, s?.wanPeakBps?.let { Fmt.bpsParts(it.toLong()) }, s?.wanPct, s?.wanStatus ?: Status.off, s == null, Modifier.weight(1f).fillMaxHeight())
                MetricBox(tr(R.string.s_cpu_rata_3b45e), SwIcon.cpu, Category.cpu, s?.cpuAvg?.let { "${it.toInt()}" to "%" }, s?.cpuAvg?.toInt(), s?.cpuStatus ?: Status.off, s == null, Modifier.weight(1f).fillMaxHeight())
            }
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricBox(tr(R.string.s_client_maks_e6ae9), SwIcon.clients, Category.client, s?.clientsMax?.let { Fmt.int(it.toLong()) to "" }, null, Status.normal, s == null, Modifier.weight(1f).fillMaxHeight())
                MetricBox(tr(R.string.s_ping_rata_31f49), SwIcon.latency, Category.latency, s?.pingAvgMs?.let { "${it.toInt()}" to "ms" }, null, s?.pingStatus ?: Status.off, s == null, Modifier.weight(1f).fillMaxHeight())
            }
        }
        if (s != null && s.samples > 0) {
            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwButton("PDF", { onExport(ReportFormat.pdf, false) }, Modifier.weight(1f), kind = BtnKind.Primary, icon = SwIcon.download, fill = true)
                SwButton("CSV", { onExport(ReportFormat.csv, false) }, Modifier.weight(1f), icon = SwIcon.table, fill = true)
                SwButton(tr(R.string.s_bagikan_afec6), { onExport(null, true) }, Modifier.weight(1f), icon = SwIcon.share, fill = true)
            }
        } else Spacer(Modifier.height(14.dp))
    }
}

/** Kotak metrik: ikon pastel + label, angka besar, meter HANYA bila persennya diketahui. */
@Composable
private fun MetricBox(label: String, icon: SwIcon, cat: Category, value: Pair<String, String>?, pct: Int?, status: Status, loading: Boolean, modifier: Modifier) {
    val c = Sw.c
    Column(
        modifier.clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule, SwShapes.inner).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconBox(icon, cat)
            Lbl(label)
        }
        when {
            loading -> Skeleton(height = 21.dp, widthFraction = 0.5f)
            value == null -> Text("–", style = SwType.bigNumber, color = c.ink3)
            else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (status == Status.warn || status == Status.crit) Led(status)
                BigValue(value.first, value.second.ifBlank { null }, if (status == Status.off || status == Status.ok) Status.normal else status)
            }
        }
        if (pct != null) SegmentMeter(pct, status)
    }
}

/** Kontrol segmen kecil (2J/24J/7H). */
@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = Sw.c
    Row(
        Modifier.clip(SwShapes.chip).background(c.paper).border(1.dp, c.rule, SwShapes.chip).padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Text(
                o, style = SwType.mono.copy(fontWeight = FontWeight.SemiBold), color = if (sel) c.ink else c.ink3,
                modifier = Modifier.clip(SwShapes.chip).background(if (sel) c.card else c.paper)
                    .clickable(role = Role.RadioButton) { onSelect(i) }
                    .semantics { this.selected = sel }
                    .heightIn(min = 32.dp).padding(horizontal = 9.dp, vertical = 8.dp),
            )
        }
    }
}

/** Pola log V4: pill jumlah (pastel kategori topik), ikon, template, lalu baris terbaru saat dibuka (150 ms). */
@Composable
private fun LogPatternCard(patterns: List<LogPattern>?, hours: Int) {
    val c = Sw.c
    Module(tr(R.string.s_pola_log_bfa75), source = if (patterns.isNullOrEmpty()) RangeSummary.spanText(hours) else tr(R.string.s_ketuk_untuk_detail_753f3), contentPadding = false) {
        when {
            patterns == null -> Box(Modifier.padding(horizontal = 14.dp)) { SkeletonRows(3) }
            patterns.isEmpty() -> Text(
                tr(R.string.s_belum_ada_log_tersimpan_untuk_aab34, RangeSummary.spanText(hours)),
                style = SwType.small, color = c.ink2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
            else -> patterns.forEachIndexed { i, p ->
                if (i > 0) HRule()
                LogPatternRow(p)
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun LogPatternRow(p: LogPattern) {
    val c = Sw.c
    var open by rememberSaveable(p.template) { mutableStateOf(false) }
    val t = (p.topics + " " + p.template).lowercase()
    val (cat, icon) = when {
        "ppp" in t -> Category.uptime to SwIcon.plug
        "interface" in t || "link" in t -> Category.traffic to SwIcon.alert
        "account" in t || "login" in t || "user" in t -> Category.client to SwIcon.key
        else -> Category.cpu to SwIcon.log
    }
    val rot by animateFloatAsState(if (open) 180f else 0f, tween(150), label = "chev")
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) tr(R.string.s_tutup_06cde) else tr(R.string.s_buka_a82a3)) { open = !open }
                .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Pill("× ${Fmt.int(p.count.toLong())}", cat, Modifier.widthIn(min = 48.dp))
            SwIconView(icon, Modifier.padding(top = 1.dp))
            Column(Modifier.weight(1f)) {
                Text(p.template, style = SwType.title, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(tr(R.string.s_terakhir_9f5d5, Fmt.hm(p.last)) + (p.topics.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), style = SwType.small, color = c.ink3, maxLines = 1)
            }
            SwIconView(SwIcon.chevron, Modifier.graphicsLayer { rotationZ = rot }, tone = IconTone.mute)
        }
        AnimatedVisibility(open, enter = expandVertically(tween(150)) + fadeIn(tween(150)), exit = shrinkVertically(tween(150)) + fadeOut(tween(150))) {
            Column(
                Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp).fillMaxWidth()
                    .clip(SwShapes.chip).background(c.paper).border(1.dp, c.rule, SwShapes.chip).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                p.examples.forEach { (time, msg) -> Text("${Fmt.hm(time)} · $msg", style = SwType.monoSmall, color = c.ink2) }
            }
        }
    }
}

@Composable
private fun ActionRow(vm: AppViewModel, a: ActionEntity, routerName: String) {
    val c = Sw.c
    var open by remember { mutableStateOf(false) }
    val st = when (a.status) { "ok" -> Status.ok; "err" -> Status.crit; "timeout" -> Status.warn; "undone" -> Status.off; else -> Status.warn }
    Module(
        a.type.replace('_', ' ').uppercase(), source = Fmt.dayHm(a.executedAt ?: a.createdAt), tapeStatus = st,
        footer = if (a.type.startsWith("crud_")) {
            // Bagian 6: aksi berjaring pengaman. Masih menunggu OK → buka lembar hitung mundur.
            val waiting = a.status == "ok" && a.reversible && a.undoneAt == null && (a.expiresAt ?: 0) > System.currentTimeMillis()
            if (waiting) ({
                Text(tr(R.string.s_menunggu_ok_s_d_33fe0, Fmt.hm(a.expiresAt!!)), style = SwType.monoSmall, color = c.warn, modifier = Modifier.weight(1f))
                SwButton(tr(R.string.s_buka_a82a3), { vm.resumeSafe(a.id) }, small = true, kind = BtnKind.Primary)
            }) else null
        } else if (a.status == "ok" && a.reversible && a.undoneAt == null && a.undoOf == null) ({
            Text(a.expiresAt?.let { tr(R.string.s_dibatalkan_otomatis_1f5f1, Fmt.hm(it)) } ?: "", style = SwType.monoSmall, color = c.ink3, modifier = Modifier.weight(1f))
            SwButton(tr(R.string.s_batalkan_dbe47), { vm.undo(a.id) }, small = true)
        }) else null,
    ) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.padding(vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Led(st)
                Text(a.target, style = SwType.title, color = c.ink, modifier = Modifier.weight(1f))
                Tape(routerName.uppercase(), line = true)
            }
            if (a.resultMessage.isNotBlank()) Text(a.resultMessage, style = SwType.small, color = if (st == Status.crit) c.crit else c.ink2, modifier = Modifier.padding(top = 4.dp))
            if (a.undoneAt != null) Text(tr(R.string.s_dibatalkan_7d96a, Fmt.dayHm(a.undoneAt)), style = SwType.monoSmall, color = c.ink3)
            if (open) CodeBlock(a.commandPreview, Modifier.padding(top = 6.dp))
            else Text(tr(R.string.s_ketuk_untuk_melihat_perintah_42704), style = SwType.monoSmall, color = c.ink3, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
