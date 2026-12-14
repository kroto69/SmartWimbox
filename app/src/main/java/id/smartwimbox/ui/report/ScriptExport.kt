package id.smartwimbox.ui.report

import android.content.Context
import android.net.Uri
import id.smartwimbox.data.db.ScriptEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ekspor script sebagai .rsc (teks). Penanda sandi {{PWn}} dibiarkan: sandi tidak pernah disimpan di script. */
object ScriptExport {
    private val pw = Regex("""\{\{PW\d+}}""")

    fun fileName(router: String, title: String, now: Long = System.currentTimeMillis()): String {
        val clean = { s: String -> s.replace(Regex("[^A-Za-z0-9-]+"), "-").trim('-').take(32).ifEmpty { "x" } }
        return "SmartWimbox_${clean(router)}_script-${clean(title)}_${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now))}.rsc"
    }

    fun rsc(s: ScriptEntity, router: String): String = buildString {
        appendLine("# ${s.title}")
        if (s.purpose.isNotBlank()) appendLine("# ${s.purpose.replace('\n', ' ')}")
        appendLine("# SmartWimbox · $router · risiko ${s.risk} · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(s.createdAt))}")
        if (pw.containsMatchIn(s.script)) appendLine("# Ganti {{PW1}} dst. dengan sandi sebelum dipakai.")
        appendLine(s.script.trim())
    }

    fun write(ctx: Context, uri: Uri, text: String): Boolean =
        runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
}
