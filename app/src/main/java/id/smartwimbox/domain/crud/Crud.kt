package id.smartwimbox.domain.crud

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import java.security.SecureRandom
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Bagian 6: CRUD PPPoE secret, simple queue, hotspot user (+ batch) dengan PRATINJAU → TERAPKAN (AMAN) → OK.
 * File ini MURNI (tanpa Android/jaringan) supaya bisa diuji: model data, pengurai perintah chat, penanda sandi,
 * pembangun perintah RouterOS + sanitasi, rencana pembatalan, dead-man scheduler, kode voucher, jadwal yatim.
 * Model AI tidak pernah menulis perintah: semua teks perintah di sini dibangun APP dari nilai formulir.
 */

enum class CrudEntity(private val labelSrc: Any, val cliPath: String) {
    Pppoe("PPPoE", "/ppp secret"),
    Queue(R.string.s_queue_d325f, "/queue simple"),
    Hotspot(R.string.s_hotspot_49e03, "/ip hotspot user"),
;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

enum class CrudOp(private val labelSrc: Any) {
    Create(R.string.s_buat_8df3d), Update(R.string.s_ubah_0d4e8), Delete(R.string.s_hapus_9d053), Enable(R.string.s_aktifkan_b2fe9), Disable(R.string.s_nonaktifkan_42191), Batch(R.string.s_buat_banyak_6a1b6),
;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

/**
 * Nilai formulir. Semua opsional: pengurai chat hanya mengisi yang disebut pengguna. [password] hanya di memori
 * (tidak ke Room/log/LLM). [target] untuk queue, [maxLimit] "up/down" gaya RouterOS ("10M/10M").
 */
data class CrudForm(
    val entity: CrudEntity,
    val op: CrudOp,
    val name: String = "",
    /** Nama lama untuk Update/Delete/Enable/Disable (entri yang dipilih). */
    val target: String = "",
    val password: String = "",
    val profile: String = "",
    val service: String = "pppoe",
    val queueTarget: String = "",
    val maxLimit: String = "",
    val comment: String = "",
    val server: String = "",
    /** Batch hotspot. */
    val count: Int = 10,
    val prefix: String = "",
    val userLen: Int = 6,
    val passLen: Int = 6,
    val charset: Charset = Charset.Alnum,
    val userIsPassword: Boolean = false,
    val limitUptime: String = "",
    val limitQuota: String = "",
)

enum class Charset(private val labelSrc: Any, val chars: String) {
    Digits(R.string.s_angka_35596, "23456789"),
    Lower(R.string.s_huruf_kecil_f41a7, "abcdefghijkmnpqrstuvwxyz"),
    Alnum(R.string.s_huruf_angka_1c668, "abcdefghijkmnpqrstuvwxyz23456789"),
;
    val label: String get() = id.smartwimbox.i18n.L10n.text(labelSrc)
}

/** Satu baris "sebelum → sesudah" di pratinjau. */
data class Diff(val field: String, val before: String?, val after: String?) {
    val changed get() = before != after
}

/** Penanda {{PWn}} untuk sandi di kalimat bebas: nilai asli tinggal di HP, model hanya melihat penanda. */
class PasswordVault {
    private val values = LinkedHashMap<String, String>()
    private val re = Regex("""(?i)\b(sandi|password|passwd|pass|pw|kata\s+sandi)(\s*[:=]\s*|\s+)("[^"]+"|\S+)""")

    /** Ganti nilai sandi di [text] dengan {{PWn}}; nilai disimpan. */
    fun mask(text: String): String = re.replace(text) { m ->
        val raw = m.groupValues[3].trim('"')
        if (raw.matches(Regex("""\{\{PW\d+}}"""))) return@replace m.value
        val key = values.entries.firstOrNull { it.value == raw }?.key ?: "{{PW${values.size + 1}}}".also { values[it] = raw }
        m.groupValues[1] + m.groupValues[2] + key
    }

