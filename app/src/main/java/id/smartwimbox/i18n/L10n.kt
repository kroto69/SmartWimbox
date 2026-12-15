package id.smartwimbox.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Locale

/**
 * Bahasa app (T6, ADR-026). Semua teks UI ada di `res/values` (Inggris, dasar) dan `res/values-in` (Indonesia).
 * [tr] membaca dari Resources yang dilokalkan ke bahasa pilihan (Ikuti sistem / ID / EN), sehingga ganti bahasa
 * berlaku tanpa restart: UI dibungkus `key(lang)` di MainActivity dan disusun ulang.
 *
 * Di unit test JVM (tanpa Android) teks dibaca dari `values-in/strings.xml`, jadi test tetap melihat bahasa Indonesia.
 */
object L10n {
    @Volatile private var res: Resources? = null

    /** Locale aktif untuk angka/tanggal (id-ID atau en-US). Bawaan Indonesia (dan di unit test). */
    @Volatile var locale: Locale = Locale.forLanguageTag("id-ID"); private set

    private val _lang = MutableStateFlow("id")
    /** Bahasa efektif ("id" | "en"); dipakai `key()` di Compose supaya layar disusun ulang saat berganti. */
    val lang: StateFlow<String> = _lang

    val isIndonesian: Boolean get() = _lang.value == "id"

    /** Terapkan pilihan [pref]: "" = ikuti sistem, "id", atau "en". Aman dipanggil berulang. */
    fun apply(app: Context, pref: String) {
        val tag = effective(pref, systemLanguage())
        val loc = if (tag == "id") Locale.forLanguageTag("id-ID") else Locale.forLanguageTag("en-US")
        val conf = Configuration(app.resources.configuration).apply { setLocales(LocaleList(loc)) }
        res = app.createConfigurationContext(conf).resources
        locale = loc
        _lang.value = tag
        // Android 13+: catat juga sebagai bahasa per-app supaya Pengaturan sistem menampilkan pilihan yang sama.
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            val lm = app.getSystemService(android.app.LocaleManager::class.java)
            val want = if (pref.isBlank()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(if (tag == "id") "in" else "en")
            if (lm.applicationLocales != want) lm.applicationLocales = want
        }
    }

    private const val SP = "lang"
    private const val KEY = "app"

    /** Pilihan tersimpan: "" (ikuti sistem) | "id" | "en". Android 13+: bahasa per-app di Pengaturan sistem diutamakan. */
    fun pref(app: Context): String {
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            val al = app.getSystemService(android.app.LocaleManager::class.java).applicationLocales
            return if (al.isEmpty) "" else effective(al[0].language, "")
        }
        return app.getSharedPreferences(SP, Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
    }

    /** Dipanggil sekali di Application.onCreate (sebelum layar pertama), cukup cepat untuk main thread. */
    fun init(app: Context) = apply(app, pref(app))

    /** Ganti bahasa app dari Pengaturan/Login; UI menyusun ulang lewat [lang]. */
    fun set(app: Context, pref: String) {
        app.getSharedPreferences(SP, Context.MODE_PRIVATE).edit().putString(KEY, pref).apply()
        apply(app, pref)
    }

    /** "" → bahasa sistem bila Indonesia, selain itu Inggris (dasar). */
    fun effective(pref: String, system: String): String = when (pref) {
        "id", "in" -> "id"
        "en" -> "en"
        else -> if (system == "id" || system == "in") "id" else "en"
    }

    private fun systemLanguage(): String = Resources.getSystem().configuration.locales[0]?.language.orEmpty()

    fun get(@StringRes id: Int, args: Array<out Any?>): String {
        val raw = res?.getString(id) ?: Jvm.get(id)
        return runCatching { String.format(locale, raw, *args) }.getOrDefault(raw)
    }

    /** Label enum: id resource (diterjemahkan saat dibaca) atau teks tetap (nama produk, mis. "PPPoE"). */
    fun text(v: Any): String = if (v is Int) get(v, emptyArray()) else v.toString()

    /** Pembaca `values-in/strings.xml` untuk unit test JVM (Resources Android tidak tersedia). */
    internal object Jvm {
        private val byId: Map<Int, String> by lazy {
            val names = runCatching {
                Class.forName("id.smartwimbox.R\$string").fields.associate { it.getInt(null) to it.name }
            }.getOrDefault(emptyMap())
            val file = listOf("src/main/res/values-in/strings.xml", "app/src/main/res/values-in/strings.xml").map(::File).firstOrNull { it.exists() }
            val text = file?.readText().orEmpty()
            val byName = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(text)
                .associate { it.groupValues[1] to unescape(it.groupValues[2]) }
            names.mapNotNull { (i, n) -> byName[n]?.let { i to it } }.toMap()
        }
        fun get(id: Int): String = byId[id] ?: "#$id"
    }

    /** Kebalikan dari escape resource Android (dipakai juga oleh test). */
    fun unescape(v: String): String {
        var s = v
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length - 1)
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) { 'n' -> out.append('\n'); 't' -> out.append('\t'); else -> out.append(n) }
                i += 2
            } else { out.append(c); i++ }
        }
        return out.toString().replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    }
}

/** Teks UI dalam bahasa app. Format memakai `%1$s` (urutan argumen bisa beda antar bahasa). */
fun tr(@StringRes id: Int, vararg args: Any?): String = L10n.get(id, args)
