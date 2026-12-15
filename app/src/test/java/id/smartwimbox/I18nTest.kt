package id.smartwimbox

import id.smartwimbox.domain.agent.EntityMemory
import id.smartwimbox.i18n.L10n
import id.smartwimbox.i18n.LangDetect
import id.smartwimbox.i18n.tr
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** T6 (ADR-026): dua bahasa lengkap, format sama, dan tidak ada teks UI baru yang ditulis langsung di kode. */
class I18nTest {
    private fun strings(path: String): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(File(path).readText())
            .associate { it.groupValues[1] to L10n.unescape(it.groupValues[2]) }

    private val en = strings("src/main/res/values/strings.xml")
    private val id = strings("src/main/res/values-in/strings.xml")
    private val ph = Regex("%\\d+\\\$s")

    @Test
    fun bothLanguagesHaveTheSameKeysAndPlaceholders() {
        assertTrue(en.size > 1000, "katalog teks: ${en.size}")
        assertEquals(en.keys - "app_name", id.keys - "app_name", "kunci EN dan ID harus sama")
        for ((k, v) in en) {
            val other = id[k] ?: continue
            assertEquals(ph.findAll(v).map { it.value }.sorted().toList(), ph.findAll(other).map { it.value }.sorted().toList(), "placeholder $k")
            // Semua string diformat (String.format): '%' tunggal harus ditulis '%%'.
            listOf(v, other).forEach { s -> assertTrue(runCatching { String.format(s, *Array(9) { "x" }) }.isSuccess, "format $k: $s") }
        }
    }

    @Test
    fun englishBaseIsNotIndonesian() {
        val leaks = en.filter { (_, v) -> Regex("""\b(tidak|belum|sudah|dengan|untuk|yang)\b""").containsMatchIn(v) }
        assertTrue(leaks.isEmpty(), "teks Indonesia di values/ (Inggris): ${leaks.entries.take(5)}")
    }

    @Test
    fun unitTestsReadIndonesianFromValuesIn() {
        assertEquals("Cek client", tr(R.string.s_cek_client_b5148))
        assertEquals("Coba lagi (7 dtk)", tr(R.string.s_coba_lagi_dtk_abe9c, 7))
        assertEquals("loss 5%", tr(R.string.s_loss_64ec0, 5))
    }

    @Test
    fun languagePreferenceResolves() {
        assertEquals("id", L10n.effective("", "in"))
        assertEquals("id", L10n.effective("", "id"))
        assertEquals("en", L10n.effective("", "de"))
        assertEquals("en", L10n.effective("en", "in"))
        assertEquals("id", L10n.effective("id", "en"))
    }

    @Test
    fun answerLanguageFollowsMessageUnlessSet() {
        assertEquals("id", LangDetect.detect("cek raka, katanya lemot, cek kesehatannya"))
        assertEquals("id", LangDetect.detect("pantau traffik, apakah down? ini akses wa, facebook kok eror"))
        assertEquals("en", LangDetect.detect("is anything down?"))
        assertEquals("en", LangDetect.detect("who is using the most bandwidth?"))
        assertEquals("", LangDetect.detect("ping 8.8.8.8"))
        assertTrue(LangDetect.contextLine("", "is anything down?", "id").contains("English"))
        assertTrue(LangDetect.contextLine("", "ping 8.8.8.8", "id").contains("Indonesian"))
        assertTrue(LangDetect.contextLine("id", "is anything down?", "en").contains("Indonesian"))
    }

    @Test
    fun englishReferencesResolveToActiveClient() {
        assertTrue(EntityMemory.refersBack("limit him to 5M"))
        assertTrue(EntityMemory.refersBack("check that one again"))
        assertTrue(!EntityMemory.refersBack("who is using the most bandwidth?"))
    }

    /** Teks UI baru wajib lewat strings.xml. Pengecualian: @Preview, nama produk/bahasa, kode galat internal. */
    @Test
    fun noHardcodedUiSentencesInUi() {
        val allow = setOf("Bahasa Indonesia")
        val lit = Regex(""""([A-Z][a-z]+ [a-z][^"$\\]*)"""")
        val hits = File("src/main/java/id/smartwimbox/ui").walk().filter { it.extension == "kt" }.flatMap { f ->
            // Komentar/KDoc boleh mengutip teks UI; yang diperiksa hanya kode.
            val src = f.readLines().joinToString("\n") { l -> val t = l.trimStart(); if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) "" else l.substringBefore(" // ") }
            val preview = Regex("""@Preview""").findAll(src).map { m -> m.range.first until (src.indexOf("\n}", m.range.first).takeIf { it > 0 } ?: src.length) }.toList()
            lit.findAll(src).filter { m -> preview.none { m.range.first in it } && m.groupValues[1] !in allow }
                .map { m -> "${f.name}: ${m.value}" }
        }.toList()
        assertTrue(hits.isEmpty(), "teks UI ditulis langsung (pindahkan ke strings.xml):\n" + hits.take(20).joinToString("\n"))
    }
}
