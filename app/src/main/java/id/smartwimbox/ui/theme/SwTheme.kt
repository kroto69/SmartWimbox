package id.smartwimbox.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import id.smartwimbox.R

// Sumber nilai: design/reference/design-v4.html (tailwind.config + <style>). Token gelap diturunkan
// sendiri (DESIGN.md §1) dan diperiksa ContrastTest. Jangan hardcode warna di komponen.

data class SwColors(
    val paper: Color, val card: Color, val ink: Color, val ink2: Color, val ink3: Color,
    val rule: Color, val rule2: Color, val ledOff: Color,
    /** Pink V4. HANYA sebagai isi (LED ikon, logo, loader, tombol sekunder); tidak pernah warna teks. */
    val accent: Color, val accentInk: Color, val accentBg: Color,
    /** Pita label (tape) dan bubble pengguna. */
    val tapeBg: Color, val tapeInk: Color,
    /** Pastel kategori: kotak ikon dan pill per jenis metrik (client=biru, trafik=peach, CPU=mint, uptime=pink). */
    val pastelBlue: Color, val pastelPeach: Color, val pastelMint: Color, val pastelPink: Color, val pastelInk: Color,
    val ok: Color, val okFill: Color, val okBg: Color,
    val warn: Color, val warnFill: Color, val warnBg: Color,
    val crit: Color, val critFill: Color, val critBg: Color,
    val code: Color, val codeInk: Color, val codePrompt: Color, val codeComment: Color,
    val scrim: Color,
    /** Bayangan tipis 1 tingkat pada kartu (0 1dp 2dp ink 6%). */
    val shadow: Color,
    /** Garis tepi LED (box-shadow 0 0 0 1px ink 35%). */
    val ledRing: Color,
    /**
     * Warna seri grafik multi-garis (ping per target). Bukan warna status dan bukan pastel kategori; garis juga
     * dibedakan dengan gaya (solid/putus/titik) dan diberi label, jadi tidak bergantung pada warna saja.
     */
    val series: List<Color> = emptyList(),
)

private val PastelBlue = Color(0xFFA3B4FA)
private val PastelPeach = Color(0xFFFBC687)
private val PastelMint = Color(0xFF7CD7B3)
private val PastelPink = Color(0xFFF694C1)
private val PastelInk = Color(0xFF18181B)

val SwLight = SwColors(
    paper = Color(0xFFEFECE6), card = Color(0xFFFFFFFF), ink = Color(0xFF18181B),
    ink2 = Color(0xFF3F3F46), ink3 = Color(0xFF52525B),
    rule = Color(0xFFD6D1C7), rule2 = Color(0xFFE9E5DD), ledOff = Color(0xFFD4D0C8),
    accent = PastelPink, accentInk = Color(0xFF18181B), accentBg = Color(0xFFFCE3EE),
    tapeBg = Color(0xFF18181B), tapeInk = Color(0xFFEFECE6),
    pastelBlue = PastelBlue, pastelPeach = PastelPeach, pastelMint = PastelMint, pastelPink = PastelPink, pastelInk = PastelInk,
    ok = Color(0xFF0A7455), okFill = Color(0xFF12A37A), okBg = Color(0xFFD9F0E6),
    warn = Color(0xFF7A5B00), warnFill = Color(0xFFE0A800), warnBg = Color(0xFFF8EBC4),
    crit = Color(0xFFB3202A), critFill = Color(0xFFE5383B), critBg = Color(0xFFF8DADB),
    code = Color(0xFF18181B), codeInk = Color(0xFFEAE7E1), codePrompt = Color(0xFFF694C1), codeComment = Color(0xFF7CD7B3),
    scrim = Color(0x6618181B),
    shadow = Color(0x0F18181B),
    ledRing = Color(0x5918181B),
    series = listOf(Color(0xFF18181B), Color(0xFF4F5BD5), Color(0xFF8E44C9), Color(0xFF6B6F7A)),
)

val SwDark = SwColors(
    paper = Color(0xFF121214), card = Color(0xFF1C1C20), ink = Color(0xFFF4F2EE),
    ink2 = Color(0xFFC9C6BF), ink3 = Color(0xFF9A978F),
    rule = Color(0xFF34343A), rule2 = Color(0xFF26262B), ledOff = Color(0xFF3A3A40),
    accent = PastelPink, accentInk = Color(0xFF18181B), accentBg = Color(0xFF3A2230),
    tapeBg = Color(0xFF2A2A30), tapeInk = Color(0xFFF4F2EE),
    pastelBlue = PastelBlue, pastelPeach = PastelPeach, pastelMint = PastelMint, pastelPink = PastelPink, pastelInk = PastelInk,
    ok = Color(0xFF5DCB8A), okFill = Color(0xFF3FB672), okBg = Color(0xFF16301F),
    warn = Color(0xFFF2B847), warnFill = Color(0xFFEFA514), warnBg = Color(0xFF352711),
    crit = Color(0xFFFF7A62), critFill = Color(0xFFE8543A), critBg = Color(0xFF3A1A14),
    code = Color(0xFF0B0B0D), codeInk = Color(0xFFE6E3DD), codePrompt = Color(0xFFF694C1), codeComment = Color(0xFF7CD7B3),
    scrim = Color(0x99000000),
    shadow = Color(0x00000000),
    ledRing = Color(0x59F4F2EE),
    series = listOf(Color(0xFFF4F2EE), Color(0xFF9AA5FF), Color(0xFFC9A0F0), Color(0xFFA1A1AA)),
)

