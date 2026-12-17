package io.github.r1b2ns.stackaudit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.r1b2ns.stackaudit.AuditEvent
import io.github.r1b2ns.stackaudit.StackAudit
import io.github.r1b2ns.stackaudit.StorageEntry
import io.github.r1b2ns.stackaudit.StoragePayload
import io.github.r1b2ns.stackaudit.StorageSnapshot

@Composable
private fun StorageValueField(
    initial: String,
    resetKey: Any,
    onSave: (String) -> Boolean,
    trailing: @Composable () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var text by remember(resetKey) { mutableStateOf(initial) }
    val apply = {
        if (onSave(text)) focus.clearFocus()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
        trailing()
    }
}

private fun saveStorage(
    navigator: AuditNavigator,
    source: String,
    store: String,
    key: String,
    value: String,
    valueType: String?,
): Boolean {
    val saved = StackAudit.editStorage(source, store, key, value)
    navigator.show(if (saved) "Saved to $store" else valueType?.let { "Not a valid value for $it" } ?: "Couldn't save the value")
    return saved
}

@Composable
internal fun StorageEditSection(
    event: AuditEvent,
    payload: StoragePayload,
) {
    val key = payload.key ?: return
    val canEdit = remember(event.id) { StackAudit.canEditStorage(event.source, payload.store, key) }
    if (!canEdit) return
    val navigator = LocalNavigator.current
    CardSection(
        title = "Edit Value",
        footer = "Writes to ${payload.store} on this device, so the app reads the new value from now on. The change is recorded in the Audit.",
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            StorageValueField(Presentation.storageEditText(payload), event.id, { saveStorage(navigator, event.source, payload.store, key, it, payload.valueType) })
        }
    }
}

internal fun LazyListScope.currentValueSections(
    snapshots: List<StorageSnapshot>,
    query: String,
    onSaved: () -> Unit,
) {
    val visible = Presentation.currentValues(snapshots, query)
    if (snapshots.isEmpty()) {
        item("current-empty") {
            CardSection(footer = "Key-value stores that StackAudit can list show up here, such as UserDefaults on iOS.") {
                Txt("No store to list.", Modifier.padding(16.dp), size = 17f, color = palette.secondary)
            }
        }
        return
    }
    if (visible.isEmpty()) {
        item("current-none") {
            CardSection {
                Txt("No key matches \"${query.trim()}\".", Modifier.padding(16.dp), size = 17f, color = palette.secondary)
            }
        }
        return
    }
    visible.forEach { snapshot ->
        item("current-${snapshot.source}-${snapshot.store}") {
            Column(Modifier.padding(top = 16.dp)) {
                CardSection(
                    title = Presentation.storeTitle(snapshot.source, snapshot.store),
                    footer = "${snapshot.entries.size} keys stored on this device right now. Edits write to the store, so the app reads the new value from then on, and are recorded in the Audit.",
                ) {
                    if (snapshot.entries.isEmpty()) Txt("No keys yet.", Modifier.padding(16.dp), size = 17f, color = palette.secondary)
                    snapshot.entries.forEachIndexed { index, entry ->
                        if (index > 0) CardDivider()
                        CurrentValueRow(snapshot, entry, onSaved)
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentValueRow(
    snapshot: StorageSnapshot,
    entry: StorageEntry,
    onSaved: () -> Unit,
) {
    val navigator = LocalNavigator.current
    val canEdit = remember(snapshot.source, snapshot.store, entry.key) { StackAudit.canEditStorage(snapshot.source, snapshot.store, entry.key) }
    var editing by remember(snapshot.source, snapshot.store, entry.key) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(entry.key, Modifier.weight(1f), size = 15f, weight = FontWeight.SemiBold, mono = true)
            entry.valueType?.let { Tag(it, Tone.Gray) }
            if (canEdit && !editing) HeaderAction("Edit") { editing = true }
        }
        Txt(entry.value.ifEmpty { "\"\"" }, size = 13f, mono = true, color = palette.secondary, maxLines = 4)
        if (editing) {
            StorageValueField(
                initial = Presentation.editableStorageText(entry.value),
                resetKey = entry.value,
                onSave = { value ->
                    saveStorage(navigator, snapshot.source, snapshot.store, entry.key, value, entry.valueType).also { saved ->
                        if (saved) {
                            editing = false
                            onSaved()
                        }
                    }
                },
                trailing = { HeaderAction("Cancel") { editing = false } },
            )
        }
    }
}
