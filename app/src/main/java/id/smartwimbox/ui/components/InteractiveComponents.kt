package id.smartwimbox.ui.components

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIIsStreaming
import com.openui.compose.OpenUIActionPlan
import com.openui.compose.OpenUIChildren
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.delay

// Komponen interaktif untuk jawaban agent (ADR-022): aksi satu ketukan, kartu live yang bisa dimuat ulang di
// tempat (Action([@Run(q)])), baris yang bisa diketuk/dibuka. Semua hanya membaca atau membuka fitur app.

/** Jalankan satu tombol: run1/run2 (muat ulang kartu), fitur app, atau tanya lanjutan. */
internal fun runAction(a: ActionItem, host: SwHost, run1: OpenUIActionPlan?, run2: OpenUIActionPlan?) {
    when {
        a.run == 1 && run1 != null -> run1()
        a.run == 2 && run2 != null -> run2()
        a.feature.isBlank() || a.feature == "ask" -> host.ask(a.value.ifBlank { a.label })
        else -> host.feature(a.feature, a.value)
    }
}

/** Status "memuat ulang" lokal: aktif sejak tombol ditekan sampai data [key] berubah (maks 10 dtk). */
@Composable
internal fun rememberRefreshing(key: Any?): Pair<Boolean, () -> Unit> {
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(key) { on = false }
    LaunchedEffect(on) { if (on) { delay(10_000); on = false } }
    return on to { on = true }
}

/**
 * Baris tombol aksi yang langsung berguna sesuai keluhan (1 ketukan). Tiap tombol: `{label, run}` untuk memuat
 * ulang kartu yang sama (run=1 → run1, run=2 → run2, mis. `Action([@Run(pg)])`), atau `{label, feature, value}`
 * untuk fitur app: start_monitor (value menit), make_report (value jam), ping_now, open_tab (pantau|riwayat|router),
 * ask (value = pertanyaan lanjutan, mis. "Lihat client terdampak"). Maksimal 4 tombol.
 *
 * @param actions 1–4 tombol
 * @param run1 aksi untuk tombol run=1, mis. `Action([@Run(pg)])`
 * @param run2 aksi untuk tombol run=2
 */
@OpenUIComponent
@Composable
fun ActionRow(actions: List<ActionItem>, run1: OpenUIActionPlan? = null, run2: OpenUIActionPlan? = null, modifier: Modifier = Modifier) {
    val host = LocalSwHost.current
    val streaming = LocalOpenUIIsStreaming.current
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        actions.take(4).forEachIndexed { i, a ->
            SwButton(a.label, { runAction(a, host, run1, run2) }, small = true, kind = if (i == 0) BtnKind.Primary else BtnKind.Default,
                enabled = !streaming, icon = iconFor(a))
        }
    }
}

private fun iconFor(a: ActionItem): SwIcon? = when {
    a.run > 0 -> SwIcon.refresh
    a.feature == "start_monitor" -> SwIcon.pantau
    a.feature == "make_report" -> SwIcon.report
    a.feature == "ping_now" -> SwIcon.latency
    else -> null
}

/**
 * Hasil ping/jangkauan per target dari router, terisi sendiri saat hasil datang (kerangka → angka). Ketuk baris =
 * buka detail (loss, catatan, riwayat). "Ping ulang" memuat ulang kartu ini (bukan pesan baru).
 * Pakai dengan Query("ping_host", ...) atau Query("reach_check", ...).
 *
 * @param title judul kartu
 * @param rows hasil per target dari tool (`pg.rows`)
 * @param source asal data dari tool
 * @param onRefresh `Action([@Run(pg)])` untuk tombol "Ping ulang"
 */
