package id.smartwimbox.ui.components

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.LocalOpenUIIsStreaming
import com.openui.compose.OpenUIActionPlan
import com.openui.compose.OpenUIChildren
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.domain.report.ReportRequest
import androidx.compose.foundation.layout.RowScope
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import id.smartwimbox.ui.theme.bg
import id.smartwimbox.ui.theme.fill
import id.smartwimbox.ui.theme.text

// Komponen @OpenUIComponent. Aturan (DESIGN.md §2, PRD §26.6):
// - Props hanya data + `status`. Tidak ada warna/ukuran/ikon dari model.
// - Parameter terpenting di depan, ≤ 6 props, default konstanta.
// - Data kosong saat streaming → kerangka; data kosong setelah selesai → teks "tidak ada data".

private val verdictWords = mapOf(
    Status.ok to tr(R.string.s_sehat_fbdef), Status.normal to tr(R.string.s_sehat_fbdef), Status.warn to tr(R.string.s_waspada_1cd6c),
    Status.crit to tr(R.string.s_ada_masalah_c668d), Status.off to tr(R.string.s_tidak_tersedia_fc2b9),
)

@Composable
internal fun EmptyOrSkeleton(empty: String) {
    if (LocalOpenUIIsStreaming.current) SkeletonRows(2)
    else Text(empty, style = SwType.small, color = Sw.c.ink3, modifier = Modifier.padding(vertical = 10.dp))
}

/** Tombol Unduh + Bagikan laporan (gaya tombol app). Disembunyikan saat jawaban masih streaming. */
@Composable
internal fun RowScope.ReportButtons(req: ReportRequest) {
    val host = LocalSwHost.current
    if (LocalOpenUIIsStreaming.current) return
    SwButton(tr(R.string.s_unduh_bb7ab), { host.exportReport(req, share = false) }, small = true)
    Spacer(Modifier.width(8.dp))
    SwButton(tr(R.string.s_bagikan_afec6), { host.exportReport(req, share = true) }, small = true)
}

/**
 * Vonis di awal jawaban: satu kata status besar, satu kalimat, 2–3 fakta, dan tombol lanjutan.
 * Pakai sebagai komponen pertama untuk pertanyaan status ("router aman?", "kondisi router").
 *
 * @param verdict kalimat vonis satu baris, dari hasil tool (mis. `ov.verdict`)
 * @param status status keseluruhan dari hasil tool (mis. `ov.status`)
 * @param summary keterangan pendek di bawah vonis, dari hasil tool
 * @param facts 2–3 fakta dari hasil tool (mis. `ov.facts`)
 * @param actions 1–3 pertanyaan lanjutan; diketuk = dikirim sebagai pesan berikutnya
 * @param buttons 1–3 tombol aksi LANGSUNG di vonis (bentuk sama dengan ActionRow: `{label, run}` atau `{label, feature, value}`)
 * @param run1 aksi untuk tombol run=1, mis. `Action([@Run(pg)])` (muat ulang kartu tanpa pesan baru)
 * @param run2 aksi untuk tombol run=2
 */
