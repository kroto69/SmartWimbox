package id.smartwimbox.ui

import id.smartwimbox.domain.script.Analysis
import id.smartwimbox.domain.script.CapabilitySet

/** Bagian 10: state ScriptPreviewSheet. */
data class ScriptUi(
    val id: String,
    val title: String,
    val purpose: String,
    val script: String,
    val rollbackHint: String = "",
    val notes: String = "",
    val analysis: Analysis? = null,
    val caps: CapabilitySet? = null,
    val capsError: String? = null,
    val analyzing: Boolean = true,
    val editing: Boolean = false,
    val step: Step = Step.Preview,
    /** Progres per baris: indeks → (ok, pesan). */
    val progress: Map<Int, Pair<Boolean, String>> = emptyMap(),
    val typedName: String = "",
    val understood: Boolean = false,
    val message: String? = null,
    val ok: Boolean = true,
    val armedId: String? = null,
    val deadlineAt: Long = 0,
    val health: String = "",
    val backup: String? = null,
    val executed: Int = 0,
    val working: Boolean = false,
) {
    enum class Step { Preview, Running, Armed, Done, Failed }
}
