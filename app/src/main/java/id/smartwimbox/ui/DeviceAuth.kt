package id.smartwimbox.ui

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Biometrik / PIN perangkat untuk kunci app dan Terapkan (Bagian 1, 6). Tanpa server, tanpa akun, tanpa
 * dependensi baru: API framework BiometricPrompt (API 28+) dengan kredensial perangkat sebagai alternatif;
 * API 26–27 memakai layar konfirmasi kredensial Keyguard.
 */
class DeviceAuth(private val activity: ComponentActivity) {
    private var pending: ((DeviceAuthResult) -> Unit)? = null
    private val legacy: ActivityResultLauncher<android.content.Intent> =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            pending?.invoke(if (res.resultCode == Activity.RESULT_OK) DeviceAuthResult.Ok else DeviceAuthResult.Failed)
            pending = null
        }

    fun isSecure(): Boolean = activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    @Suppress("DEPRECATION")
    fun authenticate(title: String, subtitle: String?, onResult: (DeviceAuthResult) -> Unit) {
        if (!isSecure()) { onResult(DeviceAuthResult.NotSecure); return }
        if (Build.VERSION.SDK_INT < 28) {
            val km = activity.getSystemService(KeyguardManager::class.java)
            val i = km?.createConfirmDeviceCredentialIntent(title, subtitle) ?: run { onResult(DeviceAuthResult.Ok); return }
            pending = onResult
            legacy.launch(i)
            return
        }
        val b = BiometricPrompt.Builder(activity).setTitle(title)
        subtitle?.let { b.setSubtitle(it) }
        if (Build.VERSION.SDK_INT >= 30) {
            b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        } else {
            b.setDeviceCredentialAllowed(true)
        }
        val cb = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(DeviceAuthResult.Ok)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(DeviceAuthResult.Failed)
        }
        runCatching { b.build().authenticate(CancellationSignal(), activity.mainExecutor, cb) }
            .onFailure { onResult(DeviceAuthResult.Failed) }
    }
}