@OpenUIComponent
@Composable
fun VerdictHero(
    verdict: String,
    status: Status = Status.normal,
    summary: String = "",
    facts: List<Fact> = emptyList(),
    actions: List<String> = emptyList(),
    buttons: List<ActionItem> = emptyList(),
    run1: OpenUIActionPlan? = null,
    run2: OpenUIActionPlan? = null,
    modifier: Modifier = Modifier,
) {
    val c = Sw.c
    val host = LocalSwHost.current
    val streaming = LocalOpenUIIsStreaming.current
    // Kartu hero V4: LED 14 + vonis, sub-baris, lalu 3 fakta berkotak ikon pastel (kategori, bukan status).
    Column(
        modifier.fillMaxWidth().cardShadow(c.shadow).clip(SwShapes.module).background(c.card).border(1.dp, c.rule, SwShapes.module)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (verdict.isBlank()) {
            Skeleton(height = 24.dp, widthFraction = 0.6f); Skeleton(widthFraction = 0.85f)
            return@Column
        }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Led(status, size = 14.dp)
            Text(verdict, style = SwType.hero, color = c.ink, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
            // Kata status selalu ada (warna bukan satu-satunya penanda).
            Tape(verdictWords[status] ?: "", status = status.takeIf { it == Status.ok || it == Status.warn || it == Status.crit }, line = status == Status.normal || status == Status.off)
        }
        if (summary.isNotBlank()) Text(summary, style = SwType.body, color = c.ink2)
        if (facts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                facts.take(3).forEach { f -> FactBox(f, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
        if (buttons.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            buttons.take(3).forEachIndexed { i, b -> SwButton(b.label, { runAction(b, host, run1, run2) }, small = true, kind = if (i == 0) BtnKind.Primary else BtnKind.Default, enabled = !streaming) }
        }
        if (actions.isNotEmpty()) CmdRow(actions, { host.ask(it) }, enabled = !streaming)
        if (!streaming && buttons.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) { ReportButtons(ReportRequest.Dashboard) }
    }
}

/** Kategori fakta dari labelnya (client/trafik/CPU/uptime). Hanya memilih pastel + ikon, bukan status. */
internal fun categoryOf(label: String): Pair<id.smartwimbox.ui.theme.Category, SwIcon> {
    val l = label.lowercase()
    return when {
        "client" in l || "online" in l || "sesi" in l || "ppp" in l -> id.smartwimbox.ui.theme.Category.client to SwIcon.clients
        "wan" in l || "trafik" in l || "rx" in l || "tx" in l || "unduh" in l || "unggah" in l || "↓" in l || "↑" in l -> id.smartwimbox.ui.theme.Category.traffic to SwIcon.traffic
        "cpu" in l || "beban" in l || "mem" in l || "ram" in l || "suhu" in l -> id.smartwimbox.ui.theme.Category.cpu to SwIcon.cpu
        "uptime" in l -> id.smartwimbox.ui.theme.Category.uptime to SwIcon.uptime
        "ping" in l || "latens" in l || "loss" in l -> id.smartwimbox.ui.theme.Category.latency to SwIcon.latency
        "log" in l -> id.smartwimbox.ui.theme.Category.log to SwIcon.log
        else -> id.smartwimbox.ui.theme.Category.neutral to SwIcon.gauge
    }
}

/** Kotak fakta V4: latar paper, kotak ikon pastel, angka besar, label mono. */
@Composable
internal fun FactBox(f: Fact, modifier: Modifier = Modifier) {
    val c = Sw.c
    val (cat, icon) = categoryOf(f.label)
    // "337 client" → angka "337" + satuan kecil "client"; teks panjang (mis. "tidak tersedia") tetap kecil.
    val num = Regex("^([\\d.,]+)\\s*(.*)$").find(f.value.trim())
    Column(
        modifier.clip(SwShapes.inner).background(c.paper).border(1.dp, c.rule, SwShapes.inner).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconBox(icon, cat)
        if (num != null) BigValue(num.groupValues[1], num.groupValues[2].ifBlank { null }, f.status)
        else Text(f.value, style = SwType.title, color = c.text(f.status), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Lbl(f.label)
    }
}

/**
 * Catatan serah terima "sejak terakhir kamu buka": jam, LED, kejadian, tombol tindak lanjut.
 * Pakai untuk "ada apa sejak semalam?" dengan hasil tool `brief`.
 *
 * @param since teks waktu mulai, mis. "Sejak kemarin 22:10"
 * @param events kejadian dari hasil tool (`b.events`)
 * @param router nama router
 */
@OpenUIComponent
@Composable
fun BriefCard(since: String, events: List<BriefEvent> = emptyList(), router: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    Module(
        title = tr(R.string.s_brief_230e0), heading = since, source = router.ifBlank { null }, modifier = modifier, contentPadding = false,
        footer = if (events.isEmpty()) null else ({ ReportButtons(ReportRequest.Brief) }),
    ) {
        if (events.isEmpty()) {
            Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_belum_ada_data_sejak_pengecekan_97707)) }
        }
        events.forEachIndexed { i, e ->
            if (i > 0) HRule()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.Top) {
                Text(e.time, style = SwType.monoSmall, color = c.ink3, modifier = Modifier.width(44.dp).padding(top = 2.dp))
                Led(e.status, Modifier.padding(top = 1.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.text, style = SwType.small.copy(fontSize = SwType.body.fontSize), color = c.ink)
                    if (e.action.isNotBlank()) {
                        Text(
                            e.action, style = SwType.buttonSm.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline), color = c.ink,
                            modifier = Modifier.heightIn(min = 40.dp).clickable(role = Role.Button) { host.ask(e.action) }.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Strip angka ringkasan (CPU, client online, trafik WAN, uptime). 2–6 angka, tiga per baris.
 * Pakai untuk "kondisi router" bersama VerdictHero.
 *
 * @param title judul modul, singkat
 * @param items angka dari hasil tool (mis. `ov.stats`)
 * @param source asal data dari hasil tool (mis. `ov.source`)
 */
@OpenUIComponent
@Composable
fun StatGrid(title: String, items: List<Stat> = emptyList(), source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    Module(title = title, source = source, modifier = modifier, contentPadding = false) {
        if (items.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_data_belum_tersedia_58b09)) }; return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        items.take(6).chunked(3).forEachIndexed { r, chunk ->
            if (r > 0) HRule()
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                chunk.forEachIndexed { i, s ->
                    if (i > 0) VRule()
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (s.status != Status.normal) Led(s.status)
                            Lbl(s.label)
                        }
                        BigValue(s.value, s.unit, s.status)
                    }
                }
                repeat(3 - chunk.size) { VRule(); Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * Daftar client atau interface diurutkan menurut trafik, dengan meter persen terhadap batas.
 * Pakai untuk "siapa yang makan bandwidth", "interface mana yang penuh", "siapa yang putus-sambung".
 * Baris bisa diketuk untuk aksi.
 *
 * @param title judul modul, singkat
 * @param rows baris dari hasil tool (mis. `top.rows`), jangan diisi manual
 * @param source asal data dari hasil tool (mis. `top.source`)
 * @param rowActions aksi per baris yang ditawarkan: detail, limit, disconnect, diagnose (untuk client PPPoE)
 * @param footer catatan kecil di bawah tabel dari hasil tool (mis. `top.note`)
 */
@OpenUIComponent
@Composable
fun TrafficTable(
    title: String,
    rows: List<TrafficRow> = emptyList(),
    source: String = "",
    rowActions: List<RowAction> = emptyList(),
    footer: String = "",
    modifier: Modifier = Modifier,
) {
    val c = Sw.c
    val host = LocalSwHost.current
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val actions = if (host.readOnly) rowActions.filter { it == RowAction.detail || it == RowAction.diagnose } else rowActions
    Module(
        title = title, source = source, modifier = modifier, contentPadding = false,
        footer = if (footer.isBlank()) null else ({ Text(footer, style = SwType.source, color = c.ink3) }),
    ) {
        if (rows.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_tidak_ada_baris_untuk_ditampilkan_a3316)) }; return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        rows.forEachIndexed { i, r ->
            if (i > 0) HRule()
            val isOpen = open == r.name && actions.isNotEmpty()
            Row(
                Modifier.fillMaxWidth()
                    .background(if (isOpen) c.paper else c.card)
                    .clickable(enabled = actions.isNotEmpty(), role = Role.Button) { open = if (isOpen) null else r.name }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${i + 1}".padStart(2, '0'), style = SwType.monoSmall, color = c.ink3, modifier = Modifier.width(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // LED hanya untuk status yang berarti; baris normal tanpa LED (warna = status, bukan dekorasi).
                        if (r.status != Status.normal) Led(r.status)
                        Text(r.name, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (r.badge.isNotBlank()) Text(r.badge, style = SwType.source, color = c.ink3, modifier = Modifier.clip(SwShapes.tape).background(c.paper).padding(horizontal = 5.dp, vertical = 1.dp))
                    }
                    // Meter hanya bila persen terhadap batas diketahui (pct 0 = batas tidak diketahui → angka saja).
                    if (r.pct > 0) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SegmentMeter(r.pct, r.status, Modifier.weight(1f))
                            Text("${r.pct}%", style = SwType.monoSmall, color = c.text(r.status), modifier = Modifier.width(34.dp))
                        }
                    }
                    if (r.detail.isNotBlank()) Text(r.detail, style = SwType.source, color = c.ink3, modifier = Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(12.dp))
                Text(r.valueText, style = SwType.midNumber, color = c.text(r.status), maxLines = 1)
            }
            if (isOpen) {
                // Baris aksi V4: tombol sama lebar dengan ikon. Batasi/Putus membuka ConfirmSheet (plan_action),
                // tidak pernah langsung menulis. Sematkan hanya menyimpan pertanyaan ke Pantau.
                // Urutan V4: Detail, Batasi, Sematkan; aksi lain (Diagnosa, Putus) di baris berikutnya, 3 per baris.
                val order = listOf(RowAction.detail, RowAction.limit, RowAction.diagnose, RowAction.disconnect)
                val specs: List<Triple<String, SwIcon, () -> Unit>> = buildList {
                    actions.sortedBy { order.indexOf(it) }.forEach { a ->
                        add(Triple(
                            when (a) { RowAction.detail -> tr(R.string.s_detail_7c9a7); RowAction.limit -> tr(R.string.s_batasi_d376c); RowAction.disconnect -> tr(R.string.s_putus_9e2db); RowAction.diagnose -> tr(R.string.s_diagnosa_ee9d5) },
                            when (a) { RowAction.detail -> SwIcon.client; RowAction.limit -> SwIcon.gauge; RowAction.disconnect -> SwIcon.plug; RowAction.diagnose -> SwIcon.search },
                        ) { host.rowAction(a, r.name) })
                    }
                    if (!host.dashboardMode) add(minOf(size, 2), Triple(tr(R.string.s_sematkan_6fb4b), SwIcon.pin) { host.pin("cek ${r.name}") })
                }
                Column(
                    Modifier.fillMaxWidth().background(c.paper).padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    specs.chunked(3).forEach { rowSpecs ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowSpecs.forEach { (label, icon, onClick) ->
                                SwButton(
                                    label, onClick, Modifier.weight(1f), small = true, fill = true, icon = icon,
                                    kind = when (label) { tr(R.string.s_batasi_d376c) -> BtnKind.Ink; tr(R.string.s_putus_9e2db) -> BtnKind.Danger; else -> BtnKind.Default },
                                )
                            }
                            repeat(3 - rowSpecs.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Detail satu client PPPoE: profile, status sesi, alamat, uptime, queue, log terakhir.
 * Pakai untuk "cek budi", "detail client X" dengan hasil tool `client_detail`.
 *
 * @param name nama client dari hasil tool (`cl.name`)
 * @param profile profile PPP dari hasil tool
 * @param online sedang online atau tidak, dari hasil tool
 * @param fields baris kunci-nilai dari hasil tool (`cl.fields`)
 * @param status status client dari hasil tool
 * @param suggestions nama mirip bila client tidak ditemukan (`cl.suggestions`)
 */
@OpenUIComponent
@Composable
fun ClientDetailCard(
    name: String,
    profile: String = "",
    online: Boolean = false,
    fields: List<Fact> = emptyList(),
    status: Status = Status.off,
    suggestions: List<String> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val c = Sw.c
    val host = LocalSwHost.current
    Module(title = tr(R.string.s_client_1bdd7), heading = name, source = if (online) "online" else "offline", tapeStatus = null, modifier = modifier,
        footer = if (name.isBlank() || fields.isEmpty() || host.readOnly) null else ({
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SwButton(tr(R.string.s_diagnosa_ee9d5), { host.rowAction(RowAction.diagnose, name) }, small = true)
                if (online) SwButton(tr(R.string.s_batasi_d376c), { host.rowAction(RowAction.limit, name) }, small = true, kind = BtnKind.Ink)
            }
        }),
    ) {
        if (fields.isEmpty() && suggestions.isEmpty()) { EmptyOrSkeleton(tr(R.string.s_client_tidak_ditemukan_9e96a)); return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Led(status)
            Text(if (online) tr(R.string.s_online_c3e83) else tr(R.string.s_offline_e01fa), style = SwType.title, color = c.text(status))
            if (profile.isNotBlank()) Tape(profile, line = true)
        }
        fields.forEach { KvRow(it.label, it.value, c.text(it.status)) }
        // Password hanya dibaca saat diminta (tombol Tampilkan), tidak pernah ada di props atau hasil tool.
        if (name.isNotBlank() && fields.any { it.label == "secret" && (it.value == "aktif" || it.value == "disabled") }) SecretPasswordRow(name)
        if (suggestions.isNotEmpty()) {
            Text(tr(R.string.s_mungkin_maksudmu_29147), style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
            CmdRow(suggestions.map { "cek $it" }, { host.ask(it) })
        }
    }
}

/**
 * Hasil diagnosa langkah demi langkah dengan tombol perbaikan per cek.
 * Pakai untuk "kenapa client X tidak konek" dengan hasil tool `diagnose_client`.
 *
 * @param title judul, dari hasil tool (`dx.title`)
 * @param checks daftar cek berurutan dari hasil tool (`dx.checks`)
 * @param summary kesimpulan penyebab paling mungkin, dari hasil tool (`dx.summary`)
 * @param source asal data dari hasil tool
 * @param onRecheck opsional `Action([@Run(d)])`: tombol "Cek lagi" memuat ulang daftar ini di tempat
 */
@OpenUIComponent
@Composable
fun DiagnosisChecklist(title: String, checks: List<Check> = emptyList(), summary: String = "", source: String = "", onRecheck: OpenUIActionPlan? = null, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    var open by rememberSaveable { mutableStateOf<Int?>(null) }
    val (refreshing, startRefresh) = rememberRefreshing(checks)
    Module(
        title = tr(R.string.s_diagnosa_ee9d5), heading = title, source = source, modifier = modifier, contentPadding = false,
        footer = if (checks.isEmpty()) null else ({
            if (onRecheck != null) SwButton(if (refreshing) tr(R.string.s_memuat_4f4ae) else tr(R.string.s_cek_lagi_24a32), { startRefresh(); onRecheck() }, small = true, icon = SwIcon.refresh, loading = refreshing, enabled = !refreshing)
            ReportButtons(ReportRequest.Diagnosis(title))
        }),
    ) {
        if (checks.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_belum_ada_hasil_cek_a193c)) }; return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        checks.forEachIndexed { i, ck ->
            if (i > 0) HRule()
            val expandable = ck.evidence.isNotBlank() || ck.detail.length > 90
            Row(Modifier.fillMaxWidth().then(if (expandable) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = tr(R.string.s_bukti_d2276)) { open = if (open == i) null else i } else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
                Text("${i + 1}".padStart(2, '0'), style = SwType.monoSmall, color = c.ink3, modifier = Modifier.width(22.dp).padding(top = 2.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Led(ck.status)
                        Text(ck.label, style = SwType.title.copy(fontSize = SwType.chip.fontSize * 1.08f), color = c.ink)
                    }
                    if (ck.detail.isNotBlank()) Text(ck.detail, style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 2.dp),
                        maxLines = if (open == i) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    if (open == i && ck.evidence.isNotBlank()) Text(ck.evidence, style = SwType.monoSmall, color = c.ink2,
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth().clip(SwShapes.chip).background(c.paper).padding(8.dp))
                    else if (expandable) Text(tr(R.string.s_ketuk_untuk_bukti_4348d), style = SwType.monoSmall, color = c.ink3, modifier = Modifier.padding(top = 2.dp))
                }
                if (ck.fixAction.isNotBlank() && !host.readOnly) {
                    Spacer(Modifier.width(8.dp))
                    SwButton(ck.fixLabel.ifBlank { tr(R.string.s_perbaiki_74280) }, { host.fix(ck.fixAction, ck.target) }, small = true, kind = BtnKind.Ink)
                }
            }
        }
        if (summary.isNotBlank()) {
            Box(Modifier.fillMaxWidth().background(c.paper)) {
                HRule()
                Text(summary, style = SwType.small, color = c.ink2, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
            }
        }
    }
}

/**
 * Latensi dan packet loss dari router ke satu atau beberapa target, dengan sparkline.
 * Pakai untuk "ping ke 8.8.8.8", "latency ke luar" dengan hasil tool `ping_host`.
 *
 * @param title judul modul
 * @param rows hasil per target dari tool (`png.rows`)
 * @param source asal data dari hasil tool
 */
@OpenUIComponent
@Composable
fun LatencyCard(title: String, rows: List<LatencyRow> = emptyList(), source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    Module(title = tr(R.string.s_ping_6b68e), heading = title, source = source, modifier = modifier, contentPadding = false) {
        if (rows.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_belum_ada_hasil_ping_b02c8)) }; return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        rows.forEachIndexed { i, r ->
            if (i > 0) HRule()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Led(r.status)
                        Text(r.target, style = SwType.mono, color = c.ink)
                    }
                    Text(tr(R.string.s_loss_64ec0, r.lossPct), style = SwType.source, color = if (r.lossPct > 0) c.text(r.status) else c.ink3)
                }
                if (r.points.size >= 2) Sparkline(r.points.map { it.toDouble() }, Modifier.width(80.dp).height(30.dp).padding(horizontal = 8.dp))
                BigValue(r.rttText, "ms", r.status, mid = true)
            }
        }
    }
}

/**
 * Status host yang dipantau netwatch router (up/down).
 * Pakai untuk "host mana yang down" dengan hasil tool `netwatch_status`.
 *
 * @param title judul modul
 * @param rows host dari hasil tool (`nw.rows`)
 * @param source asal data dari hasil tool
 */
@OpenUIComponent
@Composable
fun HostStatusList(title: String, rows: List<HostRow> = emptyList(), source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    Module(title = tr(R.string.s_netwatch_36794), heading = title, source = source, modifier = modifier, contentPadding = false) {
        if (rows.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_tidak_ada_host_netwatch_9a2ed)) }; return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        rows.forEachIndexed { i, r ->
            if (i > 0) HRule()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Led(r.status)
                Column(Modifier.weight(1f)) {
                    Text(r.host, style = SwType.mono, color = c.ink)
                    if (r.comment.isNotBlank()) Text(r.comment, style = SwType.source, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(when (r.status) { Status.ok -> "up"; Status.crit -> "down"; else -> "?" }, style = SwType.title, color = c.text(r.status))
                if (r.since.isNotBlank()) Text(r.since, style = SwType.source, color = c.ink3)
            }
        }
    }
}

/**
 * Log yang dikelompokkan per pola (bukan daftar mentah), dengan jumlah dan histogram kecil.
 * Pakai untuk "ada yang aneh di log?", "kenapa semalam banyak yang putus" dengan hasil tool `log_insight`.
 *
 * @param title judul modul (`li.title`)
 * @param groups pola log dari hasil tool (`li.groups`)
 * @param summary ringkasan dan cakupan data dari hasil tool (`li.summary`)
 * @param source asal data dari hasil tool
 */
@OpenUIComponent
@Composable
fun LogInsight(title: String, groups: List<LogGroup> = emptyList(), summary: String = "", source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    var open by remember { mutableStateOf<Int?>(null) }
    Module(
        title = "Log", heading = title, source = source, modifier = modifier, contentPadding = false,
        footer = if (groups.isEmpty()) null else ({ ReportButtons(ReportRequest.LogInsight(title)) }),
    ) {
        if (groups.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_tidak_ada_pola_log_yang_e8149)) } }
        else SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        groups.forEachIndexed { i, g ->
            if (i > 0) HRule()
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { open = if (open == i) null else i }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Led(g.status)
                        Text(g.template, style = SwType.title.copy(fontSize = SwType.chip.fontSize * 1.08f), color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("${g.count}×", style = SwType.source, color = c.ink3, modifier = Modifier.padding(top = 3.dp, start = 22.dp))
                }
                Spacer(Modifier.width(10.dp))
                Histogram(g.histogram, g.status, Modifier.width(66.dp).height(26.dp))
            }
            if (open == i) {
                Column(Modifier.fillMaxWidth().background(c.paper).padding(start = 34.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (g.example.isNotBlank()) Text(g.example, style = SwType.monoSmall, color = c.ink2)
                    if (g.action.isNotBlank()) CmdChip(g.action, { host.ask(g.action) })
                }
            }
        }
        if (summary.isNotBlank()) {
            HRule()
            Text(summary, style = SwType.small, color = c.ink2, modifier = Modifier.fillMaxWidth().background(c.paper).padding(horizontal = 12.dp, vertical = 10.dp))
        }
    }
}

