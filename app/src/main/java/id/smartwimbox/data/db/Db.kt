package id.smartwimbox.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// Skema PRD §12, §22.10/§26.5, §23.6. Semua milik router terikat routerId.

@Entity(tableName = "routers")
data class RouterEntity(
    @PrimaryKey val id: String,
    val name: String,
    val host: String,
    val port: Int = 8291,
    val username: String,
    val groupName: String = "",
    val wanInterface: String? = null,
    /** Kapasitas WAN (Mbps) yang diisi user, untuk aturan alert WAN > 90%. Null = tidak dipakai. */
    val wanCapacityMbps: Int? = null,
    val readOnly: Boolean = false,
    val favorite: Boolean = false,
    val sortOrder: Int = 0,
    val lastConnectedAt: Long? = null,
    val lastSeenAt: Long? = null,
    val lastVersion: String? = null,
    val lastBoard: String? = null,
    val lastIdentity: String? = null,
    val lastSessionMode: String? = null,
    val lastLatencyMs: Long? = null,
    val lastCpu: Int? = null,
    /** Cache RouterOverview terakhir (JSON) untuk stale-while-revalidate. */
    val lastOverviewJson: String? = null,
    val lastOverviewAt: Long? = null,
    val lastOpenedAt: Long? = null,
    /** Label lingkungan (Bagian 1): "uji" | "produksi". Baca saja = [readOnly]. */
    @androidx.room.ColumnInfo(defaultValue = "uji") val label: String = "uji",
    /** Ingat sandi di Keystore. Mati = sandi diminta saat login dan hanya hidup di memori. */
    @androidx.room.ColumnInfo(defaultValue = "1") val rememberPassword: Boolean = true,
)

@Entity(tableName = "chat_threads", indices = [Index("routerId")])
data class ChatThreadEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val title: String,
    /** Bagian 3: ringkasan percakapan lama untuk AI (sudah lewat SecretFilter, maks ~800 token). */
    val summary: String = "",
    val updatedAt: Long,
    /** Bagian 3: createdAt pesan terakhir yang sudah masuk [summary]; 0 = belum diringkas. */
    @androidx.room.ColumnInfo(defaultValue = "0") val summaryUpTo: Long = 0,
    /** Agent: EntityMemory percakapan (JSON, tanpa rahasia). */
    @androidx.room.ColumnInfo(defaultValue = "") val entitiesJson: String = "",
)

@Entity(tableName = "chat_messages", indices = [Index("threadId")])
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val threadId: String,
    val routerId: String,
    /** "user" | "assistant" */
    val role: String,
    val text: String = "",
    val openUiSource: String = "",
    val stateJson: String? = null,
    /** "llm" | "local": local = template jalur cepat, tanpa LLM. */
    val origin: String = "llm",
    val error: String? = null,
    val createdAt: Long,
    /** Agent: jejak proses (maksud, rencana, langkah tool, waktu) untuk panel "Lihat proses". */
    @androidx.room.ColumnInfo(defaultValue = "") val traceJson: String = "",
    /** Agent: aksi terstruktur dari tombol (JSON) untuk pesan user; teks [text] = tampilan. */
    @androidx.room.ColumnInfo(defaultValue = "") val actionJson: String = "",
    /** 1 = 👍, -1 = 👎, 0 = belum dinilai. */
    @androidx.room.ColumnInfo(defaultValue = "0") val feedback: Int = 0,
)

/**
 * Bagian 5: kebiasaan lokal untuk chip rekomendasi. HANYA intent tersanitasi (mis. "client_terboros"), sumber
 * (chat/chip/pantau), waktu, router. Tanpa data router, nama client, atau IP.
 */
@Entity(tableName = "action_events", indices = [Index(value = ["routerId", "t"])])
data class ActionEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routerId: String,
    val intentKey: String,
    val source: String,
    val t: Long,
)

/**
 * Bagian 6/10: aksi tulis yang dijaga jaring pengaman (dead-man scheduler `sw-rb-<id>` di router).
 * Tidak ada sandi di sini: [rollback] berisi perintah pembatalan yang dibangun app (sudah disanitasi).
 */
