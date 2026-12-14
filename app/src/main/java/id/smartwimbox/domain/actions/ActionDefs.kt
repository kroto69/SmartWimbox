package id.smartwimbox.domain.actions

import com.openui.annotations.OpenUIAction

// Aksi bertipe (PRD §26.4). Handler di ui/openui/SwActions.kt hanya membuka layar/sheet native.
// Tidak ada aksi yang menulis ke router tanpa ConfirmSheet.

/** Buka konfirmasi untuk usulan dari plan_action. Tidak mengeksekusi apa pun. */
@OpenUIAction data class ApplyProposal(val proposalId: String)

/** Batalkan aksi sebelumnya (lewat konfirmasi). */
@OpenUIAction data class UndoAction(val actionId: String)

/** Simpan layar ini sebagai dashboard di tab Pantau. */
@OpenUIAction data class SaveDashboard(val name: String)

/** Sematkan jawaban ini ke tab Pantau. */
@OpenUIAction object PinCard

/** Buka detail client tanpa AI. */
@OpenUIAction data class OpenClient(val name: String)

/** Buka pemilih router. */
@OpenUIAction object OpenRouterPicker