/**
 * Beberapa baris log terakhir apa adanya (sudah disaring dari rahasia).
 * Pakai untuk "log terakhir", "log ppp" dengan hasil tool `recent_logs`.
 *
 * @param title judul modul
 * @param lines baris log dari hasil tool (`lg.lines`)
 * @param source asal data dari hasil tool
 */
@OpenUIComponent
@Composable
fun LogTail(title: String, lines: List<LogLine> = emptyList(), source: String = "", modifier: Modifier = Modifier) {
    val c = Sw.c
    Module(title = "Log", heading = title, source = source, modifier = modifier, contentPadding = false) {
        if (lines.isEmpty()) { Box(Modifier.padding(horizontal = 12.dp)) { EmptyOrSkeleton(tr(R.string.s_tidak_ada_log_yang_cocok_7ac89)) }; return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        lines.forEachIndexed { i, l ->
            if (i > 0) HRule()
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Top) {
                Text(l.time, style = SwType.monoSmall, color = c.ink3, modifier = Modifier.width(44.dp).padding(top = 1.dp))
                Led(l.status, Modifier.padding(top = 1.dp))
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.message, style = SwType.monoSmall, color = c.ink)
                    if (l.topics.isNotBlank()) Text(l.topics, style = SwType.source, color = c.ink3)
                }
            }
        }
    }
}