    /** Pasang nilai asli kembali (nilai dari model atau formulir). Penanda tak dikenal dibiarkan. */
    fun restore(text: String): String = Regex("""\{\{PW\d+}}""").replace(text) { values[it.value] ?: it.value }
    fun restoreForm(f: CrudForm): CrudForm = f.copy(password = restore(f.password))
    fun isEmpty() = values.isEmpty()
    fun clear() = values.clear()
}

/** Pengurai perintah CRUD lokal (tanpa LLM). Sandi tidak pernah keluar dari HP lewat jalur ini. */
object CrudParser {
    private val createVerbs = setOf("buat", "buatkan", "bikin", "bikinin", "tambah", "tambahkan", "add")
    private val deleteVerbs = setOf("hapus", "delete", "remove", "buang")
    private val updateVerbs = setOf("ubah", "ganti", "set", "edit", "naikkan", "turunkan")
    private val disableVerbs = setOf("nonaktifkan", "matikan", "disable", "isolir")
    private val enableVerbs = setOf("aktifkan", "nyalakan", "enable", "hidupkan")
    private val genVerbs = setOf("generate", "generat", "buatkan", "buat", "bikin")

    private fun tokens(text: String) = text.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }

    private fun entityOf(lower: List<String>): CrudEntity? = when {
        lower.any { it in setOf("pppoe", "ppp") } -> CrudEntity.Pppoe
        lower.any { it in setOf("queue", "antrian") } -> CrudEntity.Queue
        lower.any { it in setOf("hotspot", "voucher") } -> CrudEntity.Hotspot
        else -> null
    }

    /** Nilai setelah kata kunci ("nama Jooni", "profile hemat", "sandi 222"). */
    private fun after(t: List<String>, keys: Set<String>): String? {
        val i = t.indexOfFirst { it.lowercase().trimEnd(':', '=') in keys }
        if (i < 0) return null
        return t.getOrNull(i + 1)?.trim('"', ',', '.')?.takeIf { it.isNotBlank() }
    }

    private val rateRe = Regex("""(?i)^(\d+(?:\.\d+)?[kmg]?)(?:/(\d+(?:\.\d+)?[kmg]?))?$""")

