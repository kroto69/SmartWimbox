package id.smartwimbox

import id.smartwimbox.data.db.RouterEntity
import id.smartwimbox.data.router.RouterError
import id.smartwimbox.domain.datahub.DataHub
import id.smartwimbox.domain.login.LoginLogic
import id.smartwimbox.domain.login.RouterLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Bagian 1: validasi form, urutan daftar, pemilihan router terakhir, teks galat. */
class LoginLogicTest {
    private fun r(id: String, last: Long? = null, fav: Boolean = false, name: String = id) =
        RouterEntity(id, name, "10.0.0.1", 8291, "admin", lastConnectedAt = last, favorite = fav)

    @Test fun sortLastUsedThenFavoriteThenName() {
        val list = listOf(r("a", name = "zeta"), r("b", fav = true, name = "beta"), r("c", last = 100), r("d", last = 500), r("e", name = "alfa"))
        assertEquals(listOf("d", "c", "b", "e", "a"), LoginLogic.sort(list).map { it.id })
    }

    @Test fun autoLoginPicksLastRouterOnlyWhenAllowed() {
        val list = listOf(r("a"), r("b"))
        assertEquals("b", LoginLogic.autoLoginTarget(true, false, "b", list)?.id)
        assertNull(LoginLogic.autoLoginTarget(false, false, "b", list), "pengaturan mati")
        assertNull(LoginLogic.autoLoginTarget(true, true, "b", list), "baru saja keluar")
        assertNull(LoginLogic.autoLoginTarget(true, false, "x", list), "router terakhir sudah dihapus")
        assertNull(LoginLogic.autoLoginTarget(true, false, null, list))
    }

    @Test fun formValidation() {
        val ok = LoginLogic.FormInput("192.168.88.1", "8291", "admin", "pw", "", isNew = true)
        assertTrue(LoginLogic.validate(ok).ok)
        assertNotNull(LoginLogic.validate(ok.copy(host = "192.168.88")).host)
        assertNotNull(LoginLogic.validate(ok.copy(host = "300.1.1.1")).host)
        assertNotNull(LoginLogic.validate(ok.copy(host = "")).host)
        assertNull(LoginLogic.validate(ok.copy(host = "router.lab.local")).host)
        assertNotNull(LoginLogic.validate(ok.copy(port = "70000")).port)
        assertNotNull(LoginLogic.validate(ok.copy(port = "")).port)
        assertNotNull(LoginLogic.validate(ok.copy(user = "a b")).user)
        assertNotNull(LoginLogic.validate(ok.copy(password = "")).password, "router baru wajib sandi")
        assertNull(LoginLogic.validate(ok.copy(password = "", isNew = false)).password, "ubah router: sandi boleh kosong")
    }

    @Test fun actionableErrors() {
        assertTrue(LoginLogic.errorText(RouterError(RouterError.Kind.Timeout, "t", RouterError.Phase.Tcp), 8291).startsWith("Port 8291 tidak terjangkau"))
        assertTrue(LoginLogic.errorText(RouterError(RouterError.Kind.Auth, "x"), 8291).startsWith("Sandi ditolak"))
        assertTrue(LoginLogic.errorText(RouterError(RouterError.Kind.Timeout, "t", RouterError.Phase.Login), 8291).contains("MD5"))
        assertEquals("Versi lama: MD5", LoginLogic.modeNote("legacy-MD5"))
        assertNull(LoginLogic.modeNote("EC-SRP5"))
    }

    @Test fun labelMapping() {
        assertEquals(RouterLabel.ReadOnly, RouterLabel.of(r("a").copy(readOnly = true, label = "produksi")))
        assertEquals(RouterLabel.Production, RouterLabel.of(r("a").copy(label = "produksi")))
        assertEquals(RouterLabel.Test, RouterLabel.of(r("a")))
    }
}

