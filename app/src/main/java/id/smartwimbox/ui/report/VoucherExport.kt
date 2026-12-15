package id.smartwimbox.ui.report

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import id.smartwimbox.domain.crud.Vouchers
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bagian 6.7: ekspor voucher hotspot lewat SAF (pengguna memilih lokasi). Tidak ditulis ke log, cache, atau LLM;
 * isi hanya berada di memori sampai ditulis ke Uri yang dipilih pengguna.
 */
object VoucherExport {
    /** Nama berkas sesuai Bagian 9: SmartWimbox_<router>_<jenis>_<yyyyMMdd-HHmm>.<ext>. */
    fun fileName(router: String, ext: String, now: Long = System.currentTimeMillis()): String {
        val safe = router.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifBlank { "router" }
        return "SmartWimbox_${safe}_voucher_${SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date(now))}.$ext"
    }

    fun write(ctx: Context, uri: Uri, bytes: ByteArray): Boolean =
        runCatching { ctx.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) } != null }.getOrDefault(false)

    /** PDF A4, 3 kolom × 8 baris voucher per halaman. */
    fun pdf(codes: List<Vouchers.Code>, profile: String, router: String): ByteArray {
        val doc = PdfDocument()
        val w = 595; val h = 842; val cols = 3; val rows = 8; val m = 28f
        val cw = (w - 2 * m) / cols; val ch = (h - 2 * m - 20) / rows
        // PDF selalu terang dengan token v4 (sama dengan ReportPdf).
        val t = id.smartwimbox.ui.theme.SwLight
        val box = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.8f; color = t.rule.toArgb() }
        val small = Paint().apply { textSize = 8f; color = t.ink3.toArgb(); isAntiAlias = true }
        val mono = Paint().apply { textSize = 13f; typeface = Typeface.MONOSPACE; color = t.ink.toArgb(); isAntiAlias = true; isFakeBoldText = true }
        codes.chunked(cols * rows).forEachIndexed { pi, page ->
            val p = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pi + 1).create())
            val c = p.canvas
            c.drawText(tr(R.string.s_profil_voucher_hal_55e0a, router, profile, codes.size, pi + 1), m, m, small)
            page.forEachIndexed { i, v ->
                val x = m + (i % cols) * cw; val y = m + 12 + (i / cols) * ch
                c.drawRoundRect(x + 4, y + 4, x + cw - 4, y + ch - 4, 6f, 6f, box)
                c.drawText("User", x + 14, y + 26, small); c.drawText(v.user, x + 14, y + 44, mono)
                c.drawText(tr(R.string.s_sandi_afe49), x + 14, y + 62, small); c.drawText(v.password, x + 14, y + 80, mono)
            }
            doc.finishPage(p)
        }
        return ByteArrayOutputStream().use { out -> doc.writeTo(out); doc.close(); out.toByteArray() }
    }
}