@Entity(tableName = "safe_actions", indices = [Index("routerId")])
data class SafeActionEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    /** crud|script */
    val kind: String,
    val title: String,
    val scheduleName: String,
    /** Jam HP saat pembatalan otomatis berlaku. */
    val deadlineAt: Long,
    val rollback: String,
    /** armed|confirmed|rolledback|failed|orphan */
    val status: String,
    val createdAt: Long,
    val resolvedAt: Long? = null,
    val detail: String = "",
    /** Id audit di tabel actions. */
    val auditId: String? = null,
)

/** Bagian 10: pustaka script (draf dan yang sudah dijalankan). Tanpa sandi (penanda {{PWn}} saja). */
@Entity(tableName = "scripts", indices = [Index("routerId")])
data class ScriptEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val title: String,
    val purpose: String,
    val script: String,
    /** RENDAH|SEDANG|TINGGI|DITOLAK */
    val risk: String,
    /** draft|applied|undone|failed */
    val status: String,
    val createdAt: Long,
    val lastRunAt: Long? = null,
    val lastResult: String = "",
    val backupName: String? = null,
)

@Dao
interface ActionEventDao {
    @Insert suspend fun insert(e: ActionEventEntity)
    @Query("SELECT * FROM action_events WHERE t >= :since ORDER BY t DESC LIMIT 2000") suspend fun since(since: Long): List<ActionEventEntity>
    @Query("DELETE FROM action_events") suspend fun clear()
    @Query("DELETE FROM action_events WHERE t < :before") suspend fun prune(before: Long)
    @Query("DELETE FROM action_events WHERE intentKey = :key") suspend fun deleteKey(key: String)
}

@Dao
interface SafeActionDao {
    @Upsert suspend fun upsert(a: SafeActionEntity)
    @Query("SELECT * FROM safe_actions WHERE id = :id") suspend fun get(id: String): SafeActionEntity?
    @Query("SELECT * FROM safe_actions WHERE routerId = :routerId AND status = 'armed'") suspend fun armed(routerId: String): List<SafeActionEntity>
    @Query("SELECT * FROM safe_actions WHERE status = 'armed'") fun observeArmed(): Flow<List<SafeActionEntity>>
    @Query("SELECT * FROM safe_actions ORDER BY createdAt DESC LIMIT 200") fun observeAll(): Flow<List<SafeActionEntity>>
}

@Dao
interface ScriptDao {
    @Upsert suspend fun upsert(s: ScriptEntity)
    @Query("SELECT * FROM scripts WHERE id = :id") suspend fun get(id: String): ScriptEntity?
    @Query("SELECT * FROM scripts ORDER BY createdAt DESC") fun observeAll(): Flow<List<ScriptEntity>>
    @Query("DELETE FROM scripts WHERE id = :id") suspend fun delete(id: String)
}

@Entity(tableName = "actions", indices = [Index("routerId")])
data class ActionEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val type: String,
    val target: String,
    val paramsJson: String,
    val commandPreview: String,
    /** pending|ok|err|timeout|undone */
    val status: String,
    val resultMessage: String = "",
    val reversible: Boolean = false,
    val createdAt: Long,
    val executedAt: Long? = null,
    val expiresAt: Long? = null,
    val undoOf: String? = null,
    val undoneAt: Long? = null,
)

@Entity(tableName = "monitor_runs", indices = [Index("routerId")])
data class MonitorRunEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val title: String,
    val metricsJson: String,
    val intervalSec: Int,
    val startedAt: Long,
    val endsAt: Long,
    /** running|done|stopped|failed */
    val status: String,
    val reportJson: String? = null,
    val finishedAt: Long? = null,
)

@Entity(tableName = "monitor_samples", indices = [Index("runId")])
data class MonitorSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val t: Long,
    val ok: Boolean,
    val cpu: Int? = null,
    val wanRx: Long? = null,
    val wanTx: Long? = null,
    val pppActive: Int? = null,
    /** JSON: {"gone":[...],"came":[...],"top":[...]} */
    val extraJson: String? = null,
)