    fun parse(text: String): CrudForm? {
        val t = tokens(text)
        if (t.size < 2 || t.size > 20) return null
        val lower = t.map { it.lowercase().trim(',', '.', '?') }
        val ent = entityOf(lower) ?: return null
        val verb = lower.first()
        // Nama entri: setelah "nama"/"user"/"untuk", atau kata setelah kata entitas ("hapus queue X").
        val entIdx = lower.indexOfFirst { it in setOf("pppoe", "ppp", "queue", "hotspot", "voucher", "antrian") }
        val named = after(t, setOf("nama", "name", "user", "username", "untuk"))
        val afterEnt = t.getOrNull(entIdx + 1)?.takeIf { lower.getOrNull(entIdx + 1) !in setOf("simple", "baru", "user", "nama", "untuk") }
            ?: t.getOrNull(entIdx + 2)?.takeIf { lower.getOrNull(entIdx + 1) in setOf("simple", "user") && lower.getOrNull(entIdx + 2) !in setOf("nama", "untuk") }
        val profile = after(t, setOf("profile", "profil", "paket"))
        val password = after(t, setOf("sandi", "password", "pass", "pw", "passwd"))
        val limitTok = after(t, setOf("limit", "max-limit", "maxlimit", "kecepatan", "speed"))
        val limit = limitTok?.let { l -> rateRe.matchEntire(l)?.let { m -> m.groupValues[1].uppercase() + "/" + (m.groupValues[2].ifBlank { m.groupValues[1] }).uppercase() } }
        val target = after(t, setOf("target", "ip", "alamat"))
        val ke = after(t, setOf("ke", "jadi", "menjadi"))
        return when {
            ent == CrudEntity.Hotspot && verb in genVerbs && lower.any { it.toIntOrNull() != null } -> {
                val n = lower.firstNotNullOfOrNull { it.toIntOrNull() } ?: 10
                CrudForm(CrudEntity.Hotspot, CrudOp.Batch, count = n, profile = profile.orEmpty(), prefix = after(t, setOf("prefix", "awalan")).orEmpty(),
                    server = after(t, setOf("server")).orEmpty(), limitUptime = uptimeOf(lower).orEmpty())
            }
            verb in createVerbs -> CrudForm(ent, CrudOp.Create, name = named ?: afterEnt?.takeIf { it.lowercase() !in setOf("nama", "sandi", "profile", "profil") }.orEmpty(),
                password = password.orEmpty(), profile = profile.orEmpty(), maxLimit = limit.orEmpty(), queueTarget = target.orEmpty())
                // Tanpa satu pun nilai (mis. "buat laporan queue") → bukan perintah buat; biar model/jalur lain.
                .takeIf { it.name.isNotBlank() || it.password.isNotBlank() || it.profile.isNotBlank() || it.maxLimit.isNotBlank() || lower.getOrNull(1) in setOf("pppoe", "ppp", "queue", "hotspot") }
            verb in deleteVerbs -> (named ?: afterEnt)?.let { CrudForm(ent, CrudOp.Delete, target = it) }
            verb in disableVerbs -> (named ?: afterEnt)?.let { CrudForm(ent, CrudOp.Disable, target = it) }
            verb in enableVerbs -> (named ?: afterEnt)?.let { CrudForm(ent, CrudOp.Enable, target = it) }
            verb in updateVerbs -> {
                // "ganti profil budi-melati ke vip", "ubah limit queue X 20M/20M", "ubah sandi pppoe X jadi Y"
                val who = named ?: afterEnt ?: t.getOrNull(lower.indexOfFirst { it in setOf("profil", "profile", "limit", "sandi", "password") } + 1)
                    ?.takeIf { lower.indexOf(it.lowercase()) >= 0 && it.lowercase() !in setOf("pppoe", "ppp", "queue", "hotspot") }
                val newLimit = limit ?: lower.firstOrNull { rateRe.matches(it) && it.any(Char::isLetter) }?.let { l -> rateRe.matchEntire(l)!!.let { m -> m.groupValues[1].uppercase() + "/" + m.groupValues[2].ifBlank { m.groupValues[1] }.uppercase() } }
                val isPw = lower.any { it in setOf("sandi", "password") }
                val isProfile = lower.any { it in setOf("profil", "profile", "paket") }
                who?.let {
                    CrudForm(ent, CrudOp.Update, target = it, name = it,
                        profile = if (isProfile) (ke ?: "") else "",
                        password = if (isPw) (ke ?: "") else "",
                        maxLimit = newLimit.orEmpty())
                }
            }
            else -> null
        }
    }

    private fun uptimeOf(t: List<String>): String? {
        for ((i, w) in t.withIndex()) {
            val n = w.toIntOrNull() ?: continue
            when (t.getOrNull(i + 1)) {
                "jam", "j", "h" -> return "${n}h"
                "hari", "d" -> return "${n}d"
                "menit", "m" -> return "${n}m"
            }
        }
        if ("sejam" in t) return "1h"
        return null
    }
}

/** Pembangun perintah RouterOS (dibangun APP) + sanitasi. */
object RouterScripts {
    /** Karakter kontrol tidak pernah diterima (anti-injeksi baris baru). */
    fun safe(v: String): Boolean = v.none { it.code < 0x20 || it.code == 0x7f }

    /** Nama entri: tanpa karakter kontrol, 1–64 karakter, bukan spasi saja. */
    fun validName(v: String): Boolean = v.isNotBlank() && v.length <= 64 && safe(v) && v.trim() == v

    /** String RouterOS dalam tanda kutip: \ " $ ? di-escape. */
    fun q(v: String): String {
        require(safe(v)) { "karakter kontrol" }
        val sb = StringBuilder("\"")
        for (c in v) {
            when (c) { '\\', '"', '$', '?' -> sb.append('\\') }
            sb.append(c)
        }
        return sb.append('"').toString()
    }

    fun find(path: String, key: String, value: String) = "$path ${"[find $key=${q(value)}]"}"