@OpenUIComponent
@Composable
fun PingPanel(title: String, rows: List<LatencyRow> = emptyList(), source: String = "", onRefresh: OpenUIActionPlan? = null, modifier: Modifier = Modifier) {
    val c = Sw.c
    val (refreshing, startRefresh) = rememberRefreshing(rows)
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Module(title = tr(R.string.s_ping_6b68e), heading = title, source = source, modifier = modifier, contentPadding = false,
        footer = onRefresh?.let { r -> { SwButton(if (refreshing) tr(R.string.s_memuat_4f4ae) else tr(R.string.s_ping_ulang_9d81e), { startRefresh(); r() }, small = true, icon = SwIcon.refresh, loading = refreshing, enabled = !refreshing) } }) {
        if (rows.isEmpty()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr(R.string.s_ping_dari_router_berjalan_hasil_c6633), style = SwType.small, color = c.ink3)
                Skeleton(widthFraction = 0.8f); Skeleton(widthFraction = 0.6f)
            }
            return@Module
        }
        rows.forEachIndexed { i, r ->
            if (i > 0) HRule()
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr(R.string.s_detail_c5e64, r.target)) { open = if (open == r.target) null else r.target }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(r.status)
                    Text(r.target, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(if (r.rttText == "–") "–" else "${r.rttText} ms", style = SwType.mono, color = c.ink)
                    Text(tr(R.string.s_loss_64ec0, r.lossPct), style = SwType.monoSmall, color = if (r.lossPct > 0) c.warn else c.ink3)
                }
                if (open == r.target) {
                    if (r.note.isNotBlank()) Text(r.note, style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 4.dp))
                    if (r.points.size >= 2) Sparkline(r.points.map { it.toDouble() }, Modifier.fillMaxWidth().height(28.dp).padding(top = 6.dp))
                    else Text(tr(R.string.s_riwayat_belum_cukup_untuk_grafik_f64aa), style = SwType.small, color = c.ink3, modifier = Modifier.padding(top = 4.dp))
                } else if (r.note.isNotBlank()) Text(r.note, style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun NetCheckCard(kind: String, title: String, rows: List<NetRow>, summary: String, source: String, onRefresh: OpenUIActionPlan?, emptyText: String, modifier: Modifier) {
    val c = Sw.c
    val (refreshing, startRefresh) = rememberRefreshing(rows)
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Module(title = kind, heading = title.ifBlank { kind }, source = source, modifier = modifier, contentPadding = false,
        footer = onRefresh?.let { r -> { SwButton(if (refreshing) tr(R.string.s_memuat_4f4ae) else tr(R.string.s_tes_lagi_ba289), { startRefresh(); r() }, small = true, icon = SwIcon.refresh, loading = refreshing, enabled = !refreshing) } }) {
        if (rows.isEmpty()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(emptyText, style = SwType.small, color = c.ink3)
                Skeleton(widthFraction = 0.75f)
            }
            return@Module
        }
        if (summary.isNotBlank()) Text(summary, style = SwType.small, color = c.ink2, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        rows.forEachIndexed { i, r ->
            if (i > 0 || summary.isNotBlank()) HRule()
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr(R.string.s_bukti_61ea7, r.host)) { open = if (open == r.host) null else r.host }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Led(r.status)
                    Text(r.host, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(r.value, style = SwType.mono, color = c.ink, maxLines = 1)
                    SwIconView(SwIcon.chevron, size = 14.dp, tone = IconTone.mute)
                }
                if (open == r.host && r.detail.isNotBlank()) Text(r.detail, style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * Hasil tes DNS dari router per host (waktu resolve, IP, galat). Ketuk baris = bukti. "Tes lagi" memuat ulang
 * kartu ini. Pakai dengan Query("dns_check", {hosts: [...]}, ...).
 *
 * @param title judul (`d.title`)
 * @param rows hasil per host (`d.rows`)
 * @param summary kesimpulan dari tool (`d.summary`)
 * @param source asal data
 * @param onRefresh `Action([@Run(d)])`
 */
@OpenUIComponent
@Composable
fun DnsCheck(title: String, rows: List<NetRow> = emptyList(), summary: String = "", source: String = "", onRefresh: OpenUIActionPlan? = null, modifier: Modifier = Modifier) =
    NetCheckCard("DNS", title, rows, summary, source, onRefresh, tr(R.string.s_tes_dns_dari_router_berjalan_87904), modifier)

/**
 * Hasil cek blokir di router per host (firewall filter/raw, address-list, layer7, DNS static). Ketuk baris =
 * aturan yang cocok. "Tes lagi" memuat ulang kartu ini. Pakai dengan Query("block_check", {hosts: [...]}, ...).
 *
 * @param title judul (`b.title`)
 * @param rows hasil per host (`b.rows`)
 * @param summary kesimpulan dari tool (`b.summary`)
 * @param source asal data
 * @param onRefresh `Action([@Run(b)])`
 */
@OpenUIComponent
@Composable
fun BlockCheck(title: String, rows: List<NetRow> = emptyList(), summary: String = "", source: String = "", onRefresh: OpenUIActionPlan? = null, modifier: Modifier = Modifier) =
    NetCheckCard(tr(R.string.s_blokir_67a8a), title, rows, summary, source, onRefresh, tr(R.string.s_memeriksa_firewall_dan_dns_static_489db), modifier)

/**
 * Daftar interface dengan LED, peran (WAN/uplink/akses/port kosong), dan trafik sekarang. Ketuk baris = grafik
 * trafik live 60 dtk dalam lembar. 5 teratas + "Lihat semua". Pakai dengan Query("interface_list", {filter: "down"}, ..., 5).
 *
 * @param title judul (`i.title`)
 * @param rows baris dari tool (`i.rows`)
 * @param total jumlah semua baris (`i.total`)
 * @param source asal data
 */
@OpenUIComponent
@Composable
fun InterfaceList(title: String, rows: List<IfaceRow> = emptyList(), total: Int = 0, source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    var all by rememberSaveable { mutableStateOf(false) }
    Module(title = tr(R.string.s_interface_7b4db), heading = title, source = source, modifier = modifier, contentPadding = false,
        footer = if (total > rows.size || (rows.size > 5 && !all)) ({
            SwButton(if (all) tr(R.string.s_ringkas_58467) else tr(R.string.s_lihat_semua_62d40, total), { if (total > rows.size) host.feature("open_tab", "router") else all = !all }, small = true)
        }) else null) {
        if (rows.isEmpty()) { Box(Modifier.padding(12.dp)) { EmptyOrSkeleton(tr(R.string.s_tidak_ada_interface_yang_cocok_b4a5e)) }; return@Module }
        (if (all) rows else rows.take(5)).forEachIndexed { i, r ->
            if (i > 0) HRule()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = tr(R.string.s_grafik_live_d26e3, r.name)) { host.feature("open_iface", r.name) }
                    .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Led(r.status)
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(r.stateText, r.role, r.type).filter { it.isNotBlank() }.joinToString(" · ") + if (!r.relevant) tr(R.string.s_tidak_relevan_8e5d6) else "",
                        style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("↓ ${r.rxText}", style = SwType.monoSmall, color = c.ink2)
                    Text("↑ ${r.txText}", style = SwType.monoSmall, color = c.ink2)
                }
                SwIconView(SwIcon.chevron, size = 14.dp, tone = IconTone.mute)
            }
        }
    }
}

/**
 * Satu angka yang bergerak sendiri (pakai Query dengan refreshInterval): label, nilai, satuan, status, keterangan.
 * Pakai dengan Query("conn_stats", {}, ..., 15) atau angka lain dari tool.
 *
 * @param label nama angka
 * @param value nilai berformat dari tool
 * @param unit satuan
 * @param status status dari tool
 * @param sub keterangan pendek dari tool
 * @param source asal data
 */
@OpenUIComponent
@Composable
fun LiveMetric(label: String, value: String = "", unit: String = "", status: Status = Status.off, sub: String = "", source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    Row(
        modifier.fillMaxWidth().clip(SwShapes.module).background(c.card).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Led(status, blink = value.isBlank())
        Column(Modifier.weight(1f)) {
            Text(label, style = SwType.label, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (value.isBlank()) Skeleton(widthFraction = 0.25f)
        else Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = SwType.midNumber, color = c.ink)
            if (unit.isNotBlank()) Text(" $unit", style = SwType.unit, color = c.ink2)
        }
    }
}

/**
 * Sparkline live di dalam kartu (tren kecil). Pakai dengan Query("traffic_trend", {...}, ..., 60).
 *
 * @param title judul pendek
 * @param points titik dari tool (`t.points`)
 * @param unit satuan dari tool (`t.unit`)
 */
@OpenUIComponent
@Composable
fun MiniTrend(title: String, points: List<Point> = emptyList(), unit: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    Column(modifier.fillMaxWidth().clip(SwShapes.module).background(c.card).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = SwType.label, color = c.ink3, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            points.lastOrNull()?.let { Text("${fmtNum(it.v)} $unit", style = SwType.mono, color = c.ink) }
        }
        if (points.size < 2) Skeleton(height = 28.dp) else Sparkline(points.map { it.v }, Modifier.fillMaxWidth().height(32.dp))
    }
}