@Entity(tableName = "dashboards", indices = [Index("routerId")])
data class DashboardEntity(
    @PrimaryKey val id: String,
    val routerId: String,
    val name: String,
    /** Source OpenUI Lang tersimpan (PRD §26.5). Query di dalamnya menyegarkan diri. */
    val source: String,
    val stateJson: String? = null,
    val previousSource: String? = null,
    val isDefault: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Sampel metrik generik untuk grafik tren (dashboard, monitor, cek latar). Simpan 24 jam–7 hari. */
@Entity(tableName = "metric_samples", indices = [Index(value = ["routerId", "metric", "t"])])
data class MetricSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routerId: String,
    val metric: String,
    val t: Long,
    val value: Double,
)

@Entity(tableName = "router_logs", indices = [Index(value = ["routerId", "hash"], unique = true), Index(value = ["routerId", "time"])])
data class RouterLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val routerId: String,
    val time: Long,
    val topics: String,
    val message: String,
    val hash: String,
)

/**
 * Hasil tool baca terakhir per router (OpenUI Query), untuk cache-first saat layar dibuka
 * (ui/openui/QuerySeed). Hanya keluaran tool yang sudah ditampilkan; tanpa kredensial.
 */
/** Target ping Pantau per router (Prompt C). Hanya dari input pengguna, divalidasi [id.smartwimbox.data.router.PingParser.safeTarget]. */
@Entity(tableName = "ping_targets", primaryKeys = ["routerId", "host"])
data class PingTargetEntity(val routerId: String, val host: String, val sortOrder: Int = 0)

@Dao
interface PingTargetDao {
    @Query("SELECT * FROM ping_targets WHERE routerId = :routerId ORDER BY sortOrder, host") suspend fun list(routerId: String): List<PingTargetEntity>
    @Query("SELECT * FROM ping_targets WHERE routerId = :routerId ORDER BY sortOrder, host") fun observe(routerId: String): Flow<List<PingTargetEntity>>
    @Upsert suspend fun upsert(t: PingTargetEntity)
    @Query("DELETE FROM ping_targets WHERE routerId = :routerId AND host = :host") suspend fun delete(routerId: String, host: String)
    @Query("SELECT COUNT(*) FROM ping_targets WHERE routerId = :routerId") suspend fun count(routerId: String): Int
}

@Entity(tableName = "tool_cache", primaryKeys = ["routerId", "key"])
data class ToolCacheEntity(val routerId: String, val key: String, val json: String, val at: Long)

@Dao
interface ToolCacheDao {
    @Query("SELECT * FROM tool_cache WHERE routerId = :routerId") suspend fun all(routerId: String): List<ToolCacheEntity>
    @Upsert suspend fun upsert(e: ToolCacheEntity)
    @Query("DELETE FROM tool_cache WHERE routerId = :routerId") suspend fun clear(routerId: String)
}

