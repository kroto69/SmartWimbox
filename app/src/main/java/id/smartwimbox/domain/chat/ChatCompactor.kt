package id.smartwimbox.domain.chat

import id.smartwimbox.data.db.ChatDao
import id.smartwimbox.data.db.ChatMessageEntity
import id.smartwimbox.data.llm.LlmClient
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.domain.SecretFilter
import kotlinx.coroutines.withTimeout

/**
 * Bagian 3: ringkas otomatis (compact). Ke model hanya dikirim system prompt + RINGKASAN percakapan lama + 6 pesan
 * terakhir + pertanyaan baru. Bila percakapan > 12 pesan atau > ~6.000 token (belum diringkas), pesan lama diringkas
 * menjadi catatan ≤ ~800 token oleh model yang sama, di latar, SETELAH lewat SecretFilter, dan hanya dari teks
 * percakapan (jawaban lama = ringkasan komponen/tool, bukan data router). Gagal → pesan tertua dibuang saja.
 */
object ChatCompaction {
    const val KEEP = 6
    const val MAX_MESSAGES = 12
    const val MAX_TOKENS = 6_000
    /** ~800 token. */
    const val SUMMARY_MAX_CHARS = 3_200

    fun estTokens(s: String): Int = (s.length + 3) / 4

    /** Isi satu pesan untuk model: teks pengguna, atau ringkasan komponen jawaban (tanpa data router). */
    fun contentFor(m: ChatMessageEntity): String = if (m.role == "user") m.text else ChatOrchestrator.summarizeAnswer(m.openUiSource)

    data class Plan(val older: List<ChatMessageEntity>, val upTo: Long)

    /** Rencana peringkasan, atau null bila belum perlu. Pesan galat tidak dihitung. */
    fun plan(all: List<ChatMessageEntity>, summaryUpTo: Long): Plan? {
        val pending = all.filter { it.createdAt > summaryUpTo && it.error == null }
        val tokens = pending.sumOf { estTokens(contentFor(it)) }
        if (pending.size <= MAX_MESSAGES && tokens <= MAX_TOKENS) return null
        // Sedikit pesan tapi sangat panjang: simpan 2 terakhir saja (pertanyaan + jawaban terakhir).
        val older = pending.dropLast(KEEP).ifEmpty { if (tokens > MAX_TOKENS) pending.dropLast(2) else emptyList() }
        if (older.isEmpty()) return null
        return Plan(older, older.last().createdAt)
    }

    /** Pesan yang dikirim ke model: hanya setelah ringkasan, maks [KEEP] terakhir. */
    fun window(all: List<ChatMessageEntity>, summaryUpTo: Long): List<ChatMessageEntity> {
        val w = all.filter { it.createdAt > summaryUpTo && it.error == null }.takeLast(KEEP)
        // Batas token juga berlaku saat ringkasan belum selesai: buang yang tertua sampai ≤ MAX_TOKENS (min 1 pesan).
        var out = w
        while (out.size > 1 && out.sumOf { estTokens(contentFor(it)) } > MAX_TOKENS) out = out.drop(1)
        return out
    }

    const val SYSTEM = "Kamu meringkas percakapan admin jaringan dengan asisten router MikroTik. Tulis catatan pendek " +
        "Bahasa Indonesia, teks biasa tanpa markdown, maks 120 kata, dengan bagian: Topik; Keputusan; Router/entitas " +
        "(nama interface, profil, queue yang disebut); Pertanyaan terbuka. Jangan menulis sandi, kunci, alamat IP, atau " +
        "daftar nama pelanggan. Jangan menambah fakta yang tidak ada di percakapan."

    /** Teks permintaan ringkasan (sudah disaring). */
    fun request(previous: String, older: List<ChatMessageEntity>, filter: SecretFilter): String = buildString {
        if (previous.isNotBlank()) append("Ringkasan sebelumnya:\n").append(previous.trim()).append("\n\n")
        append("Percakapan lanjutan:\n")
        older.forEach { m ->
            val c = contentFor(m).trim()
            if (c.isNotEmpty()) append(if (m.role == "user") "Admin: " else "Asisten: ").append(filter.text(c).take(600)).append('\n')
        }
    }

    fun clean(summary: String, filter: SecretFilter): String = filter.text(summary.trim()).take(SUMMARY_MAX_CHARS)
}

/** Menjalankan [ChatCompaction] terhadap satu thread. */
class ChatCompactor(private val dao: () -> ChatDao, private val filter: SecretFilter, private val client: suspend () -> LlmClient?) {
    suspend fun compactIfNeeded(threadId: String): Boolean {
        val d = dao()
        val t = d.thread(threadId) ?: return false
        val all = d.messagesOnce(threadId)
        val plan = ChatCompaction.plan(all, t.summaryUpTo) ?: return false
        val c = client()
        val summary = if (c == null) null else runCatching {
            val sb = StringBuilder()
            withTimeout(45_000) {
                c.stream(ChatCompaction.SYSTEM, listOf(LlmMessage("user", ChatCompaction.request(t.summary, plan.older, filter))), 900, "")
                    .collect { if (it is LlmEvent.Delta) sb.append(it.text) }
            }
            ChatCompaction.clean(sb.toString(), filter).takeIf { it.isNotBlank() }
        }.getOrNull()
        // Gagal meringkas: pesan tertua dibuang dari konteks AI saja (ringkasan lama dipertahankan).
        d.setSummary(threadId, summary ?: t.summary, plan.upTo)
        id.smartwimbox.data.router.RouterPerf.record(if (summary != null) "chat_compact" else "chat_compact_drop", 0.0, plan.older.size)
        return summary != null
    }
}