    /** Perintah setara untuk pratinjau (BUKAN yang dijalankan untuk sandi: tulis lewat Wimb0x, sandi disamarkan). */
    fun preview(f: CrudForm, actionId: String, showPassword: Boolean = false): String {
        val pw = if (showPassword) f.password else "••••"
        val c = "comment=" + q(listOf("sw:$actionId", f.comment).filter { it.isNotBlank() }.joinToString(" "))
        val p = f.entity.cliPath
        return when (f.op) {
            CrudOp.Create -> when (f.entity) {
                CrudEntity.Pppoe -> "$p add name=${q(f.name)} password=$pw service=${f.service} profile=${q(f.profile.ifBlank { "default" })} $c"
                CrudEntity.Queue -> "$p add name=${q(f.name)} target=${q(f.queueTarget)} max-limit=${f.maxLimit} $c"
                CrudEntity.Hotspot -> "$p add name=${q(f.name)} password=$pw profile=${q(f.profile.ifBlank { "default" })}" + (if (f.server.isNotBlank()) " server=${q(f.server)}" else "") + " $c"
            }
            CrudOp.Update -> buildString {
                append("$p set [find name=${q(f.target)}]")
                if (f.name.isNotBlank() && f.name != f.target) append(" name=${q(f.name)}")
                if (f.profile.isNotBlank()) append(" profile=${q(f.profile)}")
                if (f.password.isNotBlank()) append(" password=$pw")
                if (f.maxLimit.isNotBlank()) append(" max-limit=${f.maxLimit}")
                if (f.queueTarget.isNotBlank()) append(" target=${q(f.queueTarget)}")
            }
            CrudOp.Delete -> "$p disable [find name=${q(f.target)}]\n# hapus permanen saat OK:\n$p remove [find name=${q(f.target)}]"
            CrudOp.Enable -> "$p enable [find name=${q(f.target)}]"
            CrudOp.Disable -> "$p disable [find name=${q(f.target)}]"
            CrudOp.Batch -> "# ${f.count} user dibuat lokal (SecureRandom), per 25\n$p add name=<kode> password=$pw profile=${q(f.profile.ifBlank { "default" })}" +
                (if (f.server.isNotBlank()) " server=${q(f.server)}" else "") + (if (f.limitUptime.isNotBlank()) " limit-uptime=${f.limitUptime}" else "") + " $c"
        }
    }
}

/** Snapshot nilai lama yang dibutuhkan pembatalan (tanpa sandi). */
data class Snapshot(val name: String, val profile: String? = null, val disabled: Boolean? = null, val maxLimit: String? = null, val target: String? = null, val comment: String? = null)

/** Rencana pembatalan per aksi (Bagian 6.6c). [commands] kosong + [safetyNet] false = tidak bisa dibatalkan. */
data class Rollback(val commands: List<String>, val safetyNet: Boolean, val note: String)

object RollbackPlanner {
    fun plan(f: CrudForm, actionId: String, before: Snapshot?): Rollback {
        val p = f.entity.cliPath
        val byComment = "$p remove [find comment~${RouterScripts.q("sw:$actionId")}]"
        return when (f.op) {
            CrudOp.Create, CrudOp.Batch -> Rollback(listOf(byComment), true, tr(R.string.s_entri_berkomentar_sw_dihapus_55622, actionId))
            CrudOp.Delete -> Rollback(listOf("$p enable [find name=${RouterScripts.q(f.target)}]"), true, tr(R.string.s_entri_hanya_dinonaktifkan_sampai_ok_345bf))
            CrudOp.Enable -> Rollback(listOf("$p disable [find name=${RouterScripts.q(f.target)}]"), true, tr(R.string.s_status_dikembalikan_nonaktif_8b053))
            CrudOp.Disable -> Rollback(listOf("$p enable [find name=${RouterScripts.q(f.target)}]"), true, tr(R.string.s_status_dikembalikan_aktif_ad284))
            CrudOp.Update -> {
                if (f.password.isNotBlank()) return Rollback(emptyList(), false, tr(R.string.s_sandi_lama_tidak_pernah_dibaca_dbe29))
                val b = before ?: return Rollback(emptyList(), false, tr(R.string.s_nilai_lama_tidak_terbaca_a0550))
                val sets = buildList {
                    if (f.name.isNotBlank() && f.name != f.target) add("name=${RouterScripts.q(b.name)}")
                    if (f.profile.isNotBlank() && b.profile != null) add("profile=${RouterScripts.q(b.profile)}")
                    if (f.maxLimit.isNotBlank() && b.maxLimit != null) add("max-limit=${b.maxLimit}")
                    if (f.queueTarget.isNotBlank() && b.target != null) add("target=${RouterScripts.q(b.target)}")
                }
                val current = f.name.takeIf { it.isNotBlank() } ?: f.target
                if (sets.isEmpty()) Rollback(emptyList(), false, tr(R.string.s_tidak_ada_nilai_yang_bisa_fabf5))
                else Rollback(listOf("$p set [find name=${RouterScripts.q(current)}] ${sets.joinToString(" ")}"), true, tr(R.string.s_nilai_lama_dikembalikan_87aac))
            }
        }
    }
}

/** Jam router dari `/system clock print` (v6 "dec/13/2026", v7 "2026-12-13"). */
data class RouterClock(val at: LocalDateTime, val v6Date: Boolean)

/** Dead-man switch (Bagian 6.6b): jadwal sekali jalan di router yang menjalankan pembatalan lalu menghapus dirinya. */
object DeadMan {
    const val PREFIX = "sw-rb-"
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val timeRe = Regex("""(?m)^\s*time:\s*(\d{1,2}:\d{2}:\d{2})""")
    private val dateRe = Regex("""(?m)^\s*date:\s*(\S+)""")

