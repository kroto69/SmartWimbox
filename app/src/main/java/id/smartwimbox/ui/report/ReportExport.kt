package id.smartwimbox.ui.report

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.domain.report.CsvWriter
import id.smartwimbox.domain.report.ReportDoc
import id.smartwimbox.domain.report.ReportFormat
import id.smartwimbox.domain.report.ReportRequest
import id.smartwimbox.domain.report.ReportService
import id.smartwimbox.domain.report.ReportText
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.SwToggle
import id.smartwimbox.ui.Toast
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.ResultBox
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Permintaan dari tombol Unduh/Bagikan di komponen. */
/** [format] diisi oleh tombol PDF/CSV langsung (kartu laporan Riwayat): sheet langsung membuat file itu. */
data class ExportRequest(val req: ReportRequest, val share: Boolean, val id: Long = System.nanoTime(), val format: ReportFormat? = null)

/** File sementara untuk Bagikan (cache/reports). Dihapus setelah dibagikan dan saat app mulai. */
object ReportFiles {
    const val AUTHORITY_SUFFIX = ".reports"
    /** Jeda sebelum file dihapus setelah lembar bagikan ditutup: app penerima (mis. email) bisa membaca belakangan. */
    const val DELETE_AFTER_SHARE_MS = 60_000L

    fun dir(ctx: Context) = File(ctx.cacheDir, "reports").apply { mkdirs() }

    fun purge(ctx: Context, olderThanMs: Long = 10 * 60_000L) {
        val now = System.currentTimeMillis()
        dir(ctx).listFiles()?.filter { now - it.lastModified() > olderThanMs }?.forEach { it.delete() }
    }
}

private class Produced(val doc: ReportDoc, val name: String, val format: ReportFormat, val bytes: ByteArray)

@Composable
fun ReportExportSheet(vm: AppViewModel, ex: ExportRequest, onClose: () -> Unit) {
    val c = Sw.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val model by vm.model.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<ReportFormat?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var withAi by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Produced?>(null) }
    var sharedFile by remember { mutableStateOf<File?>(null) }

    fun saved(uri: Uri?) {
        val p = pending ?: return
        if (uri == null) { busy = null; return }   // dibatalkan di pemilih file
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(p.bytes) } ?: error(tr(R.string.s_tidak_bisa_menulis_abd6b)) }.isSuccess
            }
            busy = null; pending = null
            if (ok) { vm.toast.value = Toast(tr(R.string.s_tersimpan_a8119, p.name)); onClose() } else error = tr(R.string.s_gagal_menulis_file_pilih_lokasi_eb133)
        }
    }

    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ReportFormat.pdf.mime)) { saved(it) }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ReportFormat.csv.mime)) { saved(it) }
    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val f = sharedFile
        busy = null
        sharedFile = null
        // Hapus file sementara setelah dibagikan (dengan jeda untuk app penerima yang membaca belakangan).
        if (f != null) vm.g.scope.launch(Dispatchers.IO) { delay(ReportFiles.DELETE_AFTER_SHARE_MS); f.delete() }
        onClose()
    }

    suspend fun produce(format: ReportFormat): Produced {
        var doc = vm.g.reports.build(ex.req)
        if (withAi) doc = try {
            vm.g.reports.withAiSummary(doc)
        } catch (e: Exception) {
            vm.toast.value = Toast(tr(R.string.s_ringkasan_ai_gagal_laporan_dibuat_d90c7), ok = false)
            doc
        }
        val name = ReportText.fileName(doc.router, doc.kind, doc.generatedAt, doc.zoneId, format)
        val bytes = withContext(Dispatchers.Default) {
            when (format) {
                ReportFormat.pdf -> ReportPdf(ReportPdf.Fonts.load(ctx)).pdfBytes(doc)
                ReportFormat.csv -> CsvWriter.bytes(doc.csv)
            }
        }
        return Produced(doc, name, format, bytes)
    }

    fun run(format: ReportFormat) {
        if (busy != null) return
        busy = format; error = null
        scope.launch {
            val p = try { produce(format) } catch (e: ReportService.NoData) {
                error = e.message; busy = null; return@launch
            } catch (e: Exception) {
                error = tr(R.string.s_laporan_gagal_dibuat_c6546, e.message ?: e.javaClass.simpleName); busy = null; return@launch
            }
            if (!ex.share) {
                pending = p
                (if (format == ReportFormat.pdf) savePdf else saveCsv).launch(p.name)
            } else {
                // getUriForFile membaca disk (cacheDir), jadi ikut di IO (StrictMode DiskReadViolation).
                val (f, uri) = withContext(Dispatchers.IO) {
                    ReportFiles.purge(ctx)
                    val file = File(ReportFiles.dir(ctx), p.name).apply { writeBytes(p.bytes) }
                    file to FileProvider.getUriForFile(ctx, ctx.packageName + ReportFiles.AUTHORITY_SUFFIX, file)
                }
                sharedFile = f
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = format.mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "${p.doc.title} · ${p.doc.router}")
                    clipData = ClipData.newRawUri(p.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                shareLauncher.launch(Intent.createChooser(send, tr(R.string.s_bagikan_laporan_18397)))
            }
        }
    }

    androidx.compose.runtime.LaunchedEffect(ex.id) { ex.format?.let { run(it) } }

    SwSheet(if (ex.share) tr(R.string.s_bagikan_laporan_18397) else tr(R.string.s_unduh_laporan_c8e6b), { if (busy == null) onClose() }) {
        Text(ex.req.kind.label, style = SwType.title, color = c.ink, modifier = Modifier.padding(top = 4.dp))
        Text(
            tr(R.string.s_isi_laporan_disusun_dari_data_0c00c),
            style = SwType.small, color = c.ink2, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SwButton(
                (if (ex.share) tr(R.string.s_bagikan_pdf_60b6a) else tr(R.string.s_unduh_pdf_063fd)) + tr(R.string.s_untuk_dibaca_dan_dikirim_dd8d3), { run(ReportFormat.pdf) },
                Modifier.fillMaxWidth(), kind = BtnKind.Primary, enabled = busy == null, loading = busy == ReportFormat.pdf,
            )
            SwButton(
                (if (ex.share) tr(R.string.s_bagikan_csv_91a33) else tr(R.string.s_unduh_csv_38c93)) + tr(R.string.s_data_mentah_untuk_excel_acf8e), { run(ReportFormat.csv) },
                Modifier.fillMaxWidth(), enabled = busy == null, loading = busy == ReportFormat.csv,
            )
        }
        SwToggle(
            tr(R.string.s_tambahkan_ringkasan_ai_2d4ad), withAi, { withAi = it }, enabled = model.configured && busy == null,
            detail = if (model.configured) tr(R.string.s_hanya_untuk_pdf_isi_laporan_19bf1)
            else tr(R.string.s_atur_model_ai_dulu_di_504fe),
        )
        error?.let { ResultBox(Status.crit, tr(R.string.s_belum_bisa_dibuat_18271), it, Modifier.padding(vertical = 8.dp)) }
    }
}