/**
 * Aksen. V4 memakai satu aksen (pink) sebagai isi, jadi pilihan aksen v3 dihapus. Enum tetap ada
 * supaya nilai lama di DataStore terbaca tanpa galat (nilai lain jatuh ke pink).
 */
enum class Accent(val label: String) { pink("Pink") }

/**
 * Satu-satunya props visual yang boleh diisi model. OpenUI membaca enum ini sebagai union string
 * "normal" | "ok" | "warn" | "crit" | "off", jadi nilai lain ditolak parser (type-mismatch) dan jatuh ke default.
 * Nama huruf kecil disengaja karena menjadi nilai di OpenUI Lang.
 */
@Suppress("EnumEntryName", "ktlint:standard:enum-entry-name-case", "EnumNaming")
enum class Status { normal, ok, warn, crit, off }

fun SwColors.fill(s: Status) = when (s) {
    Status.ok -> okFill; Status.warn -> warnFill; Status.crit -> critFill
    Status.normal -> ink; Status.off -> ledOff
}
fun SwColors.text(s: Status) = when (s) {
    Status.ok -> ok; Status.warn -> warn; Status.crit -> crit
    Status.normal -> ink; Status.off -> ink3
}
fun SwColors.bg(s: Status) = when (s) {
    Status.ok -> okBg; Status.warn -> warnBg; Status.crit -> critBg
    else -> card
}
/** Halo LED lama (v3). V4 memakai cincin tipis [SwColors.ledRing]; tetap ada untuk kompatibilitas. */
fun SwColors.halo(s: Status) = when (s) {
    Status.ok -> okBg; Status.warn -> warnBg; Status.crit -> critBg
    else -> Color.Transparent
}

/** Jenis metrik → pastel kategori (DESIGN.md §1.3). Bukan status. */
enum class Category { client, traffic, cpu, uptime, latency, log, router, neutral }

fun SwColors.pastel(k: Category) = when (k) {
    Category.client, Category.router -> pastelBlue
    Category.traffic -> pastelPeach
    Category.cpu -> pastelMint
    Category.uptime, Category.latency -> pastelPink
    Category.log -> pastelPeach
    Category.neutral -> rule2
}

// Archivo variable (wdth 62..125, wght 100..900). "wide" = wdth 118 seperti .wide di design-v4.html.
private fun archivo(weight: Int, width: Float) = Font(
    R.font.archivo,
    FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
)
val Archivo = FontFamily(archivo(400, 100f), archivo(500, 100f), archivo(600, 100f), archivo(700, 100f), archivo(800, 100f))
val ArchivoWide = FontFamily(archivo(700, 118f), archivo(800, 118f))
val Mono = FontFamily(
    Font(R.font.jetbrainsmono_regular, FontWeight.Normal),
    Font(R.font.jetbrainsmono_regular, FontWeight.Medium),
    Font(R.font.jetbrainsmono_semibold, FontWeight.SemiBold),
)

/** Skala V4: hero 22, fact 21, brand 16, body-md 13.5, body-sm 12, mono-sm 12 (design-v4.html). */
object SwType {
    val verdict = TextStyle(fontFamily = ArchivoWide, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = (-0.015).em)
    val hero = TextStyle(fontFamily = ArchivoWide, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = (-0.015).em)
    val routerName = TextStyle(fontFamily = ArchivoWide, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp, lineHeight = 19.sp)
    val bigNumber = TextStyle(fontFamily = ArchivoWide, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, lineHeight = 22.sp, letterSpacing = (-0.01).em, fontFeatureSettings = "tnum")
    val midNumber = TextStyle(fontFamily = ArchivoWide, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 18.sp, letterSpacing = (-0.01).em, fontFeatureSettings = "tnum")
    val title = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 19.sp)
    val body = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 19.5.sp)
    val small = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp)
    val say = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, lineHeight = 19.5.sp)
    val button = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 13.sp)
    val buttonSm = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    val chip = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    val tape = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 11.5.sp, letterSpacing = 0.05.em)
    val label = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 11.5.sp, letterSpacing = 0.05.em)
    val mono = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 15.sp, fontFeatureSettings = "tnum")
    val monoSmall = TextStyle(fontFamily = Mono, fontSize = 11.5.sp, lineHeight = 14.sp, fontFeatureSettings = "tnum")
    val unit = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    val source = TextStyle(fontFamily = Mono, fontSize = 11.sp)
    val code = TextStyle(fontFamily = Mono, fontSize = 11.2.sp, lineHeight = 18.sp)
    val nav = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 12.sp)
}

/** Radius V4: sm 4 (tape, pill, kotak ikon), DEFAULT 10 (tombol, input), md 14 (kartu). */
object SwShapes {
    val module = RoundedCornerShape(14.dp)
    val inner = RoundedCornerShape(10.dp)
    val button = RoundedCornerShape(10.dp)
    val chip = RoundedCornerShape(4.dp)
    val tape = RoundedCornerShape(4.dp)
    val iconBox = RoundedCornerShape(4.dp)
    val led = RoundedCornerShape(2.dp)
    val meterSeg = RoundedCornerShape(2.dp)
    val sheet = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val bubble = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp)
}

val LocalSwColors = staticCompositionLocalOf { SwLight }
object Sw { val c: SwColors @Composable get() = LocalSwColors.current }

@Composable
fun SmartWimboxTheme(
    dark: Boolean = isSystemInDarkTheme(),
    @Suppress("UNUSED_PARAMETER") accent: Accent = Accent.pink,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalSwColors provides if (dark) SwDark else SwLight, content = content)
}
