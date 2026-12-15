package id.smartwimbox.domain.login

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.RouterError

/** Label lingkungan router (Bagian 1/6). "baca" = mode baca saja; "produksi" = pengaman ekstra saat tulis. */
enum class RouterLabel(val key: String, private val textSrc: Any) {
    ReadOnly("baca", R.string.s_baca_saja_3f95f), Test("uji", "Uji"), Production("produksi", R.string.s_produksi_45227);
    val text: String get() = id.smartwimbox.i18n.L10n.text(textSrc)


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
        if (t.isEmpty()) return tr(R.string.s_host_wajib_diisi_57db7)
        if (t.all { it.isDigit() || it == '.' }) {
            val m = ipv4.matchEntire(t) ?: return tr(R.string.s_ipv4_tidak_lengkap_contoh_192_4b693)
            return if (m.groupValues.drop(1).all { (it.toIntOrNull() ?: 999) in 0..255 }) null else tr(R.string.s_setiap_bagian_ipv4_harus_0_41a7f)
        }
        return if (hostname.matches(t)) null else tr(R.string.s_host_tidak_valid_24236)
    }

    fun validate(f: FormInput): FormErrors = FormErrors(
        host = hostError(f.host),
        port = if (f.port.toIntOrNull() in 1..65535) null else tr(R.string.s_port_1_65535_6c1e7),
        user = when {
            f.user.isBlank() -> tr(R.string.s_username_wajib_diisi_c1e25)
            f.user.any { it.isWhitespace() } -> tr(R.string.s_username_tanpa_spasi_75bde)
            else -> null
        },
        password = if (f.isNew && f.password.isEmpty()) tr(R.string.s_password_wajib_untuk_router_baru_d5b71) else null,
        name = if (f.name.length > 40) tr(R.string.s_nama_maks_40_karakter_a8a01) else null,
    )

    /** Tahap login yang ditampilkan (Bagian 1: TCP, login, baca info). */
    enum class Step(private val labelSrc: Any) { Tcp(R.string.s_menyambung_tcp_7f05b), Login(R.string.s_login_4e5a2), Info(R.string.s_baca_info_router_b3079) ;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

    /** Pesan galat login yang bisa ditindaklanjuti, menurut tahap dan jenis galat. */
    fun errorText(e: RouterError, port: Int): String = when {
        e.kind == RouterError.Kind.NoCredentials -> tr(R.string.s_sandi_belum_ada_masukkan_sandi_a956f)
        e.kind == RouterError.Kind.Auth -> tr(R.string.s_sandi_ditolak_periksa_username_sandi_d8132)
        e.phase == RouterError.Phase.Tcp || e.kind == RouterError.Kind.Unreachable ->
            tr(R.string.s_port_tidak_terjangkau_cek_jaringan_57a97, port)
        e.phase == RouterError.Phase.Login -> tr(R.string.s_login_tidak_selesai_router_lama_5d2f8)
        else -> e.userText
    }

    /** Catatan setelah login berhasil: router lama memakai MD5 (login lebih lambat). */
    fun modeNote(mode: String?): String? = if (mode?.contains("MD5", true) == true || mode?.startsWith("legacy", true) == true) "Versi lama: MD5" else null
}
