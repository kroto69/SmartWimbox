package id.smartwimbox.domain.tools

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import com.openui.compose.OpenUIToolProvider
import com.openui.lang.OpenUIValue
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.data.router.RouterPerf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Bagian 0: SETIAP panggilan tool OpenUI dibatasi waktu, jadi Query selalu berakhir di salah satu dari
 * sukses | kosong | galat | timeout, tidak pernah memuat tanpa batas.
 *
 * Galat dan timeout dikembalikan sebagai DATA bertipe sama dengan hasil tool (bukan exception), supaya kartu
 * menampilkan Notice + "Coba lagi" di dalam kartu (ErrorBox), bukan skeleton yang menggantung. Field yang
 * dipakai per tool dipilih dari tipe hasilnya ([errorField]); semua tipe hasil punya nilai default.
 */
class TimedToolProvider(
    private val inner: OpenUIToolProvider,
    private val budgetMs: (String) -> Long = ::budgetFor,
    private val clock: () -> Long = System::nanoTime,
) : OpenUIToolProvider {

    enum class Outcome { Success, Empty, Error, Timeout }

    override suspend fun call(name: String, args: OpenUIValue): OpenUIValue {
        val budget = budgetMs(name)
        val t0 = clock()
        return try {
            val v = withTimeout(budget) { inner.call(name, args) }
            RouterPerf.record("tool:$name:${outcomeOf(v).name.lowercase()}", (clock() - t0) / 1e6)
            v
        } catch (e: TimeoutCancellationException) {
            RouterPerf.record("tool:$name:timeout", (clock() - t0) / 1e6)
            errorValue(name, timeoutText(name, budget))
        } catch (e: CancellationException) {
            throw e
        } catch (e: RouterError) {
            RouterPerf.record("tool:$name:error", (clock() - t0) / 1e6)
            errorValue(name, e.userText)
        } catch (e: Exception) {
            RouterPerf.record("tool:$name:error", (clock() - t0) / 1e6)
            errorValue(name, tr(R.string.s_gagal_membaca_data_coba_lagi_118dd, e.javaClass.simpleName))
        }
    }

    companion object {
        const val READ_MS = 8_000L
        const val PING_MS = 20_000L
        /** Tool gabungan (beberapa bacaan berurutan): diagnosa, perencana aksi, pola log. */
        const val COMPOSITE_MS = 15_000L

        fun budgetFor(tool: String): Long = when (tool) {
            "ping_host", "ping_live" -> PING_MS
            "diagnose_client", "plan_action", "log_insight", "ppp_events" -> COMPOSITE_MS
            else -> READ_MS
        }

        fun timeoutText(tool: String, budgetMs: Long) =
            tr(R.string.s_router_tidak_menjawab_dalam_dtk_28590, budgetMs / 1000)

        /** Nama field teks di tipe hasil tool yang dipakai untuk menampilkan galat. */
        fun errorField(tool: String): String = when (tool) {
            "diagnose_client", "ppp_events", "log_insight" -> "summary"
            "client_detail" -> "note"
            "traffic_trend" -> "source"
            "monitor_status", "monitor_report" -> "title"
            "brief" -> "since"
            else -> "error"
        }

        fun errorValue(tool: String, text: String): OpenUIValue {
            val f = errorField(tool)
            val obj = JsonObject(buildMap {
                put(f, JsonPrimitive(text))
                // Tipe dengan field "status" (enum Status) diberi crit supaya LED dan kata status tampil.
                if (tool in setOf("diagnose_client", "log_insight", "router_overview")) put("status", JsonPrimitive("crit"))
                if (tool == "router_overview") put("verdict", JsonPrimitive("Router tidak menjawab."))
            })
            return OpenUIValue.fromJson(obj.toString())
        }

        /** Klasifikasi hasil untuk SW_PERF: galat (field error terisi), kosong (tanpa baris), sukses. */
        fun outcomeOf(v: OpenUIValue): Outcome {
            val j = runCatching { v.toJson() }.getOrNull() ?: return Outcome.Success
            if (Regex(""""error"\s*:\s*"[^"]+"""").containsMatchIn(j)) return Outcome.Error
            val lists = Regex(""""(rows|lines|cells|groups|checks|points|events|series)"\s*:\s*\[\s*]""").findAll(j).count()
            val anyList = Regex(""""(rows|lines|cells|groups|checks|points|events|series)"\s*:""").findAll(j).count()
            return if (anyList > 0 && lists == anyList) Outcome.Empty else Outcome.Success
        }
    }
}
