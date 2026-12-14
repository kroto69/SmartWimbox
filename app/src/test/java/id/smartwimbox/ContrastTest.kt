package id.smartwimbox

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import id.smartwimbox.ui.theme.SwColors
import id.smartwimbox.ui.theme.SwDark
import id.smartwimbox.ui.theme.SwLight
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Skrip kontras" desain V4 (PROMPT A §2, §7): setiap pasangan teks/latar yang dipakai app harus >= 4.5:1
 * (WCAG AA teks normal), terang dan gelap. Dijalankan bersama unit test lain; hasil dicetak ke stdout
 * dan ditulis ke build/reports/contrast.md.
 */
class ContrastTest {

    private fun ratio(fg: Color, bg: Color): Double {
        val f = fg.compositeOver(bg).luminance().toDouble()
        val b = bg.luminance().toDouble()
        val (hi, lo) = if (f > b) f to b else b to f
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun pairs(c: SwColors): List<Triple<String, Color, Color>> = buildList {
        for ((bn, bg) in listOf("paper" to c.paper, "card" to c.card)) {
            add(Triple("ink/$bn", c.ink, bg)); add(Triple("ink2/$bn", c.ink2, bg)); add(Triple("ink3/$bn", c.ink3, bg))
            add(Triple("ok/$bn", c.ok, bg)); add(Triple("warn/$bn", c.warn, bg)); add(Triple("crit/$bn", c.crit, bg))
        }
        add(Triple("ok/okBg", c.ok, c.okBg)); add(Triple("warn/warnBg", c.warn, c.warnBg)); add(Triple("crit/critBg", c.crit, c.critBg))
        add(Triple("ink3/rule2", c.ink3, c.rule2))
        add(Triple("tapeInk/tapeBg", c.tapeInk, c.tapeBg))
        add(Triple("accentInk/accent", c.accentInk, c.accent))
        for ((pn, p) in listOf("blue" to c.pastelBlue, "peach" to c.pastelPeach, "mint" to c.pastelMint, "pink" to c.pastelPink)) {
            add(Triple("pastelInk/$pn", c.pastelInk, p))
        }
        add(Triple("codeInk/code", c.codeInk, c.code))
        add(Triple("codePrompt/code", c.codePrompt, c.code))
        add(Triple("codeComment/code", c.codeComment, c.code))
    }

    @Test fun textContrastAtLeastAA() {
        val report = StringBuilder("| tema | pasangan | rasio | lulus |\n|---|---|---|---|\n")
        val fails = mutableListOf<String>()
        for ((theme, c) in listOf("terang" to SwLight, "gelap" to SwDark)) {
            for ((name, fg, bg) in pairs(c)) {
                val r = ratio(fg, bg)
                val ok = r >= 4.5
                report.append("| $theme | $name | ${"%.2f".format(r)} | ${if (ok) "ya" else "TIDAK"} |\n")
                if (!ok) fails += "$theme $name ${"%.2f".format(r)}"
            }
        }
        println(report)
        File("build/reports").mkdirs()
        File("build/reports/contrast.md").writeText(report.toString())
        assertTrue("Kontras < 4.5:1: $fails", fails.isEmpty())
    }

    /** Aturan V4: tidak pakai putih murni / hitam murni di tema gelap. */
    @Test fun darkThemeAvoidsPureBlackAndWhite() {
        val c = SwDark
        for (col in listOf(c.paper, c.card, c.ink, c.ink2, c.tapeBg, c.tapeInk)) {
            assertTrue("warna murni di tema gelap: $col", col != Color.White && col != Color.Black)
        }
    }

    /** Tidak ada warna yang di-hardcode di luar SwTheme (PROMPT A §7). */
    @Test fun noHardcodedColorsOutsideTheme() {
        val root = File("src/main/java/id/smartwimbox")
        // Juga int ARGB literal (Paint PDF/Canvas): 0xFFrrggbb.toInt().
        val bad = Regex("""Color\(0x|Color\.(White|Black|Red|Blue|Green|Yellow|Gray|Cyan|Magenta)\b|Color\.parseColor|0x[Ff]{2}[0-9A-Fa-f]{6}\.toInt\(\)""")
        val hits = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "SwTheme.kt" }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, l -> if (bad.containsMatchIn(l) && !l.trimStart().startsWith("//")) "${f.name}:${i + 1}: ${l.trim()}" else null } }
            .toList()
        assertTrue("Warna hardcode:\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