@Dao
interface RouterDao {
    @Query("SELECT * FROM routers ORDER BY sortOrder, name") fun observeAll(): Flow<List<RouterEntity>>
    @Query("SELECT * FROM routers ORDER BY sortOrder, name") suspend fun all(): List<RouterEntity>
    @Query("SELECT * FROM routers WHERE id = :id") suspend fun get(id: String): RouterEntity?
    @Query("SELECT * FROM routers WHERE id = :id") fun observe(id: String): Flow<RouterEntity?>
    @Upsert suspend fun upsert(r: RouterEntity)
    @Query("DELETE FROM routers WHERE id = :id") suspend fun delete(id: String)
    @Query("UPDATE routers SET lastOverviewJson = :json, lastOverviewAt = :at, lastCpu = :cpu, lastSeenAt = :at WHERE id = :id")
    suspend fun saveOverview(id: String, json: String, at: Long, cpu: Int?)
    @Query("UPDATE routers SET lastConnectedAt = :at, lastSeenAt = :at, lastVersion = :version, lastBoard = :board, lastIdentity = :identity, lastSessionMode = :mode, lastLatencyMs = :latency WHERE id = :id")
    suspend fun saveConnect(id: String, at: Long, version: String?, board: String?, identity: String?, mode: String?, latency: Long?)
    @Query("UPDATE routers SET lastOpenedAt = :at WHERE id = :id") suspend fun setOpened(id: String, at: Long)
    @Query("UPDATE routers SET sortOrder = :order WHERE id = :id") suspend fun setOrder(id: String, order: Int)
    @Query("UPDATE routers SET favorite = :fav WHERE id = :id") suspend fun setFavorite(id: String, fav: Boolean)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_threads WHERE routerId = :routerId ORDER BY updatedAt DESC") fun threads(routerId: String): Flow<List<ChatThreadEntity>>
    @Query("SELECT * FROM chat_threads WHERE routerId = :routerId ORDER BY updatedAt DESC LIMIT 1") suspend fun latestThread(routerId: String): ChatThreadEntity?
    @Query("SELECT * FROM chat_threads WHERE id = :id") suspend fun thread(id: String): ChatThreadEntity?
    @Query("SELECT * FROM chat_threads WHERE id = :id") fun observeThread(id: String): Flow<ChatThreadEntity?>
    @Query("SELECT * FROM chat_threads WHERE routerId = :routerId AND (title LIKE '%' || :q || '%' OR id IN (SELECT threadId FROM chat_messages WHERE role = 'user' AND text LIKE '%' || :q || '%')) ORDER BY updatedAt DESC")
    suspend fun searchThreads(routerId: String, q: String): List<ChatThreadEntity>
    @Upsert suspend fun upsertThread(t: ChatThreadEntity)
    @Query("DELETE FROM chat_threads WHERE id = :id") suspend fun deleteThread(id: String)
    @Query("DELETE FROM chat_messages WHERE threadId = :threadId") suspend fun deleteMessagesOf(threadId: String)
    @Query("SELECT * FROM chat_threads WHERE routerId = :routerId") suspend fun threadsOnce(routerId: String): List<ChatThreadEntity>
    @Query("DELETE FROM chat_messages WHERE routerId = :routerId") suspend fun deleteAllMessages(routerId: String)
    @Query("DELETE FROM chat_threads WHERE routerId = :routerId") suspend fun deleteAllThreads(routerId: String)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertMessages(m: List<ChatMessageEntity>)
    @Query("UPDATE chat_threads SET summary = :summary, summaryUpTo = :upTo WHERE id = :id") suspend fun setSummary(id: String, summary: String, upTo: Long)
    @Query("SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY createdAt") fun messages(threadId: String): Flow<List<ChatMessageEntity>>
    /** [limit] pesan TERAKHIR, urut lama -> baru (paginasi tab Tanya). */
    @Query("SELECT * FROM (SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY createdAt DESC LIMIT :limit) ORDER BY createdAt")
    fun lastMessages(threadId: String, limit: Int): Flow<List<ChatMessageEntity>>
    @Query("SELECT COUNT(*) FROM chat_messages WHERE threadId = :threadId") fun countMessages(threadId: String): Flow<Int>
    @Query("SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY createdAt") suspend fun messagesOnce(threadId: String): List<ChatMessageEntity>
    @Query("SELECT * FROM chat_messages WHERE id = :id") suspend fun message(id: String): ChatMessageEntity?
    @Upsert suspend fun upsertMessage(m: ChatMessageEntity)
    @Query("UPDATE chat_messages SET stateJson = :state WHERE id = :id") suspend fun saveState(id: String, state: String)
    @Query("UPDATE chat_messages SET feedback = :v WHERE id = :id") suspend fun setFeedback(id: String, v: Int)
    @Query("UPDATE chat_threads SET entitiesJson = :json WHERE id = :id") suspend fun setEntities(id: String, json: String)
    @Query("UPDATE chat_threads SET title = :title WHERE id = :id") suspend fun setTitle(id: String, title: String)
    @Query("DELETE FROM chat_messages WHERE id = :id") suspend fun deleteMessage(id: String)
    @Query("SELECT text FROM chat_messages WHERE routerId = :routerId AND role = 'user' AND createdAt > :since") suspend fun userTextsSince(routerId: String, since: Long): List<String>
}

