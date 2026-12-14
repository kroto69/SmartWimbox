package id.smartwimbox.ui.openui

import com.openui.lang.Library
import com.openui.lang.OpenUIInternalApi

/**
 * Validasi OpenUI Lang tanpa merender (uji model langkah 4, tes layar lokal).
 * Memakai parser resmi OpenUI dari spec library yang sama dengan renderer.
 */
@OptIn(OpenUIInternalApi::class)
object OpenUIValidator {
    private val lang: Library by lazy { Library.fromJson(AppLibrary.specJson) }

    data class Result(val ok: Boolean, val errors: List<String>)

    fun check(source: String): Result {
        val r = lang.parse(source)
        val errs = r.meta.errors.filter { it.severity == null }.map { it.toString() } +
            (if (!r.hasRoot) listOf("no-root: tidak ada root") else emptyList()) +
            r.meta.unresolved.map { "unresolved: $it" }
        return Result(errs.isEmpty(), errs)
    }
}
