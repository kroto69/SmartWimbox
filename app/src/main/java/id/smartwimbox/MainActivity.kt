package id.smartwimbox

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.domain.LocalScreens
import id.smartwimbox.ui.AppShell
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.Tab
import id.smartwimbox.ui.theme.SmartWimboxTheme

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_TAB = "tab"; const val EXTRA_REPORT = "report" }

    private val vm: AppViewModel by viewModels()
    /** Biometrik/PIN perangkat (Bagian 1). Didaftarkan sebelum STARTED (activity result untuk API 26–27). */
    private val deviceAuth = id.smartwimbox.ui.DeviceAuth(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectNetwork().detectDiskReads().detectDiskWrites().penaltyLog().build())
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                vm.authRequest.collect { req ->
                    if (req != null) { vm.authRequest.value = null; deviceAuth.authenticate(req.title, req.subtitle, req.onResult) }
                }
            }
        }
        setContent {
            val prefs by vm.prefs.collectAsStateWithLifecycle()
            val dark = when (prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            // T6: ganti bahasa → seluruh layar disusun ulang dengan teks baru, tanpa restart.
            val lang by id.smartwimbox.i18n.L10n.lang.collectAsStateWithLifecycle()
            androidx.compose.runtime.key(lang) { SmartWimboxTheme(dark = dark, accent = prefs.accent) { AppShell(vm) } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.g.hub.foreground.value = true
    }

    override fun onStop() {
        super.onStop()
        // Bagian 2: app ke latar → semua poller DataHub dan Query berhenti membaca router (kecuali Monitoring).
        vm.g.hub.foreground.value = false
        vm.markOpened()
    }

    private fun handleIntent(i: Intent?) {
        i ?: return
        i.getStringExtra(EXTRA_REPORT)?.let { vm.local(tr(R.string.s_laporan_pantauan_9364a), LocalScreens.report(it)); return }
        when (i.getStringExtra(EXTRA_TAB)) {
            "pantau" -> vm.tab.value = Tab.Pantau
            "tanya" -> vm.tab.value = Tab.Tanya
        }
    }
}
