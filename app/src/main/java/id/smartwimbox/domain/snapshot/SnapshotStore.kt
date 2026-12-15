package id.smartwimbox.domain.snapshot

import id.smartwimbox.AppGraph
import id.smartwimbox.data.db.ToolCacheEntity
import id.smartwimbox.data.router.IfaceSnapshot
import id.smartwimbox.data.router.RouterGateway
import id.smartwimbox.domain.Fmt
import id.smartwimbox.domain.agent.NetChecks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tik.foundation.winbox.SystemInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * ADR-023: ringkasan keadaan satu router, disusun dari bacaan yang SUDAH ada (DataHub, cache repo, jalur push).
 * Disimpan di memori + Room (tool_cache, kunci [ROOM_KEY]) supaya Pantau dan agent punya bahan sejak frame pertama.
 * Konteks agent memakai [RouterSnapshot.toContext] (± 600 token) sehingga banyak pertanyaan terjawab tanpa putaran tool.
 */
@Serializable
data class RouterSnapshot(
    val routerId: String,
    val at: Long,
    val cpu: Int? = null,
    val freeMemMb: Long? = null,
    val uptime: String? = null,
    val version: String? = null,
    val board: String? = null,
    val pppActive: Int? = null,
    val secrets: Int? = null,
    val ifaceTotal: Int = 0,
    val down: List<Link> = emptyList(),
    val disabled: List<String> = emptyList(),
    val top: List<Link> = emptyList(),
    val wan: Link? = null,
    val pingAvgMs: Double? = null,
    val vocab: Vocab = Vocab(),
    val warnings: List<String> = emptyList(),
    /** Asal data interface: push | router | cache. */
    val ifaceSource: String = "",
    val liveMode: String = "",
) {
    @Serializable
    data class Link(val name: String, val type: String = "", val role: String = "", val relevant: Boolean = false, val rxBps: Long? = null, val txBps: Long? = null)

    @Serializable
    data class Vocab(val interfaces: Int = 0, val pppProfiles: List<String> = emptyList(), val queues: Int = 0, val hotspotProfiles: List<String> = emptyList())

    fun ageSec(now: Long) = ((now - at) / 1000).coerceAtLeast(0)

    /** Ringkasan untuk konteks agent: angka, nama interface/profil, status. TANPA nama/IP pelanggan. */
    fun toContext(now: Long): String = buildString {
        append("- SNAPSHOT router (umur ${ageSec(now)} dtk, interface dari $ifaceSource): ")
        val parts = mutableListOf<String>()
        cpu?.let { parts += "CPU $it%" }
        freeMemMb?.let { parts += "memori bebas $it MB" }
        uptime?.let { parts += "uptime $it" }
        pppActive?.let { parts += "PPP aktif $it" }
        secrets?.let { parts += "akun PPP $it" }
        pingAvgMs?.let { parts += "ping rata-rata ${"%.0f".format(it)} ms" }
        append(parts.joinToString(", ")).append('\n')
        wan?.let { append("- WAN ${it.name}: ${if (it.rxBps == null) "?" else "↓${Fmt.bps(it.rxBps)} ↑${Fmt.bps(it.txBps ?: 0)}"}\n") }
        if (down.isEmpty()) append("- Interface down: tidak ada (dari $ifaceTotal interface)\n")
        else append("- Interface down: ").append(down.joinToString("; ") { "${it.name} (${it.type}, ${it.role}, relevan ${if (it.relevant) "YA" else "tidak"})" }).append('\n')
        if (disabled.isNotEmpty()) append("- Dinonaktifkan (bukan masalah): ${disabled.take(8).joinToString(", ")}\n")
        if (top.isNotEmpty()) append("- Interface tersibuk: ").append(top.joinToString("; ") { "${it.name} ↓${Fmt.bps(it.rxBps ?: 0)} ↑${Fmt.bps(it.txBps ?: 0)}" }).append('\n')
        if (warnings.isNotEmpty()) append("- Peringatan: ${warnings.take(5).joinToString("; ")}\n")
        append("- Gunakan snapshot ini bila cukup menjawab; panggil tool hanya untuk data yang tidak ada di sini atau perlu segar.\n")
    }

    companion object {
        const val ROOM_KEY = "snapshot"

        /** Susun snapshot dari bacaan mentah (fungsi murni, diuji di SnapshotTest). */
        fun build(
            routerId: String, now: Long, sys: SystemInfo?, ifaces: IfaceSnapshot?, ifaceSource: String,
            wanName: String?, pppActive: Int?, secrets: Int?, pingAvg: Double?, vocab: Vocab, liveMode: String,
        ): RouterSnapshot {
            val usable = ifaces?.ifaces.orEmpty().filter { !it.info.name.startsWith("<") }
            fun link(i: id.smartwimbox.data.router.IfaceRate): Link {
                val l = NetChecks.Link(i.info.name, i.info.type ?: "", i.info.disabled, i.info.running, i.info.rxBytes, i.info.txBytes, i.info.comment)
                val (role, rel) = NetChecks.role(l, wanName)
                return Link(i.info.name, i.info.type ?: "", role, rel, i.rxBps, i.txBps)
            }
            val dynamic = { i: id.smartwimbox.data.router.IfaceRate -> (i.info.type ?: "").contains("ppp", true) || (i.info.type ?: "").contains("pppoe", true) || i.info.name.startsWith("<") }
            val physical = usable.filterNot(dynamic)
            val down = physical.filter { !it.info.disabled && it.info.running == false }.map(::link)
            val warnings = buildList {
                sys?.cpuLoad?.let { if (it >= 85) add("CPU tinggi $it%") }
                down.filter { it.relevant }.forEach { add("${it.name} down (${it.role})") }
            }
            return RouterSnapshot(
                routerId = routerId, at = now, cpu = sys?.cpuLoad, freeMemMb = sys?.freeMemKb?.let { it / 1024 },
                uptime = sys?.uptimeSec?.let { Fmt.uptime(it) }, version = sys?.version, board = sys?.board,
                pppActive = pppActive, secrets = secrets, ifaceTotal = physical.size,
                down = down, disabled = physical.filter { it.info.disabled }.map { it.info.name },
                top = physical.filter { !it.info.disabled }.sortedByDescending { (it.rxBps ?: 0) + (it.txBps ?: 0) }.take(3).map(::link),
                wan = wanName?.let { w -> physical.firstOrNull { it.info.name == w }?.let(::link) },
                pingAvgMs = pingAvg, vocab = vocab, warnings = warnings, ifaceSource = ifaceSource, liveMode = liveMode,
            )
        }
    }
}

