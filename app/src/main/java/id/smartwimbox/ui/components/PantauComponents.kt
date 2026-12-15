package id.smartwimbox.ui.components

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openui.annotations.OpenUIComponent
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.SwField
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.theme.Category
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import id.smartwimbox.ui.theme.pastel
import id.smartwimbox.ui.theme.text

// Komponen Pantau V4 (Prompt B/C) dan ClientPicker (Prompt D). Props = bentuk hasil tool (PRD §26.2).

/** Kotak galat di dalam kartu + Coba lagi. Tidak ada loading tanpa batas: galat selalu punya tindakan. */
@Composable
private fun CardError(text: String, onRetry: () -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        ResultBox(Status.crit, tr(R.string.s_tidak_bisa_membaca_router_01608), text)
        SwButton(tr(R.string.s_coba_lagi_3a4d2), onRetry, Modifier.padding(top = 8.dp), small = true, icon = SwIcon.refresh)
    }
}

/** Kotak sel V4: latar paper, garis rule, radius 10. */
@Composable
private fun CellBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = Sw.c
    Column(
        modifier.clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule, SwShapes.inner).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

@Composable
private fun SkeletonCells(n: Int, height: Int = 92) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(n) { Skeleton(Modifier.weight(1f), height = height.dp) }
    }
}

private fun sysIcon(key: String): Pair<SwIcon, Category> = when (key) {
    "cpu" -> SwIcon.cpu to Category.cpu
    "mem" -> SwIcon.memory to Category.client
    "uptime" -> SwIcon.uptime to Category.uptime
    "temp" -> SwIcon.temp to Category.traffic
    else -> SwIcon.router to Category.neutral
}

/**
 * Kartu Sistem di Pantau: CPU, memori, uptime, suhu (bila dilaporkan board), lalu board · versi · IP router.
 * Status tiap metrik dihitung app dengan ambang tetap dan selalu disertai angka.
 *
 * @param info hasil utuh tool `system_info` (mis. `s` dari `s = Query("system_info", {}, ..., 4)`)
 */
