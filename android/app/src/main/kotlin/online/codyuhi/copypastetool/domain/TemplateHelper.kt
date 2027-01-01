package online.codyuhi.copypastetool.domain

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A value to ask for. [default] is null when the snippet does not give one. */
data class TemplateField(val name: String, val default: String? = null, val choices: List<String> = emptyList())

sealed interface TemplatePart {
    data class Literal(val text: String) : TemplatePart
    data class BuiltIn(val name: String) : TemplatePart
    data class Field(val name: String, val raw: String) : TemplatePart
}

data class Template(val parts: List<TemplatePart>, val fields: List<TemplateField>)

data class NamedText(val name: String, val text: String)

/** The message is shown to the user. */
class TemplateException(message: String) : Exception(message)

/**
 * Snippet placeholders. The web has the same parser (utils/templates.js), and both run
 * the cases in testdata/template-cases.json.
 *
 *   {{name}}            asks for a value
 *   {{name=default}}    asks, prefilled
 *   {{env=dev|prod}}    offers choices, the first one preselected
 *   {{date}} {{time}}   filled in when copying
 *   {{snippet:Name}}    inserts another snippet
 */
object TemplateHelper {
    // Braces are escaped inside the classes too: Android's regex engine requires it.
    private val token = Regex("""\{\{\s*(?:snippet:([^\{\}\n]*[^\{\}\s])|([a-zA-Z0-9_.\-]+)\s*(?:=([^\{\}\n]*))?)\s*\}\}""")
    private const val MAX_INCLUDES = 1000

    private val builtIns = mapOf(
        "date" to DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT),
        "time" to DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    )

    /** Whether copying the text involves more than the text itself. */
    fun hasPlaceholders(text: String): Boolean = token.containsMatchIn(text)

    /**
     * Parses a snippet and the ones it includes, which are looked up in [snippets].
     * @throws TemplateException when an included snippet can't be inserted
     */
    fun parse(text: String, snippets: List<NamedText> = emptyList()): Template {
        val parts = mutableListOf<TemplatePart>()
        val fields = linkedMapOf<String, TemplateField>()
        var includes = 0

        fun addField(name: String, spec: String?) {
            val field = fields.getOrPut(name) { TemplateField(name) }
            if (spec == null || field.default != null) return
            val choices = spec.split('|').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            fields[name] = field.copy(default = choices.firstOrNull().orEmpty(), choices = choices.takeIf { it.size > 1 }.orEmpty())
        }

        fun parse(source: String, open: Set<Int>) {
            var end = 0
            for (match in token.findAll(source)) {
                parts += TemplatePart.Literal(source.substring(end, match.range.first))
                end = match.range.last + 1
                val included = match.groups[1]?.value?.trim()
                val name = match.groups[2]?.value.orEmpty()
                val spec = match.groups[3]?.value
                if (included != null) {
                    val index = snippets.indexOfFirst { it.name == included }
                    if (index == -1) throw TemplateException("There is no snippet named \"$included\".")
                    if (index in open) throw TemplateException("\"$included\" includes itself.")
                    if (++includes > MAX_INCLUDES) throw TemplateException("Too many nested snippets.")
                    parse(snippets[index].text, open + index)
                } else if (spec == null && name in builtIns) {
                    parts += TemplatePart.BuiltIn(name)
                } else {
                    addField(name, spec)
                    parts += TemplatePart.Field(name, match.value)
                }
            }
            parts += TemplatePart.Literal(source.substring(end))
        }

        parse(text, emptySet())
        return Template(parts, fields.values.toList())
    }

    /** The text to copy. A field without a value or default stays visible as written. */
    fun render(template: Template, values: Map<String, String> = emptyMap(), now: LocalDateTime = LocalDateTime.now()): String {
        val defaults = template.fields.associate { it.name to it.default }
        return template.parts.joinToString("") { part ->
            when (part) {
                is TemplatePart.Literal -> part.text
                is TemplatePart.BuiltIn -> builtIns.getValue(part.name).format(now)
                is TemplatePart.Field -> {
                    val default = defaults[part.name]
                    (values[part.name] ?: default).orEmpty().ifEmpty { if (default == null) part.raw else "" }
                }
            }
        }
    }

    fun formatLabel(placeholder: String): String {
        return placeholder
            .replace(Regex("[_\\-]+"), " ")
            .split(" ")
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
    }
}