    fun parseClock(out: String): RouterClock? {
        val time = timeRe.find(out)?.groupValues?.get(1)?.let { runCatching { LocalTime.parse(it.padStart(8, '0')) }.getOrNull() } ?: return null
        val d = dateRe.find(out)?.groupValues?.get(1) ?: return null
        val v6 = Regex("""^([a-z]{3})/(\d{2})/(\d{4})$""").matchEntire(d.lowercase())
        val date = if (v6 != null) {
            val m = months.indexOf(v6.groupValues[1]).takeIf { it >= 0 } ?: return null
            runCatching { LocalDate.of(v6.groupValues[3].toInt(), m + 1, v6.groupValues[2].toInt()) }.getOrNull() ?: return null
        } else runCatching { LocalDate.parse(d) }.getOrNull() ?: return null
        return RouterClock(LocalDateTime.of(date, time), v6 != null)
    }

    fun formatDate(d: LocalDate, v6: Boolean): String =
        if (v6) "${months[d.monthValue - 1]}/${"%02d".format(d.dayOfMonth)}/${d.year}" else d.toString()

    fun name(actionId: String) = PREFIX + actionId

    /** Perintah pemasangan jadwal. [rollback] berisi perintah tanpa sandi. */
    fun install(actionId: String, clock: RouterClock, seconds: Int, rollback: List<String>): String {
        require(rollback.isNotEmpty())
        val at = clock.at.plusSeconds(seconds.toLong())
        val n = name(actionId)
        val body = (rollback + "/system scheduler remove [find name=${RouterScripts.q(n)}]").joinToString("; ")
        return "/system scheduler add name=${RouterScripts.q(n)} start-date=${formatDate(at.toLocalDate(), clock.v6Date)} " +
            "start-time=${at.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT))} interval=0 " +
            "policy=read,write,policy,test comment=${RouterScripts.q("SmartWimbox: pembatalan otomatis")} on-event=${RouterScripts.q(body)}"
    }

    fun count(actionId: String) = "/system scheduler print count-only where name=${RouterScripts.q(name(actionId))}"
    fun remove(actionId: String) = "/system scheduler remove [find name=${RouterScripts.q(name(actionId))}]"
    const val LIST = ":foreach i in=[/system scheduler find where name~\"^sw-rb-\"] do={:put [/system scheduler get \$i name]}"

    fun parseCount(out: String): Int? = Regex("""(?m)^\s*(\d+)\s*$""").findAll(out).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    fun parseNames(out: String): List<String> = Regex("""(?m)^\s*(sw-rb-[A-Za-z0-9-]+)\s*$""").findAll(out).map { it.groupValues[1] }.toList()

    /** Hasil pemeriksaan saat login (Bagian 6.6d). */
    data class Check(val pending: List<String>, val orphan: List<String>, val unknown: List<String>)

