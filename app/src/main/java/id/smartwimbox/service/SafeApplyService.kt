package id.smartwimbox.service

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Bagian 6.5: notifikasi ongoing selama perubahan menunggu OK, dengan hitung mundur dan tombol "OK, permanenkan" /
 * "Urungkan sekarang". Service ini TIDAK membaca router di latar: hanya menjalankan OK/Urungkan saat pengguna menekan
 * tombol. Bila waktu habis, router sudah membatalkan sendiri (dead-man scheduler); service menutup notifikasinya.
 */
class SafeApplyService : android.app.Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val timers = ConcurrentHashMap<String, Job>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(EXTRA_ID)
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Perubahan router"
        val deadline = intent?.getLongExtra(EXTRA_DEADLINE, 0L) ?: 0L
        // Wajib memanggil startForeground di setiap start (startForegroundService).
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIF_FG, foreground(), type)
        if (id == null) { finishIfIdle(); return START_NOT_STICKY }
        when (intent.action) {
            ACTION_OK -> run(id, ok = true)
            ACTION_UNDO -> run(id, ok = false)
            ACTION_STOP -> { timers.remove(id)?.cancel(); cancelNotif(id); finishIfIdle() }
            else -> arm(id, title, deadline)
        }
        return START_NOT_STICKY
    }

    private fun arm(id: String, title: String, deadline: Long) {
        nm().notify(notifId(id), pending(id, title, deadline))
        timers[id]?.cancel()
        timers[id] = scope.launch {
            delay((deadline - System.currentTimeMillis()).coerceAtLeast(0) + 1_000)
            nm().notify(notifId(id), done("$title dibatalkan otomatis oleh router (waktu habis)."))
            timers.remove(id)
            finishIfIdle()
        }
    }

    private fun run(id: String, ok: Boolean) {
        val g = (application as App).graph
        scope.launch {
            val res = if (ok) g.crud.confirm(id) else g.crud.undoNow(id)
            res.onSuccess { text ->
                timers.remove(id)?.cancel()
                nm().notify(notifId(id), done(text))
            }.onFailure { e ->
                // Gagal OK/Urungkan: peringatan menetap, tombol tetap ada (Bagian 6.6d).
                val a = g.db.safeActions().get(id)
                nm().notify(notifId(id), pending(id, "Gagal: ${e.message}", a?.deadlineAt ?: System.currentTimeMillis()))
            }
            finishIfIdle()
        }
    }

    private fun finishIfIdle() {
        if (timers.isEmpty()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun nm() = getSystemService(NotificationManager::class.java)
    private fun cancelNotif(id: String) = nm().cancel(notifId(id))
    private fun notifId(id: String) = 9000 + (id.hashCode() and 0x3ff)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun foreground(): Notification = NotificationCompat.Builder(this, CH_SAFE)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle("Jaring pengaman aktif").setContentText("Menunggu OK untuk perubahan router.")
        .setOngoing(true).setContentIntent(openApp()).setPriority(NotificationCompat.PRIORITY_LOW).build()

    private fun pending(id: String, title: String, deadline: Long): Notification {
        fun action(a: String, req: Int) = PendingIntent.getService(this, req + (id.hashCode() and 0xfff) * 4,
            Intent(this, SafeApplyService::class.java).setAction(a).putExtra(EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CH_SAFE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText("Dibatalkan otomatis saat hitung mundur habis, kecuali kamu menekan OK.")
            .setWhen(deadline).setUsesChronometer(true).setChronometerCountDown(true).setShowWhen(true)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp())
            .addAction(0, "OK, permanenkan", action(ACTION_OK, 1))
            .addAction(0, "Urungkan sekarang", action(ACTION_UNDO, 2))
            .build()
    }

    private fun done(text: String): Notification = NotificationCompat.Builder(this, CH_SAFE)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle("Perubahan router").setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(openApp()).build()

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        const val CH_SAFE = "safe_apply"
        const val NOTIF_FG = 43
        const val ACTION_OK = "id.smartwimbox.SAFE_OK"
        const val ACTION_UNDO = "id.smartwimbox.SAFE_UNDO"
        const val ACTION_STOP = "id.smartwimbox.SAFE_STOP"
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_DEADLINE = "deadline"

        fun ensureChannel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CH_SAFE, "Perubahan menunggu OK", NotificationManager.IMPORTANCE_HIGH))
        }

        fun start(ctx: Context, id: String, title: String, deadline: Long) = runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, SafeApplyService::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_DEADLINE, deadline))
        }

        fun stop(ctx: Context, id: String) = runCatching {
            ContextCompat.startForegroundService(ctx, Intent(ctx, SafeApplyService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_ID, id))
        }
    }
}
