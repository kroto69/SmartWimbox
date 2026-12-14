package id.smartwimbox.domain.login

import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.RouterError

/** Label lingkungan router (Bagian 1/6). "baca" = mode baca saja; "produksi" = pengaman ekstra saat tulis. */
enum class RouterLabel(val key: String, val text: String) {
    ReadOnly("baca", "Baca saja"), Test("uji", "Uji"), Production("produksi", "Produksi");

    companion object {
        fun of(r: RouterEntity): RouterLabel = if (r.readOnly) ReadOnly else entries.firstOrNull { it.key == r.label } ?: Test
    }
}

/**
 * Logika layar Login (Bagian 1), murni supaya bisa diuji tanpa Android:
 * urutan daftar, router untuk masuk otomatis, validasi form, dan teks galat login yang bisa ditindaklanjuti.
 */
object LoginLogic {
    /** Urut: terakhir dipakai (paling baru dulu), lalu favorit, lalu nama. Router yang belum pernah dipakai di bawah. */
    fun sort(routers: List<RouterEntity>, lastId: String? = null): List<RouterEntity> =
        routers.sortedWith(
            // Agent inti §1: router terakhir (activeRouterId) selalu paling atas.
            compareByDescending<RouterEntity> { it.id == lastId }
                .thenByDescending { it.lastConnectedAt ?: Long.MIN_VALUE }
                .thenByDescending { it.favorite }
                .thenBy { it.sortOrder }
                .thenBy { it.name.lowercase() },
        )

    /**
     * Router untuk masuk otomatis: hanya bila pengaturan menyala, pengguna tidak sedang keluar, dan router
     * terakhir masih ada. Null = tampilkan layar Login.
     */
    fun autoLoginTarget(autoLogin: Boolean, loggedOut: Boolean, lastId: String?, routers: List<RouterEntity>): RouterEntity? {
        if (!autoLogin || loggedOut || lastId == null) return null
        return routers.firstOrNull { it.id == lastId }
    }

    data class FormInput(val host: String, val port: String, val user: String, val password: String, val name: String, val isNew: Boolean)
    data class FormErrors(val host: String? = null, val port: String? = null, val user: String? = null, val password: String? = null, val name: String? = null) {
        val ok get() = host == null && port == null && user == null && password == null && name == null
    }

    private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val hostname = Regex("""^[A-Za-z0-9]([A-Za-z0-9-]{0,62})(\.[A-Za-z0-9]([A-Za-z0-9-]{0,62}))*$""")

    fun hostError(h: String): String? {
        val t = h.trim()
        if (t.isEmpty()) return "Host wajib diisi."
        if (t.all { it.isDigit() || it == '.' }) {
            val m = ipv4.matchEntire(t) ?: return "IPv4 tidak lengkap. Contoh: 192.168.88.1"
            return if (m.groupValues.drop(1).all { (it.toIntOrNull() ?: 999) in 0..255 }) null else "Setiap bagian IPv4 harus 0–255."
        }
        return if (hostname.matches(t)) null else "Host tidak valid."
    }

    fun validate(f: FormInput): FormErrors = FormErrors(
        host = hostError(f.host),
        port = if (f.port.toIntOrNull() in 1..65535) null else "Port 1–65535",
        user = when {
            f.user.isBlank() -> "Username wajib diisi."
            f.user.any { it.isWhitespace() } -> "Username tanpa spasi."
            else -> null
        },
        password = if (f.isNew && f.password.isEmpty()) "Password wajib untuk router baru." else null,
        name = if (f.name.length > 40) "Nama maks 40 karakter." else null,
    )

    /** Tahap login yang ditampilkan (Bagian 1: TCP, login, baca info). */
    enum class Step(val label: String) { Tcp("Menyambung TCP"), Login("Login"), Info("Baca info router") }

    /** Pesan galat login yang bisa ditindaklanjuti, menurut tahap dan jenis galat. */
    fun errorText(e: RouterError, port: Int): String = when {
        e.kind == RouterError.Kind.NoCredentials -> "Sandi belum ada. Masukkan sandi router."
        e.kind == RouterError.Kind.Auth -> "Sandi ditolak. Periksa username/sandi dan grup user (butuh akses winbox)."
        e.phase == RouterError.Phase.Tcp || e.kind == RouterError.Kind.Unreachable ->
            "Port $port tidak terjangkau. Cek jaringan/VPN ke router, /ip service winbox, dan firewall."
        e.phase == RouterError.Phase.Login -> "Login tidak selesai. Router lama (v6) memakai MD5 dan butuh beberapa detik; coba lagi."
        else -> e.userText
    }

    /** Catatan setelah login berhasil: router lama memakai MD5 (login lebih lambat). */
    fun modeNote(mode: String?): String? = if (mode?.contains("MD5", true) == true || mode?.startsWith("legacy", true) == true) "Versi lama: MD5" else null
}