/**
 * Grafik garis langkah satu warna untuk tren waktu (trafik WAN, CPU, sesi putus). Maks 120 titik.
 * Pakai untuk "trafik dari tadi", "tren CPU" dengan hasil tool `traffic_trend`.
 *
 * @param title judul modul
 * @param unit satuan nilai, mis. "Mbps"
 * @param points titik dari hasil tool (`tr.points`)
 * @param threshold garis ambang (putus-putus) dari hasil tool, opsional
 */
@OpenUIComponent
@Composable
fun TrendChart(title: String, unit: String = "", points: List<Point> = emptyList(), threshold: Double? = null, modifier: Modifier = Modifier) {
    val c = Sw.c
    val pts = points.takeLast(120)
    Module(title = tr(R.string.s_tren_16297), heading = title, source = unit.ifBlank { null }, modifier = modifier) {
        if (pts.size < 2) { EmptyOrSkeleton(tr(R.string.s_belum_cukup_data_untuk_grafik_a9d83)); return@Module }
        SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
        val max = maxOf(pts.maxOf { it.v }, threshold ?: 0.0).coerceAtLeast(1e-9)
        val last = pts.last().v
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
            BigValue(fmtNum(last), unit)
            Spacer(Modifier.weight(1f))
            Text("puncak ${fmtNum(pts.maxOf { it.v })}", style = SwType.source, color = c.ink3)
        }
        val ink = c.ink; val warn = c.warnFill; val rule = c.rule2
        Canvas(Modifier.fillMaxWidth().height(90.dp).padding(vertical = 8.dp)) {
            val w = size.width; val h = size.height
            drawLine(rule, Offset(0f, h), Offset(w, h), 1f)
            val step = w / (pts.size - 1)
            val path = Path()
            pts.forEachIndexed { i, p ->
                val x = i * step; val y = h - (p.v / max * h).toFloat()
                if (i == 0) path.moveTo(x, y) else { path.lineTo(x, h - (pts[i - 1].v / max * h).toFloat()); path.lineTo(x, y) }
            }
            drawPath(path, ink, style = Stroke(width = 2.dp.toPx()))
            if (threshold != null) {
                val ty = h - (threshold / max * h).toFloat()
                drawLine(warn, Offset(0f, ty), Offset(w, ty), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Text(pts.first().t, style = SwType.source, color = c.ink3)
            Spacer(Modifier.weight(1f))
            Text(pts.last().t, style = SwType.source, color = c.ink3)
        }
    }
}

/**
 * Monitoring yang sedang berjalan di latar: progres, sisa waktu, angka terakhir, tombol Hentikan.
 * Pakai untuk "status pantauan" dengan hasil tool `monitor_status`.
 *
 * @param runId id monitor dari hasil tool (`mon.runId`)
 * @param title judul dari hasil tool
 * @param progressPct progres 0–100 dari hasil tool
 * @param remainingText sisa waktu dari hasil tool, mis. "sisa 42 menit"
 * @param metrics angka terakhir dari hasil tool (`mon.metrics`)
 */
@OpenUIComponent
@Composable
fun MonitorCard(runId: String, title: String = "", progressPct: Int = 0, remainingText: String = "", metrics: List<Stat> = emptyList(), modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    if (runId.isBlank()) {
        Module(title = tr(R.string.s_pantau_b74f5), heading = tr(R.string.s_tidak_ada_monitor_berjalan_351be), modifier = modifier) {
            Text(tr(R.string.s_minta_pantau_trafik_1_jam_b31fc), style = SwType.small, color = c.ink2, modifier = Modifier.padding(vertical = 8.dp))
        }
        return
    }
    Module(
        title = tr(R.string.s_pantau_b74f5), heading = title, source = remainingText, modifier = modifier,
        footer = {
            SwButton(tr(R.string.s_hentikan_90f95), { host.stopMonitor(runId) }, small = true, kind = BtnKind.Danger)
            Spacer(Modifier.weight(1f))
            ReportButtons(ReportRequest.Monitor(runId))
        },
    ) {
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Led(Status.ok, blink = true)
            SegmentMeter(progressPct, Status.normal, Modifier.weight(1f), big = true)
            Text("$progressPct%", style = SwType.mono, color = c.ink)
        }
        Text(tr(R.string.s_berjalan_di_latar_42fd1), style = SwType.source, color = c.ink3)
        if (metrics.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                metrics.take(3).forEach { m -> Column(Modifier.weight(1f)) { Lbl(m.label); BigValue(m.value, m.unit, m.status, mid = true) } }
            }
        }
    }
}

