package id.smartwimbox

import id.smartwimbox.data.db.ActionEventEntity
import id.smartwimbox.domain.chat.FastActions
import id.smartwimbox.domain.chat.IntentRouter
import id.smartwimbox.domain.chat.Recommender
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Bagian 5: skor rekomendasi chip (peluruhan 7 hari, bucket 4 jam, router aktif) dan chip menjawab tanpa LLM. */
class RecommenderTest {
    private val tz = TimeZone.getTimeZone("Asia/Jakarta")
    private val day = 24 * 3_600_000L
    /** Sabtu 13 Des 2026 20.00 WIB. */
    private val now = 1_765_630_800_000L + 0L
    private fun ev(key: String, ageMs: Long, router: String = "r1") = ActionEventEntity(routerId = router, intentKey = key, source = "chat", t = now - ageMs)

    @Test fun halfLifeSevenDays() {
        val s = Recommender.scores(listOf(ev("cek_log", 7 * day)), now, null, tz)
        assertEquals(0.5 * 1.5, s.getValue("cek_log"), 1e-6, "7 hari = setengah; jam yang sama = ×1,5")
    }

    @Test fun repeatedUseChangesChips() {
        val before = Recommender.chips(emptyList(), now, "r1", emptySet(), tz = tz).map { it.key }
        assertEquals(Recommender.DEFAULTS, before)
        val events = (1..5).map { ev("putus_sambung", it * 3_600_000L * 24) } + ev("netwatch", 1_000)
        val after = Recommender.chips(events, now, "r1", emptySet(), tz = tz).map { it.key }
        assertEquals("putus_sambung", after.first(), "dipakai berulang → paling depan")
        assertTrue("netwatch" in after)
        assertTrue(after.size in Recommender.MIN..Recommender.MAX)
    }

    @Test fun sameRouterAndHourBucketWin() {
        val s = Recommender.scores(listOf(ev("cek_log", day, "r1"), ev("laporan", day, "r2")), now, "r1", tz)
        assertTrue(s.getValue("cek_log") > s.getValue("laporan"))
        val other = Recommender.scores(listOf(ev("cek_log", day + 6 * 3_600_000L)), now, null, tz).getValue("cek_log")
        val same = Recommender.scores(listOf(ev("cek_log", day)), now, null, tz).getValue("cek_log")
        assertTrue(same > other * 1.4, "bucket 4 jam yang sama dinaikkan")
    }

    @Test fun hiddenAndContextual() {
        val chips = Recommender.chips(emptyList(), now, "r1", setOf("cek_log"), listOf("Kenapa CPU tinggi?", "Batasi budi?", "Lihat laporan tadi"), tz)
        assertTrue(chips.none { it.key == "cek_log" })
        assertEquals(listOf("Kenapa CPU tinggi?", "Batasi budi?"), chips.take(2).map { it.text }, "maks 2 kontekstual di depan")
        assertTrue(chips.none { it.text == "Lihat laporan tadi" })
        assertTrue(chips.size <= Recommender.MAX + Recommender.MAX_CONTEXTUAL)
    }

    @Test fun everyChipIsAnsweredWithoutLlm() {
        Recommender.CHIP.forEach { (key, text) ->
            if (key == "cari_client") return@forEach // chip mengisi kolom "cek " untuk diketik
            val fast = IntentRouter.route(text)
            val form = FastActions.parse(text)
            assertTrue(fast != null || form != null, "chip \"$text\" harus jalur cepat/formulir")
            if (fast != null) assertEquals(key, fast.intent, "chip \"$text\"")
        }
        assertNotNull(Recommender.keyOf("Siapa paling boros?"))
    }
}
