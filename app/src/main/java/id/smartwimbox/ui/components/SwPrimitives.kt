package id.smartwimbox.ui.components

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType
import id.smartwimbox.ui.theme.bg
import id.smartwimbox.ui.theme.fill
import id.smartwimbox.ui.theme.pastel
import id.smartwimbox.ui.theme.text

// Primitif. Semua komponen @OpenUIComponent hanya dibangun dari ini + Text/Row/Column.
// Primitif BUKAN @OpenUIComponent: model tidak bisa memanggilnya langsung.

/**
 * Pita label V4: latar tinta, teks mono huruf besar, ikon 12dp opsional. Varian status memakai latar
 * lembut + teks status; [line] = garis tipis; [accent] = pill pink berisi teks tinta (bukan teks pink).
 */
@Composable
fun Tape(
    text: String,
    modifier: Modifier = Modifier,
    status: Status? = null,
    line: Boolean = false,
    accent: Boolean = false,
    icon: SwIcon? = null,
) {
    val c = Sw.c
    val (bgc, fg) = when {
        accent -> c.accent to c.accentInk
        line -> Color.Transparent to c.ink2
        status == Status.ok || status == Status.warn || status == Status.crit -> c.bg(status) to c.text(status)
        else -> c.tapeBg to c.tapeInk
    }
    Row(
        modifier
            .clip(SwShapes.tape)
            .background(bgc)
            .then(if (line) Modifier.border(1.dp, c.rule, SwShapes.tape) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) SwIconView(icon, size = 12.dp, tone = if (bgc == c.tapeBg) IconTone.inv else IconTone.normal)
        Text(text = text.uppercase(), style = SwType.tape, color = fg, maxLines = 1)
    }
}

/** Pill kategori pastel (mis. "Waspada", "UP", "Online"): teks tinta di atas pastel, bukan warna status. */
@Composable
fun Pill(text: String, category: id.smartwimbox.ui.theme.Category, modifier: Modifier = Modifier) {
    val c = Sw.c
    Text(
        text, style = SwType.mono.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.pastelInk, maxLines = 1,
        modifier = modifier.clip(SwShapes.tape).background(c.pastel(category)).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** LED kotak 10dp (radius 2) dengan cincin 1dp; [size] 14dp untuk vonis. [blink] untuk langkah yang berjalan. */
@Composable
fun Led(status: Status, modifier: Modifier = Modifier, blink: Boolean = false, size: Dp = 10.dp) {
    val c = Sw.c
    val alpha = if (blink) {
        val t = rememberInfiniteTransition(label = "led")
        val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(1400, easing = StepBasedEasing), RepeatMode.Restart), label = "blink")
        a
    } else 1f
    Box(
        modifier.size(size + 4.dp).semantics { contentDescription = "status ${status.name}" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size).alpha(alpha).clip(SwShapes.led).background(c.fill(status))
                .border(1.dp, c.ledRing, SwShapes.led)
        )
    }
}

private object StepBasedEasing : androidx.compose.animation.core.Easing {
    override fun transform(fraction: Float): Float = if (fraction < 0.5f) 0f else 1f
}

/** Meter 10 segmen (tinggi 9dp, jarak 2dp). pct 0..100. Segmen terisi = ceil(pct/10). */
@Composable
fun SegmentMeter(pct: Int, status: Status, modifier: Modifier = Modifier, big: Boolean = false) {
    val on = (pct.coerceIn(0, 100) + 9) / 10
    val c = Sw.c
    Row(
        modifier.height(if (big) 14.dp else 9.dp).semantics { contentDescription = "$pct persen" },
        horizontalArrangement = Arrangement.spacedBy(if (big) 3.dp else 2.dp),
    ) {
        repeat(10) { i ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(SwShapes.meterSeg)
                    .background(if (i < on) c.fill(if (status == Status.normal) Status.ok else status) else c.ledOff)
            )
        }
    }
}

/** Bayangan tipis satu tingkat (0 1dp 2dp ink 6%) tanpa elevation/blur: satu drawRoundRect murah. */
fun Modifier.cardShadow(color: Color, radius: Dp = 14.dp): Modifier = this.drawBehind {
    if (color.alpha == 0f) return@drawBehind
    val r = radius.toPx()
    drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(0f, 1.dp.toPx()), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
}

