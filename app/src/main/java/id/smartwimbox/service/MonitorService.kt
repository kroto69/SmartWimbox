package id.smartwimbox.service

import id.smartwimbox.i18n.tr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import id.smartwimbox.App
import id.smartwimbox.MainActivity
import id.smartwimbox.R
import id.smartwimbox.data.db.MonitorRunEntity
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.monitor.ReportBuilder
import id.smartwimbox.domain.monitor.Report
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground Service monitoring (PRD §10, A7). Satu monitor per router, tetap jalan saat app ditutup.
 * Tidak memakai OpenUIView (tidak ada UI); hasil ditulis ke Room lalu laporan ditampilkan lewat komponen.
 */
class MonitorService : android.app.Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = ConcurrentHashMap<String, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val g = (application as App).graph
        ensureChannels(this)
        startInForeground(notification(tr(R.string.s_menyiapkan_pantauan_a78c6), null, 0))
        when (intent?.action) {
            ACTION_STOP -> intent.getStringExtra(EXTRA_RUN)?.let { id -> scope.launch { stopRun(id, early = true) } }
            else -> scope.launch {
                // Mulai/lanjutkan semua run yang berstatus running (juga setelah proses dimatikan OEM).
                g.db.monitor().allRunning().forEach { r -> if (jobs[r.id] == null) startRun(r) }
                if (jobs.isEmpty()) stopSelfSafely()
            }
        }
        return START_STICKY
    }

    private fun startInForeground(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIF_RUNNING, n, type)
    }

    private fun startRun(run: MonitorRunEntity) {
        val g = (application as App).graph
        jobs[run.id] = scope.launch {
            val creds = g.creds(run.routerId)
            val router = g.db.routers().get(run.routerId)
            if (creds == null || router == null) { stopRun(run.id, early = true, failed = true); return@launch }
            try {
                val selected = runCatching { g.json.decodeFromString<List<String>>(run.metricsJson).toSet() }.getOrDefault(id.smartwimbox.domain.monitor.MonitorMetrics.DEFAULT)
                // Latensi: rata-rata ping dari ROUTER ke target pertama tersimpan (sesi terminal terpisah, hanya baca).
                val pingTarget = runCatching { g.pingLive.targets(run.routerId).firstOrNull() }.getOrNull() ?: "8.8.8.8"
                val ping: suspend () -> Double? = {
                    (g.repo.ping(run.routerId, pingTarget, 3, 200, 8_000) as? id.smartwimbox.data.router.RouterRepository.PingOutcome.Ok)?.r?.avgMs
                }
                g.monitorEngine.run(
                    run, creds, router.wanInterface, selected, ping,
                    onAlert = { a -> notify(NOTIF_ALERT + (run.id + a.kind).hashCode(), alertNotification(a.text, a.recovered)) },
                ) { live, _ ->
                    val total = (run.endsAt - run.startedAt).coerceAtLeast(1)
                    val pct = (((System.currentTimeMillis() - run.startedAt) * 100) / total).toInt().coerceIn(0, 100)
                    val left = ((run.endsAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)
                    val remain = if (run.endsAt - run.startedAt >= id.smartwimbox.domain.monitor.MonitorMetrics.UNTIL_STOPPED_MIN * 60_000L) tr(R.string.s_sampai_dihentikan_bdac8) else "sisa ${Fmt.minutes(left.toInt())}"
                    val last = listOfNotNull(live.cpu?.let { tr(R.string.s_cpu_b4bd8, it) }, live.wanRx?.let { "WAN ${Fmt.bps(it)}" }, live.ppp?.let { "$it PPP" }).joinToString(" · ")
                    val text = if (live.ok) "${router.name} · $remain" + (if (last.isNotEmpty()) " · $last" else "")
                    else tr(R.string.s_tidak_terjangkau_mencoba_lagi_5bd37, router.name, remain)
                    notify(NOTIF_RUNNING, notification(text, run.id, pct))
                }
                stopRun(run.id, early = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stopRun(run.id, early = true, failed = true)
            }
        }
    }

    private suspend fun stopRun(id: String, early: Boolean, failed: Boolean = false) {
        val g = (application as App).graph
        jobs.remove(id)?.let { if (early) it.cancel() }
        val run = g.db.monitor().run(id) ?: return
        if (run.status != "running") { if (jobs.isEmpty()) stopSelfSafely(); return }
        val samples = g.db.monitor().samples(id)
        val report = ReportBuilder.build(run, samples, g.json, stoppedEarly = early)
        g.db.monitor().upsertRun(
            run.copy(
                status = if (failed) "failed" else if (early) "stopped" else "done",
                reportJson = g.json.encodeToString(Report.serializer(), report),
                finishedAt = System.currentTimeMillis(),
            )
        )
        notify(NOTIF_REPORT + id.hashCode(), reportNotification(run.title, id))
        if (jobs.isEmpty()) stopSelfSafely()
    }

    private fun stopSelfSafely() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notify(id: Int, n: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    private fun notification(text: String, runId: String?, pct: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "pantau"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, CH_RUNNING)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("SmartWimbox")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setProgress(100, pct, false)
        if (runId != null) {
            val stop = PendingIntent.getService(this, runId.hashCode(), stopIntent(this, runId), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(0, tr(R.string.s_hentikan_90f95), stop)
        }
        return b.build()
    }

    private fun alertNotification(text: String, recovered: Boolean): Notification {
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "pantau"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(if (recovered) tr(R.string.s_pantauan_pulih_ca4ff) else tr(R.string.s_pantauan_peringatan_8248b))
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
    }

    private fun reportNotification(title: String, runId: String): Notification {
        val open = PendingIntent.getActivity(
            this, runId.hashCode(),
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_REPORT, runId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(tr(R.string.s_laporan_siap_06b4d))
            .setContentText(title)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, tr(R.string.s_lihat_laporan_8d839), open)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CH_RUNNING = "monitor"
        const val CH_ALERT = "alerts"
        const val NOTIF_RUNNING = 41
        const val NOTIF_REPORT = 5000
        const val NOTIF_ALERT = 7000
        const val ACTION_STOP = "id.smartwimbox.STOP_MONITOR"
        const val EXTRA_RUN = "runId"

        fun ensureChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_RUNNING, tr(R.string.s_pantauan_berjalan_9358d), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_ALERT, tr(R.string.s_peringatan_laporan_40afb), NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, MonitorService::class.java))
        fun stopIntent(ctx: Context, runId: String) = Intent(ctx, MonitorService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_RUN, runId)
        fun stop(ctx: Context, runId: String) = ContextCompat.startForegroundService(ctx, stopIntent(ctx, runId))
    }
}