/**
 * Laporan hasil monitoring yang sudah selesai: periode, sorotan, angka, client teratas.
 * Pakai untuk "lihat laporan tadi" dengan hasil tool `monitor_report`.
 *
 * @param runId id monitor dari hasil tool (`rep.runId`)
 * @param title judul dari hasil tool
 * @param period periode pantauan dari hasil tool
 * @param highlights sorotan dari hasil tool (`rep.highlights`)
 * @param stats angka ringkasan dari hasil tool (`rep.stats`)
 * @param topClients client paling sering putus atau paling boros dari hasil tool
 */
@OpenUIComponent
@Composable
fun MonitorReport(
    runId: String,
    title: String = "",
    period: String = "",
    highlights: List<String> = emptyList(),
    stats: List<Stat> = emptyList(),
    topClients: List<TrafficRow> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val c = Sw.c
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Module(
            title = tr(R.string.s_laporan_4ea25), heading = title, source = period,
            footer = if (highlights.isEmpty() && stats.isEmpty()) null else ({ ReportButtons(ReportRequest.Monitor(runId)) }),
        ) {
            if (highlights.isEmpty() && stats.isEmpty()) { EmptyOrSkeleton(tr(R.string.s_laporan_belum_tersedia_b43a0)); return@Module }
            SideEffect { id.smartwimbox.util.UiPerf.dataShown() }
            highlights.forEach { h ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                    Text("—", style = SwType.mono, color = c.ink3, modifier = Modifier.width(18.dp))
                    Text(h, style = SwType.small.copy(fontSize = SwType.body.fontSize), color = c.ink)
                }
            }
        }
        if (stats.isNotEmpty()) StatGrid(tr(R.string.s_angka_35596), stats, runId.takeLast(6))
        if (topClients.isNotEmpty()) TrafficTable(tr(R.string.s_teratas_8153d), topClients, "", listOf(RowAction.detail, RowAction.diagnose))
    }
}

