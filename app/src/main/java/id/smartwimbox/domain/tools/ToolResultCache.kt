package id.smartwimbox.domain.tools

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import com.openui.compose.OpenUIToolProvider
import com.openui.lang.OpenUIValue
import id.smartwimbox.data.db.ToolCacheDao
import id.smartwimbox.data.db.ToolCacheEntity
import id.smartwimbox.ui.openui.QuerySeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Hasil tool baca terakhir per router: di memori (instan, dibaca saat komposisi) dan di Room
 * (supaya cold start juga langsung berisi angka). Dipakai [QuerySeed] untuk mengisi default Query.
 *
 * Tidak menyimpan hasil `plan_action` (usulan aksi punya umur pendek dan tidak boleh muncul lagi).
 */
class ToolResultCache(private val dao: ToolCacheDao?, private val scope: CoroutineScope) {
    data class Entry(val json: String, val at: Long)

    private val mem = ConcurrentHashMap<String, ConcurrentHashMap<String, Entry>>()
    private val loaded = ConcurrentHashMap.newKeySet<String>()

    companion object {
        val NOT_CACHED = setOf("plan_action")
        /** Hasil lebih tua dari ini tidak dipakai sebagai isi awal. */
        const val MAX_AGE_MS = 24 * 3600_000L
    }

    fun isLoaded(routerId: String) = routerId in loaded

    /** Muat isi Room ke memori (dipanggil di IO saat router aktif ditetapkan). */
    suspend fun preload(routerId: String) {
        if (routerId in loaded) return
        val m = mem.getOrPut(routerId) { ConcurrentHashMap() }
        runCatching { dao?.all(routerId) }.getOrNull()?.forEach { m.putIfAbsent(it.key, Entry(it.json, it.at)) }
        loaded += routerId
    }

    fun get(routerId: String, key: String, now: Long = System.currentTimeMillis()): String? =
        mem[routerId]?.get(key)?.takeIf { now - it.at < MAX_AGE_MS }?.json

    fun put(routerId: String, tool: String, argsJson: String, resultJson: String, now: Long = System.currentTimeMillis()) {
        if (tool in NOT_CACHED) return
        val key = QuerySeed.key(tool, argsJson) ?: return
        val m = mem.getOrPut(routerId) { ConcurrentHashMap() }
        val old = m.put(key, Entry(resultJson, now))
        // Tulis ke Room hanya bila isinya berubah atau sudah lama (hemat tulis saat polling).
        if (dao != null && (old == null || old.json != resultJson || now - old.at > 60_000)) {
            scope.launch(Dispatchers.IO) { runCatching { dao.upsert(ToolCacheEntity(routerId, key, resultJson, now)) } }
        }
    }

    /** Ganti default Query di [source] dengan hasil terakhir untuk router ini. */
    fun seed(routerId: String?, source: String): String =
        if (routerId == null) source else QuerySeed.seed(source) { get(routerId, it) }

    fun clear(routerId: String) {
        mem.remove(routerId)
        scope.launch(Dispatchers.IO) { runCatching { dao?.clear(routerId) } }
    }
}

/** Mencatat setiap hasil tool ke [cache] untuk router aktif saat itu. */
class CachingToolProvider(
    val inner: OpenUIToolProvider,
    private val cache: ToolResultCache,
    /** Bagian 2: app di latar / layar mati → tidak ada pembacaan router dari Query; hasil terakhir dipakai. */
    private val paused: () -> Boolean = { false },
    private val routerId: () -> String?,
) : OpenUIToolProvider {
    override suspend fun call(name: String, args: OpenUIValue): OpenUIValue {
        val rid = routerId()
        if (paused()) {
            id.smartwimbox.data.router.RouterPerf.record("tool:$name:paused", 0.0)
            val key = QuerySeed.key(name, args.toJson())
            val hit = if (rid != null && key != null) cache.get(rid, key) else null
            return hit?.let { OpenUIValue.fromJson(it) } ?: TimedToolProvider.errorValue(name, tr(R.string.s_dijeda_saat_app_di_latar_693b3))
        }
        val v = inner.call(name, args)
        // Hasil galat/timeout tidak dijadikan isi awal berikutnya (kartu akan dibuka lagi dengan data terakhir yang sah).
        if (rid != null && rid == routerId() && TimedToolProvider.outcomeOf(v) != TimedToolProvider.Outcome.Error) {
            runCatching { cache.put(rid, name, args.toJson(), v.toJson()) }
        }
        return v
    }
}