    /**
     * [onRouter] = nama jadwal sw-rb-* di router; [armed] = id aksi lokal yang masih menunggu OK (deadline belum
     * lewat); [resolved] = id aksi lokal yang sudah OK/dibatalkan (jadwalnya seharusnya sudah hilang → yatim).
     */
    fun check(onRouter: List<String>, armed: Set<String>, resolved: Set<String>): Check {
        val ids = onRouter.map { it.removePrefix(PREFIX) }
        return Check(
            pending = ids.filter { it in armed },
            orphan = ids.filter { it in resolved },
            unknown = ids.filter { it !in armed && it !in resolved },
        )
    }
}

/** Kode voucher hotspot (Bagian 6.7): SecureRandom, tanpa 0/O/1/l/I, cek bentrok. */
object Vouchers {
    data class Code(val user: String, val password: String)

    fun generate(f: CrudForm, existing: Set<String>, rnd: java.util.Random = SecureRandom()): List<Code> {
        require(f.count in 1..500) { "jumlah 1–500" }
        val taken = existing.mapTo(HashSet()) { it.lowercase() }
        val out = ArrayList<Code>(f.count)
        fun gen(len: Int) = buildString { repeat(len) { append(f.charset.chars[rnd.nextInt(f.charset.chars.length)]) } }
        var guard = 0
        while (out.size < f.count) {
            check(guard++ < f.count * 50) { "ruang kode terlalu kecil; tambah panjang" }
            val user = f.prefix + gen(f.userLen)
            if (!taken.add(user.lowercase())) continue
            out += Code(user, if (f.userIsPassword) user else gen(f.passLen))
        }
        return out
    }

    /** UTF-8 dengan BOM, RFC 4180 (CsvWriter yang sama dengan laporan). */
    fun csv(codes: List<Code>, profile: String, batchId: String): String = id.smartwimbox.domain.report.CsvWriter.write(
        id.smartwimbox.domain.report.ReportTable("voucher", listOf("user", "password", "profile", "batch"), codes.map { listOf(it.user, it.password, profile, batchId) }),
    )
}

/** Validasi formulir (Bagian 6.3). [names] = nama yang sudah ada (cache), [profiles] = pilihan nyata. */
object CrudValidator {
    private val rate = Regex("""^\d+(\.\d+)?[KMG]?/\d+(\.\d+)?[KMG]?$""", RegexOption.IGNORE_CASE)
    private val cidr = Regex("""^(\d{1,3}\.){3}\d{1,3}(/\d{1,2})?$""")
    private val uptime = Regex("""^(\d+[smhdw])+$""")

