package id.smartwimbox

import id.smartwimbox.domain.script.CapabilitySet
import id.smartwimbox.domain.script.Risk
import id.smartwimbox.domain.script.RouterFacts
import id.smartwimbox.domain.script.ScriptAnalyzer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bagian 10: parser, klasifikasi, DITOLAK, anti-terkunci, sanitasi, rencana pembatalan dari snapshot. */
class ScriptAnalyzerTest {
    private val facts = RouterFacts(interfaces = setOf("ether1", "sfp1", "bridge1"), pppProfiles = setOf("default", "10M"), queues = setOf("budi"),
        appIp = "192.168.88.20", appPort = 8291, mgmtInterface = "bridge1", username = "sw-app", known = true)

    @Test fun parserHandlesContinuationCommentsBlocksAndContext() {
        val s = """
            # anti brute force winbox
            /ip firewall filter
            add chain=input protocol=tcp dst-port=8291 connection-state=new \
                src-address-list=wb_stage1 action=add-src-to-address-list address-list=wb_black address-list-timeout=1d comment="sw:<SCRIPT_ID> tahap 2"
            add chain=input action=drop src-address-list=wb_black   # blokir
            /ip firewall address-list { add list=wb_test address=10.0.0.1; add list=wb_test address=10.0.0.2 }
            /queue simple set [find name="budi"] max-limit=10M/10M
        """.trimIndent()
        val cmds = ScriptAnalyzer.parse(s.replace("<SCRIPT_ID>", "x1")).getOrThrow()
        assertEquals(5, cmds.size)
        assertEquals("/ip firewall filter", cmds[0].path); assertEquals("add", cmds[0].verb)
        assertEquals("wb_black", cmds[0].args["address-list"]); assertEquals("sw:x1 tahap 2", cmds[0].args["comment"])
        assertEquals(3, cmds[0].line, "baris awal dari baris lanjutan")
        assertEquals("drop", cmds[1].args["action"])
        assertEquals(listOf("/ip firewall address-list", "/ip firewall address-list"), cmds.subList(2, 4).map { it.path })
        assertEquals("[find name=\"budi\"]", cmds[4].target)
        assertTrue(ScriptAnalyzer.parse("/ip address add address=\"1.2.3.4/24").isFailure, "kutip tidak ditutup")
        assertTrue(ScriptAnalyzer.parse("/ip firewall filter {\nadd chain=input").isFailure, "blok tidak ditutup")
        assertTrue(ScriptAnalyzer.parse("add chain=input").isFailure, "tanpa menu")
    }

    @Test fun riskClassification() {
        val a = ScriptAnalyzer.analyze("""
            /ip firewall address-list add list=blok address=1.2.3.4
            /queue simple set [find name="budi"] max-limit=20M/20M
            /ip firewall nat add chain=srcnat action=masquerade out-interface=ether1
            /ip firewall filter remove [find comment="lama"]
            /ip firewall filter print
        """.trimIndent(), "s1", facts)
        assertEquals(listOf(Risk.Sedang, Risk.Sedang, Risk.Tinggi, Risk.Tinggi, Risk.Rendah), a.lines.map { it.risk })
        assertEquals(Risk.Tinggi, a.risk)
        assertTrue(a.canRun)
        assertEquals(Risk.Rendah, ScriptAnalyzer.analyze("/ip dns static add name=a.lan address=10.0.0.1", "s", facts).risk)
    }

    @Test fun deniedCommands() {
        listOf(
            "/system reset-configuration", "/system reboot", "/system shutdown", "/system backup load name=x",
            "/file remove [find name=x]", "/user remove [find name=bob]", "/user set [find name=sw-app] group=read",
            "/ip service disable winbox", "/ip service set www-ssl port=1", "/certificate remove [find name=c]",
            ":execute {/system reboot}", "/import file=x.rsc", "/tool fetch url=http://x", "/system script run x",
            "/ppp secret add name=a password=rahasia", "/system scheduler remove [find name=sw-rb-abc]",
        ).forEach { s ->
            val a = ScriptAnalyzer.analyze(s, "s", facts)
            assertEquals(Risk.Ditolak, a.risk, s)
            assertFalse(a.canRun, s)
        }
        val pw = ScriptAnalyzer.analyze("/ppp secret add name=a password={{PW1}} profile=10M", "s", facts)
        assertTrue(pw.canRun, "penanda sandi boleh: ${pw.errors} ${pw.lines.map { it.risk }}")
    }

    @Test fun antiLockout() {
        val drop = ScriptAnalyzer.analyze("/ip firewall filter add chain=input action=drop", "s", facts)
        assertEquals(Risk.Tinggi, drop.risk)
        assertTrue(drop.lines[0].warnings.any { "memutus akses" in it })
        // Aturan yang jelas tidak mengenai HP/port app: tanpa peringatan.
        assertNull(ScriptAnalyzer.lockout(ScriptAnalyzer.parse("/ip firewall filter add chain=input action=drop src-address=10.9.9.0/24").getOrThrow()[0], facts))
        assertNull(ScriptAnalyzer.lockout(ScriptAnalyzer.parse("/ip firewall filter add chain=input action=drop protocol=tcp dst-port=22,23").getOrThrow()[0], facts))
        assertNull(ScriptAnalyzer.lockout(ScriptAnalyzer.parse("/ip firewall filter add chain=input action=drop protocol=udp").getOrThrow()[0], facts))
        assertNotNull(ScriptAnalyzer.lockout(ScriptAnalyzer.parse("/ip firewall filter add chain=input action=drop protocol=tcp dst-port=8000-9000 src-address=192.168.88.0/24").getOrThrow()[0], facts))
        assertNotNull(ScriptAnalyzer.lockout(ScriptAnalyzer.parse("/ip address remove [find interface=bridge1]").getOrThrow()[0], facts))
        val mgmt = ScriptAnalyzer.analyze("/interface disable [find name=bridge1]", "s", facts)
        assertEquals(Risk.Tinggi, mgmt.risk)
        assertTrue(ScriptAnalyzer.ipInCidr("192.168.88.20", "192.168.88.0/24")); assertFalse(ScriptAnalyzer.ipInCidr("192.168.89.1", "192.168.88.0/24"))
        assertTrue(ScriptAnalyzer.portMatches("80,8291", 8291)); assertFalse(ScriptAnalyzer.portMatches("!8291", 8291))
    }

