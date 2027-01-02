package online.codyuhi.copypastetool.widget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import online.codyuhi.copypastetool.CopyPasteApplication
import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.domain.Template
import online.codyuhi.copypastetool.domain.TemplateException
import online.codyuhi.copypastetool.domain.TemplateHelper
import online.codyuhi.copypastetool.ui.components.TemplateErrorDialog
import online.codyuhi.copypastetool.ui.components.TemplatePromptDialog
import online.codyuhi.copypastetool.ui.theme.CedarDark
import online.codyuhi.copypastetool.ui.theme.CedarLight
import online.codyuhi.copypastetool.ui.theme.CedarTheme
import online.codyuhi.copypastetool.ui.theme.ThemeMode

/** Asks for a snippet's placeholder values on top of the home screen. */
class SnippetPromptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as CopyPasteApplication).container
        lifecycleScope.launch {
            val stored = container.copyPasteRepository.storedSnippets.first()
            val button = stored.favorites.find { it.widgetKey == intent.getStringExtra(EXTRA_KEY) } ?: return@launch finish()
            val theme = container.settingsRepository.themeMode.first()
            try {
                val template = TemplateHelper.parse(button.pasteValue, stored.all)
                if (template.fields.isEmpty()) {
                    copy(button, template, emptyMap())
                } else {
                    showPrompt(button, template, container.copyPasteRepository.templateValues.first(), theme)
                }
            } catch (e: TemplateException) {
                setContent {
                    WidgetTheme(theme) {
                        TemplateErrorDialog(snippetName = button.buttonName, error = e.message.orEmpty(), onDismiss = ::finish)
                    }
                }
            }
        }
    }

    private fun showPrompt(button: ButtonEntity, template: Template, lastValues: Map<String, String>, theme: ThemeMode) = setContent {
        WidgetTheme(theme) {
            TemplatePromptDialog(
                snippetName = button.buttonName,
                template = template,
                lastValues = lastValues,
                onDismiss = ::finish,
                onCopy = { copy(button, template, it) }
            )
        }
    }

    private fun copy(button: ButtonEntity, template: Template, values: Map<String, String>) {
        val app = applicationContext
        // Outlives this screen: the widget still has to show and clear its confirmation.
        CoroutineScope(Dispatchers.Default).launch {
            if (values.isNotEmpty()) app.repository.rememberTemplateValues(values)
            copyFromWidget(app, button, TemplateHelper.render(template, values))
        }
        finish()
    }

    companion object {
        private const val EXTRA_KEY = "snippet"

        fun intent(context: Context, key: String): Intent = Intent(context, SnippetPromptActivity::class.java)
            .putExtra(EXTRA_KEY, key)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}

@Composable
private fun WidgetTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = mode == ThemeMode.Dark || (mode == ThemeMode.System && isSystemInDarkTheme())
    CedarTheme(colors = if (dark) CedarDark else CedarLight, content = content)
}