/**
 * Usulan perubahan ke router yang disusun app dari hasil tool `plan_action`: sebelum/sesudah, perintah
 * RouterOS, dampak. Tidak pernah mengubah apa pun: tombol Terapkan hanya membuka konfirmasi di app.
 *
 * @param plan hasil tool `plan_action` utuh (mis. `p` dari `p = Query("plan_action", ...)`)
 * @param onApply opsional: `Action([@ApplyProposal(p.proposalId)])`
 */
@OpenUIComponent
@Composable
fun ActionProposal(plan: ProposalInfo, onApply: OpenUIActionPlan? = null, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    val streaming = LocalOpenUIIsStreaming.current
    if (plan.proposalId.isBlank() && plan.error.isBlank()) {
        Module(title = tr(R.string.s_usulan_149ff), heading = tr(R.string.s_menyusun_usulan_bb6db), modifier = modifier) { SkeletonRows(3) }
        return
    }
    if (!plan.ok) {
        Module(title = tr(R.string.s_usulan_149ff), heading = plan.title.ifBlank { tr(R.string.s_tidak_bisa_diusulkan_1a703) }, tapeStatus = Status.crit, modifier = modifier) {
            ResultBox(Status.crit, tr(R.string.s_usulan_ditolak_bb18e), plan.error, Modifier.padding(vertical = 8.dp))
        }
        return
    }
    Module(
        title = tr(R.string.s_usulan_149ff), heading = plan.title, source = if (plan.reversible) tr(R.string.s_bisa_dibatalkan_a2ad5) else tr(R.string.s_tidak_bisa_dibatalkan_5549b),
        tapeStatus = null, modifier = modifier,
        footer = if (host.readOnly) ({ Text(tr(R.string.s_router_dalam_mode_hanya_baca_1858f), style = SwType.small, color = c.ink2) }) else ({
            SwButton(tr(R.string.s_batal_14335), { host.discard() }, small = true)
            Spacer(Modifier.weight(1f))
            SwButton(
                tr(R.string.s_tinjau_terapkan_f7aff),
                { if (onApply != null) onApply.invoke() else host.applyProposal(plan.proposalId) },
                kind = BtnKind.Primary, small = true, enabled = !streaming,
            )
        }),
    ) {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            KvRow("target", plan.target)
            KvRow("sebelum", plan.before, c.ink2)
            KvRow("sesudah", plan.after, c.text(plan.status))
        }
        if (plan.commandPreview.isNotBlank()) CodeBlock(plan.commandPreview, Modifier.padding(vertical = 4.dp))
        if (plan.impact.isNotBlank()) Text(plan.impact, style = SwType.small, color = c.ink2, modifier = Modifier.padding(vertical = 6.dp))
    }
}

