package id.smartwimbox.ui.components

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.openui.annotations.OpenUIComponent

/**
 * Tombol fitur app (CapabilityRegistry). Hanya membuka layar/lembar app; tidak ada yang menulis ke router.
 *
 * @param feature salah satu: start_monitor (value = menit), make_report (value = jam), pin_answer, ping_targets, switch_router, open_tab (value = pantau|tanya|riwayat|router)
 * @param label teks tombol, singkat
 * @param value nilai sesuai fitur, boleh kosong
 */
@OpenUIComponent
@Composable
fun FeatureButton(feature: String, label: String, value: String = "", modifier: Modifier = Modifier) {
    val host = LocalSwHost.current
    SwButton(label.ifBlank { tr(R.string.s_buka_a82a3) }, { host.feature(feature, value) }, modifier, kind = BtnKind.Primary, small = true)
}
