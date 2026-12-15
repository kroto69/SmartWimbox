package id.smartwimbox.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import id.smartwimbox.ui.theme.Accent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.dataStore by preferencesDataStore("prefs")

/** Protokol transport LLM (PRD §25.2). */
enum class LlmProtocol { OPENAI, ANTHROPIC }

/** Profil model AI. API key TIDAK di sini: ada di CredentialStore (Keystore). */
@Serializable
data class ModelProfile(
    val provider: String = "",
    val endpoint: String = "",
    val model: String = "",
    val protocol: LlmProtocol = LlmProtocol.OPENAI,
    val ttftMs: Long? = null,
    val formatOk: Boolean? = null,
    val testedAt: Long? = null,
    /** Agent: model mendukung function calling (Uji model langkah 5); null = belum diuji, dicoba. */
    val toolsOk: Boolean? = null,
    /** Agent: model kedua yang lebih murah untuk putaran alat (kosong = model utama). */
    val toolModel: String = "",
) {
    val configured: Boolean get() = endpoint.isNotBlank() && model.isNotBlank()
}

/** AppPrefs (PRD §22.6, dipotong §24.7: tema + aksen + tab awal). */
data class AppPrefs(
    val theme: String = "system",
    val accent: Accent = Accent.pink,
    val startTab: String = "pantau",
    val chatSuggestions: Boolean = true,
    val quietStart: Int = 23,
    val quietEnd: Int = 6,
    val briefEnabled: Boolean = true,
    /** Agent inti §1: bawaan MATI, cold start selalu ke layar Login (opsi tetap ada). */
    val autoLogin: Boolean = false,
    /** Bagian 1: kunci app dengan biometrik/PIN perangkat. */
    val appLock: Boolean = false,
    /** Bagian 1: pengguna menekan "Keluar dari router"; masuk otomatis ditahan sampai login lagi. */
    val loggedOut: Boolean = false,
    /** Bagian 3: "save" (simpan + ringkas) | "session" (hapus saat app ditutup) | "off" (jangan simpan). */
    val chatMode: String = "save",
    /** Bagian 4: izinkan AI melihat nama client yang SEDANG dibahas (bawaan mati). */
    val aiClientNames: Boolean = false,
    /** Bagian 6: hitung mundur jaring pengaman (detik, 30–300). */
    val safeCountdownSec: Int = 60,
    /** Bagian 5: chip saran yang disembunyikan (tekan lama), kunci intent. */
    val hiddenChips: Set<String> = emptySet(),
    /** ADR-020 "Privasi ketat": nama pelanggan diganti alias sebelum ke LLM (bawaan mati). */
    val strictPrivacy: Boolean = false,
    /** T4: Mode Demo, panel proses agent selalu terbuka. */
    val demoMode: Boolean = false,
    /** T6: bahasa jawaban AI: "" (ikuti pesan) | "id" | "en". */
    val aiLang: String = "",
)

/** Pilihan terakhir di ConfirmSheet, jadi pilihan awal berikutnya (PRD §24.2.6). */
@Serializable
data class LastActionChoice(val downMbps: Int = 30, val upMbps: Int = 10, val durationMin: Int = 60)