/** ADR-021: satu permintaan LLM (tanpa key, tanpa isi prompt). Disimpan 3 hari. */
@Entity(tableName = "llm_requests", indices = [Index("at")])
data class LlmRequestEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val origin: String,
    val round: Int,
    val provider: String,
    val model: String,
    val httpCode: Int?,
    val retryAfterSec: Int?,
    val rateHeaders: String,
    val error: String,
    val ms: Long,
    val promptChars: Int,
    val tools: Int,
)

@Dao
interface LlmRequestDao {
    @Insert suspend fun insert(r: LlmRequestEntity)
    @Query("SELECT * FROM llm_requests ORDER BY at DESC LIMIT :limit") suspend fun recent(limit: Int = 100): List<LlmRequestEntity>
    @Query("SELECT * FROM llm_requests ORDER BY at DESC LIMIT :limit") fun observe(limit: Int = 50): Flow<List<LlmRequestEntity>>
    @Query("SELECT COUNT(*) FROM llm_requests WHERE at >= :since") suspend fun countSince(since: Long): Int
    @Query("DELETE FROM llm_requests WHERE at < :before") suspend fun prune(before: Long)
}

/**
 * Agent belajar lokal (ADR-019): 👍 → contoh tersanitasi (maks 200), 👎 + koreksi → pelajaran (maks 50).
 * [kind] = "example" | "lesson". Tanpa angka dan nama pelanggan.
 */
@Entity(tableName = "agent_memory", indices = [Index("kind")])
data class AgentMemoryEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val question: String,
    /** example: ringkasan rencana (maksud, tool, komponen); lesson: teks pelajaran. */
    val content: String,
    val createdAt: Long,
    /** T6: bahasa pertanyaan ("id" | "en"); contoh dengan bahasa sama diutamakan sebagai few-shot. */
    @androidx.room.ColumnInfo(defaultValue = "") val lang: String = "",
)

@Dao
interface AgentMemoryDao {
    @Upsert suspend fun upsert(e: AgentMemoryEntity)
    @Query("SELECT * FROM agent_memory WHERE kind = :kind ORDER BY createdAt DESC") suspend fun all(kind: String): List<AgentMemoryEntity>
    @Query("SELECT * FROM agent_memory ORDER BY createdAt DESC") fun observe(): Flow<List<AgentMemoryEntity>>
    @Query("DELETE FROM agent_memory WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM agent_memory") suspend fun clear()
    @Query("DELETE FROM agent_memory WHERE kind = :kind AND id NOT IN (SELECT id FROM agent_memory WHERE kind = :kind ORDER BY createdAt DESC LIMIT :keep)")
    suspend fun trim(kind: String, keep: Int)
}

@Dao
interface ActionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(a: ActionEntity)
    @Query("SELECT * FROM actions WHERE id = :id") suspend fun get(id: String): ActionEntity?
    @Query("SELECT * FROM actions WHERE routerId = :routerId ORDER BY createdAt DESC") fun observe(routerId: String): Flow<List<ActionEntity>>
    @Query("SELECT * FROM actions ORDER BY createdAt DESC LIMIT 200") fun observeAll(): Flow<List<ActionEntity>>
    @Query("SELECT * FROM actions WHERE routerId = :routerId AND status = 'ok' AND expiresAt IS NOT NULL AND expiresAt <= :now AND undoneAt IS NULL")
    suspend fun expired(routerId: String, now: Long): List<ActionEntity>
    @Query("UPDATE actions SET undoneAt = :at, status = 'undone' WHERE id = :id") suspend fun markUndone(id: String, at: Long)
    /** Bagian 9: perubahan dalam rentang laporan. */
    @Query("SELECT * FROM actions WHERE routerId = :routerId AND createdAt >= :from AND createdAt <= :to ORDER BY createdAt")
    suspend fun between(routerId: String, from: Long, to: Long): List<ActionEntity>
}

