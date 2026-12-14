package id.smartwimbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import id.smartwimbox.ui.theme.*

// Empat primitif. Semua komponen @OpenUIComponent hanya boleh dibangun dari ini + Text/Row/Column.
// Primitif BUKAN @OpenUIComponent: model tidak boleh memanggilnya langsung.

/** Pita label hitam. Teks otomatis huruf besar. */
@Composable
fun Tape(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = SwType.tape,
        color = Sw.c.paper,
        modifier = modifier
            .clip(SwShapes.tape)
            .background(Sw.c.ink)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    )
}

/** LED kotak 9dp. Warna hanya dari Status. */
@Composable
fun Led(status: Status, modifier: Modifier = Modifier) {
    Box(modifier.size(9.dp).clip(SwShapes.led).background(Sw.c.fill(status)))
}

/** Meter 10 segmen. pct 0..100. Segmen terisi = ceil(pct/10). */
@Composable
fun SegmentMeter(pct: Int, status: Status, modifier: Modifier = Modifier) {
    val on = ((pct.coerceIn(0, 100) + 9) / 10)
    Row(modifier.height(10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(10) { i ->
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(SwShapes.meterSeg)
                    .background(if (i < on) Sw.c.fill(status) else Sw.c.ledOff)
            )
        }
    }
}

/** Kartu hairline: header (tape + sumber data), isi, footer opsional. */
@Composable
fun Module(
    title: String,
    source: String? = null,          // contoh: "/ppp active · 3s"
    modifier: Modifier = Modifier,
    footer: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth()
            .clip(SwShapes.module)
            .background(Sw.c.card)
            .border(1.dp, Sw.c.rule, SwShapes.module)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tape(title)
            Spacer(Modifier.weight(1f))
            if (source != null) Text(source, style = SwType.source, color = Sw.c.ink3)
        }
        Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp), content = content)
        if (footer != null) {
            Row(
                Modifier.fillMaxWidth().border(1.dp, Sw.c.rule2).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = footer,
            )
        }
    }
}
