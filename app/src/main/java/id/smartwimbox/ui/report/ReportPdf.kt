package id.smartwimbox.ui.report

import id.smartwimbox.i18n.tr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import id.smartwimbox.R
import id.smartwimbox.domain.report.ReportDoc
import id.smartwimbox.domain.report.ReportLine
import id.smartwimbox.domain.report.ReportTable
import id.smartwimbox.domain.report.ReportText
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.SwLight
import java.io.ByteArrayOutputStream

/**
 * PDF laporan dengan android.graphics.pdf.PdfDocument (tanpa dependensi baru).
 * Tata letak mengikuti DESIGN.md versi terang (kertas): pita tape hitam, LED kotak dengan halo + KATA status
 * (tidak hanya warna), JetBrains Mono untuk IP/waktu/angka, Archivo untuk judul dan angka besar.
 * Halaman 1 = ringkasan; halaman berikutnya = rincian tabel.
 */
class ReportPdf(private val fonts: Fonts) {

    data class Fonts(val display: Typeface, val body: Typeface, val bodyBold: Typeface, val mono: Typeface, val monoBold: Typeface) {
        companion object {
            /** Archivo variabel: disalin sekali ke cache supaya Typeface.Builder(File) bisa mengatur wght/wdth (API 26+). */
            private fun archivoFile(ctx: Context): java.io.File? = runCatching {
                java.io.File(ctx.cacheDir, "fonts/archivo.ttf").also { f ->
                    if (!f.exists() || f.length() == 0L) {
                        f.parentFile?.mkdirs()
                        ctx.resources.openRawResource(R.font.archivo).use { inp -> f.outputStream().use { inp.copyTo(it) } }
                    }
                }
            }.getOrNull()

            fun load(ctx: Context): Fonts {
                val archivo = runCatching { ResourcesCompat.getFont(ctx, R.font.archivo) }.getOrNull() ?: Typeface.SANS_SERIF
                val file = archivoFile(ctx)
                fun variant(settings: String): Typeface? = file?.let { f -> runCatching { Typeface.Builder(f).setFontVariationSettings(settings).build() }.getOrNull() }
                val display = variant("'wght' 800, 'wdth' 122") ?: Typeface.create(archivo, Typeface.BOLD)
                val bold = variant("'wght' 700, 'wdth' 100") ?: Typeface.create(archivo, Typeface.BOLD)
                val body = variant("'wght' 400, 'wdth' 100") ?: archivo
                val mono = runCatching { ResourcesCompat.getFont(ctx, R.font.jetbrainsmono_regular) }.getOrNull() ?: Typeface.MONOSPACE
                val monoBold = runCatching { ResourcesCompat.getFont(ctx, R.font.jetbrainsmono_semibold) }.getOrNull() ?: Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                return Fonts(display, body, bold, mono, monoBold)
            }
        }
    }

    /** Tujuan gambar: PdfDocument (app) atau Bitmap (test/screenshot). */
    interface Sink {
        fun page(n: Int): Canvas
        fun finish(n: Int)
    }

    companion object {
        const val W = 595f   // A4 dalam pt
        const val H = 842f
        const val M = 36f

        private val c = SwLight
        val PAPER = c.card.toArgb()
        val INK = c.ink.toArgb()
        val INK2 = c.ink2.toArgb()
        val INK3 = c.ink3.toArgb()
        val RULE = c.rule.toArgb()
        val RULE2 = c.rule2.toArgb()
        val LED_OFF = c.ledOff.toArgb()
        val ACCENT = c.accent.toArgb()
        val ACCENT_INK = c.accentInk.toArgb()
        val TAPE = c.tapeBg.toArgb()
        val TAPE_INK = c.tapeInk.toArgb()

        fun fill(s: Status): Int = when (s) {
            Status.ok -> c.okFill.toArgb(); Status.warn -> c.warnFill.toArgb(); Status.crit -> c.critFill.toArgb()
            Status.normal -> c.ink.toArgb(); Status.off -> c.ledOff.toArgb()
        }
        fun halo(s: Status): Int = when (s) {
            Status.ok -> c.okBg.toArgb(); Status.warn -> c.warnBg.toArgb(); Status.crit -> c.critBg.toArgb()
            else -> Color.TRANSPARENT
        }
        fun tone(s: Status): Int = when (s) {
            Status.ok -> c.ok.toArgb(); Status.warn -> c.warn.toArgb(); Status.crit -> c.crit.toArgb()
            Status.normal -> c.ink2.toArgb(); Status.off -> c.ink3.toArgb()
        }
    }