class Prefs(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private object K {
        val activeRouter = stringPreferencesKey("activeRouterId")
        val model = stringPreferencesKey("modelProfile")
        val theme = stringPreferencesKey("theme")
        val accent = stringPreferencesKey("accent")
        val startTab = stringPreferencesKey("startTab")
        val suggestions = booleanPreferencesKey("chatSuggestions")
        val lastAction = stringPreferencesKey("lastAction")
        val onboarded = booleanPreferencesKey("onboarded")
        val lastBriefDismiss = longPreferencesKey("lastBriefDismiss")
        val briefEnabled = booleanPreferencesKey("briefEnabled")
        val pinSuggested = stringPreferencesKey("pinSuggested")
        val autoLogin = booleanPreferencesKey("autoLogin")
        val appLock = booleanPreferencesKey("appLock")
        val loggedOut = booleanPreferencesKey("loggedOut")
        val chatMode = stringPreferencesKey("chatMode")
        val aiClientNames = booleanPreferencesKey("aiClientNames")
        val safeCountdown = androidx.datastore.preferences.core.intPreferencesKey("safeCountdownSec")
        val hiddenChips = androidx.datastore.preferences.core.stringSetPreferencesKey("hiddenChips")
        val strictPrivacy = booleanPreferencesKey("strictPrivacy")
        val demoMode = booleanPreferencesKey("demoMode")
        val aiLang = stringPreferencesKey("aiLang")
        /** Kunci baru supaya nilai lama (bawaan true) tidak terbawa: login otomatis bawaan mati. */
        val autoLogin2 = booleanPreferencesKey("autoLogin2")
    }

    private val data: Flow<Preferences> get() = context.dataStore.data

    val activeRouterId: Flow<String?> = data.map { it[K.activeRouter] }
    suspend fun setActiveRouter(id: String?) = context.dataStore.edit { if (id == null) it.remove(K.activeRouter) else it[K.activeRouter] = id }

    val model: Flow<ModelProfile> = data.map { p -> p[K.model]?.let { runCatching { json.decodeFromString<ModelProfile>(it) }.getOrNull() } ?: ModelProfile() }
    suspend fun modelNow(): ModelProfile = model.first()
    suspend fun setModel(m: ModelProfile) = context.dataStore.edit { it[K.model] = json.encodeToString(ModelProfile.serializer(), m) }

    val appPrefs: Flow<AppPrefs> = data.map { p ->
        AppPrefs(
            theme = p[K.theme] ?: "system",
            accent = p[K.accent]?.let { a -> Accent.entries.firstOrNull { it.name == a } } ?: Accent.pink,
            startTab = p[K.startTab] ?: "pantau",
            chatSuggestions = p[K.suggestions] ?: true,
            briefEnabled = p[K.briefEnabled] ?: true,
            autoLogin = p[K.autoLogin2] ?: false,
            appLock = p[K.appLock] ?: false,
            loggedOut = p[K.loggedOut] ?: false,
            chatMode = p[K.chatMode] ?: "save",
            aiClientNames = p[K.aiClientNames] ?: false,
            safeCountdownSec = (p[K.safeCountdown] ?: 60).coerceIn(30, 300),
            hiddenChips = p[K.hiddenChips] ?: emptySet(),
            strictPrivacy = p[K.strictPrivacy] ?: false,
            demoMode = p[K.demoMode] ?: false,
            aiLang = p[K.aiLang] ?: "",
        )
    }
    suspend fun setAutoLogin(v: Boolean) = context.dataStore.edit { it[K.autoLogin2] = v }
    suspend fun setStrictPrivacy(v: Boolean) = context.dataStore.edit { it[K.strictPrivacy] = v }
    suspend fun setDemoMode(v: Boolean) = context.dataStore.edit { it[K.demoMode] = v }
    suspend fun setAiLang(v: String) = context.dataStore.edit { it[K.aiLang] = v }
    suspend fun setAppLock(v: Boolean) = context.dataStore.edit { it[K.appLock] = v }
    suspend fun setLoggedOut(v: Boolean) = context.dataStore.edit { it[K.loggedOut] = v }
    suspend fun setChatMode(v: String) = context.dataStore.edit { it[K.chatMode] = v }
    suspend fun setAiClientNames(v: Boolean) = context.dataStore.edit { it[K.aiClientNames] = v }
    suspend fun setSafeCountdown(v: Int) = context.dataStore.edit { it[K.safeCountdown] = v.coerceIn(30, 300) }
    suspend fun now(): AppPrefs = appPrefs.first()
    suspend fun hideChip(key: String) = context.dataStore.edit { it[K.hiddenChips] = (it[K.hiddenChips] ?: emptySet()) + key }
    suspend fun unhideChip(key: String) = context.dataStore.edit { it[K.hiddenChips] = (it[K.hiddenChips] ?: emptySet()) - key }
    suspend fun clearHiddenChips() = context.dataStore.edit { it.remove(K.hiddenChips) }
    suspend fun setTheme(v: String) = context.dataStore.edit { it[K.theme] = v }
    suspend fun setAccent(v: Accent) = context.dataStore.edit { it[K.accent] = v.name }
    suspend fun setStartTab(v: String) = context.dataStore.edit { it[K.startTab] = v }
    suspend fun setBriefEnabled(v: Boolean) = context.dataStore.edit { it[K.briefEnabled] = v }

    suspend fun lastAction(): LastActionChoice =
        data.first()[K.lastAction]?.let { runCatching { json.decodeFromString<LastActionChoice>(it) }.getOrNull() } ?: LastActionChoice()
    suspend fun setLastAction(v: LastActionChoice) = context.dataStore.edit { it[K.lastAction] = json.encodeToString(LastActionChoice.serializer(), v) }

    val onboarded: Flow<Boolean> = data.map { it[K.onboarded] ?: false }
    suspend fun setOnboarded() = context.dataStore.edit { it[K.onboarded] = true }

    suspend fun briefDismissedAt(): Long = data.first()[K.lastBriefDismiss] ?: 0L
    suspend fun dismissBrief(at: Long) = context.dataStore.edit { it[K.lastBriefDismiss] = at }

    /** Pertanyaan yang sudah pernah ditawari "Sematkan ke Pantau?" (sekali saja per pertanyaan). */
    suspend fun pinSuggested(): Set<String> = data.first()[K.pinSuggested]?.split('\u0001')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
    suspend fun addPinSuggested(q: String) = context.dataStore.edit { p ->
        val cur = p[K.pinSuggested]?.split('\u0001')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        p[K.pinSuggested] = (cur + q).joinToString("\u0001")
    }
}
