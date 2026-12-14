package id.smartwimbox.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.OpenUIChildren

/**
 * Wadah utama satu jawaban. Selalu dipakai sebagai root: root = Answer([...]).
 * Letakkan hal terpenting di atas; maksimal 3 komponen utama, akhiri dengan ChoiceChips.
 *
 * @param children komponen jawaban, urut dari atas ke bawah
 */
@OpenUIComponent
@Composable
fun Answer(children: OpenUIChildren, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        children()
    }
}