@OpenUIComponent
@Composable
fun SystemCard(info: SystemCardInfo, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    val clip = LocalClipboardManager.current
    Module(tr(R.string.s_sistem_991f3), source = info.source, modifier = modifier, icon = SwIcon.router) {
        when {
            info.cells.isEmpty() && info.error.isNotBlank() -> CardError(info.error) { host.retry() }
            info.cells.isEmpty() -> SkeletonCells(2)
            else -> {
                SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
                if (info.error.isNotBlank()) Text(tr(R.string.s_data_terakhir_a34f8, info.error), style = SwType.small, color = c.crit, modifier = Modifier.padding(bottom = 4.dp))
                val perRow = if (info.cells.size == 4) 2 else info.cells.size.coerceAtMost(3)
                Column(Modifier.padding(top = 2.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    info.cells.chunked(perRow).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { cell -> SysCellBox(cell, Modifier.weight(1f)) }
                            repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
        val line = listOf(info.board, info.version, info.host).filter { it.isNotBlank() }.joinToString(" · ")
        if (line.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(line, style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (info.host.isNotBlank()) {
                    // Menyalin IP router saja. Tidak pernah ada kata sandi atau kunci di kartu ini.
                    Box(
                        Modifier.size(48.dp).clickable(role = Role.Button, onClickLabel = tr(R.string.s_salin_ip_router_0e28b)) { clip.setText(AnnotatedString(info.host)) }
                            .semantics { contentDescription = tr(R.string.s_salin_ip_router_0e28b) },
                        contentAlignment = Alignment.Center,
                    ) { SwIconView(SwIcon.copy, size = 18.dp, tone = IconTone.mute) }
                }
            }
        }
    }
}

@Composable
private fun SysCellBox(cell: SysCell, modifier: Modifier) {
    val c = Sw.c
    val (icon, cat) = sysIcon(cell.key)
    CellBox(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconBox(icon, cat)
            Lbl(cell.label.uppercase(), Modifier.weight(1f))
            if (cell.status == Status.warn || cell.status == Status.crit) Led(cell.status)
        }
        BigValue(cell.value, cell.unit.ifBlank { null }, if (cell.status == Status.warn || cell.status == Status.crit) cell.status else Status.normal)
        if (cell.sub.isNotBlank()) Text(cell.sub, style = SwType.source, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (cell.pct >= 0) SegmentMeter(cell.pct, if (cell.status == Status.ok) Status.normal else cell.status, Modifier.padding(top = 2.dp))
    }
}

/**
 * Kartu Client & jaringan: jumlah client online, total trafik WAN, ping rata-rata (dari kartu Ping).
 *
 * @param info hasil utuh tool `network_summary`
 */
@OpenUIComponent
@Composable
fun NetworkCard(info: NetworkInfo, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    Module(tr(R.string.s_client_jaringan_93a23), source = info.source, modifier = modifier, icon = SwIcon.clients) {
        when {
            info.cells.isEmpty() && info.error.isNotBlank() -> CardError(info.error) { host.retry() }
            info.cells.isEmpty() -> SkeletonCells(3, 104)
            else -> Row(Modifier.padding(top = 2.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                info.cells.forEach { cell ->
                    val (icon, cat) = when (cell.key) { "clients" -> SwIcon.clients to Category.client; "wan" -> SwIcon.traffic to Category.traffic; else -> SwIcon.latency to Category.uptime }
                    CellBox(Modifier.weight(1f)) {
                        IconBox(icon, cat)
                        BigValue(cell.value, cell.unit.ifBlank { null }, if (cell.status == Status.warn || cell.status == Status.crit) cell.status else Status.normal)
                        Lbl(cell.label.uppercase())
                        if (cell.sub.isNotBlank()) Text(cell.sub, style = SwType.source, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private enum class Series { semua, unduh, unggah }

/**
 * Kartu Trafik terbesar: interface/VLAN dengan throughput tertinggi (otomatis, dengan histeresis) atau yang
 * dikunci pengguna; angka unduh/unggah + puncak, grafik 60 detik, selektor interface.
 *
 * @param info hasil utuh tool `traffic_live`
 */
@OpenUIComponent
@Composable
fun TrafficLiveCard(info: TrafficLiveInfo, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    var series by rememberSaveable { mutableStateOf(Series.semua) }
    var moreOpen by remember { mutableStateOf(false) }
    Module(
        tr(R.string.s_trafik_8614d), heading = info.name.ifBlank { null }, source = null, modifier = modifier, icon = SwIcon.traffic,
        trailing = {
            if (info.kind.isNotBlank()) Text(info.kind, style = SwType.source, color = c.ink3, modifier = Modifier.clip(SwShapes.tape).background(c.paper).padding(horizontal = 5.dp, vertical = 1.dp))
            if (info.name.isNotBlank()) Pill(tr(R.string.s_live_65c82), Category.cpu)
        },
    ) {
        when {
            info.name.isBlank() && info.error.isNotBlank() -> { CardError(info.error) { host.retry() }; return@Module }
            info.name.isBlank() -> { Skeleton(Modifier.padding(vertical = 8.dp), height = 190.dp); return@Module }
        }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        // Selektor: 4 teratas + Lainnya; saat dikunci ada chip Otomatis untuk melepas.
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            if (info.locked) item(key = "auto") { IfaceChipView(tr(R.string.s_otomatis_33a0b), false) { host.selectIface(null) } }
            items(info.top, key = { it.name }) { ch -> IfaceChipView(ch.name, ch.name == info.name) { host.selectIface(ch.name) } }
            if (info.all.size > info.top.size) item(key = "more") { IfaceChipView(tr(R.string.s_lainnya_844f8), false) { moreOpen = true } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DirBox(tr(R.string.s_unduh_bb7ab), info.rxText, info.rxPeakText, c.okFill, Modifier.weight(1f))
            DirBox(tr(R.string.s_unggah_7bdee), info.txText, info.txPeakText, c.warnFill, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Lbl(if (info.locked) tr(R.string.s_60_dtk_dikunci_4c119) else tr(R.string.s_60_dtk_otomatis_4dedf), Modifier.weight(1f))
            SeriesToggle(series) { series = it }
        }
        LiveAreaChart(
            info.t, info.rx, info.tx, showRx = series != Series.unggah, showTx = series != Series.unduh,
            modifier = Modifier.fillMaxWidth().height(132.dp).padding(top = 6.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(info.source, style = SwType.source, color = c.ink3, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            SwButton(tr(R.string.s_tanya_ai_soal_ini_6f603), { host.ask(tr(R.string.s_kenapa_trafik_tinggi_2e494, info.name)) }, small = true, icon = SwIcon.tanya)
        }
        if (info.error.isNotBlank()) Text(tr(R.string.s_pembacaan_terakhir_gagal_bfdb5, info.error), style = SwType.small, color = c.crit, modifier = Modifier.padding(bottom = 6.dp))
    }
    if (moreOpen) IfaceSheet(info.all, info.name, { moreOpen = false }) { host.selectIface(it); moreOpen = false }
}

@Composable
private fun IfaceChipView(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Sw.c
    Text(
        text, style = if (selected) SwType.buttonSm else SwType.chip, color = if (selected) c.paper else c.ink, maxLines = 1,
        modifier = Modifier.clip(SwShapes.chip).background(if (selected) c.ink else c.card).border(1.dp, if (selected) c.ink else c.rule, SwShapes.chip)
            .clickable(role = Role.Button) { onClick() }.heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 9.dp),
    )
}

@Composable
private fun DirBox(label: String, value: String, peak: String, swatch: Color, modifier: Modifier) {
    val c = Sw.c
    CellBox(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(10.dp).clip(SwShapes.led).background(swatch))
            Lbl(label.uppercase())
        }
        val parts = value.split(' ')
        BigValue(parts.firstOrNull().orEmpty().ifBlank { "–" }, parts.getOrNull(1))
        Text(if (peak.isNotBlank()) tr(R.string.s_puncak_72c37, peak) else tr(R.string.s_puncak_c3ca5), style = SwType.source, color = c.ink3)
    }
}

@Composable
private fun SeriesToggle(selected: Series, onSelect: (Series) -> Unit) {
    val c = Sw.c
    Row(Modifier.clip(SwShapes.chip).background(c.paper).border(1.dp, c.rule, SwShapes.chip).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(Series.semua to tr(R.string.s_semua_42c76), Series.unduh to tr(R.string.s_unduh_bb7ab), Series.unggah to tr(R.string.s_unggah_7bdee)).forEach { (s, l) ->
            val sel = s == selected
            Text(
                l, style = SwType.monoSmall.copy(fontWeight = FontWeight.SemiBold), color = if (sel) c.ink else c.ink3,
                modifier = Modifier.clip(SwShapes.chip).background(if (sel) c.card else c.paper).clickable(role = Role.RadioButton) { onSelect(s) }
                    .heightIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Grafik area dua garis 60 detik. Digambar dengan drawWithCache: path dihitung ulang hanya saat data atau
 * ukuran berubah; sumbu Y otomatis dengan label satuan, sumbu X -60s..skrg.
 */
@Composable
private fun LiveAreaChart(t: List<Double>, rx: List<Double>, tx: List<Double>, showRx: Boolean, showTx: Boolean, modifier: Modifier) {
    val c = Sw.c
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = SwType.monoSmall.fontFamily, fontSize = 10.sp, color = c.ink3)
    Box(
        modifier.clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule2, SwShapes.inner).drawWithCache {
            val left = 36.dp.toPx(); val right = size.width - 8.dp.toPx(); val top = 8.dp.toPx(); val bottom = size.height - 18.dp.toPx()
            val vis = buildList { if (showRx) addAll(rx); if (showTx) addAll(tx) }
            val maxV = niceMax(vis.maxOrNull() ?: 0.0)
            fun x(sec: Double) = (right - (sec / 60.0) * (right - left)).toFloat()
            fun y(v: Double) = (bottom - (v / maxV) * (bottom - top)).toFloat()
            fun line(vals: List<Double>): Path = Path().apply { vals.indices.forEach { i -> if (i == 0) moveTo(x(t[i]), y(vals[i])) else lineTo(x(t[i]), y(vals[i])) } }
            val rxLine = if (t.size >= 2 && rx.size == t.size) line(rx) else null
            val txLine = if (t.size >= 2 && tx.size == t.size) line(tx) else null
            val rxArea = rxLine?.let { Path().apply { addPath(it); lineTo(x(t.last()), bottom); lineTo(x(t.first()), bottom); close() } }
            val yLabels = listOf(maxV, maxV / 2, 0.0).map { v -> measurer.measure(axisBps(v), labelStyle) to y(v) }
            val xLabels = listOf(60.0 to "-60s", 30.0 to "-30s", 0.0 to "skrg").map { (s, l) -> measurer.measure(l, labelStyle) to x(s) }
            val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
            onDrawBehind {
                yLabels.forEach { (tl, yy) ->
                    drawLine(c.rule, Offset(left, yy), Offset(right, yy), 1.dp.toPx(), pathEffect = if (yy < bottom - 1) dash else null)
                    drawText(tl, topLeft = Offset(left - tl.size.width - 6.dp.toPx(), yy - tl.size.height / 2))
                }
                xLabels.forEachIndexed { i, (tl, xx) ->
                    val dx = when (i) { 0 -> 0f; 2 -> -tl.size.width.toFloat(); else -> -tl.size.width / 2f }
                    drawText(tl, topLeft = Offset(xx + dx, bottom + 3.dp.toPx()))
                }
                if (showRx && rxArea != null) drawPath(rxArea, c.okFill.copy(alpha = 0.12f))
                if (showRx && rxLine != null) drawPath(rxLine, c.okFill, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
                if (showTx && txLine != null) drawPath(txLine, c.warnFill, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
                if (showRx && rx.isNotEmpty() && t.isNotEmpty()) drawCircle(c.okFill, 3.5.dp.toPx(), Offset(x(t.last()), y(rx.last())))
                if (showTx && tx.isNotEmpty() && t.isNotEmpty()) drawCircle(c.warnFill, 3.5.dp.toPx(), Offset(x(t.last()), y(tx.last())))
            }
        }.semantics { contentDescription = tr(R.string.s_grafik_trafik_60_detik_7b017) },
    )
}

/** Label sumbu ringkas: 2G, 500M, 1,5M, 800k (lebar label tetap pendek supaya tidak terpotong). */
internal fun axisBps(v: Double): String {
    if (v <= 0) return "0"
    fun n(x: Double) = if (x >= 10 || x == Math.floor(x)) "%.0f".format(x) else "%.1f".format(id.smartwimbox.domain.Fmt.ID, x)
    return when {
        v >= 1e9 -> n(v / 1e9) + "G"
        v >= 1e6 -> n(v / 1e6) + "M"
        v >= 1e3 -> n(v / 1e3) + "k"
        else -> n(v)
    }
}

/** Batas atas sumbu: 1/2/5 × 10^n di atas nilai maksimum (minimal 1). */
internal fun niceMax(v: Double): Double {
    if (v <= 0) return 1.0
    val exp = Math.pow(10.0, Math.floor(Math.log10(v)))
    val f = v / exp
    val n = when { f <= 1 -> 1.0; f <= 2 -> 2.0; f <= 5 -> 5.0; else -> 10.0 }
    return n * exp
}

@Composable
private fun IfaceSheet(all: List<IfaceChip>, current: String, onClose: () -> Unit, onPick: (String) -> Unit) {
    val c = Sw.c
    var q by remember { mutableStateOf("") }
    SwSheet(tr(R.string.s_pilih_interface_10652), onClose) {
        SwField(tr(R.string.s_cari_interface_321c9), q, { q = it }, placeholder = tr(R.string.s_mis_ether1_vlan_b279a))
        val shown = all.filter { q.isBlank() || it.name.contains(q.trim(), true) || it.kind.contains(q.trim(), true) }
        shown.forEachIndexed { i, ch ->
            if (i > 0) HRule()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(ch.name) }.heightIn(min = 52.dp).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(ch.name, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(ch.kind, "↓ ${ch.rxText.ifBlank { "–" }} · ↑ ${ch.txText.ifBlank { "–" }}").filter { it.isNotBlank() }.joinToString(" · "), style = SwType.source, color = c.ink3)
                }
                if (ch.name == current) Pill(tr(R.string.s_dipilih_f78fe), Category.cpu)
            }
        }
        if (shown.isEmpty()) Text(tr(R.string.s_tidak_ada_interface_yang_cocok_b4a5e), style = SwType.small, color = c.ink3, modifier = Modifier.padding(vertical = 12.dp))
    }
}

// ---------------- Ping ----------------

private val DASHES = listOf<FloatArray?>(null, floatArrayOf(10f, 6f), floatArrayOf(2f, 5f), floatArrayOf(10f, 4f, 2f, 4f))

/**
 * Kartu Ping rata-rata: grafik 10 menit (satu garis per target, dibedakan warna seri DAN gaya garis, label di
 * ujung), lalu satu baris per target: LED, nama + alamat, ms terakhir, rata-rata, loss, label lokal.
 * Ping dijalankan dari router, bukan dari HP (kecuali fallback yang diberi label "dari HP").
 *
 * @param info hasil utuh tool `ping_live`
 */
@OpenUIComponent
@Composable
fun PingChartCard(info: PingLiveInfo, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    Module(
        tr(R.string.s_ping_rata_rata_bcd9c), source = info.windowText.ifBlank { null }, modifier = modifier, icon = SwIcon.latency,
        trailing = {
            if (info.rows.isNotEmpty()) Pill(tr(R.string.s_live_65c82), Category.cpu)
            Text(
                tr(R.string.s_atur_278ea), style = SwType.buttonSm, color = c.ink,
                modifier = Modifier.clip(SwShapes.chip).border(1.dp, c.rule, SwShapes.chip).clickable(role = Role.Button, onClickLabel = tr(R.string.s_atur_target_ping_3539b)) { host.editPingTargets() }
                    .heightIn(min = 32.dp).padding(horizontal = 10.dp, vertical = 7.dp),
            )
        },
        footer = if (host.dashboardMode) null else ({
            Text(info.source, style = SwType.source, color = c.ink3, modifier = Modifier.weight(1f))
            SwButton(tr(R.string.s_ping_ulang_9d81e), { host.pingNow() }, small = true, icon = SwIcon.refresh)
        }),
    ) {
        when {
            info.rows.isEmpty() && info.error.isNotBlank() -> { CardError(info.error) { host.pingNow() }; return@Module }
            info.rows.isEmpty() -> { Skeleton(Modifier.padding(vertical = 8.dp), height = 120.dp); SkeletonRows(3); return@Module }
        }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        if (info.note.isNotBlank()) ResultBox(Status.warn, tr(R.string.s_dari_hp_bukan_router_914b8), info.note, Modifier.padding(bottom = 8.dp))
        if (info.error.isNotBlank()) Text(tr(R.string.s_siklus_terakhir_gagal_52250, info.error), style = SwType.small, color = c.crit, modifier = Modifier.padding(bottom = 6.dp))
        PingLines(info.series, Modifier.fillMaxWidth().height(132.dp))
        Spacer(Modifier.height(6.dp))
        info.rows.forEachIndexed { i, r ->
            if (i > 0) HRule()
            PingRowView(r, i)
        }
        if (host.dashboardMode) Text(info.source, style = SwType.source, color = c.ink3, modifier = Modifier.padding(vertical = 6.dp))
    }
}

@Composable
private fun SeriesSwatch(index: Int) {
    val c = Sw.c
    val color = c.series.getOrElse(index % c.series.size.coerceAtLeast(1)) { c.ink }
    val dash = DASHES[index % DASHES.size]
    Box(Modifier.width(18.dp).height(10.dp).drawWithCache {
        onDrawBehind { drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(), pathEffect = dash?.let { PathEffect.dashPathEffect(it) }) }
    })
}

@Composable
private fun PingRowView(r: PingTargetRow, index: Int) {
    val c = Sw.c
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Led(r.status)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SeriesSwatch(index)
                Text(r.target, style = SwType.mono, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                listOfNotNull(r.address.ifBlank { null }, tr(R.string.s_rata_ms_c751e, r.avgText), tr(R.string.s_loss_64ec0, r.lossPct)).joinToString(" · "),
                style = SwType.source, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (r.note.isNotBlank()) Text(r.note, style = SwType.source, color = c.ink2)
        }
        Column(horizontalAlignment = Alignment.End) {
            BigValue(r.lastText, if (r.lastText == "–") null else "ms", if (r.status == Status.ok) Status.normal else r.status, mid = true)
            Text(
                r.label, style = SwType.monoSmall.copy(fontWeight = FontWeight.SemiBold), color = c.text(r.status),
                modifier = Modifier.clip(SwShapes.chip).border(1.dp, c.rule, SwShapes.chip).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** Grafik multi-garis ping 10 menit. Nilai -1 = tidak ada balasan → celah (bukan nol). */
@Composable
private fun PingLines(series: List<PingSeries>, modifier: Modifier) {
    val c = Sw.c
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = SwType.monoSmall.fontFamily, fontSize = 10.sp, color = c.ink3)
    Box(
        modifier.clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule2, SwShapes.inner).drawWithCache {
            val left = 36.dp.toPx(); val top = 8.dp.toPx(); val bottom = size.height - 18.dp.toPx()
            val labelW = 64.dp.toPx(); val right = size.width - labelW
            val n = 60
            val maxV = niceMax(series.flatMap { s -> s.points.filter { it >= 0 } }.maxOrNull() ?: 0.0)
            fun x(i: Int, count: Int) = right - ((count - 1 - i).toFloat() / (n - 1)) * (right - left)
            fun y(v: Double) = (bottom - (v / maxV) * (bottom - top)).toFloat()
            val paths = series.mapIndexed { si, s ->
                val p = Path(); var pen = false
                s.points.forEachIndexed { i, v ->
                    if (v < 0) { pen = false } else {
                        val xx = x(i, s.points.size); val yy = y(v)
                        if (pen) p.lineTo(xx, yy) else { p.moveTo(xx, yy); pen = true }
                    }
                }
                val lastIdx = s.points.indexOfLast { it >= 0 }
                val end = if (lastIdx >= 0) Offset(x(lastIdx, s.points.size), y(s.points[lastIdx])) else null
                Triple(p, end, measurer.measure(s.target.take(12), labelStyle.copy(color = c.series.getOrElse(si % c.series.size.coerceAtLeast(1)) { c.ink })))
            }
            val yLabels = listOf(maxV, maxV / 2, 0.0).map { v -> measurer.measure(if (v == 0.0) "0" else "${fmtNum(v)}ms", labelStyle) to y(v) }
            val xLabels = listOf(0 to "-10m", 30 to "-5m", 59 to "skrg").map { (i, l) -> measurer.measure(l, labelStyle) to x(i, n) }
            // Label ujung garis disusun dari atas ke bawah dengan jarak minimal satu tinggi label (tidak bertumpuk).
            val labelYs = run {
                val idx = paths.indices.filter { paths[it].second != null }.sortedBy { paths[it].second!!.y }
                var prev = -1e9f
                idx.map { i ->
                    val h = paths[i].third.size.height.toFloat()
                    val want = (paths[i].second!!.y - h / 2).coerceAtLeast(prev + h)
                    prev = want
                    i to want.coerceIn(0f, size.height - h)
                }
            }
            val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
            onDrawBehind {
                yLabels.forEach { (tl, yy) ->
                    drawLine(c.rule, Offset(left, yy), Offset(right, yy), 1.dp.toPx(), pathEffect = if (yy < bottom - 1) dash else null)
                    drawText(tl, topLeft = Offset(left - tl.size.width - 4.dp.toPx(), yy - tl.size.height / 2))
                }
                xLabels.forEachIndexed { i, (tl, xx) ->
                    val dx = when (i) { 0 -> 0f; 2 -> -tl.size.width.toFloat(); else -> -tl.size.width / 2f }
                    drawText(tl, topLeft = Offset(xx + dx, bottom + 3.dp.toPx()))
                }
                paths.forEachIndexed { si, (p, _, _) ->
                    val color = c.series.getOrElse(si % c.series.size.coerceAtLeast(1)) { c.ink }
                    val d = DASHES[si % DASHES.size]
                    drawPath(p, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = d?.let { PathEffect.dashPathEffect(it) }))
                }
                labelYs.forEach { (i, yy) ->
                    val (_, end, label) = paths[i]
                    drawText(label, topLeft = Offset(end!!.x + 4.dp.toPx(), yy))
                }
            }
        }.semantics { contentDescription = tr(R.string.s_grafik_ping_rata_rata_10_fa313) },
    )
}

// ---------------- ClientPicker ----------------

/**
 * Daftar akun PPPoE yang nama atau komentarnya mengandung kata pencarian, untuk dipilih satu.
 * Pakai untuk "cek budi", "cari budi melati" dengan hasil tool `search_clients`. Jangan menebak nama lengkap.
 *
 * @param title judul dari hasil tool (`c.title`)
 * @param rows akun yang cocok (`c.rows`), maksimal 8
 * @param total jumlah semua yang cocok (`c.total`)
 * @param source asal data (`c.source`)
 * @param note catatan dari hasil tool (`c.note`)
 * @param query kata yang dicari (`c.query`)
 * @param detail detail client bila tepat satu yang cocok (`c.detail`)
 */
@OpenUIComponent
@Composable
fun ClientPicker(
    title: String,
    rows: List<ClientMatch> = emptyList(),
    total: Int = 0,
    source: String = "",
    note: String = "",
    query: String = "",
    detail: ClientInfo? = null,
    modifier: Modifier = Modifier,
) {
    val c = Sw.c
    val host = LocalSwHost.current
    if (detail != null && rows.size == 1 && total == 1) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (note.isNotBlank()) Text(note, style = SwType.small, color = c.ink2)
            ClientDetailCard(detail.name, detail.profile, detail.online, detail.fields, detail.status, detail.suggestions)
        }
        return
    }
    Module(tr(R.string.s_client_1bdd7), heading = title.ifBlank { null }, source = source, modifier = modifier, contentPadding = false) {
        if (rows.isEmpty()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                if (note.isBlank()) SkeletonRows(3) else {
                    Text(note, style = SwType.body, color = c.ink)
                    CmdRow(listOf(tr(R.string.s_cari_dengan_kata_lain_6eb04)), { host.prefill("cari ") }, Modifier.padding(top = 8.dp))
                }
            }
            return@Module
        }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        if (note.isNotBlank()) Text(note, style = SwType.small, color = c.ink2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        rows.forEachIndexed { i, r ->
            if (i > 0) HRule()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr(R.string.s_pilih_a175a, r.name)) { host.rowAction(RowAction.detail, r.name) }
                    .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Led(if (r.state == ClientState.online) Status.ok else Status.off)
                Column(Modifier.weight(1f)) {
                    Text(
                        if (r.matchedIn == "nama") highlighted(r.name, r.hl) else AnnotatedString(r.name),
                        style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (r.matchedIn == "komentar" && r.text.isNotBlank()) {
                        Text(highlighted(r.text, r.hl), style = SwType.small, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val stateText = when (r.state) { ClientState.online -> "online"; ClientState.offline -> "offline"; ClientState.disabled -> "disabled" }
                    Text(
                        listOf(stateText, r.profile, r.address).filter { it.isNotBlank() }.joinToString(" · "),
                        style = SwType.source, color = if (r.state == ClientState.disabled) c.crit else c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                SwButton(tr(R.string.s_pilih_e1379), { host.rowAction(RowAction.detail, r.name) }, small = true)
            }
        }
        val more = total - rows.size
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            if (more > 0) Text(tr(R.string.s_dan_lainnya_ee973, Fmt.int(more)), style = SwType.small, color = c.ink2)
            if (query.isNotBlank() && (more > 0 || rows.size > 3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    CmdChip(tr(R.string.s_online_saja_81cc0), { host.searchClients(query, onlineOnly = true, prefix = false) }, icon = SwIcon.clients)
                    CmdChip(tr(R.string.s_diawali_5870a, query.take(16)), { host.searchClients(query, onlineOnly = false, prefix = true) }, icon = SwIcon.search)
                }
            }
        }
    }
}

/** Tebalkan bagian yang cocok. [hl] = pasangan [awal, akhir) dari hasil tool. */
private fun highlighted(text: String, hl: List<Int>): AnnotatedString = buildAnnotatedString {
    append(text)
    hl.chunked(2).forEach { p ->
        if (p.size == 2 && p[0] in 0..text.length && p[1] in p[0]..text.length) addStyle(SpanStyle(fontWeight = FontWeight.ExtraBold), p[0], p[1])
    }
}

/** Baris password secret: tersamar; dibaca dari router hanya saat Tampilkan diketuk, disembunyikan lagi 30 dtk. */
@Composable
internal fun SecretPasswordRow(name: String) {
    val c = Sw.c
    val host = LocalSwHost.current
    var shown by remember(name) { mutableStateOf<String?>(null) }
    var loading by remember(name) { mutableStateOf(false) }
    var failed by remember(name) { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(shown) { if (shown != null) { kotlinx.coroutines.delay(30_000); shown = null } }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("password", style = SwType.monoSmall, color = c.ink3, modifier = Modifier.width(96.dp))
        Text(
            when { shown != null -> shown!!.ifEmpty { "(kosong)" }; failed -> tr(R.string.s_tidak_bisa_dibaca_1d065); else -> "••••••••" },
            style = SwType.mono, color = if (failed) c.crit else c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        SwButton(
            if (shown != null) tr(R.string.s_sembunyikan_3876f) else tr(R.string.s_tampilkan_8b412),
            {
                if (shown != null) shown = null else {
                    loading = true; failed = false
                    host.revealSecret(name) { p -> loading = false; if (p == null) failed = true else shown = p }
                }
            },
            small = true, loading = loading, icon = SwIcon.eye,
        )
    }
}
