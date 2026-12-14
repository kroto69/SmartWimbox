package id.smartwimbox.ui.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Jalur cepat dari komponen ke app (tanpa LLM). Disediakan oleh layar Tanya/Pantau.
 * Tidak ada satu pun fungsi di sini yang menulis ke router: aksi tulis hanya membuka ConfirmSheet.
 */
interface SwHost {
    /** Kirim teks sebagai giliran user berikutnya (sama dengan @ToAssistant). */
    fun ask(text: String) {}
    /** Aksi baris tabel: detail/diagnosa = layar lokal; limit/disconnect = buka ConfirmSheet. */
    fun rowAction(action: RowAction, name: String) {}
    /** Sematkan pertanyaan ke Pantau sebagai dashboard (hanya menyimpan di HP, bukan aksi router). */
    fun pin(question: String) {}
    /** Perbaikan dari checklist, mis. enable_secret. Selalu lewat ConfirmSheet. */
    fun fix(action: String, target: String) {}
    /** Buka ConfirmSheet untuk proposal yang dibuat app. */
    fun applyProposal(proposalId: String) {}
    fun undo(actionId: String) {}
    /** Bagian 6: buka formulir CRUD native terisi (penanda {{PWn}} dipasang kembali di app). */
    fun openCrud(form: id.smartwimbox.domain.crud.CrudForm) {}
    /** Bagian 10: buka ScriptPreviewSheet (analisis lokal; tidak menjalankan apa pun). */
    fun openScript(title: String, purpose: String, script: String, rollbackHint: String, notes: String) {}
    /** Agent: fitur app dari FeatureButton (buka lembar/tab; tidak menulis ke router). */
    fun feature(feature: String, value: String) {}
    /** Agent: tombol kartu mengirim AKSI terstruktur ke agent (bukan teks yang diurai ulang). */
    fun agentAction(action: id.smartwimbox.domain.agent.AgentAction) {}
    fun stopMonitor(runId: String) {}
    fun openReport(runId: String) {}
    /** Unduh ([share] = false) atau bagikan laporan; isi disusun ulang app dari data lokal, bukan dari props. */
    fun exportReport(req: id.smartwimbox.domain.report.ReportRequest, share: Boolean) {}
    fun saveDashboard(title: String) {}
    /** Kunci interface kartu Trafik terbesar; null = kembali otomatis. */
    fun selectIface(name: String?) {}
    /** Buka lembar Atur target ping (native, input pengguna). */
    fun editPingTargets() {}
    /** Jalankan siklus ping sekarang (tombol Ping ulang / Coba lagi). */
    fun pingNow() {}
    /** Ambil ulang data kartu (Coba lagi): buang cache router lalu segarkan. */
    fun retry() {}
    /** Pencarian client lanjutan dari ClientPicker (Online saja, Diawali). Tanpa LLM. */
    fun searchClients(query: String, onlineOnly: Boolean, prefix: Boolean) {}
    /** Isi kolom tanya tanpa mengirim (mis. "cari "). */
    fun prefill(text: String) {}
    /**
     * Baca password /ppp secret satu akun dari router SAAT DIMINTA (tombol Tampilkan). Tidak disimpan di
     * cache/Room, tidak dicatat di log, tidak masuk laporan atau LLM. null = tidak bisa dibaca.
     */
    fun revealSecret(name: String, onResult: (String?) -> Unit) { onResult(null) }
    fun discard() {}
    /** True saat dirender di tab Pantau (dashboard tersimpan): tombol Simpan disembunyikan. */
    val dashboardMode: Boolean get() = false
    /** Mode hanya baca router aktif: semua tombol tulis disembunyikan (PRD §24.6). */
    val readOnly: Boolean get() = false
}

object NoopHost : SwHost

val LocalSwHost = staticCompositionLocalOf<SwHost> { NoopHost }