    private fun paint(tf: Typeface, size: Float, color: Int = INK) = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textSize = size; this.color = color }

    // ---------------- Halaman ----------------

    private inner class Writer(private val sink: Sink, private val doc: ReportDoc) {
        var pageNo = 0
        lateinit var cv: Canvas
        var y = 0f
        private val pages = mutableListOf<Int>()

        fun newPage() {
            if (pageNo > 0) footerAndFinish()
            pageNo++
            cv = sink.page(pageNo)
            cv.drawColor(PAPER)
            y = M
            band()
        }

        fun ensure(h: Float) { if (y + h > H - M - 24) newPage() }

        /** Pita tape hitam di atas setiap halaman: "SMARTWIMBOX" + jenis laporan + router. */
        private fun band() {
            val p = paint(fonts.monoBold, 8.5f, TAPE_INK).apply { letterSpacing = 0.08f }
            val label = tr(R.string.s_smartwimbox_32743, doc.kind.label.uppercase())
            val tw = p.measureText(label)
            // Pita tinta V4 + LED pink kecil (seperti logo), radius 4 pt.
            cv.drawRoundRect(RectF(M, y, M + tw + 24f, y + 16f), 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TAPE })
            cv.drawText(label, M + 7f, y + 11.3f, p)
            cv.drawRect(M + tw + 12f, y + 5f, M + tw + 17f, y + 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT })
            val right = doc.router.uppercase()
            val pr = paint(fonts.mono, 8.5f, INK3).apply { letterSpacing = 0.06f }
            cv.drawText(right, W - M - pr.measureText(right), y + 11.3f, pr)
            y += 16f
            cv.drawRect(M, y + 6f, W - M, y + 7.2f, Paint().apply { color = INK })
            y += 18f
        }

        fun footerAndFinish() {
            val p = paint(fonts.mono, 7.5f, INK3)
            cv.drawRect(M, H - M - 14f, W - M, H - M - 13.4f, Paint().apply { color = RULE })
            val left = doc.fetchedAt?.let { tr(R.string.s_data_dari_router_diambil_ba6ed, ReportText.short(it, doc.zoneId)) } ?: tr(R.string.s_belum_ada_data_dari_router_be35f)
            cv.drawText(left, M, H - M - 3f, p)
            val right = "HALAMAN $pageNo"
            cv.drawText(right, W - M - p.measureText(right), H - M - 3f, p)
            sink.finish(pageNo)
        }

        // ---------- primitif ----------

        fun wrap(text: String, p: Paint, width: Float, maxLines: Int = 50): List<String> {
            val out = mutableListOf<String>()
            for (para in text.split('\n')) {
                var line = ""
                for (word in para.split(' ')) {
                    val cand = if (line.isEmpty()) word else "$line $word"
                    if (p.measureText(cand) <= width) line = cand else {
                        if (line.isNotEmpty()) out += line
                        var w = word
                        while (p.measureText(w) > width && w.length > 1) {
                            val n = p.breakText(w, true, width, null).coerceAtLeast(1)
                            out += w.substring(0, n); w = w.substring(n)
                        }
                        line = w
                    }
                }
                out += line
            }
            return if (out.size > maxLines) out.take(maxLines - 1) + (out[maxLines - 1].take(60) + "…") else out
        }

        fun text(t: String, p: Paint, x: Float = M, width: Float = W - 2 * M, lh: Float = p.textSize * 1.35f, maxLines: Int = 50): Float {
            val lines = wrap(t, p, width, maxLines)
            lines.forEach { l -> ensure(lh); cv.drawText(l, x, y + p.textSize, p); y += lh }
            return lines.size * lh
        }

        /** LED kotak 9pt dengan halo 15pt (ok/warn/crit), sama seperti Led di app. */
        fun led(x: Float, top: Float, s: Status) {
            val h = halo(s)
            if (h != Color.TRANSPARENT) cv.drawRoundRect(RectF(x, top, x + 12f, top + 12f), 3f, 3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = h })
            cv.drawRoundRect(RectF(x + 2.5f, top + 2.5f, x + 9.5f, top + 9.5f), 1.5f, 1.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill(s) })
        }

        fun tapeWidth(s: Status): Float = paint(fonts.monoBold, 7f).apply { letterSpacing = 0.08f }.measureText(ReportText.statusWord(s)) + 10f

        /** Pita status (latar lembut + teks status), selalu ada kata, bukan hanya warna. Mengembalikan lebar. */
        fun statusTape(x: Float, top: Float, s: Status): Float {
            val word = ReportText.statusWord(s)
            val p = paint(fonts.monoBold, 7f, tone(s)).apply { letterSpacing = 0.08f }
            val w = p.measureText(word) + 10f
            val bg = halo(s).takeIf { it != Color.TRANSPARENT } ?: RULE2
            cv.drawRoundRect(RectF(x, top, x + w, top + 12f), 2f, 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg })
            cv.drawText(word, x + 5f, top + 8.7f, p)
            return w
        }

        fun sectionLabel(t: String) {
            ensure(30f)
            y += 8f
            val p = paint(fonts.monoBold, 8f, INK3).apply { letterSpacing = 0.1f }
            cv.drawText(t.uppercase(), M, y + 8f, p)
            y += 13f
            cv.drawRect(M, y, W - M, y + 0.6f, Paint().apply { color = RULE })
            y += 6f
        }

        fun statusLine(l: ReportLine, size: Float = 10f) {
            val p = paint(fonts.body, size, INK)
            val tapeW = 64f
            val lines = wrap(l.text, p, W - 2 * M - 18f - tapeW - 6f, 6)
            val lh = size * 1.4f
            ensure(lh * lines.size + 4f)
            led(M, y + 1.5f, l.status)
            statusTape(W - M - tapeWidth(l.status), y + 1.5f, l.status)
            lines.forEach { s -> cv.drawText(s, M + 18f, y + size, p); y += lh }
            y += 3f
        }

        // ---------- halaman 1: ringkasan ----------

        fun summary() {
            // Judul
            text(doc.title, paint(fonts.display, 22f, INK), lh = 25f, maxLines = 3)
            y += 6f
            // Kepala: kunci mono huruf besar, nilai mono untuk waktu.
            val kp = paint(fonts.monoBold, 7.5f, INK3).apply { letterSpacing = 0.08f }
            val vp = paint(fonts.mono, 8.8f, INK)
            ReportText.header(doc).forEach { (k, v) ->
                ensure(13f)
                cv.drawText(k.uppercase(), M, y + 8.5f, kp)
                val lines = wrap(v, vp, W - 2 * M - 70f, 3)
                lines.forEach { l -> cv.drawText(l, M + 70f, y + 8.5f, vp); y += 12f }
            }
            y += 4f
            // Vonis
            doc.verdict?.let { v ->
                sectionLabel(tr(R.string.s_vonis_97920))
                val p = paint(fonts.bodyBold, 13f, INK)
                val lines = wrap(v.text, p, W - 2 * M - 22f, 4)
                ensure(lines.size * 17f + 22f)
                led(M, y + 2f, v.status)
                lines.forEach { l -> cv.drawText(l, M + 20f, y + 12f, p); y += 17f }
                statusTape(M + 20f, y + 2f, v.status); y += 20f
            }
            // Angka
            if (doc.stats.isNotEmpty()) {
                sectionLabel(tr(R.string.s_angka_35596))
                val cols = 3
                val cw = (W - 2 * M) / cols
                doc.stats.chunked(cols).forEach { row ->
                    ensure(50f)
                    row.forEachIndexed { i, s ->
                        val x = M + i * cw
                        cv.drawText(s.label.uppercase(), x, y + 8f, paint(fonts.monoBold, 7f, INK3).apply { letterSpacing = 0.08f })
                        val vp2 = paint(fonts.display, 19f, if (s.status == Status.normal) INK else tone(s.status))
                        cv.drawText(s.value, x, y + 30f, vp2)
                        if (s.unit.isNotBlank()) cv.drawText(s.unit, x + vp2.measureText(s.value) + 3f, y + 30f, paint(fonts.mono, 8.5f, INK2))
                        if (s.status != Status.normal) { led(x, y + 35f, s.status); cv.drawText(ReportText.statusWord(s.status), x + 15f, y + 44f, paint(fonts.monoBold, 6.8f, tone(s.status))) }
                        if (i > 0) cv.drawRect(x - 8f, y, x - 7.4f, y + 46f, Paint().apply { color = RULE2 })
                    }
                    y += 52f
                }
            }
            // Sorotan
            if (doc.highlights.isNotEmpty()) {
                sectionLabel(tr(R.string.s_sorotan_4db28))
                doc.highlights.take(12).forEach { statusLine(it) }
            }
            if (doc.note.isNotBlank()) {
                y += 4f
                text(doc.note, paint(fonts.body, 8.5f, INK3), maxLines = 4)
            }
            doc.aiSummary?.let { ai ->
                y += 6f
                ensure(60f)
                // Bagian terpisah, berlabel jelas, dengan pita aksen (bukan data router).
                val p = paint(fonts.monoBold, 8.5f, ACCENT_INK).apply { letterSpacing = 0.08f }
                val label = tr(R.string.s_ringkasan_ai_a2933)
                cv.drawRoundRect(RectF(M, y, M + p.measureText(label) + 14f, y + 16f), 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT })
                cv.drawText(label, M + 7f, y + 11.3f, p)
                y += 22f
                text(ai, paint(fonts.body, 10f, INK), maxLines = 14)
                text(tr(R.string.s_dibuat_model_ai_dari_isi_b4db1), paint(fonts.body, 8f, INK3), maxLines = 2)
            }
        }

        // ---------- halaman 2+: rincian ----------

        fun table(t: ReportTable) {
            val hasStatus = t.rowStatus.any { it != null }
            val statusW = if (hasStatus) 82f else 0f
            val avail = W - 2 * M - statusW
            val hp = paint(fonts.monoBold, 7f, INK3).apply { letterSpacing = 0.08f }
            val bp = paint(fonts.body, 8.8f, INK)
            val mp = paint(fonts.mono, 8.3f, INK)
            // Lebar kolom: proporsional ke panjang isi, kolom mono/angka sempit.
            val weights = t.columns.indices.map { i ->
                val maxLen = (t.rows.take(200).maxOfOrNull { it.getOrElse(i) { "" }.length } ?: 0).coerceAtLeast(t.columns[i].length)
                maxLen.coerceIn(4, 60).toFloat()
            }
            val total = weights.sum().coerceAtLeast(1f)
            val widths = weights.map { avail * it / total }
            fun header() {
                ensure(30f)
                var x = M + statusW
                if (hasStatus) cv.drawText("STATUS", M, y + 8f, hp)
                t.columns.forEachIndexed { i, col -> cv.drawText(col.uppercase(), x, y + 8f, hp); x += widths[i] }
                y += 12f
                cv.drawRect(M, y, W - M, y + 0.9f, Paint().apply { color = INK })
                y += 4f
            }
            sectionLabel(t.title)
            if (t.rows.isEmpty()) { text(tr(R.string.s_tidak_ada_data_e26a4), paint(fonts.body, 9f, INK3)); return }
            header()
            t.rows.forEachIndexed { ri, row ->
                val cells = t.columns.indices.map { i ->
                    val p = if (i in t.monoCols) mp else bp
                    wrap(row.getOrElse(i) { "" }, p, widths[i] - 6f, 4) to p
                }
                val lines = cells.maxOf { it.first.size }.coerceAtLeast(1)
                val rh = lines * 11.5f + 5f
                if (y + rh > H - M - 24) { newPage(); header() }
                t.rowStatus.getOrNull(ri)?.let { s ->
                    led(M, y + 1f, s)
                    cv.drawText(ReportText.statusWord(s), M + 15f, y + 9.5f, paint(fonts.monoBold, 6.8f, tone(s)))
                }
                var x = M + statusW
                cells.forEachIndexed { i, (ls, p) ->
                    ls.forEachIndexed { li, l -> cv.drawText(l, x, y + 9.5f + li * 11.5f, p) }
                    x += widths[i]
                }
                y += rh
                cv.drawRect(M, y - 2f, W - M, y - 1.5f, Paint().apply { color = RULE2 })
            }
        }

        fun write() {
            newPage()
            summary()
            if (doc.tables.isNotEmpty()) {
                newPage()
                doc.tables.forEach { table(it); y += 8f }
            }
            footerAndFinish()
        }
    }

    /** Gambar semua halaman ke [sink]. Mengembalikan jumlah halaman. */
    fun draw(doc: ReportDoc, sink: Sink): Int = Writer(sink, doc).run { write(); pageNo }

    fun pdfBytes(doc: ReportDoc): ByteArray {
        val pdf = PdfDocument()
        var cur: PdfDocument.Page? = null
        try {
            draw(doc, object : Sink {
                override fun page(n: Int): Canvas = pdf.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), n).create()).also { cur = it }.canvas
                override fun finish(n: Int) { cur?.let { pdf.finishPage(it) }; cur = null }
            })
            return ByteArrayOutputStream().use { out -> pdf.writeTo(out); out.toByteArray() }
        } finally {
            pdf.close()
        }
    }

    /** Render ke bitmap (skala [scale]) untuk test/screenshot halaman. */
    fun bitmaps(doc: ReportDoc, scale: Float = 2f): List<Bitmap> {
        val out = mutableListOf<Bitmap>()
        draw(doc, object : Sink {
            override fun page(n: Int): Canvas {
                val b = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
                out += b
                return Canvas(b).apply { scale(scale, scale) }
            }
            override fun finish(n: Int) {}
        })
        return out
    }
}
