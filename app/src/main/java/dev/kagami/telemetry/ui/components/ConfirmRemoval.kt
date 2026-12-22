package dev.kagami.telemetry.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import dev.kagami.telemetry.ui.theme.LocalKagamiColors

@Composable
internal fun ConfirmRemoval(title: String, message: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val colors = LocalKagamiColors.current
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title, color = colors.ink) },
        text = { Text(message, color = colors.muted) },
        containerColor = colors.panel,
        dismissButton = { KagamiTextAction("Отмена", onCancel) },
        confirmButton = { KagamiTextAction("Удалить", onConfirm, color = colors.danger) }
    )
}
