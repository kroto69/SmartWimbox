package id.smartwimbox.data.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tik.foundation.winbox.SystemInfo
import tik.foundation.winbox.WinboxPaths
import tik.foundation.winbox.WinboxSession
import tik.foundation.winbox.getAllRows
import tik.foundation.winbox.getSystemInfo
import tik.foundation.winbox.parseInterfaceRow
import java.io.Closeable

/**
 * Uji koneksi 3 langkah untuk form router (PRD §25.1), terpisah dari [SessionPool]:
 * tidak memakai Mutex pool sama sekali, jadi Uji koneksi dan Simpan tidak bisa saling menunggu.
 * Setiap langkah dibatasi waktu dan bisa dibatalkan; [close] memutus socket yang setengah jadi.
 */
class RouterProbe(
    host: String,
    port: Int,
    private val tcpMs: Long = Timeouts.TCP_MS,
    private val loginMs: Long = Timeouts.LOGIN_MS,
    private val readMs: Long = Timeouts.READ_MS,
) : Closeable {
    data class Info(val sys: SystemInfo, val interfaces: List<String>, val wanGuess: String?)

    private val session = WinboxSession(host, port, connectTimeoutMs = tcpMs.toInt(), readTimeoutMs = loginMs.toInt())

    val sessionMode: String get() = session.sessionMode

    /** Langkah 1: buka TCP ke port winbox. */
    suspend fun tcp() = blockingCall(RouterError.Phase.Tcp, tcpMs, ::close) { session.connect() }

    /** Langkah 2: login (EC-SRP5, lalu MD5 untuk router lama). */
    suspend fun login(username: String, password: String) =
        blockingCall(RouterError.Phase.Login, loginMs, ::close) { session.login(username, password) }

    /** Langkah 3: baca info sistem dan daftar interface (untuk menebak WAN). */
    suspend fun readInfo(): Info = blockingCall(RouterError.Phase.Read, readMs, ::close) {
        val sys = session.getSystemInfo()
        val rows = session.getAllRows(WinboxPaths.INTERFACE, withStats = true).mapNotNull { parseInterfaceRow(it) }
        val named = rows.filter { !it.name.startsWith("<") }
        val guess = named.filter { it.running == true && it.type?.contains("ppp", true) != true }.maxByOrNull { it.rxBytes ?: 0 }?.name
        Info(sys, named.map { it.name }, guess)
    }

    /** Aman dipanggil dari thread mana pun, berkali-kali. */
    override fun close() { runCatching { session.close() } }

    suspend fun closeAsync() = withContext(Dispatchers.IO) { close() }
}