/** Kartu V4: radius 14, garis rule, bayangan tipis; header = pita (ikon + judul) + judul opsional + sumber data. */
@Composable
fun Module(
    title: String,
    source: String? = null,
    modifier: Modifier = Modifier,
    heading: String? = null,
    tapeStatus: Status? = null,
    contentPadding: Boolean = true,
    icon: SwIcon? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Sw.c
    Column(
        modifier.fillMaxWidth()
            .cardShadow(c.shadow)
            .clip(SwShapes.module)
            .background(c.card)
            .border(1.dp, c.rule, SwShapes.module)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Tape(title, status = tapeStatus, icon = icon ?: iconForTitle(title))
            if (heading != null) {
                Text(heading, style = SwType.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            Spacer(Modifier.weight(1f))
            if (!source.isNullOrBlank()) Text(source, style = SwType.source, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            trailing?.invoke(this)
        }
        Column(if (contentPadding) Modifier.padding(start = 14.dp, end = 14.dp, bottom = 6.dp) else Modifier, content = content)
        if (footer != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = footer,
            )
        }
    }
}

/** Ikon pita dari judul modul (kategori tetap per jenis isi). */
fun iconForTitle(title: String): SwIcon? {
    val t = title.lowercase()
    return when {
        "trafik" in t || "traffic" in t || "wan" in t -> SwIcon.traffic
        "client" in t || "pemakaian" in t || "boros" in t -> SwIcon.client
        "log" in t -> SwIcon.log
        "ping" in t || "latens" in t || "netwatch" in t -> SwIcon.latency
        "laporan" in t || "brief" in t || "pantauan" in t || "monitor" in t -> SwIcon.report
        "interface" in t -> SwIcon.plug
        "router" in t || "sistem" in t -> SwIcon.router
        "cpu" in t -> SwIcon.cpu
        "diagnos" in t -> SwIcon.search
        "model" in t || "tampilan" in t || "diagnostik" in t -> SwIcon.settings
        else -> null
    }
}

@Composable
fun HRule(modifier: Modifier = Modifier, strong: Boolean = false) {
    Box(modifier.fillMaxWidth().height(1.dp).background(if (strong) Sw.c.rule else Sw.c.rule2))
}

@Composable
fun VRule(modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).fillMaxHeight().background(Sw.c.rule2))
}

/** Default = kartu bergaris; Primary/Ink = tinta (tombol utama V4); Accent = isi pink (utama sekunder); Danger = teks crit. */
enum class BtnKind { Default, Primary, Ink, Accent, Danger }