@Dao
interface MonitorDao {
    @Upsert suspend fun upsertRun(r: MonitorRunEntity)
    @Query("SELECT * FROM monitor_runs WHERE id = :id") suspend fun run(id: String): MonitorRunEntity?
    @Query("SELECT * FROM monitor_runs WHERE routerId = :routerId AND status = 'running' LIMIT 1") suspend fun running(routerId: String): MonitorRunEntity?
    @Query("SELECT * FROM monitor_runs WHERE status = 'running'") suspend fun allRunning(): List<MonitorRunEntity>
    @Query("SELECT * FROM monitor_runs WHERE status = 'running'") fun observeRunning(): Flow<List<MonitorRunEntity>>
    @Query("SELECT * FROM monitor_runs WHERE routerId = :routerId AND reportJson IS NOT NULL ORDER BY startedAt DESC LIMIT :limit") suspend fun reports(routerId: String, limit: Int): List<MonitorRunEntity>
    @Query("SELECT * FROM monitor_runs ORDER BY startedAt DESC LIMIT 100") fun observeAll(): Flow<List<MonitorRunEntity>>
    @Insert suspend fun insertSample(s: MonitorSampleEntity)
    @Query("SELECT * FROM monitor_samples WHERE runId = :runId ORDER BY t") suspend fun samples(runId: String): List<MonitorSampleEntity>
    @Query("SELECT * FROM monitor_samples WHERE runId = :runId ORDER BY t DESC LIMIT 1") suspend fun lastSample(runId: String): MonitorSampleEntity?
    @Query("DELETE FROM monitor_samples WHERE t < :before") suspend fun pruneSamples(before: Long)
}

@Dao
interface DashboardDao {
    @Query("SELECT * FROM dashboards WHERE routerId = :routerId ORDER BY isDefault DESC, sortOrder, createdAt") fun observe(routerId: String): Flow<List<DashboardEntity>>
    @Query("SELECT * FROM dashboards WHERE routerId = :routerId ORDER BY isDefault DESC, sortOrder, createdAt") suspend fun list(routerId: String): List<DashboardEntity>
    @Query("SELECT * FROM dashboards WHERE id = :id") suspend fun get(id: String): DashboardEntity?
    @Upsert suspend fun upsert(d: DashboardEntity)
    @Query("DELETE FROM dashboards WHERE id = :id") suspend fun delete(id: String)
    @Query("UPDATE dashboards SET stateJson = :state WHERE id = :id") suspend fun saveState(id: String, state: String)
    @Query("SELECT COUNT(*) FROM dashboards WHERE routerId = :routerId") suspend fun count(routerId: String): Int
}

@Dao
interface MetricDao {
    @Insert suspend fun insert(s: MetricSampleEntity)
    @Insert suspend fun insertAll(s: List<MetricSampleEntity>)
    @Query("SELECT * FROM metric_samples WHERE routerId = :routerId AND metric = :metric AND t >= :since ORDER BY t")
    suspend fun since(routerId: String, metric: String, since: Long): List<MetricSampleEntity>
    @Query("SELECT MAX(value) FROM metric_samples WHERE routerId = :routerId AND metric = :metric AND t >= :since") suspend fun max(routerId: String, metric: String, since: Long): Double?
    @Query("SELECT * FROM metric_samples WHERE routerId = :routerId AND metric = :metric AND t >= :since ORDER BY value DESC LIMIT 1") suspend fun peak(routerId: String, metric: String, since: Long): MetricSampleEntity?
    @Query("DELETE FROM metric_samples WHERE t < :before") suspend fun prune(before: Long)
    @Query("SELECT MAX(t) FROM metric_samples WHERE routerId = :routerId") suspend fun latestT(routerId: String): Long?
    @Query("SELECT AVG(value) FROM metric_samples WHERE routerId = :routerId AND metric = :metric AND t >= :since") suspend fun avg(routerId: String, metric: String, since: Long): Double?
    @Query("SELECT AVG(value) FROM metric_samples WHERE routerId = :routerId AND metric LIKE 'ping:%' AND t >= :since") suspend fun pingAvg(routerId: String, since: Long): Double?
    @Query("SELECT AVG(value) FROM metric_samples WHERE routerId = :routerId AND metric LIKE 'pingloss:%' AND t >= :since") suspend fun pingLossAvg(routerId: String, since: Long): Double?
    @Query("SELECT COUNT(*) FROM metric_samples WHERE routerId = :routerId AND metric = :metric AND t >= :since") suspend fun count(routerId: String, metric: String, since: Long): Int
    @Query("SELECT MIN(t) FROM metric_samples WHERE routerId = :routerId AND t >= :since") suspend fun firstT(routerId: String, since: Long): Long?
    @Query("SELECT MAX(t) FROM metric_samples WHERE routerId = :routerId AND t >= :since") suspend fun lastT(routerId: String, since: Long): Long?
    @Query("SELECT * FROM metric_samples WHERE routerId = :routerId AND t >= :since ORDER BY t LIMIT :limit") suspend fun rows(routerId: String, since: Long, limit: Int = 20_000): List<MetricSampleEntity>
}

