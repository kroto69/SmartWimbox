package id.smartwimbox.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import id.smartwimbox.ui.theme.Category
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.pastel

/**
 * Ikon garis V4 (viewBox 24, garis 1.75, ujung bulat) dengan "LED" kotak kecil berwarna aksen.
 * Path diambil apa adanya dari design/reference/design-v4.html (objek ICONS); sembilan ikon
 * terakhir (plus..eye) digambar dengan aturan yang sama karena tidak ada di HTML.
 * Tanpa dependensi: path SVG diurai sekali oleh PathParser bawaan Compose lalu disimpan.
 */
enum class SwIcon(val body: String, val led: String = "") {
    pantau("M3 6a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M9 21h6 M12 17v4 M6.5 12l3-3.5 2.5 2 2.5-3.5", "M16.4 6.4h2.4v2.4h-2.4z"),
    tanya("M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-7l-4 4v-4H6a2 2 0 0 1-2-2z M8 8.5h8 M8 12h3", "M13.8 10.8h2.4v2.4h-2.4z"),
    riwayat("M4 12a8 8 0 1 0 2.4-5.7 M4 4v4.5h4.5 M12 8v4.5l3 1.8"),
    router("M3.5 15a2 2 0 0 1 2-2h13a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z M7 13V8 M17 13V8 M12 13V5.5 M11 17h6.5", "M6 15.8h2.4v2.4h-2.4z"),
    clients("M9 11a3.4 3.4 0 1 0 0-6.8 3.4 3.4 0 0 0 0 6.8z M3 20c.4-3.3 2.9-5.2 6-5.2s5.6 1.9 6 5.2 M15.3 4.6a3.4 3.4 0 0 1 0 6.3 M18 14.9c1.7.6 2.8 2.2 3 5.1"),
    client("M12 11.5a3.8 3.8 0 1 0 0-7.6 3.8 3.8 0 0 0 0 7.6z M4.5 20.5c.4-3.6 3.4-6 7.5-6s7.1 2.4 7.5 6", "M17.4 4.2h2.4v2.4h-2.4z"),
    traffic("M8 19.5V5 M4.5 8.5 8 5l3.5 3.5 M16 4.5V19 M12.5 15.5 16 19l3.5-3.5"),
    cpu("M8 6.5h8a1.5 1.5 0 0 1 1.5 1.5v8a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 16V8A1.5 1.5 0 0 1 8 6.5z M10 3v3.5 M14 3v3.5 M10 17.5V21 M14 17.5V21 M3 10h3.5 M3 14h3.5 M17.5 10H21 M17.5 14H21", "M10.8 10.8h2.4v2.4h-2.4z"),
    gauge("M4.6 17.5a8 8 0 1 1 14.8 0 M12 15.5l3.8-4.8", "M10.8 14.3h2.4v2.4h-2.4z"),
    pin("M9 4h6l-.8 5 3 3v1.5H6.8V12l3-3z M12 13.5V20"),
    search("M11 17.5a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13z M16 16l4.5 4.5"),
    send("M4 12 20 4l-4 16-4.5-6.5z M11.5 13.5 20 4"),
    report("M7 3h7l5 5v11a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z M14 3v5h5 M12.8 12.8h2.7 M8.5 17h7", "M8.5 11.6h2.4v2.4h-2.4z"),
    latency("M12 21a7.5 7.5 0 1 0 0-15 7.5 7.5 0 0 0 0 15z M9.5 3h5 M12 3v3 M18 7l1.5-1.5 M12 13.5l3-3.5", "M10.8 16.2h2.4v2.4h-2.4z"),
    wan("M12 20a8 8 0 1 0 0-16 8 8 0 0 0 0 16z M4 12h16 M12 4c2.4 2.3 3.5 5 3.5 8s-1.1 5.7-3.5 8c-2.4-2.3-3.5-5-3.5-8s1.1-5.7 3.5-8z"),
    uptime("M12 3.5v8 M7 6.5a7.5 7.5 0 1 0 10 0", "M10.8 14.4h2.4v2.4h-2.4z"),
    download("M12 4v11 M7.5 10.8 12 15.3l4.5-4.5 M5 20h14"),
    table("M4 6a1 1 0 0 1 1-1h14a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1z M4 10h16 M4 14.5h16 M10 10v9"),
    share("M3.4 12a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0z M15.4 5.5a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0z M15.4 18.5a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0z M8.3 10.8 15.7 6.7 M8.3 13.2 15.7 17.3"),
    log("M9.5 6.5H20 M9.5 12H20 M9.5 17.5H16", "M4 5.3h2.4v2.4h-2.4z M4 10.8h2.4v2.4h-2.4z M4 16.3h2.4v2.4h-2.4z"),
    plug("M9 3v4 M15 3v4 M7 7h10v3.5a5 5 0 0 1-10 0z M12 15.5V21", "M10.8 8.9h2.4v2.4h-2.4z"),
    alert("M10.3 4.6 3.2 17.2A2 2 0 0 0 4.9 20.2h14.2a2 2 0 0 0 1.7-3L13.7 4.6a2 2 0 0 0-3.4 0z M12 9.5v3.8", "M10.8 15.4h2.4v2.4h-2.4z"),
    key("M8 19.3a3.8 3.8 0 1 0 0-7.6 3.8 3.8 0 0 0 0 7.6z M10.8 12.8 19 4.6 M16 7.6l2.4 2.4", "M6.9 14.4h2.2v2.2h-2.2z"),
    chevron("M6 9l6 6 6-6"),
    // Tambahan (gaya sama, tidak ada di HTML referensi):
    plus("M12 5v14 M5 12h14"),
    close("M6.5 6.5l11 11 M17.5 6.5l-11 11"),
    copy("M9 8.5h9a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1z M5 15.5v-10a1 1 0 0 1 1-1h10"),
    refresh("M19.5 12a7.5 7.5 0 1 1-2.2-5.3 M19.5 4.5v4h-4"),
    check("M5 12.5l4.5 4.5L19 7.5"),
    stop("M8 7h8a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1z"),
    mic("M12 14.5a3 3 0 0 0 3-3V6a3 3 0 0 0-6 0v5.5a3 3 0 0 0 3 3z M6.5 11.5a5.5 5.5 0 0 0 11 0 M12 17v3.5"),
    chevronRight("M9.5 6l6 6-6 6"),
    settings("M4 7h8 M16 7h4 M4 17h3 M11 17h9 M14 4.5v5 M9 14.5v5", "M13 5.8h2.4v2.4H13z"),
    temp("M10 14.2V5.5a2 2 0 0 1 4 0v8.7a4 4 0 1 1-4 0z", "M10.8 16.2h2.4v2.4h-2.4z"),
    memory("M5 7.5h14a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z M8 16.5V19 M12 16.5V19 M16 16.5V19 M8 10.5v2.5 M16 10.5v2.5", "M10.8 10.6h2.4v2.4h-2.4z"),
    eye("M2.5 12s3.5-6.5 9.5-6.5S21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z M12 14.8a2.8 2.8 0 1 0 0-5.6 2.8 2.8 0 0 0 0 5.6z", ""),
}