    fun errors(f: CrudForm, names: Set<String>, profiles: List<String>?, servers: List<String>? = null): Map<String, String> {
        val e = LinkedHashMap<String, String>()
        val lowerNames = names.mapTo(HashSet()) { it.lowercase() }
        when (f.op) {
            CrudOp.Create -> {
                if (f.name.isBlank()) e["name"] = tr(R.string.s_wajib_diisi_37677)
                else if (!RouterScripts.validName(f.name)) e["name"] = tr(R.string.s_nama_tidak_valid_tanpa_spasi_48c79)
                else if (f.name.lowercase() in lowerNames) e["name"] = tr(R.string.s_nama_sudah_ada_di_router_db14c)
                if (f.entity != CrudEntity.Queue && f.password.isBlank()) e["password"] = tr(R.string.s_wajib_diisi_37677)
                if (f.password.isNotEmpty() && !RouterScripts.safe(f.password)) e["password"] = tr(R.string.s_sandi_berisi_karakter_tidak_sah_fef5e)
                if (f.entity == CrudEntity.Queue) {
                    if (!cidr.matches(f.queueTarget)) e["queueTarget"] = tr(R.string.s_isi_ip_target_mis_10_f238b)
                    if (!rate.matches(f.maxLimit)) e["maxLimit"] = tr(R.string.s_format_kecepatan_up_down_mis_93244)
                }
            }
            CrudOp.Update -> {
                if (f.target.isBlank() || f.target.lowercase() !in lowerNames) e["target"] = tr(R.string.s_entri_tidak_ada_di_router_93e2c, f.target)
                if (f.name.isNotBlank() && f.name != f.target && f.name.lowercase() in lowerNames) e["name"] = tr(R.string.s_nama_sudah_ada_7d7c8)
                if (f.name.isNotBlank() && !RouterScripts.validName(f.name)) e["name"] = tr(R.string.s_nama_tidak_valid_3a61c)
                if (f.maxLimit.isNotBlank() && !rate.matches(f.maxLimit)) e["maxLimit"] = tr(R.string.s_format_kecepatan_up_down_mis_93244)
                if (f.queueTarget.isNotBlank() && !cidr.matches(f.queueTarget)) e["queueTarget"] = tr(R.string.s_ip_target_tidak_valid_57e65)
                if (f.password.isNotEmpty() && !RouterScripts.safe(f.password)) e["password"] = tr(R.string.s_sandi_berisi_karakter_tidak_sah_fef5e)
                if (f.profile.isBlank() && f.password.isBlank() && f.maxLimit.isBlank() && f.queueTarget.isBlank() && (f.name.isBlank() || f.name == f.target)) e["form"] = tr(R.string.s_tidak_ada_yang_diubah_dc259)
            }
            CrudOp.Delete, CrudOp.Enable, CrudOp.Disable ->
                if (f.target.isBlank() || f.target.lowercase() !in lowerNames) e["target"] = tr(R.string.s_entri_tidak_ada_di_router_93e2c, f.target)
            CrudOp.Batch -> {
                if (f.count !in 1..500) e["count"] = tr(R.string.s_jumlah_1_500_222e7)
                if (f.userLen !in 4..16 || f.passLen !in 4..16) e["len"] = tr(R.string.s_panjang_4_16_f54d0)
                if (f.prefix.isNotEmpty() && !RouterScripts.validName(f.prefix)) e["prefix"] = tr(R.string.s_prefix_tidak_valid_4d44a)
                if (f.limitUptime.isNotBlank() && !uptime.matches(f.limitUptime)) e["limitUptime"] = tr(R.string.s_format_mis_1h_30m_1d_6bcf5)
            }
        }
        if (f.profile.isNotBlank() && profiles != null && f.profile !in profiles) e["profile"] = tr(R.string.s_profil_tidak_ada_pilih_dari_72374, f.profile)
        if (f.server.isNotBlank() && servers != null && f.server !in servers) e["server"] = tr(R.string.s_server_tidak_ada_7c606, f.server)
        return e
    }

    /** "10M/5M" → (up, down) bps. RouterOS max-limit = upload/download. */
    fun parseRate(s: String): Pair<Long, Long>? {
        val parts = s.uppercase().split('/')
        if (parts.size != 2) return null
        fun one(v: String): Long? {
            val m = Regex("""^(\d+(?:\.\d+)?)([KMG]?)$""").matchEntire(v) ?: return null
            val mul = when (m.groupValues[2]) { "K" -> 1_000L; "M" -> 1_000_000L; "G" -> 1_000_000_000L; else -> 1L }
            return (m.groupValues[1].toDouble() * mul).toLong()
        }
        return one(parts[0])?.let { u -> one(parts[1])?.let { d -> u to d } }
    }

    fun formatRate(up: Long?, down: Long?): String? {
        if (up == null || down == null) return null
        fun f(v: Long) = when { v >= 1_000_000_000 && v % 1_000_000_000 == 0L -> "${v / 1_000_000_000}G"; v >= 1_000_000 && v % 1_000_000 == 0L -> "${v / 1_000_000}M"; v >= 1_000 && v % 1_000 == 0L -> "${v / 1_000}K"; else -> "$v" }
        return f(up) + "/" + f(down)
    }

    fun uptimeSec(s: String): Long? {
        if (s.isBlank()) return null
        var total = 0L
        Regex("""(\d+)([smhdw])""").findAll(s).forEach { m ->
            val n = m.groupValues[1].toLong()
            total += n * when (m.groupValues[2]) { "s" -> 1; "m" -> 60; "h" -> 3600; "d" -> 86400; else -> 604800 }
        }
        return total.takeIf { it > 0 }
    }
}
