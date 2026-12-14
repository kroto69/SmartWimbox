package id.smartwimbox.data.router

import tik.foundation.winbox.M2Field
import tik.foundation.winbox.M2Message
import tik.foundation.winbox.M2Ns
import tik.foundation.winbox.PppSecretFields
import tik.foundation.winbox.VersionedKeys
import tik.foundation.winbox.itemId
import tik.foundation.winbox.m2Key
import tik.foundation.winbox.str
import tik.foundation.winbox.uint

/**
 * Satu akun /ppp secret TANPA kata sandi (Prompt D: "jangan membaca atau menyimpan field password").
 * Parser Wimb0x `parsePppSecretRow` selalu mengisi `password`, jadi app memakai parser sendiri yang hanya
 * mengambil field yang dipakai. Field 0x2 (password) tidak pernah dibaca dari baris M2.
 */
data class SecretLite(
    val rowId: M2Field,
    val name: String,
    val service: Int?,
    val profileRef: Long?,
    val profile: String,
    val callerId: String?,
    val comment: String?,
    val disabled: Boolean,
) {
    override fun toString() = "SecretLite($name, profile=$profile, disabled=$disabled)"
}

object SecretLiteParser {
    /** Kunci yang boleh dibaca. Password (0x2) sengaja tidak ada. */
    val READ_KEYS = setOf(
        m2Key(PppSecretFields.NAME, M2Ns.USER), m2Key(PppSecretFields.SERVICE, M2Ns.USER), m2Key(PppSecretFields.PROFILE, M2Ns.USER),
        m2Key(PppSecretFields.CALLER_ID, M2Ns.USER), m2Key(PppSecretFields.DISABLED, M2Ns.USER), PppSecretFields.COMMENT, PppSecretFields.ROW_ID,
    )

    /**
     * Baris → SecretLite. Field selain [READ_KEYS] dibuang dulu, jadi password tidak pernah sampai ke objek app.
     * @param profileNames id baris profile (angka) → nama profile
     */
    fun parse(row: M2Message, profileNames: Map<Long, String>): SecretLite? {
        val r = M2Message(row.fields.filter { it.key in READ_KEYS })
        val name = r.str(VersionedKeys.PPP_NAME) ?: return null
        val rowId = r.itemId() ?: return null
        val profileRef = r.uint(m2Key(PppSecretFields.PROFILE, M2Ns.USER))
        // v6: nama ada di 0xFE0009 (sama dengan kunci comment) → comment yang sama dengan nama bukan komentar.
        val comment = r.str(PppSecretFields.COMMENT)?.takeIf { it.isNotBlank() && it != name }
        return SecretLite(
            rowId = rowId,
            name = name,
            service = r.uint(m2Key(PppSecretFields.SERVICE, M2Ns.USER))?.toInt(),
            profileRef = profileRef,
            profile = profileRef?.let { profileNames[it] } ?: "",
            callerId = r.str(m2Key(PppSecretFields.CALLER_ID, M2Ns.USER)),
            comment = comment,
            disabled = r.bool(m2Key(PppSecretFields.DISABLED, M2Ns.USER)) ?: false,
        )
    }

    /** id baris profile sebagai angka (u8 atau u32), untuk mencocokkan `profileRef`. */
    fun rowNumber(f: M2Field): Long? = when (val v = f.value) {
        is tik.foundation.winbox.M2Value.U8 -> v.v.toLong()
        is tik.foundation.winbox.M2Value.U32 -> v.v
        else -> null
    }
}
