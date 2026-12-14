package id.smartwimbox.data.llm

import android.util.Log
import id.smartwimbox.data.router.RouterPerf
import java.util.Locale

/**
 * Angka permintaan model untuk docs/PERF.md (tag SW_PERF). Hanya ukuran dan waktu:
 * TIDAK pernah isi prompt, isi jawaban, endpoint, atau API key.
 *
 *  llm_request  kirim -> header respons diterima
 *  llm_ttft     kirim -> potongan teks pertama
 *  llm_total    kirim -> stream selesai
 *  llm_gap      rata-rata jarak antar-chunk SSE yang diterima app
 *  llm_chunks   jumlah chunk (kolom baris)
 *  llm_prompt   ukuran prompt (kolom baris = karakter, byte = perkiraan token)
 */
object LlmPerf {
    @Volatile var last: String = ""; private set

    fun start(label: String, promptChars: Int, maxTokens: Int) {
        RouterPerf.record("llm_prompt", 0.0, rows = promptChars, bytes = (promptChars / 4).toLong())
        last = "model=$label prompt_chars=$promptChars prompt_tokens~${promptChars / 4} max_tokens=$maxTokens"
        runCatching { Log.i(RouterPerf.TAG, "op=llm_start $last") }
    }

    fun record(op: String, ms: Double) = RouterPerf.record(op, ms)

    fun finish(totalMs: Double, ttftMs: Double?, chunks: Int, gapMs: Double?, chars: Int) {
        RouterPerf.record("llm_total", totalMs)
        RouterPerf.record("llm_chunks", 0.0, rows = chunks)
        gapMs?.let { RouterPerf.record("llm_gap", it) }
        // tokens/s dihitung dari karakter/4 setelah token pertama.
        val genMs = totalMs - (ttftMs ?: totalMs)
        val tps = if (genMs > 0) chars / 4.0 * 1000 / genMs else 0.0
        runCatching {
            Log.i(RouterPerf.TAG, String.format(Locale.ROOT, "op=llm_done ttft=%.0f total=%.0f chunks=%d gap=%.1f tokens_per_s~%.1f out_chars=%d",
                ttftMs ?: -1.0, totalMs, chunks, gapMs ?: -1.0, tps, chars))
        }
    }
}
