package io.github.r1b2ns.stackaudit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.r1b2ns.stackaudit.AuditEvent
import io.github.r1b2ns.stackaudit.StackAudit
import io.github.r1b2ns.stackaudit.StoragePayload

@Composable
internal fun StorageEditSection(
    event: AuditEvent,
    payload: StoragePayload,
) {
    val key = payload.key ?: return
    val canEdit = remember(event.id) { StackAudit.canEditStorage(event.source, payload.store, key) }
    if (!canEdit) return
    val navigator = LocalNavigator.current
    val focus = LocalFocusManager.current
    var text by remember(event.id) { mutableStateOf(Presentation.storageEditText(payload)) }
    val apply = {
        if (StackAudit.editStorage(event.source, payload.store, key, text)) {
            focus.clearFocus()
            navigator.show("Saved to ${payload.store}")
        } else {
            navigator.show(payload.valueType?.let { "Not a valid value for $it" } ?: "Couldn't save the value")
        }
    }
    CardSection(
        title = "Edit Value",
        footer = "Writes to ${payload.store} on this device, so the app reads the new value from now on. The change is recorded in the Audit.",
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { apply() }),
                textStyle = TextStyle(color = palette.label, fontSize = 15.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(palette.accent),
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.fill)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            HeaderAction("Save") { apply() }
        }
    }
}