/** Bagian 2: satu poller per sumber, berhenti saat tak ada pelanggan / di latar, lewati tick, backoff. */
class DataHubTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @AfterTest fun tearDown() { scope.cancel() }

    @Test fun threeCardsOneSourceOneCallPerTick() = runBlocking {
        val hub = DataHub(scope, stopTimeoutMs = 100)
        var loads = 0
        val f1 = hub.source("r1", "iface", intervalMs = 50) { loads++; loads }
        val f2 = hub.source<Int>("r1", "iface", intervalMs = 50) { error("tidak boleh dipakai: sumber sudah ada") }
        assertSame(f1, f2)
        val jobs = List(3) { launch { f1.collect { } } }
        delay(330)
        jobs.forEach { it.cancelAndJoin() }
        assertTrue(loads in 4..9, "3 pelanggan, interval 50 ms, 330 ms → ±7 panggilan (bukan ±21); nyata $loads")
        assertEquals(loads, hub.calls("r1", "iface"))
    }

    @Test fun stopsAfterLastSubscriberLeaves() = runBlocking {
        val hub = DataHub(scope, stopTimeoutMs = 100)
        val f = hub.source("r1", "system", intervalMs = 30) { 1 }
        val j = launch { f.collect { } }
        delay(150); j.cancelAndJoin()
        delay(200) // > stopTimeout
        val after = hub.calls("r1", "system")
        delay(300)
        assertEquals(after, hub.calls("r1", "system"), "poller harus berhenti setelah pelanggan terakhir pergi")
    }

    @Test fun backgroundMeansZeroCalls() = runBlocking {
        val hub = DataHub(scope, stopTimeoutMs = 5_000)
        val f = hub.source("r1", "system", intervalMs = 30) { 1 }
        val j = launch { f.collect { } }
        delay(120)
        hub.foreground.value = false // ON_STOP
        delay(60)
        val paused = hub.calls("r1", "system")
        delay(300)
        assertEquals(paused, hub.calls("r1", "system"), "tidak ada panggilan saat app di latar")
        assertTrue(hub.paused)
        hub.foreground.value = true
        delay(150)
        assertTrue(hub.calls("r1", "system") > paused, "polling lanjut setelah ON_START")
        j.cancelAndJoin()
    }

    @Test fun screenOffAlsoPauses() = runBlocking {
        val hub = DataHub(scope)
        hub.screenOn.value = false
        assertTrue(hub.paused)
    }

    @Test fun backoffAndPowerSave() {
        assertEquals(5_000, DataHub.nextDelay(5_000, 0, false))
        assertEquals(2_000, DataHub.nextDelay(5_000, 1, false))
        assertEquals(4_000, DataHub.nextDelay(5_000, 2, false))
        assertEquals(8_000, DataHub.nextDelay(5_000, 3, false))
        assertEquals(16_000, DataHub.nextDelay(5_000, 4, false))
        assertEquals(30_000, DataHub.nextDelay(5_000, 5, false))
        assertEquals(30_000, DataHub.nextDelay(5_000, 12, false))
        assertEquals(10_000, DataHub.nextDelay(5_000, 0, true), "hemat baterai = 2×")
    }

    @Test fun failureKeepsLastValueWithError() = runBlocking {
        val hub = DataHub(scope)
        var n = 0
        val f = hub.source("r1", "system", intervalMs = 20) { n++; if (n > 1) throw RouterError(RouterError.Kind.Unreachable, "x") else 42 }
        val j = launch { f.collect { } }
        delay(80)
        val s = f.value
        assertEquals(42, s.value, "nilai terakhir tetap ditampilkan")
        assertNotNull(s.error)
        assertTrue(s.failures >= 1)
        assertTrue(s.at > 0, "jam data terakhir tetap ada")
        j.cancelAndJoin()
    }

    @Test fun stopRouterCancelsItsPollers() = runBlocking {
        val hub = DataHub(scope, stopTimeoutMs = 5_000)
        val f = hub.source("old", "iface", intervalMs = 20) { 1 }
        val j = launch { f.collect { } }
        delay(80)
        hub.stopRouter("old")
        val c = hub.calls("old", "iface")
        assertEquals(0, c, "sumber dibuang dari hub")
        j.cancel()
    }
}
