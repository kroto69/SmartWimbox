package id.smartwimbox

import id.smartwimbox.domain.SecretFilter
import id.smartwimbox.domain.chat.ContextBuilder
import id.smartwimbox.domain.chat.ContextBuilder.Focus
import id.smartwimbox.domain.chat.ContextBuilder.Inputs
import id.smartwimbox.domain.chat.ContextBuilder.Vocab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Bagian 4: konteks cukup untuk model, tanpa rahasia, dan tidak membengkak. */
class ContextBuilderTest {
    private val routerPw = "R0uterPass!"
    private val filter = SecretFilter { listOf(routerPw, "sk-ant-KEY123456") }
    private val base = Inputs("Sab 13 Des 20.00", "RB-Kantor", "RB5009", "7.25.2", "Uji", false, "ether1")

    @Test fun containsRouterStateAndRealNames() {
        val ctx = ContextBuilder.build(
            base.copy(
                state = listOf("CPU 12 %", "Client online 340"),
                vocab = Vocab(interfaces = listOf("ether1", "sfp-plus1"), vlans = listOf("vlan100-hotspot"), pppProfiles = listOf("10M", "20M"), hotspotProfiles = listOf("voucher-1h"), queueParents = listOf("TOTAL")),
            ),
            filter,
        )
        listOf("RB-Kantor", "RB5009", "7.25.2", "label Uji", "CPU 12 %", "vlan100-hotspot", "Profil PPP: 10M, 20M", "voucher-1h", "Queue induk: TOTAL").forEach {
            assertTrue(ctx.contains(it), "konteks harus memuat '$it'\n$ctx")
        }
    }

    @Test fun neverLeaksSecretsOrClientNameWithoutOptIn() {
        val ctx = ContextBuilder.build(
            base.copy(state = listOf("note password=$routerPw"), focus = Focus("Pantau", "client", "budi-melati")),
            filter,
        )
        assertFalse(ctx.contains(routerPw))
        assertFalse(ctx.contains("budi-melati"), "nama client tidak ikut tanpa izin")
        assertTrue(ctx.contains("nama tidak dibagikan"))
        val allowed = ContextBuilder.build(base.copy(focus = Focus("Pantau", "client", "budi-melati"), allowClientName = true), filter)
        assertTrue(allowed.contains("\"budi-melati\""), "dengan izin hanya client yang dibuka")
    }

    @Test fun boundedSize() {
        val many = (1..400).map { "ether-very-long-interface-name-$it" }
        val ctx = ContextBuilder.build(base.copy(vocab = Vocab(interfaces = many, pppProfiles = many, hotspotProfiles = many, queueParents = many)), filter)
        assertTrue(ctx.length <= ContextBuilder.MAX_CHARS, "panjang ${ctx.length}")
        assertTrue(ctx.contains("+376 lagi"), "daftar dibatasi 24 dan sisanya disebut")
    }

    @Test fun readOnlyIsStated() {
        assertTrue(ContextBuilder.build(base.copy(readOnly = true), filter).contains("HANYA BACA"))
    }

    @Test fun stateFromCachedCells() {
        val json = """{"cells":[{"key":"cpu","label":"CPU","value":"12","unit":"%"},{"key":"mem","label":"Memori","value":"","unit":""}],"source":"x"}"""
        assertEquals(listOf("CPU 12 %"), ContextBuilder.stateFromCells(json))
        assertEquals("Latensi rata-rata 23 ms", ContextBuilder.latencyFrom("""{"avgMs":23.4}"""))
        assertEquals(null, ContextBuilder.latencyFrom("""{"avgMs":-1}"""))
    }

    @Test fun explainDataStripsIpsLogsAndAliasesNames() {
        val res = mapOf(
            "top_clients" to """{"rows":[{"name":"budi-melati","address":"10.0.0.5","down":"12 Mbps","note":"caller 10.9.9.9 AA:BB:CC:DD:EE:FF"}],"source":"18.20"}""",
            "log_insight" to """{"summary":"3 login gagal","lines":["raw log password=abc"]}""",
        )
        val out = ContextBuilder.explainData(res, allowNames = false, filter = filter)
        assertFalse(out.contains("budi-melati")); assertTrue(out.contains("client-1"))
        assertFalse(out.contains("10.0.0.5")); assertFalse(out.contains("10.9.9.9")); assertFalse(out.contains("AA:BB"))
        assertFalse(out.contains("raw log")); assertTrue(out.contains("3 login gagal"))
        assertTrue(ContextBuilder.explainData(res, allowNames = true, filter = filter).contains("budi-melati"))
    }
}