/**
 * Hasil eksekusi aksi oleh app, dengan tombol Batalkan bila bisa dibatalkan.
 * Hanya app yang membuat komponen ini setelah konfirmasi user; model tidak memakainya.
 *
 * @param actionId id aksi di riwayat
 * @param ok berhasil atau gagal
 * @param message pesan hasil; untuk kegagalan, pesan asli router
 * @param undoAvailable tampilkan tombol Batalkan
 * @param command perintah RouterOS setara yang dijalankan
 */
@OpenUIComponent
@Composable
fun ActionResult(actionId: String, ok: Boolean = false, message: String = "", undoAvailable: Boolean = false, command: String = "", modifier: Modifier = Modifier) {
    val host = LocalSwHost.current
    val st = if (ok) Status.ok else Status.crit
    Module(
        title = if (ok) tr(R.string.s_berhasil_be55d) else tr(R.string.s_gagal_224bc), tapeStatus = st, source = actionId.takeLast(6), modifier = modifier,
        footer = if (undoAvailable && ok && !host.readOnly) ({ SwButton(tr(R.string.s_batalkan_dbe47), { host.undo(actionId) }, small = true); Spacer(Modifier.weight(1f)) }) else null,
    ) {
        ResultBox(st, message.ifBlank { if (ok) tr(R.string.s_perubahan_diterapkan_e154e) else tr(R.string.s_perubahan_gagal_287ef) }, null, Modifier.padding(vertical = 8.dp))
        if (command.isNotBlank()) CodeBlock(command, Modifier.padding(bottom = 8.dp))
    }
}