/**
 * Ganti tampilan tanpa pesan baru (mis. Semua / Down / Teratas). Jumlah label = jumlah anak; satu anak tampil.
 *
 * @param labels label tiap tab, 2–4
 * @param children satu komponen per tab, urut sama dengan labels
 */
@OpenUIComponent
@Composable
fun Segmented(labels: List<String>, children: OpenUIChildren, modifier: Modifier = Modifier) {
    val c = Sw.c
    var sel by rememberSaveable { mutableIntStateOf(0) }
    val n = minOf(labels.size, children.size)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().clip(SwShapes.button).background(c.paper).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            labels.take(n.coerceAtLeast(1)).forEachIndexed { i, l ->
                Box(
                    Modifier.weight(1f).heightIn(min = 40.dp).clip(SwShapes.button).background(if (i == sel) c.card else c.paper)
                        .clickable(role = Role.Tab) { sel = i }.padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(l, style = SwType.chip, color = if (i == sel) c.ink else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (n > 0) children[sel.coerceIn(0, n - 1)].Content(Modifier.fillMaxWidth())
    }
}

/**
 * Bagian yang bisa dibuka-tutup untuk detail panjang (tertutup bawaan).
 *
 * @param title judul baris
 * @param children isi saat dibuka
 */
@OpenUIComponent
@Composable
fun Expandable(title: String, children: OpenUIChildren, modifier: Modifier = Modifier) {
    val c = Sw.c
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(SwShapes.button).clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = SwType.title, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (open) tr(R.string.s_tutup_06cde) else tr(R.string.s_buka_a82a3), style = SwType.buttonSm, color = c.ink2)
            Spacer(Modifier.width(4.dp))
        }
        if (open) children()
    }
}
