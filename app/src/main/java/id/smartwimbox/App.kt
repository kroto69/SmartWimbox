package id.smartwimbox

import android.app.Application
import android.os.StrictMode
import kotlinx.coroutines.Dispatchers
import androidx.work.Configuration
import id.smartwimbox.service.MonitorService
import kotlinx.coroutines.launch

class App : Application(), Configuration.Provider {
    val graph: AppGraph by lazy { AppGraph(this) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(android.util.Log.ERROR).build()

    override fun onCreate() {
        super.onCreate()
        // T6: bahasa app sebelum teks pertama dibaca.
        id.smartwimbox.i18n.L10n.init(this)
        if (BuildConfig.DEBUG) {
            // Debug: catat setiap I/O disk/jaringan di main thread (penyebab layar beku, docs/DECISIONS.md).
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
        }
        MonitorService.ensureChannels(this)
        id.smartwimbox.service.SafeApplyService.ensureChannel(this)
        id.smartwimbox.util.PowerWatch.register(this, graph.hub)
        graph.scope.launch(Dispatchers.IO) {
            // Bagian 3: mode riwayat chat menentukan DB chat (disk atau memori).
            runCatching { graph.chatMode.value = graph.prefs.now().chatMode }
            // Siapkan kunci Keystore dan cache rahasia di IO, bukan saat SecretFilter pertama dipakai.
            runCatching { graph.credStore.allSecrets() }
            // File laporan sementara yang tertinggal dari sesi sebelumnya.
            runCatching { id.smartwimbox.ui.report.ReportFiles.purge(this@App, olderThanMs = 0) }
            graph.schedulePeriodic()
            // Retensi (dulu di CollectWorker yang dimatikan Bagian 2): metrik & log 7 hari, sampel monitor 30 hari,
            // kebiasaan chip 60 hari. Tanpa jaringan.
            runCatching {
                val now = System.currentTimeMillis()
                graph.db.metrics().prune(now - 7 * 86_400_000L)
                graph.db.logs().prune(now - 7 * 86_400_000L)
                graph.db.monitor().pruneSamples(now - 30 * 86_400_000L)
                graph.db.actionEvents().prune(now - 60L * 86_400_000L)
                graph.db.llmRequests().prune(now - 3 * 86_400_000L)
            }
            // Lanjutkan monitor yang masih tercatat berjalan (proses dibunuh OEM).
            if (graph.db.monitor().allRunning().isNotEmpty()) runCatching { MonitorService.start(this@App) }
        }
    }
}
