package id.smartwimbox

import id.smartwimbox.domain.crud.Charset
import id.smartwimbox.domain.crud.CrudEntity
import id.smartwimbox.domain.crud.CrudForm
import id.smartwimbox.domain.crud.CrudOp
import id.smartwimbox.domain.crud.CrudParser
import id.smartwimbox.domain.crud.CrudValidator
import id.smartwimbox.domain.crud.DeadMan
import id.smartwimbox.domain.crud.PasswordVault
import id.smartwimbox.domain.crud.RollbackPlanner
import id.smartwimbox.domain.crud.RouterScripts
import id.smartwimbox.domain.crud.Snapshot
import id.smartwimbox.domain.crud.Vouchers
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Bagian 6: jalur cepat CRUD, penanda sandi, perintah + sanitasi, pembatalan, jam router, jadwal yatim, voucher. */
class CrudTest {
    @Test fun parsesCommonChatCommandsLocally() {
        val a = assertNotNull(CrudParser.parse("buatkan pppoe nama Jooni sandi 222 profile hemat"))
        assertEquals(CrudForm(CrudEntity.Pppoe, CrudOp.Create, name = "Jooni", password = "222", profile = "hemat"), a)
        val q = assertNotNull(CrudParser.parse("buat queue simple untuk budi limit 10M/5M"))
        assertEquals(CrudEntity.Queue, q.entity); assertEquals("budi", q.name); assertEquals("10M/5M", q.maxLimit)
        val h = assertNotNull(CrudParser.parse("generate hotspot 200 profile P prefix Q"))
        assertEquals(CrudOp.Batch, h.op); assertEquals(200, h.count); assertEquals("P", h.profile); assertEquals("Q", h.prefix)
        val u = assertNotNull(CrudParser.parse("ganti profil pppoe budi-melati ke vip"))
        assertEquals(CrudOp.Update, u.op); assertEquals("budi-melati", u.target); assertEquals("vip", u.profile)
        val d = assertNotNull(CrudParser.parse("hapus queue X"))
        assertEquals(CrudForm(CrudEntity.Queue, CrudOp.Delete, target = "X"), d)
        assertEquals(CrudOp.Disable, CrudParser.parse("nonaktifkan pppoe sari")?.op)
        assertEquals("1h", CrudParser.parse("generate 20 voucher hotspot 1 jam")?.limitUptime)
        assertNull(CrudParser.parse("siapa paling boros"))
        assertNull(CrudParser.parse("buat dashboard malam"))
    }

    @Test fun passwordsBecomePlaceholdersAndComeBack() {
        val v = PasswordVault()
        val masked = v.mask("tolong buat akun rumah pak budi, password: rahasia99 dan sandi \"a b c\"")
        assertFalse(masked.contains("rahasia99")); assertFalse(masked.contains("a b c"))
        assertTrue(masked.contains("{{PW1}}")); assertTrue(masked.contains("{{PW2}}"))
        assertEquals("rahasia99", v.restore("{{PW1}}"))
        assertEquals("a b c", v.restore("{{PW2}}"))
        assertEquals("{{PW9}}", v.restore("{{PW9}}"))
        assertEquals(masked, v.mask(masked), "sudah disamarkan tidak diubah lagi")
    }

    @Test fun commandsAreQuotedAndInjectionSafe() {
        assertEquals("\"a\\\"b\\\$c\\\\d\\?\"", RouterScripts.q("a\"b\$c\\d?"))
        assertFailsWith<IllegalArgumentException> { RouterScripts.q("x\n/system reset-configuration") }
        assertFalse(RouterScripts.validName("budi\r"))
        val f = CrudForm(CrudEntity.Pppoe, CrudOp.Create, name = "x\"]; /system reboot; [\"", password = "p", profile = "hemat")
        val cmd = RouterScripts.preview(f, "a1")
        assertTrue(cmd.contains("name=\"x\\\"]; /system reboot; [\\\"\""), cmd)
        assertFalse(cmd.contains("password=p "), "sandi disamarkan di pratinjau")
        assertTrue(RouterScripts.preview(f, "a1", showPassword = true).contains("password=p "))
    }

    @Test fun rollbackPerAction() {
        val id = "a1"
        assertEquals(listOf("/ppp secret remove [find comment~\"sw:a1\"]"), RollbackPlanner.plan(CrudForm(CrudEntity.Pppoe, CrudOp.Create, name = "n"), id, null).commands)
        val upd = RollbackPlanner.plan(CrudForm(CrudEntity.Queue, CrudOp.Update, target = "q1", maxLimit = "20M/20M"), id, Snapshot("q1", maxLimit = "10M/10M"))
        assertEquals(listOf("/queue simple set [find name=\"q1\"] max-limit=10M/10M"), upd.commands)
        val pw = RollbackPlanner.plan(CrudForm(CrudEntity.Pppoe, CrudOp.Update, target = "s", password = "new"), id, Snapshot("s"))
        assertFalse(pw.safetyNet); assertTrue(pw.commands.isEmpty())
        assertEquals(listOf("/ppp secret enable [find name=\"s\"]"), RollbackPlanner.plan(CrudForm(CrudEntity.Pppoe, CrudOp.Delete, target = "s"), id, null).commands)
        assertEquals(listOf("/ip hotspot user disable [find name=\"h\"]"), RollbackPlanner.plan(CrudForm(CrudEntity.Hotspot, CrudOp.Enable, target = "h"), id, null).commands)
        assertEquals(listOf("/ip hotspot user remove [find comment~\"sw:b9\"]"), RollbackPlanner.plan(CrudForm(CrudEntity.Hotspot, CrudOp.Batch), "b9", null).commands)
    }

