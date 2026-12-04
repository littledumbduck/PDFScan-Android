package io.github.littledumbduck.pdfscan.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.github.littledumbduck.pdfscan.update.UpdateInfo

/** Aviso de nueva versión publicada en GitHub. "Descargar" abre el APK en el navegador. */
@Composable
fun UpdateDialog(
    info: UpdateInfo,
    currentVersion: String,
    onDismiss: () -> Unit,
    onSkip: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.SystemUpdate, null) },
        title = { Text("Nueva versión disponible") },
        text = {
            Column {
                Text(
                    "v${info.version} (tienes v$currentVersion)",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (info.title.isNotBlank() && info.title != "v${info.version}") {
                    Text(info.title, style = MaterialTheme.typography.bodyMedium)
                }
                val notes = plainNotes(info.notes)
                if (notes.isNotBlank()) {
                    Column(
                        Modifier.padding(top = 12.dp).heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "Se descargará el APK con el navegador; ábrelo para instalarlo. Tus documentos se conservan.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { uriHandler.openUri(info.apkUrl ?: info.pageUrl) }
                onDismiss()
            }) { Text("Descargar") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onSkip) { Text("Omitir") }
                TextButton(onClick = onDismiss) { Text("Más tarde") }
            }
        },
    )
}

/** Quita lo más visible del Markdown de las notas de la release para mostrarlas como texto. */
private fun plainNotes(md: String): String =
    md.lineSequence()
        .map { line ->
            line.trimEnd()
                .replace(Regex("^#{1,6}\\s*"), "")
                .replace(Regex("^(\\s*)[-*]\\s+"), "$1• ")
                .replace("**", "")
                .replace("`", "")
                .replace(Regex("^>\\s?"), "")
        }
        .joinToString("\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