/** Warna ikon: ink/ink3/status/terbalik (di atas pita ink) dan di atas kotak pastel. */
enum class IconTone { normal, mute, ok, warn, crit, inv, onInk, onPastel }

private class ParsedIcon(val body: Path, val led: Path?)

private val parsed = java.util.concurrent.ConcurrentHashMap<SwIcon, ParsedIcon>()

private fun SwIcon.paths(): ParsedIcon = parsed.getOrPut(this) {
    ParsedIcon(
        PathParser().parsePathString(body).toPath(),
        led.takeIf { it.isNotBlank() }?.let { PathParser().parsePathString(it).toPath() },
    )
}

/** Ikon 24/20/12 dp. Dekoratif kecuali [description] diisi. */
@Composable
fun SwIconView(
    icon: SwIcon,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    tone: IconTone = IconTone.normal,
    description: String? = null,
) {
    val c = Sw.c
    val (stroke, led) = when (tone) {
        IconTone.normal -> c.ink to c.accent
        IconTone.mute -> c.ink3 to c.ink3
        IconTone.ok -> c.ok to c.okFill
        IconTone.warn -> c.warn to c.warnFill
        IconTone.crit -> c.crit to c.critFill
        IconTone.inv -> c.tapeInk to c.accent
        IconTone.onInk -> c.paper to c.accent
        IconTone.onPastel -> c.pastelInk to c.pastelInk
    }
    val p = icon.paths()
    val sem = if (description != null) Modifier.semantics { contentDescription = description } else Modifier
    Canvas(modifier.size(size).then(sem)) {
        val k = this.size.minDimension / 24f
        scale(k, pivot = Offset.Zero) {
            drawPath(p.body, stroke, style = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            p.led?.let { drawPath(it, led) }
        }
    }
}

/** Kotak ikon kategori 28dp radius 4 berisi ikon 20dp (pastel = jenis metrik, bukan status). */
@Composable
fun IconBox(icon: SwIcon, category: Category, modifier: Modifier = Modifier, box: Dp = 28.dp, size: Dp = 20.dp) {
    Box(
        modifier.size(box).clip(SwShapes.iconBox).background(Sw.c.pastel(category)),
        contentAlignment = Alignment.Center,
    ) { SwIconView(icon, size = size, tone = IconTone.onPastel) }
}

/** Logo: kotak tinta dengan tiga batang naik dan LED pink (MARK di design-v4.html). */
@Composable
fun SwLogo(modifier: Modifier = Modifier, size: Dp = 26.dp) {
    val c = Sw.c
    val box = c.tapeBg
    val bar = c.tapeInk
    val led = c.accent
    Canvas(modifier.size(size).semantics { contentDescription = "SmartWimbox" }) {
        val k = this.size.minDimension / 26f
        fun r(x: Float, y: Float, w: Float, h: Float, rad: Float, col: Color) =
            drawRoundRect(col, Offset(x * k, y * k), Size(w * k, h * k), CornerRadius(rad * k))
        r(0f, 0f, 26f, 26f, 7f, box)
        r(5f, 15f, 3.2f, 6f, 1f, bar)
        r(10f, 11.5f, 3.2f, 9.5f, 1f, bar)
        r(15f, 8f, 3.2f, 13f, 1f, bar)
        r(20f, 4.6f, 2.2f, 2.2f, 0f, led)
    }
}