    @Test fun sanitizationAndValidation() {
        val inj = ScriptAnalyzer.analyze("/ip firewall address-list add list=x address=\"1.1.1.1\" comment=\"[/system reboot]\"", "s", facts)
        assertFalse(inj.canRun); assertTrue(inj.errors.any { "[ ]" in it })
        assertFalse(ScriptAnalyzer.analyze("/queue simple set [find] max-limit=1M/1M", "s", facts).canRun, "[find] tanpa syarat")
        assertFalse(ScriptAnalyzer.analyze("/queue simple set max-limit=1M/1M", "s", facts).canRun, "tanpa target")
        val vlan = ScriptAnalyzer.analyze("/interface vlan add name=vlan300 vlan-id=300 interface=sfp9", "s", facts)
        assertFalse(vlan.canRun); assertTrue(vlan.errors.single().contains("sfp9"))
        assertTrue(ScriptAnalyzer.analyze("/interface vlan add name=vlan300 vlan-id=300 interface=sfp1", "s", facts).canRun)
        assertFalse(ScriptAnalyzer.analyze("/queue simple add name=budi target=10.0.0.2/32", "s", facts).canRun, "duplikat")
        assertFalse(ScriptAnalyzer.analyze("/ip firewall address-list add list=x address=\$ip", "s", facts).canRun, "variabel")
    }

    @Test fun preparedAddsCommentAndQuotes() {
        val a = ScriptAnalyzer.analyze("/ip firewall address-list add list=\"blok situs\" address=1.2.3.4\n/ip dns static add name=x address=1.1.1.1 comment=\"sw:<SCRIPT_ID> dns\"", "id9", facts)
        assertEquals("/ip firewall address-list add list=\"blok situs\" address=\"1.2.3.4\" comment=\"sw:id9\"", a.prepared[0])
        assertEquals("/ip dns static add name=\"x\" address=\"1.1.1.1\" comment=\"sw:id9 dns\"", a.prepared[1])
        assertTrue(a.lines[0].text.startsWith("Menambah address-list"))
    }

    @Test fun rollbackFromSnapshots() {
        val cmds = ScriptAnalyzer.parse("""
            /ip firewall address-list add list=x address=1.1.1.1
            /queue simple set [find name="budi"] max-limit=20M/20M comment=baru
            /ip firewall filter remove [find comment="lama"]
            /queue simple set [find name="sari"] name=sari2
        """.trimIndent()).getOrThrow()
        val snaps = mapOf(
            2 to ScriptAnalyzer.Snap(2, mapOf("max-limit" to "10M/10M", "comment" to ""), single = true),
            3 to ScriptAnalyzer.Snap(3, mapOf("disabled" to "false"), single = true),
            4 to ScriptAnalyzer.Snap(4, mapOf("name" to "sari"), single = true),
        )
        val plan = ScriptAnalyzer.rollback(cmds, "r1", snaps)
        assertEquals(listOf(
            "/queue simple set [find name=\"sari2\"] name=\"sari\"",
            "/ip firewall filter set [find comment=\"lama\"] disabled=\"false\"",
            "/queue simple set [find name=\"budi\"] max-limit=\"10M/10M\"; /queue simple unset [find name=\"budi\"] value-name=comment",
            "/ip firewall address-list remove [find comment~\"sw:r1\"]",
        ), plan.commands)
        assertFalse(plan.needsBackup)
        val noSnap = ScriptAnalyzer.rollback(cmds, "r1", emptyMap())
        assertTrue(noSnap.needsBackup); assertEquals(3, noSnap.notes.size)
        assertEquals("/ip firewall filter disable [find comment=\"lama\"]", ScriptAnalyzer.softRemove(cmds[2]))
    }

    @Test fun outputErrorsAndCapabilities() {
        assertNotNull(ScriptAnalyzer.outputError("failure: already have such entry"))
        assertNotNull(ScriptAnalyzer.outputError("syntax error (line 1 column 5)"))
        assertNotNull(ScriptAnalyzer.outputError("input does not match any value of interface"))
        assertNull(ScriptAnalyzer.outputError(""))
        assertNull(ScriptAnalyzer.outputError("[admin@R] > "))
        val c = CapabilitySet.parse("local,telnet,ssh,read,write,policy,test,winbox,!sensitive,!dude", "full")
        assertTrue(c.canWrite); assertFalse("sensitive" in c.policies); assertNull(c.blockReason())
        assertNotNull(CapabilitySet.parse("local,read,winbox").blockReason())
    }
}
