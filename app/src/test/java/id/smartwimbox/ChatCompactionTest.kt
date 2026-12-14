package id.smartwimbox

import id.smartwimbox.data.db.ChatMessageEntity
import id.smartwimbox.domain.SecretFilter
import id.smartwimbox.domain.chat.ChatCompaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bagian 3: kapan percakapan diringkas, jendela pesan ke model, dan rahasia tidak ikut ke peringkas. */
class ChatCompactionTest {
    private fun msgs(n: Int, len: Int = 20) = (1..n).map { i ->
        ChatMessageEntity("m$i", "t", "r", if (i % 2 == 1) "user" else "assistant", text = "x".repeat(len),
            openUiSource = if (i % 2 == 0) "root = Answer([Title(\"t$i\")])" else "", createdAt = i * 1000L)
    }

    @Test fun noCompactionUntilTwelveMessages() {
        assertNull(ChatCompaction.plan(msgs(12), 0))
        val p = assertNotNull(ChatCompaction.plan(msgs(13), 0))
        assertEquals(7, p.older.size, "13 pesan: 6 terakhir disimpan, 7 diringkas")
        assertEquals(7_000L, p.upTo)
    }

    @Test fun compactsOnTokensEvenWithFewMessages() {
        val long = msgs(4, len = 30_000)
        val p = assertNotNull(ChatCompaction.plan(long, 0), "> ~6000 token")
        assertTrue(p.older.isEmpty().not())
    }

    @Test fun afterSummaryOnlyNewMessagesCount() {
        assertNull(ChatCompaction.plan(msgs(18), summaryUpTo = 7_000), "11 pesan baru sesudah ringkasan")
        assertEquals(6, ChatCompaction.window(msgs(18), 7_000).size)
        assertEquals("m13", ChatCompaction.window(msgs(18), 7_000).first().id)
    }

    @Test fun errorsAreNotCounted() {
        val m = msgs(12) + ChatMessageEntity("e", "t", "r", "assistant", error = "Timeout", createdAt = 99_000)
        assertNull(ChatCompaction.plan(m, 0))
    }

    @Test fun summaryRequestIsFiltered() {
        val f = SecretFilter { listOf("Rahasia123") }
        val m = listOf(
            ChatMessageEntity("1", "t", "r", "user", text = "password=abc123 buat budi", createdAt = 1),
            ChatMessageEntity("2", "t", "r", "user", text = "sandi router Rahasia123 ya", createdAt = 2),
        )
        val req = ChatCompaction.request("", m, f)
        assertFalse(req.contains("abc123"))
        assertFalse(req.contains("Rahasia123"))
        val out = ChatCompaction.clean("Topik: secret=xyz789 " + "a".repeat(5000), f)
        assertFalse(out.contains("xyz789"))
        assertTrue(out.length <= ChatCompaction.SUMMARY_MAX_CHARS)
    }
}
