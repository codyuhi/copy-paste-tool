package online.codyuhi.copypastetool.widget

import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.repository.StoredSnippets
import online.codyuhi.copypastetool.domain.TemplateException
import online.codyuhi.copypastetool.domain.TemplateHelper

/** Names only: anyone who sees the home screen sees the widget. */
data class WidgetSnippet(val key: String, val name: String, val needsPrompt: Boolean)

/** The stable ID, or the row ID for a snippet from before 1.2 that was never synced. */
val ButtonEntity.widgetKey: String get() = uid.ifEmpty { "#$id" }

/** A snippet needs the prompt to fill in values, or to explain why it can't be copied. */
fun widgetSnippets(stored: StoredSnippets): List<WidgetSnippet> = stored.favorites.map { button ->
    WidgetSnippet(key = button.widgetKey, name = button.buttonName, needsPrompt = textWithoutPrompt(button, stored) == null)
}

fun textWithoutPrompt(button: ButtonEntity, stored: StoredSnippets): String? = try {
    TemplateHelper.parse(button.pasteValue, stored.all).takeIf { it.fields.isEmpty() }?.let { TemplateHelper.render(it) }
} catch (_: TemplateException) {
    null
}
