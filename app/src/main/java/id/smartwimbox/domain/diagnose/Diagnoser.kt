package id.smartwimbox.domain.diagnose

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
            checks += Check("Sumber akun", if (i.online) Status.ok else Status.normal,
                if (i.online) "RADIUS (tanpa secret lokal), normal." else "Tidak ada secret lokal. Bila akun ini dari RADIUS, itu normal.")
        } else {
            checks += Check("Secret ada", Status.ok, "Secret ${i.name} terdaftar.")
            checks += if (i.secretDisabled) Check("Secret aktif", Status.crit, "Secret dinonaktifkan (disabled=yes).", "enable_secret", "Aktifkan", i.name)
            else Check("Secret aktif", Status.ok, "Tidak disabled.")
            val prof = i.secretProfile
            checks += when {
                prof.isNullOrBlank() -> Check("Profile valid", Status.off, "Profile secret tidak terbaca.")
                prof in i.profileNames || prof == "default" || prof == "default-encryption" -> Check("Profile valid", Status.ok, "Profile $prof ada.")
                else -> Check("Profile valid", Status.crit, "Profile $prof tidak ditemukan di /ppp profile.")
            }
        }
        checks += if (i.online) Check("Sesi aktif", Status.ok, listOfNotNull("Online", i.remoteAddress, i.sessionUptimeSec?.let { "uptime " + Fmt.uptime(it) }).joinToString(" · "))
        else Check("Sesi aktif", Status.warn, "Tidak ada sesi di /ppp active.")

        val lower = i.recentLogs.map { it.lowercase() }
        val fails = lower.count { l -> DiagnosePatterns.loginFail.any { it in l } }
        checks += if (fails > 0) Check("Log gagal login", Status.crit, "$fails baris gagal login dalam 1 jam terakhir.")
        else Check("Log gagal login", Status.ok, "Tidak ada gagal login dalam 1 jam terakhir.")
        val disc = lower.count { l -> DiagnosePatterns.disconnect.any { it in l } }
        checks += if (disc >= DiagnosePatterns.FLAP_THRESHOLD) Check("Putus-sambung", Status.warn, "$disc kali putus dalam 1 jam (≥ ${DiagnosePatterns.FLAP_THRESHOLD}).")
        else Check("Putus-sambung", Status.ok, if (disc > 0) "$disc kali putus dalam 1 jam." else "Stabil.")
        checks += if (i.limitQueue != null) Check("Batas SmartWimbox", Status.warn, "Sedang dibatasi queue ${i.limitQueue}.", "remove_limit", "Hapus batas", i.name)
        else Check("Batas SmartWimbox", Status.ok, "Tidak ada queue sw-${i.name}.")

        val summary = when {
            i.secretDisabled -> "Penyebab paling mungkin: secret dinonaktifkan. Aktifkan lalu minta client menyambung ulang."
            checks.any { it.label == "Profile valid" && it.status == Status.crit } -> "Penyebab paling mungkin: profile secret tidak ada."
            fails > 0 && !i.online -> "Penyebab paling mungkin: kredensial di perangkat client salah (gagal login berulang)."
            !i.online && i.recentLogs.isEmpty() -> "Client tidak mencoba login dalam 1 jam. Periksa perangkat/kabel di sisi client."
            !i.online -> "Client offline. Lihat log untuk pola putusnya."
            disc >= DiagnosePatterns.FLAP_THRESHOLD -> "Client online tapi sering putus. Periksa sinyal/kabel di sisi client."
            i.limitQueue != null -> "Client online dan sedang dibatasi SmartWimbox; lambat bisa karena batas itu."
            else -> "Tidak ditemukan masalah di router untuk client ini."
        }
        val worst = when {
            checks.any { it.status == Status.crit } -> Status.crit
            checks.any { it.status == Status.warn } -> Status.warn
            else -> Status.ok
        }
        return Diagnosis("Diagnosa ${i.name}", checks, summary, worst, "/ppp secret · active · log")
    }
}
