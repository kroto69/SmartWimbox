package id.smartwimbox.util

import android.os.Looper
import android.util.Log
import com.openui.compose.OpenUIToolProvider
import com.openui.lang.OpenUIValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Penjaga main thread untuk operasi yang memblokir (Keystore, socket router).
 * Di test [strict] = true sehingga pelanggaran langsung gagal; di app debug ditulis ke log
 * (StrictMode juga aktif), di release tidak melakukan apa-apa selain cek murah.
 */
object MainThreadGuard {
    @Volatile var strict = false
    @Volatile var enabled = true

    fun isMain(): Boolean = runCatching { Looper.getMainLooper()?.thread === Thread.currentThread() }.getOrDefault(false)

    fun check(what: String) {
        if (!enabled || !isMain()) return
        val msg = "$what dipanggil di main thread"
        if (strict) throw IllegalStateException(msg)
        Log.w("MainThreadGuard", msg, Throwable())
    }
}

/**
 * OpenUI memanggil handler Query() dari scope komposisi, yaitu main thread. Pembungkus ini memindahkan
 * SETIAP panggilan tool ke [dispatcher] (IO), supaya baca router, Room, Keystore, dan olah log tidak
 * pernah berjalan di main thread, apa pun isi handler-nya.
 */
class IoToolProvider(
    private val inner: OpenUIToolProvider,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OpenUIToolProvider {
    override suspend fun call(name: String, args: OpenUIValue): OpenUIValue = withContext(dispatcher) { inner.call(name, args) }
}