    @Test fun routerClockV6AndV7AndScheduleAcrossMidnight() {
        val v7 = assertNotNull(DeadMan.parseClock("          time: 23:59:30\n          date: 2026-12-31\n  time-zone-name: Asia/Jakarta"))
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 59, 30), v7.at); assertFalse(v7.v6Date)
        val v6 = assertNotNull(DeadMan.parseClock("time: 08:05:01\ndate: dec/13/2026\n"))
        assertTrue(v6.v6Date); assertEquals(LocalDateTime.of(2026, 12, 13, 8, 5, 1), v6.at)
        val cmd = DeadMan.install("a1", v7, 60, listOf("/ppp secret remove [find comment~\"sw:a1\"]"))
        assertTrue(cmd.contains("start-date=2027-01-01 start-time=00:00:30"), cmd)
        assertTrue(cmd.contains("name=\"sw-rb-a1\""))
        // Perintah dalam on-event di-escape dua tingkat dan diakhiri penghapusan diri.
        assertTrue(cmd.contains("on-event=\"/ppp secret remove [find comment~\\\"sw:a1\\\"]; /system scheduler remove [find name=\\\"sw-rb-a1\\\"]\""), cmd)
        assertTrue(DeadMan.install("a1", v6, 90, listOf("x")).contains("start-date=dec/13/2026 start-time=08:06:31"))
        assertNull(DeadMan.parseClock("garbage"))
        assertFailsWith<IllegalArgumentException> { DeadMan.install("a1", v7, 60, emptyList()) }
    }

    @Test fun orphanSchedules() {
        val names = DeadMan.parseNames("sw-rb-a1\r\nsw-rb-b2\nsw-rb-c3\n[admin@R] > ")
        assertEquals(listOf("sw-rb-a1", "sw-rb-b2", "sw-rb-c3"), names)
        val c = DeadMan.check(names, armed = setOf("a1"), resolved = setOf("b2"))
        assertEquals(listOf("a1"), c.pending); assertEquals(listOf("b2"), c.orphan); assertEquals(listOf("c3"), c.unknown)
        assertEquals(1, DeadMan.parseCount("1\r\n"))
        assertEquals(0, DeadMan.parseCount("0"))
    }

    @Test fun voucherCodes() {
        val f = CrudForm(CrudEntity.Hotspot, CrudOp.Batch, count = 300, prefix = "v-", userLen = 6, passLen = 5, charset = Charset.Alnum)
        val codes = Vouchers.generate(f, existing = setOf("v-aaaaaa"), rnd = java.util.Random(1))
        assertEquals(300, codes.size)
        assertEquals(300, codes.map { it.user }.toSet().size, "tanpa bentrok")
        assertTrue(codes.all { it.user.startsWith("v-") && it.user.length == 8 && it.password.length == 5 })
        assertTrue(codes.none { c -> (c.user.drop(2) + c.password).any { it in "0O1lI" } }, "tanpa 0/O/1/l/I")
        val same = Vouchers.generate(f.copy(count = 3, userIsPassword = true), emptySet())
        assertTrue(same.all { it.user == it.password })
        assertFailsWith<IllegalArgumentException> { Vouchers.generate(f.copy(count = 501), emptySet()) }
        assertTrue(Vouchers.csv(codes.take(2), "1h", "b1").startsWith("\uFEFFuser,password,profile,batch\r\n"))
    }

    @Test fun validation() {
        val names = setOf("budi", "sari")
        val profiles = listOf("default", "10M", "hemat")
        assertTrue(CrudValidator.errors(CrudForm(CrudEntity.Pppoe, CrudOp.Create, name = "jooni", password = "x", profile = "hemat"), names, profiles).isEmpty())
        assertEquals(setOf("name", "profile"), CrudValidator.errors(CrudForm(CrudEntity.Pppoe, CrudOp.Create, name = "Budi", password = "x", profile = "vip"), names, profiles).keys)
        assertEquals(setOf("queueTarget", "maxLimit"), CrudValidator.errors(CrudForm(CrudEntity.Queue, CrudOp.Create, name = "q", maxLimit = "10"), names, null).keys)
        assertEquals(setOf("target"), CrudValidator.errors(CrudForm(CrudEntity.Pppoe, CrudOp.Delete, target = "andi"), names, null).keys)
        assertEquals(setOf("count"), CrudValidator.errors(CrudForm(CrudEntity.Hotspot, CrudOp.Batch, count = 0), names, null).keys)
        assertEquals(10_000_000L to 5_000_000L, CrudValidator.parseRate("10M/5M"))
        assertEquals("10M/5M", CrudValidator.formatRate(10_000_000, 5_000_000))
        assertEquals(5400L, CrudValidator.uptimeSec("1h30m"))
    }
}

class CrudChatRouteTest {
    @Test fun crudCommandsOpenFormWithoutLlm() {
        val a = id.smartwimbox.domain.chat.FastActions.parse("buatkan pppoe nama Jooni sandi 222 profile hemat")
        kotlin.test.assertTrue(a is id.smartwimbox.domain.chat.FastAction.Crud)
        kotlin.test.assertNull(id.smartwimbox.domain.chat.IntentRouter.route("buatkan pppoe nama Jooni sandi 222 profile hemat"))
        kotlin.test.assertTrue(id.smartwimbox.domain.chat.FastActions.parse("hapus queue X") is id.smartwimbox.domain.chat.FastAction.Crud)
        kotlin.test.assertNull(id.smartwimbox.domain.crud.CrudParser.parse("buat laporan pelanggan"))
        kotlin.test.assertNull(id.smartwimbox.domain.chat.FastActions.parse("buatkan dashboard malam: client terboros dan ping 1.1.1.1"))
    }
}
