package id.smartwimbox.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import id.smartwimbox.domain.datahub.DataHub

/**
 * Bagian 2: layar mati → poller berhenti; hemat baterai atau baterai < 20 % → interval 2× lebih jarang.
 * Receiver dinamis (hanya selama proses hidup), tanpa izin tambahan.
 */
object PowerWatch {
    fun register(ctx: Context, hub: DataHub) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        hub.screenOn.value = pm?.isInteractive ?: true
        fun update(battery: Intent?) {
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val low = level >= 0 && scale > 0 && level * 100 / scale < 20 && !charging
            hub.powerSave.value = (pm?.isPowerSaveMode == true) || low
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> hub.screenOn.value = false
                    Intent.ACTION_SCREEN_ON -> hub.screenOn.value = true
                    Intent.ACTION_BATTERY_CHANGED -> update(i)
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> update(c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
                }
            }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_BATTERY_CHANGED); addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(r, f)
        }
    }
}
