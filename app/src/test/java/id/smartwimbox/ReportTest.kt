package id.smartwimbox

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import id.smartwimbox.domain.SecretFilter
import id.smartwimbox.domain.report.CsvWriter
import id.smartwimbox.domain.report.ReportDoc
import id.smartwimbox.domain.report.ReportFormat
import id.smartwimbox.domain.report.ReportKind
import id.smartwimbox.domain.report.ReportLine
import id.smartwimbox.domain.report.ReportSanitizer
import id.smartwimbox.domain.report.ReportStat
import id.smartwimbox.domain.report.ReportTable
import id.smartwimbox.domain.report.ReportText
import id.smartwimbox.ui.report.ReportPdf
import id.smartwimbox.ui.theme.Status
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Laporan unduh/bagikan: CSV, nama file, penyaringan rahasia, dan tata letak PDF halaman 1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReportTest {
    private val zone = "Asia/Jakarta"
    private val t0 = 1_765_500_000_000L // 2025-12-12 07:40 WIB

    private fun doc(extraRows: List<List<String>> = emptyList()) = ReportDoc(
        ReportKind.monitor, "Pantau trafik 1 jam", "Core-01", "7.16.2",
        "12 Des 2025 07:40 – 08:40", t0 + 3_600_000, t0 + 3_590_000, zone,
        ReportLine(Status.warn, "3 sesi putus, terbanyak budi (2×)."),
        listOf(ReportStat("WAN puncak", "412", "Mbps"), ReportStat("CPU puncak", "93", "%", Status.crit), ReportStat("Putus", "3", "sesi", Status.warn)),
        listOf(ReportLine(Status.normal, "Puncak WAN 412 Mbps pukul 08:12."), ReportLine(Status.ok, "Tidak ada celah data."), ReportLine(Status.crit, "CPU sempat 93%.")),
        listOf(ReportTable("Sampel", listOf("Waktu", "CPU", "Alamat"), listOf(listOf("07:41", "12%", "10.0.0.1")) + extraRows, listOf(Status.ok) + extraRows.map { Status.off }, setOf(0, 1, 2))),
        ReportTable("sampel", listOf("waktu", "cpu_pct"), listOf(listOf("2025-12-12T07:41+07:00", "12"))),
    )

    // ---------------- CSV ----------------

    @Test fun csvHasBomCrlfAndEscapesCommaQuoteNewline() {
        val t = ReportTable("x", listOf("nama", "catatan"), listOf(listOf("budi, rumah 2", "kata \"cepat\""), listOf("ani", "baris1\nbaris2"), listOf("plain", " spasi")))
        val csv = CsvWriter.write(t)
        assertTrue(csv.startsWith("﻿"), "BOM UTF-8 untuk Excel")
        val body = csv.removePrefix("﻿")
        assertEquals(
            "nama,catatan\r\n" +
                "\"budi, rumah 2\",\"kata \"\"cepat\"\"\"\r\n" +
                "ani,\"baris1\nbaris2\"\r\n" +
                "plain,\" spasi\"\r\n",
            body,
        )
        val bytes = CsvWriter.bytes(t)
        assertEquals(listOf(0xEF, 0xBB, 0xBF), bytes.take(3).map { it.toInt() and 0xFF })
    }

    @Test fun csvNeutralisesSpreadsheetFormulas() {
        assertEquals("'=HYPERLINK(\"x\")".let { "\"" + it.replace("\"", "\"\"") + "\"" }, CsvWriter.escape("=HYPERLINK(\"x\")"))
        assertEquals("'+62812", CsvWriter.escape("+62812"))
        assertEquals("'@sum", CsvWriter.escape("@sum"))
        assertEquals("-12.5", CsvWriter.escape("-12.5"))   // angka negatif tetap angka
        assertEquals("–", CsvWriter.escape("–"))
    }

    @Test fun csvAddsStatusColumnAsWordNotColour() {
        val t = ReportTable("x", listOf("a"), listOf(listOf("1"), listOf("2")), listOf(Status.crit, Status.ok))
        val lines = CsvWriter.write(t).removePrefix("﻿").split("\r\n")
        assertEquals("a,status", lines[0])
        assertEquals("1,KRITIS", lines[1])
        assertEquals("2,OK", lines[2])
    }

    // ---------------- Nama file ----------------

    @Test fun fileNameUsesOnlyLettersDigitsDashDotUnderscore() {
        val n = ReportText.fileName("Core #1 / Gedung Ä", ReportKind.monitor, t0, zone, ReportFormat.pdf)
        assertEquals("SmartWimbox_Core-1-Gedung_monitor_20251212-0740.pdf", n)
        assertTrue(Regex("^[A-Za-z0-9._-]+$").matches(n))
        assertEquals("SmartWimbox_router_brief_20251212-0740.csv", ReportText.fileName("///", ReportKind.brief, t0, zone, ReportFormat.csv))
    }

    // ---------------- Rahasia ----------------

    @Test fun sanitizerRemovesPasswordsPppSecretsAndApiKey() {
        val routerPass = "R0uterPass!"
        val apiKey = "sk-live-abcdef123456"
        val pppSecret = "budi-rahasia-99"
        val f = SecretFilter { listOf(routerPass, apiKey) }
        val dirty = doc().copy(
            title = "Laporan $routerPass",
            verdict = ReportLine(Status.warn, "login gagal key=$apiKey"),
            highlights = listOf(ReportLine(Status.normal, "secret budi = $pppSecret"), ReportLine(Status.normal, "user admin changed password")),
            tables = listOf(ReportTable("t", listOf("Nama", "Password", "Catatan"), listOf(listOf("budi", pppSecret, "pakai $pppSecret")))),
            csv = ReportTable("c", listOf("nama", "secret", "comment"), listOf(listOf("budi", pppSecret, "token: $apiKey"))),
            aiSummary = "Ringkas: $routerPass",
        )
        val clean = ReportSanitizer.apply(dirty, f, extraSecrets = listOf(pppSecret))
        val all = buildString {
            append(clean.title); append(clean.verdict); append(clean.highlights); append(clean.tables); append(clean.csv); append(clean.aiSummary)
            append(CsvWriter.write(clean.csv))
        }
        listOf(routerPass, apiKey, pppSecret).forEach { assertFalse(it in all, "bocor: $it") }
        assertEquals(listOf("Nama", "Catatan"), clean.tables[0].columns, "kolom Password dibuang")
        assertEquals(listOf("nama", "comment"), clean.csv.columns, "kolom secret dibuang")
        assertTrue(clean.highlights[1].text.startsWith("(disembunyikan"), "baris yang menyebut password tidak ditampilkan")
    }

    // ---------------- PDF halaman 1 ----------------

    private fun close(a: Int, b: Int, tol: Int = 12) =
        abs(Color.red(a) - Color.red(b)) <= tol && abs(Color.green(a) - Color.green(b)) <= tol && abs(Color.blue(a) - Color.blue(b)) <= tol

    private fun Bitmap.count(color: Int, x0: Int = 0, y0: Int = 0, x1: Int = width, y1: Int = height): Int {
        var n = 0
        for (y in y0 until y1 step 2) for (x in x0 until x1 step 2) if (close(getPixel(x, y), color)) n++
        return n
    }

    @Test fun pdfPageOneFollowsDesign() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val rows = (1..80).map { listOf("07:%02d".format(it % 60), "${it % 100}%", "10.0.0.$it") }
        val pages = ReportPdf(ReportPdf.Fonts.load(ctx)).bitmaps(doc(rows), scale = 2f)
        assertTrue(pages.size >= 2, "halaman 1 ringkasan, rincian di halaman berikutnya")
        val p1 = pages[0]
        File("build/reports").mkdirs()
        File("build/reports/report-page1.png").outputStream().use { p1.compress(Bitmap.CompressFormat.PNG, 100, it) }
        File("build/reports/report-page2.png").outputStream().use { pages[1].compress(Bitmap.CompressFormat.PNG, 100, it) }

        val s = 2
        val m = (ReportPdf.M * s).toInt()
        // Latar kertas (card), bukan putih polos.
        assertTrue(close(p1.getPixel(5, 5), ReportPdf.PAPER, 2))
        // Pita tape hitam di kiri atas (DESIGN: Tape default = ink).
        assertTrue(p1.count(ReportPdf.INK, m, m, m + 200, m + 16 * s) > 300, "pita tape hitam")
        // LED berwarna status: crit, warn, ok semuanya tergambar di ringkasan.
        listOf(Status.crit, Status.warn, Status.ok).forEach { st ->
            assertTrue(p1.count(ReportPdf.fill(st)) > 20, "LED ${st.name}")
            // Kata status ikut tergambar di pita status (latar lembut status).
            assertTrue(p1.count(ReportPdf.halo(st)) > 40, "pita/halo ${st.name}")
        }
        // Rincian (tabel sampel) tidak ada di halaman 1: LED off untuk baris sampel gagal hanya di halaman 2+.
        assertTrue(pages.drop(1).sumOf { it.count(ReportPdf.LED_OFF) } > 20)
    }

    @Test fun changesTableHasNoCommandsAndReadableStatus() {
        val rows = listOf(
            id.smartwimbox.domain.report.ReportChanges.Row(t0, "crud_pppoe_create", "budi", "ok", false, "dibuat · OK dipermanenkan"),
            id.smartwimbox.domain.report.ReportChanges.Row(t0 + 60_000, "script", "Anti brute force", "ok", true, "3 baris jalan"),
            id.smartwimbox.domain.report.ReportChanges.Row(t0 + 120_000, "crud_queue_update", "q1", "err", false, "failure"),
        )
        val t = id.smartwimbox.domain.report.ReportChanges.table(rows, zone)!!
        assertEquals(listOf("Waktu", "Jenis", "Target", "Status", "Hasil"), t.columns)
        assertEquals(listOf("PPPoE buat", "Script", "Queue ubah"), t.rows.map { it[1] })
        assertEquals(listOf("berhasil", "dibatalkan", "gagal"), t.rows.map { it[3] })
        assertEquals(listOf(Status.ok, Status.warn, Status.crit), t.rowStatus)
        kotlin.test.assertNull(id.smartwimbox.domain.report.ReportChanges.table(emptyList(), zone))
    }
}
