package id.smartwimbox.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.openui.annotations.OpenUIComponent      // paket sudah diverifikasi dari README kotlin-lang 1.3.0
import id.smartwimbox.ui.theme.Status
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwType
import id.smartwimbox.ui.theme.fill
import id.smartwimbox.ui.theme.text

/** Satu baris tabel trafik. Bentuk ini sama persis dengan baris yang dikembalikan tool `top_clients`. */
data class TrafficRow(
    val name: String,
    val valueText: String,
    val pct: Int = 0,
    val status: Status = Status.normal,
)

/**
 * Daftar client atau interface diurutkan menurut trafik, dengan meter persen terhadap batas.
 * Pakai untuk "siapa yang makan bandwidth" atau "interface mana yang penuh".
 *
 * @param title judul modul, singkat
 * @param rows baris dari hasil tool, jangan diisi manual
 * @param source asal data, mis. "/ppp active · 3s"
 */
@OpenUIComponent
@Composable
fun TrafficTable(
    title: String,
    rows: List<TrafficRow>,
    source: String = "",
    modifier: Modifier = Modifier,
) {
    Module(title = title, source = source.ifBlank { null }, modifier = modifier) {
        rows.forEachIndexed { i, r ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${i + 1}".padStart(2, '0'), style = SwType.mono, color = Sw.c.ink3)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Led(r.status)
                        Spacer(Modifier.width(7.dp))
                        Text(r.name, style = SwType.title, color = Sw.c.ink)
                    }
                    Spacer(Modifier.height(5.dp))
                    SegmentMeter(r.pct, r.status)
                }
                Spacer(Modifier.width(12.dp))
                Text(r.valueText, style = SwType.title, color = Sw.c.text(r.status))
            }
        }
    }
}

// Preview memakai helper generated dari OpenUI. Data contoh HANYA di sini (aturan proyek).
//
// @Preview(showBackground = true, backgroundColor = 0xFFF3F0E8)
// @Composable
// private fun TrafficTablePreview() = SmartWimboxTheme(dark = false) {
//     TrafficTableComponent.preview(
//         title = "Top 3 trafik",
//         rows = listOf(TrafficRow("budi-rt03", "92 Mbps", 92, Status.crit)),
//     )()
// }
