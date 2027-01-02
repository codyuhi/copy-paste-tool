package online.codyuhi.copypastetool

import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.repository.StoredSnippets
import online.codyuhi.copypastetool.domain.NamedText
import online.codyuhi.copypastetool.widget.WidgetSnippet
import online.codyuhi.copypastetool.widget.textWithoutPrompt
import online.codyuhi.copypastetool.widget.widgetSnippets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetSnippetTest {
    private fun button(name: String, text: String, uid: String = name) =
        ButtonEntity(id = 7, sectionId = 1, buttonName = name, pasteValue = text, isFavorite = true, uid = uid)

    private fun stored(vararg favorites: ButtonEntity) =
        StoredSnippets(favorites.toList(), favorites.map { NamedText(it.buttonName, it.pasteValue) } + NamedText("Ask", "{{x}}"))

    @Test
    fun promptsOnlyWhenThereIsSomethingToFillInOrExplain() {
        val stored = stored(
            button("Plain", "text"),
            button("Nested", "a {{snippet:Plain}}"),
            button("Date", "{{date}}"),
            button("Field", "{{name=you}}"),
            button("NestedField", "{{snippet:Ask}}"),
            button("Broken", "{{snippet:Gone}}")
        )
        assertEquals(
            listOf("Plain" to false, "Nested" to false, "Date" to false, "Field" to true, "NestedField" to true, "Broken" to true),
            widgetSnippets(stored).map { it.name to it.needsPrompt }
        )
        assertEquals("a text", textWithoutPrompt(stored.favorites[1], stored))
        assertNull(textWithoutPrompt(stored.favorites[3], stored))
    }

    @Test
    fun usesTheRowIdForSnippetsThatWereNeverSynced() {
        assertEquals(listOf(WidgetSnippet("#7", "Old", false)), widgetSnippets(stored(button("Old", "text", uid = ""))))
    }
}
