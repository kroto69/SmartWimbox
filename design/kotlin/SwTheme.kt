package id.smartwimbox.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import id.smartwimbox.R

// Sumber nilai: design/reference/design-system.html (blok :root dan [data-theme=dark]).
// Jika HTML berubah, ubah file ini juga. Jangan hardcode warna di komponen.

data class SwColors(
    val paper: Color, val card: Color, val ink: Color, val ink2: Color, val ink3: Color,
    val rule: Color, val rule2: Color, val ledOff: Color,
    val accent: Color, val accentInk: Color, val accentBg: Color,
    val ok: Color, val okFill: Color, val okBg: Color,
    val warn: Color, val warnFill: Color, val warnBg: Color,
    val crit: Color, val critFill: Color, val critBg: Color,
    val code: Color, val codeInk: Color,
)

val SwLight = SwColors(
    paper = Color(0xFFF3F0E8), card = Color(0xFFFBFAF6), ink = Color(0xFF17160F),
    ink2 = Color(0xFF4E4B43), ink3 = Color(0xFF696559),
    rule = Color(0xFFD8D2C3), rule2 = Color(0xFFE7E2D6), ledOff = Color(0xFFD6D0C0),
    accent = Color(0xFF2440E0), accentInk = Color(0xFFFFFFFF), accentBg = Color(0xFFE2E6FC),
    ok = Color(0xFF1C7A44), okFill = Color(0xFF2E9A5A), okBg = Color(0xFFDDEFE2),
    warn = Color(0xFF9A6200), warnFill = Color(0xFFEFA514), warnBg = Color(0xFFFAEAC5),
    crit = Color(0xFFB92D18), critFill = Color(0xFFE2482E), critBg = Color(0xFFF8DCD4),
    code = Color(0xFF17160F), codeInk = Color(0xFFEAE6DA),
)

val SwDark = SwColors(
    paper = Color(0xFF12120F), card = Color(0xFF1B1B17), ink = Color(0xFFEEEAE0),
    ink2 = Color(0xFFB9B4A7), ink3 = Color(0xFF958F82),
    rule = Color(0xFF33322B), rule2 = Color(0xFF28271F), ledOff = Color(0xFF37362E),
    accent = Color(0xFF8496FF), accentInk = Color(0xFF0E1030), accentBg = Color(0xFF20264A),
    ok = Color(0xFF5DCB8A), okFill = Color(0xFF3FB672), okBg = Color(0xFF16301F),
    warn = Color(0xFFF2B847), warnFill = Color(0xFFEFA514), warnBg = Color(0xFF352711),
    crit = Color(0xFFFF7A62), critFill = Color(0xFFE8543A), critBg = Color(0xFF3A1A14),
    code = Color(0xFF0A0A08), codeInk = Color(0xFFE2DED2),
)

/**
 * Satu-satunya props visual yang boleh diisi model. OpenUI membaca enum ini sebagai union string
 * "normal" | "ok" | "warn" | "crit" | "off", jadi nilai lain ditolak parser (type-mismatch) dan jatuh ke default.
 * Nama huruf kecil disengaja karena menjadi nilai di OpenUI Lang. Suppress ktlint/detekt enum-naming.
 */
@Suppress("EnumEntryName", "ktlint:standard:enum-entry-name-case")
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

// Tambahkan Archivo (variable, axis wdth 62..125) dan JetBrains Mono ke res/font/.
// Archivo "wide" = wdth 112; jika variable font sulit, pakai Archivo Expanded statis.
val Archivo = FontFamily(
    Font(R.font.archivo_regular, FontWeight.Normal),
    Font(R.font.archivo_medium, FontWeight.Medium),
    Font(R.font.archivo_bold, FontWeight.Bold),
    Font(R.font.archivo_extrabold, FontWeight.ExtraBold),
)
val Mono = FontFamily(
    Font(R.font.jetbrainsmono_regular, FontWeight.Normal),
    Font(R.font.jetbrainsmono_semibold, FontWeight.SemiBold),
)

object SwType {
    val hero = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 28.sp)
    val bigNumber = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 32.sp)
    val title = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    val body = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp)
    val button = TextStyle(fontFamily = Archivo, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
    val tape = TextStyle(fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, letterSpacing = 0.07.em)
    val label = TextStyle(fontFamily = Mono, fontSize = 10.5.sp, letterSpacing = 0.06.em)
    val mono = TextStyle(fontFamily = Mono, fontSize = 12.sp)
    val source = TextStyle(fontFamily = Mono, fontSize = 10.5.sp)
}

object SwShapes {
    val module = RoundedCornerShape(10.dp)
    val button = RoundedCornerShape(8.dp)
    val chip = RoundedCornerShape(6.dp)
    val tape = RoundedCornerShape(3.dp)
    val led = RoundedCornerShape(2.dp)
    val meterSeg = RoundedCornerShape(1.5.dp)
}

val LocalSwColors = staticCompositionLocalOf { SwLight }
object Sw { val c: SwColors @Composable get() = LocalSwColors.current }

@Composable
fun SmartWimboxTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSwColors provides if (dark) SwDark else SwLight, content = content)
}
