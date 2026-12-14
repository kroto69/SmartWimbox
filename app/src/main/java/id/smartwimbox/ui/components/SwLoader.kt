package id.smartwimbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import id.smartwimbox.ui.theme.Sw
import kotlinx.coroutines.delay

/**
 * Tiga LED persegi menyala bergantian. Digerakkan LaunchedEffect + delay (bukan animator), jadi tetap bergerak
 * walau skala animasi sistem = 0. Warna dibaca di fase gambar: pergantian LED tidak me-recompose pemanggil.
 */
@Composable
fun SwLoader(modifier: Modifier = Modifier, stepMs: Long = 220) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(stepMs) { while (true) { delay(stepMs); step = (step + 1) % 3 } }
    val on = Sw.c.accent
    val off = Sw.c.ledOff
    Row(modifier.semantics { contentDescription = "memuat" }, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i -> Box(Modifier.size(7.dp).drawBehind { drawRect(if (step == i) on else off) }) }
    }
}