class SnapshotStore(private val g: AppGraph) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mem = ConcurrentHashMap<String, RouterSnapshot>()
    private val loops = ConcurrentHashMap<String, Job>()

    fun get(routerId: String): RouterSnapshot? = mem[routerId]

    /** Muat dari Room (frame pertama setelah buka app). */
    suspend fun load(routerId: String): RouterSnapshot? = mem[routerId] ?: withContext(Dispatchers.IO) {
        runCatching { g.db.toolCache().all(routerId).firstOrNull { it.key == RouterSnapshot.ROOM_KEY }?.json?.let { json.decodeFromString<RouterSnapshot>(it) } }.getOrNull()
    }?.also { mem.putIfAbsent(routerId, it) }

    /**
     * Segarkan dari bacaan cepat: system (cache 1 dtk), interface (push bila ada), PPP aktif (push), kosakata (cache
     * 10 menit). Tiap bacaan dibatasi 4 dtk; yang gagal memakai nilai snapshot sebelumnya.
     */
    suspend fun refresh(routerId: String): RouterSnapshot {
        val prev = mem[routerId]
        val r = withContext(Dispatchers.IO) { g.db.routers().get(routerId) }
        val sys = withTimeoutOrNull(4_000) { runCatching { g.repo.systemInfo(routerId) }.getOrNull() }
        val pushed = g.gateway.rows(routerId, RouterGateway.Live.Interface) != null
        val ifs = withTimeoutOrNull(4_000) { runCatching { g.repo.ifaceSnapshot(routerId, 5_000) }.getOrNull() }
        val ppp = withTimeoutOrNull(4_000) { runCatching { g.repo.pppActive(routerId).size }.getOrNull() }
        val vocab = g.repo.cachedVocab(routerId)?.let { v -> RouterSnapshot.Vocab(v.interfaces.size, v.pppProfiles.take(12), v.queueParents.size, v.hotspotProfiles.take(8)) }
        val s = RouterSnapshot.build(
            routerId, System.currentTimeMillis(), sys, ifs, if (pushed) "push" else if (ifs != null) "router" else "cache",
            r?.wanInterface, ppp ?: prev?.pppActive, g.repo.cachedSecrets(routerId)?.size ?: prev?.secrets,
            g.pingLive.latestAvg(routerId), vocab ?: prev?.vocab ?: RouterSnapshot.Vocab(), g.gateway.mode(routerId).name,
        ).let { if (sys == null && prev != null) it.copy(cpu = prev.cpu, freeMemMb = prev.freeMemMb, uptime = prev.uptime) else it }
        mem[routerId] = s
        g.scope.launch(Dispatchers.IO) { runCatching { g.db.toolCache().upsert(ToolCacheEntity(routerId, RouterSnapshot.ROOM_KEY, json.encodeToString(RouterSnapshot.serializer(), s), s.at)) } }
        return s
    }

    /**
     * Selama router aktif dan app di depan: snapshot tiap 15 dtk (murah: kebanyakan dari cache/push), akun PPP
     * (/ppp secret tanpa password) saat masuk dan tiap 5 menit, kosakata saat masuk.
     */
    fun start(routerId: String) {
        if (loops[routerId]?.isActive == true) return
        loops[routerId] = g.scope.launch {
            load(routerId)
            launch { runCatching { g.repo.vocab(routerId) } }
            var lastSecrets = 0L
            while (isActive) {
                if (g.hub.paused) { delay(5_000); continue }
                if (System.currentTimeMillis() - lastSecrets > 5 * 60_000L) {
                    lastSecrets = System.currentTimeMillis()
                    launch { runCatching { g.repo.secrets(routerId, 5 * 60_000L) } }
                }
                runCatching { refresh(routerId) }
                delay(15_000)
            }
        }
    }

    fun stop(routerId: String) { loops.remove(routerId)?.cancel() }

    /** Konteks agent: snapshot bila ada (memicu penyegaran di latar bila > 30 dtk). */
    fun contextFor(routerId: String): String? {
        val s = mem[routerId] ?: return null
        val now = System.currentTimeMillis()
        if (now - s.at > 30_000) g.scope.launch { runCatching { refresh(routerId) } }
        return s.toContext(now)
    }
}
