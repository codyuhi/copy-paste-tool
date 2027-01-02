package online.codyuhi.copypastetool.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import online.codyuhi.copypastetool.domain.NamedText
import online.codyuhi.copypastetool.domain.Template
import online.codyuhi.copypastetool.domain.TemplateHelper
import online.codyuhi.copypastetool.ui.theme.Cedar
import online.codyuhi.copypastetool.ui.theme.MonoSmall

/** What [SnippetCard] needs to resolve placeholders. */
data class TemplateContext(
    val snippets: List<NamedText> = emptyList(),
    val lastValues: Map<String, String> = emptyMap(),
    val onUsed: (Map<String, String>) -> Unit = {},
)

val LocalTemplates = staticCompositionLocalOf { TemplateContext() }

@Composable
fun TemplatePromptDialog(
    snippetName: String,
    template: Template,
    lastValues: Map<String, String>,
    onDismiss: () -> Unit,
    onCopy: (Map<String, String>) -> Unit,
) {
    val variableMap = remember {
        mutableStateMapOf<String, String>().apply {
            template.fields.forEach { put(it.name, it.default ?: lastValues[it.name].orEmpty()) }
        }
    }

    val previewText = remember(variableMap.toMap()) {
        TemplateHelper.render(template, variableMap)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = "Fill Template",
                    style = MaterialTheme.typography.titleLarge,
                    color = Cedar.colors.ink,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = snippetName,
                    style = MaterialTheme.typography.bodySmall,
                    color = Cedar.colors.ink3
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Enter values for template parameters:",
                    style = MaterialTheme.typography.bodySmall,
                    color = Cedar.colors.ink2
                )

                template.fields.forEach { field ->
                    val placeholder = field.name
                    if (field.choices.isNotEmpty()) {
                        ChoiceField(
                            label = TemplateHelper.formatLabel(placeholder),
                            value = variableMap[placeholder].orEmpty(),
                            choices = field.choices,
                            onSelect = { variableMap[placeholder] = it }
                        )
                        return@forEach
                    }
                    OutlinedTextField(
                        value = variableMap[placeholder] ?: "",
                        onValueChange = { variableMap[placeholder] = it },
                        label = {
                            Text("${TemplateHelper.formatLabel(placeholder)} ({{$placeholder}})")
                        },
                        placeholder = { Text("Enter $placeholder…") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = Cedar.colors.surface,
                            unfocusedContainerColor = Cedar.colors.surface,
                            focusedBorderColor = Cedar.colors.spruce,
                            unfocusedBorderColor = Cedar.colors.lineStrong,
                            focusedTextColor = Cedar.colors.ink,
                            unfocusedTextColor = Cedar.colors.ink
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "RESULT PREVIEW",
                    style = MaterialTheme.typography.labelSmall,
                    color = Cedar.colors.ink3,
                    fontWeight = FontWeight.SemiBold
                )

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = Cedar.colors.inset,
                    border = BorderStroke(1.dp, Cedar.colors.line),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = previewText,
                        style = MonoSmall,
                        color = Cedar.colors.ink,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            CedarButton(
                text = "Copy to Clipboard",
                onClick = {
                    onCopy(variableMap.toMap())
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Cedar.colors.ink3)
            }
        },
        containerColor = Cedar.colors.surface,
        shape = MaterialTheme.shapes.medium
    )
}

@Composable
fun TemplateErrorDialog(snippetName: String, error: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Can't copy \"$snippetName\"", style = MaterialTheme.typography.titleLarge, color = Cedar.colors.ink)
        },
        text = { Text(error, style = MaterialTheme.typography.bodyMedium, color = Cedar.colors.ink2) },
        confirmButton = { CedarButton(text = "OK", onClick = onDismiss) },
        containerColor = Cedar.colors.surface,
        shape = MaterialTheme.shapes.medium
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceField(label: String, value: String, choices: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Cedar.colors.surface,
                unfocusedContainerColor = Cedar.colors.surface,
                focusedBorderColor = Cedar.colors.spruce,
                unfocusedBorderColor = Cedar.colors.lineStrong,
                focusedTextColor = Cedar.colors.ink,
                unfocusedTextColor = Cedar.colors.ink
            ),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice) },
                    onClick = {
                        onSelect(choice)
                        expanded = false
                    }
                )
            }
        }
    }
}
