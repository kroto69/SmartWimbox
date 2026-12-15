package id.smartwimbox.domain.diagnose

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.components.Check
import id.smartwimbox.ui.components.Diagnosis
import id.smartwimbox.ui.theme.Status

/** Pola log, konstanta supaya mudah diubah (PRD §7.4). */
object DiagnosePatterns {
    val loginFail = listOf("authentication failed", "login failed", "no response", "user not found", "auth failed")
    val disconnect = listOf("disconnected", "terminating", "logged out")
    val connect = listOf("connected", "logged in", "authenticated")
    const val FLAP_THRESHOLD = 5
}

/** Masukan diagnosa, sudah dibaca dari router. Pure supaya bisa dites. */
data class DiagnoseInput(
    val name: String,
    val secretExists: Boolean,
    val secretDisabled: Boolean,
    val secretProfile: String?,
    val profileNames: Set<String>,
    val online: Boolean,
    val sessionUptimeSec: Long?,
    val remoteAddress: String?,
    /** Pesan log 1 jam terakhir yang menyebut nama client. */
    val recentLogs: List<String>,
    val limitQueue: String?,
)

/** Diagnosa deterministik di Kotlin, bukan di LLM (PRD §7.4, §26.2). */
object Diagnoser {
    fun run(i: DiagnoseInput): Diagnosis {
        val checks = mutableListOf<Check>()
        if (!i.secretExists) {
            // Akun RADIUS: tidak punya /ppp secret lokal. Itu NORMAL, tidak pernah merah (ADR-019).
            checks += Check(tr(R.string.s_sumber_akun_89d95), if (i.online) Status.ok else Status.normal,
                if (i.online) tr(R.string.s_radius_tanpa_secret_lokal_normal_7623c) else tr(R.string.s_tidak_ada_secret_lokal_bila_04019))
        } else {
            checks += Check(tr(R.string.s_secret_ada_f7f9b), Status.ok, tr(R.string.s_secret_terdaftar_37a5b, i.name))
            checks += if (i.secretDisabled) Check(tr(R.string.s_secret_aktif_5c215), Status.crit, tr(R.string.s_secret_dinonaktifkan_disabled_yes_5cd66), "enable_secret", tr(R.string.s_aktifkan_b2fe9), i.name)
            else Check(tr(R.string.s_secret_aktif_5c215), Status.ok, tr(R.string.s_tidak_disabled_2f80e))
            val prof = i.secretProfile
            checks += when {
                prof.isNullOrBlank() -> Check(tr(R.string.s_profile_valid_60109), Status.off, tr(R.string.s_profile_secret_tidak_terbaca_86bd8))
                prof in i.profileNames || prof == "default" || prof == "default-encryption" -> Check(tr(R.string.s_profile_valid_60109), Status.ok, tr(R.string.s_profile_ada_425e5, prof))
                else -> Check(tr(R.string.s_profile_valid_60109), Status.crit, tr(R.string.s_profile_tidak_ditemukan_di_ppp_1c008, prof))
            }
        }
        checks += if (i.online) Check(tr(R.string.s_sesi_aktif_a5fbb), Status.ok, listOfNotNull(tr(R.string.s_online_c3e83), i.remoteAddress, i.sessionUptimeSec?.let { "uptime " + Fmt.uptime(it) }).joinToString(" · "))
        else Check(tr(R.string.s_sesi_aktif_a5fbb), Status.warn, tr(R.string.s_tidak_ada_sesi_di_ppp_99d8b))

        val lower = i.recentLogs.map { it.lowercase() }
        val fails = lower.count { l -> DiagnosePatterns.loginFail.any { it in l } }
        checks += if (fails > 0) Check(tr(R.string.s_log_gagal_login_c4aef), Status.crit, tr(R.string.s_baris_gagal_login_dalam_1_ac20a, fails))
        else Check(tr(R.string.s_log_gagal_login_c4aef), Status.ok, tr(R.string.s_tidak_ada_gagal_login_dalam_42323))
        val disc = lower.count { l -> DiagnosePatterns.disconnect.any { it in l } }
        checks += if (disc >= DiagnosePatterns.FLAP_THRESHOLD) Check("Putus-sambung", Status.warn, "$disc kali putus dalam 1 jam (≥ ${DiagnosePatterns.FLAP_THRESHOLD}).")
        else Check(tr(R.string.s_putus_sambung_d3e40), Status.ok, if (disc > 0) tr(R.string.s_kali_putus_dalam_1_jam_0398e, disc) else tr(R.string.s_stabil_940e9))
        checks += if (i.limitQueue != null) Check(tr(R.string.s_batas_smartwimbox_daf12), Status.warn, tr(R.string.s_sedang_dibatasi_queue_a7c1d, i.limitQueue), "remove_limit", tr(R.string.s_hapus_batas_c84d6), i.name)
        else Check(tr(R.string.s_batas_smartwimbox_daf12), Status.ok, tr(R.string.s_tidak_ada_queue_sw_51386, i.name))

        val summary = when {
            i.secretDisabled -> tr(R.string.s_penyebab_paling_mungkin_secret_dinonakti_251a9)
            checks.any { it.label == tr(R.string.s_profile_valid_60109) && it.status == Status.crit } -> tr(R.string.s_penyebab_paling_mungkin_profile_secret_4cb99)
            fails > 0 && !i.online -> tr(R.string.s_penyebab_paling_mungkin_kredensial_di_5c9e8)
            !i.online && i.recentLogs.isEmpty() -> tr(R.string.s_client_tidak_mencoba_login_dalam_46c21)
            !i.online -> tr(R.string.s_client_offline_lihat_log_untuk_6a679)
            disc >= DiagnosePatterns.FLAP_THRESHOLD -> "Client online tapi sering putus. Periksa sinyal/kabel di sisi client."
            i.limitQueue != null -> tr(R.string.s_client_online_dan_sedang_dibatasi_8c38a)
            else -> tr(R.string.s_tidak_ditemukan_masalah_di_router_654ee)
        }
        val worst = when {
            checks.any { it.status == Status.crit } -> Status.crit
            checks.any { it.status == Status.warn } -> Status.warn
            else -> Status.ok
        }
        return Diagnosis(tr(R.string.s_diagnosa_a31f7, i.name), checks, summary, worst, "/ppp secret · active · log")
    }
}
