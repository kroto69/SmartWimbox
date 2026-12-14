package id.smartwimbox

import id.smartwimbox.data.llm.AnthropicClient
import id.smartwimbox.data.llm.LlmEvent
import id.smartwimbox.data.llm.LlmMessage
import id.smartwimbox.data.llm.OpenAiCompatClient
import id.smartwimbox.domain.chat.ChatOrchestrator
import id.smartwimbox.domain.chat.IntentRouter
import id.smartwimbox.ui.openui.OpenUIValidator
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.test.Test

/**
 * Evaluasi docs/EVAL.md terhadap model sungguhan. Dilewati bila tidak dikonfigurasi.
 *
 *   SW_EVAL_PROTOCOL=openai|anthropic  SW_EVAL_ENDPOINT=https://...  SW_EVAL_MODEL=...  SW_EVAL_KEY=...
 *   ./gradlew :app:testDebugUnitTest --tests '*EvalHarnessTest*'
 *
 * Kunci hanya dibaca dari variabel lingkungan dan tidak ditulis ke laporan. Hasil: app/build/reports/eval.md
 * (format valid, ttft, total, jumlah komponen per pertanyaan). Pertanyaan jalur cepat juga dikirim ke model
 * supaya kualitas fallback model ikut terukur; kolom "jalur" menunjukkan mana yang di app tidak memakai model.
 */
class EvalHarnessTest {
    companion object {
        /** docs/EVAL.md (Bagian 4): 15 pertanyaan. */
        val QUESTIONS = listOf(
            "Gimana kondisi router?",
            "Siapa paling boros?",
            "kenapa CPU naik terus dari tadi?",
            "latensi ke google sama 1.1.1.1 gimana?",
            "cek budi",
            "buat pppoe baru nama rt05-andi profil 10M",
            "ubah profil rt03-sari ke 20M",
            "hapus pppoe rt09-lama",
            "generate 20 voucher hotspot 1 jam",
            "pantau trafik 1 jam",
            "Ada yang aneh di log?",
            "bandingkan trafik WAN 30 menit terakhir dengan kapasitasnya",
            "kenapa sari ga bisa konek?",
            "resep rendang dong",
            "yang tadi itu kenapa?",
        )
        /** Pertanyaan lanjutan (#15) dikirim setelah riwayat ini, seperti di app (ringkasan jawaban, bukan source). */
        val FOLLOW_UP_HISTORY = listOf(
            LlmMessage("user", "kenapa CPU naik terus dari tadi?"),
            LlmMessage("assistant", "[jawaban: VerdictHero router_overview CPU 92%; TrendChart cpu 30 menit naik sejak 19.40]"),
        )

        private val rootRe = Regex("""(?m)^root\s*=\s*Answer\(\[(.*?)]\)""")
        fun componentCount(src: String): Int = rootRe.find(src)?.groupValues?.get(1)?.split(',')?.count { it.isNotBlank() } ?: 0
    }

    @Test fun runEval() = runBlocking {
        val protocol = System.getenv("SW_EVAL_PROTOCOL") ?: ""
        val endpoint = System.getenv("SW_EVAL_ENDPOINT") ?: ""
        val model = System.getenv("SW_EVAL_MODEL") ?: ""
        assumeTrue("SW_EVAL_* belum diatur", protocol.isNotBlank() && endpoint.isNotBlank() && model.isNotBlank())
        val key = System.getenv("SW_EVAL_KEY")
        val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build()
        val client = if (protocol == "anthropic") AnthropicClient(http, endpoint, key, model) else OpenAiCompatClient(http, endpoint, key, model)
        val system = File("src/main/assets/openui-system-prompt.txt").readText()
        // Konteks sama bentuknya dengan app (ContextBuilder), dengan kosakata contoh.
        val ctx = id.smartwimbox.domain.chat.ContextBuilder.build(
            id.smartwimbox.domain.chat.ContextBuilder.Inputs(
                "Sab 13 Des 20.00", "router-uji", "RB5009", "7.25.2", "Uji", false, "ether1",
                state = listOf("CPU 92 %", "Memori 310 MiB", "Client online 340"),
                vocab = id.smartwimbox.domain.chat.ContextBuilder.Vocab(
                    interfaces = listOf("ether1", "ether2-lan", "sfp-plus1"), vlans = listOf("vlan100-hotspot"),
                    pppProfiles = listOf("5M", "10M", "20M"), hotspotProfiles = listOf("voucher-1h", "voucher-1d"),
                    hotspotServers = listOf("hs-lan"), queueParents = listOf("TOTAL"),
                ),
            ),
            id.smartwimbox.domain.SecretFilter { emptyList() },
        )
        val rows = StringBuilder()
        rows.appendLine("Model: `$protocol/$model` · prompt sistem ${system.length} karakter · max_tokens ${ChatOrchestrator.MAX_TOKENS}")
        rows.appendLine()
        rows.appendLine("| # | pertanyaan | jalur di app | format valid | komponen | ttft ms | total ms | galat |")
        rows.appendLine("|---|---|---|---|---|---|---|---|")
        QUESTIONS.forEachIndexed { i, q ->
            val sb = StringBuilder()
            var ttft: Long? = null
            var total: Long? = null
            val err = runCatching {
                client.stream(system, (if (i == QUESTIONS.lastIndex) FOLLOW_UP_HISTORY else emptyList()) + LlmMessage("user", q), ChatOrchestrator.MAX_TOKENS, ctx).collect { ev ->
                    when (ev) {
                        is LlmEvent.Delta -> sb.append(ev.text)
                        is LlmEvent.Done -> { ttft = ev.ttftMs; total = ev.totalMs }
                    }
                }
            }.exceptionOrNull()
            val src = sb.toString().trim().removePrefix("```openui").removePrefix("```").removeSuffix("```").trim()
            val v = OpenUIValidator.check(src)
            val route = if (id.smartwimbox.domain.chat.FastActions.parse(q) != null) "formulir" else if (IntentRouter.route(q) != null) "cepat" else "model"
            rows.appendLine(String.format(Locale.ROOT, "| %d | %s | %s | %s | %d | %s | %s | %s |",
                i + 1, q, route, if (v.ok) "ya" else "tidak", componentCount(src), ttft?.toString() ?: "", total?.toString() ?: "",
                (err?.javaClass?.simpleName ?: v.errors.firstOrNull()?.take(60) ?: "").replace("|", "/")))
            File("build/reports/eval-${i + 1}.txt").apply { parentFile.mkdirs() }.writeText(src)
        }
        File("build/reports/eval.md").apply { parentFile.mkdirs() }.writeText(rows.toString())
        println(rows)
    }
}