/** Tombol 40dp (sm 32dp) di dalam area sentuh 48dp. Kata kerja spesifik, bukan "OK". */
@Composable
fun SwButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: BtnKind = BtnKind.Default,
    small: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: SwIcon? = null,
    /** Isi lebar yang diberikan (tombol sama lebar dalam satu baris). */
    fill: Boolean = false,
) {
    val c = Sw.c
    val (bgc, border, fg) = when (kind) {
        // Tombol utama = tinta penuh (gelap di tema terang, terang di tema gelap) supaya tetap paling menonjol.
        BtnKind.Primary, BtnKind.Ink -> Triple(c.ink, c.ink, c.paper)
        BtnKind.Accent -> Triple(c.accent, c.accent, c.accentInk)
        BtnKind.Danger -> Triple(c.card, c.rule, c.crit)
        BtnKind.Default -> Triple(c.card, c.rule, c.ink)
    }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            (if (fill) Modifier.fillMaxWidth() else Modifier)
                .height(if (small) 32.dp else 40.dp)
                .clip(SwShapes.button)
                .background(bgc)
                .border(1.dp, border, SwShapes.button)
                .padding(horizontal = if (small) 10.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            if (loading) Led(Status.warn, blink = true)
            else if (icon != null) SwIconView(
                icon, size = if (small) 16.dp else 20.dp,
                tone = when (kind) { BtnKind.Primary, BtnKind.Ink -> IconTone.onInk; BtnKind.Accent -> IconTone.onPastel; BtnKind.Danger -> IconTone.crit; else -> IconTone.normal },
            )
            Text(text, style = if (small) SwType.buttonSm else SwType.button, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Ikon chip pertanyaan dari isinya (hanya dekorasi; teks tetap yang utama). */
fun iconForQuestion(text: String): SwIcon {
    val t = text.lowercase()
    return when {
        "ping" in t || "latens" in t || "lambat" in t -> SwIcon.latency
        "cpu" in t || "ram" in t || "memori" in t -> SwIcon.cpu
        "log" in t || "aneh" in t -> SwIcon.log
        "trafik" in t || "wan" in t || "bandwidth" in t -> SwIcon.traffic
        "batasi" in t || "limit" in t -> SwIcon.gauge
        "pantau" in t || "laporan" in t -> SwIcon.report
        "putus" in t || "netwatch" in t -> SwIcon.plug
        "boros" in t || "client" in t -> SwIcon.client
        else -> SwIcon.search
    }
}

/** Chip pertanyaan V4: tinggi 36dp, radius 4, garis rule, ikon 20dp + teks tebal. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun CmdChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, icon: SwIcon? = iconForQuestion(text), onLongClick: (() -> Unit)? = null) {
    val c = Sw.c
    Box(
        modifier.heightIn(min = 48.dp).then(
            if (onLongClick != null) Modifier.combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = tr(R.string.s_sembunyikan_3876f))
            else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(36.dp).clip(SwShapes.chip).background(c.card).border(1.dp, c.rule, SwShapes.chip).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) SwIconView(icon, size = 18.dp)
            Text(text, style = SwType.chip, color = c.ink, maxLines = 1)
        }
    }
}

@Composable
fun CmdRow(options: List<String>, onPick: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, onLongPick: ((String) -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { o -> CmdChip(o, { onPick(o) }, enabled = enabled, onLongClick = onLongPick?.let { f -> { f(o) } }) }
    }
}

/** Kerangka saat data belum tiba: kotak ledOff, bukan spinner (DESIGN §2.9). */
@Composable
fun Skeleton(modifier: Modifier = Modifier, height: Dp = 12.dp, widthFraction: Float = 1f) {
    Box(modifier.fillMaxWidth(widthFraction).height(height).clip(SwShapes.tape).background(Sw.c.rule2))
}

@Composable
fun SkeletonRows(rows: Int = 3) {
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(rows) { i -> Skeleton(widthFraction = if (i % 2 == 0) 0.9f else 0.65f) }
    }
}

/** Label mono huruf besar (".lbl"). */
@Composable
fun Lbl(text: String, modifier: Modifier = Modifier, color: Color = Sw.c.ink3) {
    Text(text.uppercase(), style = SwType.label, color = color, modifier = modifier, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Angka besar + satuan mono kecil. */
@Composable
fun BigValue(value: String, unit: String?, status: Status = Status.normal, mid: Boolean = false) {
    val c = Sw.c
    Text(
        buildAnnotatedString {
            append(value)
            if (!unit.isNullOrBlank()) withStyle(SpanStyle(fontFamily = SwType.unit.fontFamily, fontSize = SwType.unit.fontSize, color = c.ink3, letterSpacing = SwType.unit.letterSpacing)) { append(" $unit") }
        },
        style = if (mid) SwType.midNumber else SwType.bigNumber,
        color = c.text(status),
        maxLines = 1,
    )
}

/** Blok kode gelap untuk perintah RouterOS. */
@Composable
fun CodeBlock(code: String, modifier: Modifier = Modifier) {
    val c = Sw.c
    Text(
        buildAnnotatedString {
            code.lines().forEachIndexed { i, line ->
                if (i > 0) append("\n")
                if (line.trimStart().startsWith("#")) withStyle(SpanStyle(color = c.codeComment)) { append(line) }
                else { withStyle(SpanStyle(color = c.codePrompt)) { append("> ") }; append(line) }
            }
        },
        style = SwType.code,
        color = c.codeInk,
        modifier = modifier.fillMaxWidth().clip(SwShapes.button).background(c.code).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** Baris kunci–nilai (".kv"). */
@Composable
fun KvRow(key: String, value: String, valueColor: Color = Sw.c.ink) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = SwType.monoSmall, color = Sw.c.ink3, modifier = Modifier.width(110.dp).padding(top = 2.dp))
        Text(value, style = SwType.title.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = valueColor, modifier = Modifier.weight(1f))
    }
}

/** Kotak hasil (okBg/critBg) dengan judul tebal + 1–2 kalimat tindakan. */
@Composable
fun ResultBox(status: Status, title: String, body: String?, modifier: Modifier = Modifier) {
    val c = Sw.c
    Column(
        modifier.fillMaxWidth().clip(SwShapes.button).background(c.bg(status)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = SwType.title, color = c.text(status))
        if (!body.isNullOrBlank()) Text(body, style = SwType.small, color = c.ink2)
    }
}

/** Baris langkah uji (LED + teks + waktu mono). */
@Composable
fun StepRow(label: String, state: StepState, detail: String?, timeText: String?) {
    val c = Sw.c
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Led(
            when (state) { StepState.Idle -> Status.off; StepState.Running -> Status.warn; StepState.Ok -> Status.ok; StepState.Fail -> Status.crit; StepState.Warn -> Status.warn },
            blink = state == StepState.Running,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = SwType.title, color = if (state == StepState.Idle) c.ink3 else c.ink)
            if (!detail.isNullOrBlank()) Text(detail, style = SwType.small, color = c.ink2)
        }
        if (timeText != null) Text(timeText, style = SwType.monoSmall, color = c.ink3)
    }
}

enum class StepState { Idle, Running, Ok, Fail, Warn }