@Dao
interface LogDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertAll(rows: List<RouterLogEntity>): List<Long>
    @Query("SELECT * FROM router_logs WHERE routerId = :routerId AND time >= :since ORDER BY time DESC LIMIT :limit")
    suspend fun since(routerId: String, since: Long, limit: Int = 50_000): List<RouterLogEntity>
    @Query("SELECT MIN(time) FROM router_logs WHERE routerId = :routerId") suspend fun earliest(routerId: String): Long?
    @Query("SELECT MAX(time) FROM router_logs WHERE routerId = :routerId") suspend fun latest(routerId: String): Long?
    @Query("DELETE FROM router_logs WHERE time < :before") suspend fun prune(before: Long)
    @Query("DELETE FROM router_logs WHERE routerId = :routerId AND id NOT IN (SELECT id FROM router_logs WHERE routerId = :routerId ORDER BY time DESC LIMIT :keep)")
    suspend fun trim(routerId: String, keep: Int)
}

@Database(
    entities = [
        RouterEntity::class, ChatThreadEntity::class, ChatMessageEntity::class, ActionEntity::class,
        MonitorRunEntity::class, MonitorSampleEntity::class, DashboardEntity::class,
        MetricSampleEntity::class, RouterLogEntity::class, ToolCacheEntity::class, PingTargetEntity::class,
        ActionEventEntity::class, SafeActionEntity::class, ScriptEntity::class,
        LlmRequestEntity::class, AgentMemoryEntity::class,
    ],
    version = 7,
    exportSchema = true,
    autoMigrations = [
        androidx.room.AutoMigration(from = 1, to = 2), androidx.room.AutoMigration(from = 2, to = 3),
        androidx.room.AutoMigration(from = 3, to = 4), androidx.room.AutoMigration(from = 4, to = 5),
        androidx.room.AutoMigration(from = 5, to = 6), androidx.room.AutoMigration(from = 6, to = 7),
    ],
)
abstract class AppDb : RoomDatabase() {
    abstract fun routers(): RouterDao
    abstract fun chat(): ChatDao
    abstract fun actions(): ActionDao
    abstract fun monitor(): MonitorDao
    abstract fun dashboards(): DashboardDao
    abstract fun metrics(): MetricDao
    abstract fun logs(): LogDao
    abstract fun toolCache(): ToolCacheDao
    abstract fun pingTargets(): PingTargetDao
    abstract fun actionEvents(): ActionEventDao
    abstract fun safeActions(): SafeActionDao
    abstract fun scripts(): ScriptDao
    abstract fun llmRequests(): LlmRequestDao
    abstract fun agentMemory(): AgentMemoryDao

    companion object {
        fun build(context: Context): AppDb =
            Room.databaseBuilder(context, AppDb::class.java, "smartwimbox.db").build()

        /**
         * Bagian 3: DB chat di memori untuk mode "Hapus saat app ditutup" / "Jangan simpan". Skema sama, jadi
         * ChatOrchestrator dan UI memakai DAO yang sama; isinya hilang saat proses berakhir dan tidak pernah ke disk.
         */
        fun memory(context: Context): AppDb = Room.inMemoryDatabaseBuilder(context, AppDb::class.java).build()
    }
}
