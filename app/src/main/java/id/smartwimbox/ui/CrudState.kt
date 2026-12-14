package id.smartwimbox.ui

import id.smartwimbox.domain.crud.CrudEntity
import id.smartwimbox.domain.crud.CrudExecutor
import id.smartwimbox.domain.crud.CrudForm
import id.smartwimbox.domain.crud.CrudOp
import id.smartwimbox.domain.crud.Vouchers

/** Bagian 6: state lembar CRUD (formulir → pratinjau → menerapkan → menunggu OK → selesai). */
data class CrudUi(
    val step: Step,
    val form: CrudForm,
    val options: CrudExecutor.Options? = null,
    val loading: Boolean = false,
    val loadError: String? = null,
    val preview: CrudExecutor.Preview? = null,
    val showPassword: Boolean = false,
    /** Konfirmasi tambahan (ketik nama) untuk aksi tanpa jaring pengaman / berdampak luas di router Produksi. */
    val typedName: String = "",
    val progress: Pair<Int, Int>? = null,
    val actionId: String? = null,
    val deadlineAt: Long = 0,
    val verified: String = "",
    val message: String? = null,
    val ok: Boolean = true,
    val codes: List<Vouchers.Code> = emptyList(),
    val working: Boolean = false,
) {
    enum class Step { Form, Preview, Applying, Armed, Done }

    /** Konfirmasi ketik nama wajib bila tanpa jaring pengaman atau batch besar di Produksi. */
    fun needsTypedName(production: Boolean): Boolean {
        val p = preview ?: return false
        return !p.rollback.safetyNet || (production && (form.op == CrudOp.Delete || (form.op == CrudOp.Batch && form.count >= 50)))
    }

    fun typedTarget(): String = form.target.ifBlank { form.name.ifBlank { form.prefix.ifBlank { form.entity.label } } }

    companion object {
        fun blank(entity: CrudEntity, op: CrudOp = CrudOp.Create) = CrudUi(Step.Form, CrudForm(entity, op), loading = true)
    }
}
