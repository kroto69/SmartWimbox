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
 * Letakkan hal terpenting di atas.
 *
 * @param children komponen jawaban, urut dari atas ke bawah
 */
@OpenUIComponent
@Composable
fun Answer(children: OpenUIChildren, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        children.forEach { it.Content() }   // OpenUIChildren adalah List<OpenUIChild>
    }
}

// Library: dibuat sekali di tingkat atas. "AppOpenUI" dibuat KSP dari semua anotasi di modul :app.
// import com.openui.compose.OpenUILibrary
// val AppLibrary = OpenUILibrary(AppOpenUI, root = AnswerComponent)
// build.gradle.kts:  openui { library = "AppLibrary" }
// File yang memuat AppLibrary harus bebas dependensi Android di tingkat atas (export spec jalan di JVM).
