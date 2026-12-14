package id.smartwimbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.Lbl
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType

/** Field form: label mono huruf besar, input 48dp, radius 8, fokus = garis aksen + cincin accentBg (DESIGN §8). */
@Composable
fun SwField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    error: String? = null,
    hint: String? = null,
    mono: Boolean = false,
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Sw.c
    var focused by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Lbl(label.uppercase())
        Spacer(Modifier.size(5.dp))
        val borderColor = when { error != null -> c.crit; focused -> c.ink; else -> c.rule }
        Row(
            Modifier.fillMaxWidth()
                .then(if (focused && error == null) Modifier.border(3.dp, c.accentBg, RoundedCornerShape(10.dp)).padding(2.dp) else Modifier.padding(2.dp))
                .heightIn(min = 48.dp)
                .clip(SwShapes.button)
                .background(if (enabled) c.card else c.paper)
                .border(1.dp, borderColor, SwShapes.button)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = if (mono) SwType.mono else SwType.body, color = c.ink3, maxLines = 1)
                BasicTextField(
                    value, onChange,
                    Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = (if (mono) SwType.mono else SwType.body).copy(color = c.ink),
                    cursorBrush = SolidColor(c.ink),
                    keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
                    visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                )
            }
            if (password) {
                Text(
                    if (reveal) "TUTUP" else "INTIP", style = SwType.label, color = c.ink2,
                    modifier = Modifier.clickable(role = Role.Button) { reveal = !reveal }.padding(8.dp),
                )
            }
            trailing?.invoke()
        }
        if (error != null) Text(error, style = SwType.small, color = c.crit, modifier = Modifier.padding(top = 4.dp))
        else if (hint != null) Text(hint, style = SwType.small, color = c.ink3, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Toggle kotak (bukan bulat) dengan label. */
@Composable
fun SwToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit, detail: String? = null, enabled: Boolean = true) {
    val c = Sw.c
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = SwType.title, color = c.ink)
            if (detail != null) Text(detail, style = SwType.small, color = c.ink2)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(width = 40.dp, height = 22.dp).clip(SwShapes.tape)
                .background(if (checked) c.accent else c.ledOff)
                .border(1.dp, if (checked) c.ink else c.rule, SwShapes.tape)
                .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.size(16.dp).clip(SwShapes.led).background(if (checked) c.accentInk else c.card)) }
    }
}

/** Chip pilih satu (penyedia, grup, aksen). */
@Composable
fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = Sw.c
    Box(
        Modifier.heightIn(min = 48.dp).clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = if (selected) SwType.buttonSm else SwType.chip, color = if (selected) c.paper else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(SwShapes.chip).background(if (selected) c.ink else c.card)
                .border(1.dp, if (selected) c.ink else c.rule, SwShapes.chip).padding(horizontal = 12.dp, vertical = 9.dp),
        )
    }
}

/** Bottom sheet dengan header, isi scroll, footer tombol tetap (DESIGN §8). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwSheet(
    title: String,
    onDismiss: () -> Unit,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Sw.c
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state, shape = SwShapes.sheet,
        containerColor = c.card, contentColor = c.ink, scrimColor = c.scrim,
        dragHandle = { Box(Modifier.padding(top = 8.dp, bottom = 4.dp).size(36.dp, 4.dp).clip(SwShapes.led).background(c.rule)) },
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Text(title, style = SwType.routerName, color = c.ink, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            HRule(strong = true)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), content = content)
            if (footer != null) {
                HRule(strong = true)
                Box(Modifier.fillMaxWidth().background(c.card).padding(horizontal = 16.dp, vertical = 10.dp).navigationBarsPadding()) { footer() }
            }
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(text.uppercase(), style = SwType.label, color = Sw.c.ink3, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
fun FlowChips(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}
