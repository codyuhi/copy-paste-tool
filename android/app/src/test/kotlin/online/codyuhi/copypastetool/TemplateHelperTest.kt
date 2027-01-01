package online.codyuhi.copypastetool

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import online.codyuhi.copypastetool.domain.NamedText
import online.codyuhi.copypastetool.domain.TemplateException
import online.codyuhi.copypastetool.domain.TemplateField
import online.codyuhi.copypastetool.domain.TemplateHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class TemplateHelperTest {

    @Serializable
    private data class Field(val name: String, val default: String?, val choices: List<String>)

    @Serializable
    private data class Snippet(val name: String, val text: String)

    @Serializable
    private data class Case(
        val name: String,
        val text: String,
        val templated: Boolean,
        val snippets: List<Snippet> = emptyList(),
        val fields: List<Field> = emptyList(),
        val values: Map<String, String> = emptyMap(),
        val result: String? = null,
        val error: String? = null,
    )

    @Serializable
    private data class Shared(val now: List<Int>, val cases: List<Case>)

    /** The web runs the same file, so both clients treat a snippet the same way. */
    @Test
    fun sharedParserCases() {
        val shared = Json.decodeFromString<Shared>(File("../../testdata/template-cases.json").readText())
        val (year, month, day, hour, minute) = shared.now
        val now = LocalDateTime.of(year, month, day, hour, minute)
        assertTrue(shared.cases.isNotEmpty())
        for (case in shared.cases) {
            val snippets = case.snippets.map { NamedText(it.name, it.text) }
            assertEquals(case.name, case.templated, TemplateHelper.hasPlaceholders(case.text))
            if (case.error != null) {
                val e = assertThrows(case.name, TemplateException::class.java) { TemplateHelper.parse(case.text, snippets) }
                assertEquals(case.name, case.error, e.message)
                continue
            }
            val template = TemplateHelper.parse(case.text, snippets)
            assertEquals(case.name, case.fields.map { TemplateField(it.name, it.default, it.choices) }, template.fields)
            assertEquals(case.name, case.result, TemplateHelper.render(template, case.values, now))
        }
    }

    @Test
    fun testFormatLabel() {
        assertEquals("Customer Name", TemplateHelper.formatLabel("customer_name"))
        assertEquals("Incident Id", TemplateHelper.formatLabel("incident-id"))
        assertEquals("Namespace", TemplateHelper.formatLabel("namespace"))
    }
}