/**
 * Pratinjau dashboard dengan widget berisi data asli. Tombol Simpan menyimpan layar ini ke tab Pantau
 * dan data menyegarkan sendiri. Pakai untuk "buatkan dashboard ...".
 *
 * @param title nama dashboard, singkat
 * @param children widget (StatGrid, TrafficTable, LatencyCard, ...) dengan Query yang menyegarkan diri
 */
@OpenUIComponent
@Composable
fun DashboardPreview(title: String, children: OpenUIChildren, modifier: Modifier = Modifier) {
    val c = Sw.c
    val host = LocalSwHost.current
    val streaming = LocalOpenUIIsStreaming.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!host.dashboardMode) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tape(tr(R.string.s_pratinjau_b062b), accent = true)
                Text(title, style = SwType.title, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        children()
        if (!host.dashboardMode) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SwButton(tr(R.string.s_buang_e5b13), { host.discard() }, Modifier.weight(1f))
                SwButton(tr(R.string.s_simpan_ke_pantau_14dfa), { host.saveDashboard(title) }, Modifier.weight(1f), kind = BtnKind.Primary, enabled = !streaming)
            }
        }
    }
}

/**
 * Peringatan atau info penting satu-dua kalimat. Juga dipakai untuk menolak permintaan di luar
 * wilayah (status off) dan menyatakan data tidak tersedia.
 *
 * @param text satu-dua kalimat
 * @param status normal untuk info, warn untuk waspada, crit untuk kritis, off untuk penolakan/tidak tersedia
 */
@OpenUIComponent
@Composable
fun Notice(text: String, status: Status = Status.normal, modifier: Modifier = Modifier) {
    val c = Sw.c
    Row(
        modifier.fillMaxWidth().clip(SwShapes.button).background(c.bg(status)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Led(status, Modifier.padding(top = 2.dp))
        Text(text, style = SwType.say.copy(fontSize = SwType.body.fontSize), color = if (status == Status.off) c.ink2 else c.ink, modifier = Modifier.weight(1f))
    }
}

/**
 * Pertanyaan balik atau 1–3 saran langkah lanjutan. Diketuk = dikirim sebagai pesan berikutnya.
 * Akhiri setiap jawaban dengan komponen ini.
 *
 * @param options 1–3 kalimat perintah pendek, mis. "Siapa paling boros?"
 * @param prompt pertanyaan singkat di atas pilihan, opsional
 */
@OpenUIComponent
@Composable
fun ChoiceChips(options: List<String>, prompt: String = "", modifier: Modifier = Modifier) {
    val host = LocalSwHost.current
    val streaming = LocalOpenUIIsStreaming.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (prompt.isNotBlank()) Text(prompt, style = SwType.small, color = Sw.c.ink2)
        CmdRow(options.take(4), { host.ask(it) }, enabled = !streaming)
    }
}

// ---------- bantu gambar ----------

@Composable
fun Sparkline(values: List<Double>, modifier: Modifier = Modifier) {
    val ink = Sw.c.ink
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val max = values.max().coerceAtLeast(1e-9); val min = values.min()
        val range = (max - min).coerceAtLeast(1e-9)
        val step = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val y = size.height - ((v - min) / range * size.height).toFloat()
            if (i == 0) path.moveTo(0f, y) else { path.lineTo(i * step, size.height - ((values[i - 1] - min) / range * size.height).toFloat()); path.lineTo(i * step, y) }
        }
        drawPath(path, ink, style = Stroke(width = 1.5.dp.toPx()))
    }
}

@Composable
fun Histogram(values: List<Int>, status: Status, modifier: Modifier = Modifier) {
    val c = Sw.c
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    val peak = values.maxOrNull() ?: 0
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        values.takeLast(12).forEach { v ->
            Box(
                Modifier.weight(1f).fillMaxHeight(fraction = (v.toFloat() / max).coerceIn(0.08f, 1f)).clip(SwShapes.meterSeg)
                    .background(if (v == peak && v > 0 && status != Status.normal) c.fill(status) else c.ledOff)
            )
        }
    }
}

internal fun fmtNum(v: Double): String =
    if (v >= 100 || v == Math.floor(v)) String.format(id.smartwimbox.domain.Fmt.ID, "%,.0f", v)
    else String.format(id.smartwimbox.domain.Fmt.ID, "%,.1f", v)
