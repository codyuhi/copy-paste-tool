package online.codyuhi.copypastetool.domain

import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.model.Usage
import online.codyuhi.copypastetool.data.repository.SectionWithButtons

private const val LIST_LENGTH = 10
private val NONE = Usage(0, 0)

private fun byCount(usage: Map<String, Usage>): Comparator<ButtonEntity> =
    compareByDescending<ButtonEntity> { (usage[it.uid] ?: NONE).count }.thenByDescending { (usage[it.uid] ?: NONE).last }

fun recentSnippets(snippets: List<ButtonEntity>, usage: Map<String, Usage>): List<ButtonEntity> =
    snippets.filter { it.uid in usage }.sortedByDescending { usage.getValue(it.uid).last }.take(LIST_LENGTH)

fun mostUsedSnippets(snippets: List<ButtonEntity>, usage: Map<String, Usage>): List<ButtonEntity> =
    snippets.filter { it.uid in usage }.sortedWith(byCount(usage)).take(LIST_LENGTH)

/**
 * The snippets that match a search. Matches in a name come before matches in the text
 * only, and equal matches are ordered by how often they are copied. The web does the
 * same (utils/usage.js).
 */
fun searchSections(sections: List<SectionWithButtons>, query: String, usage: Map<String, Usage>): List<SectionWithButtons> {
    fun inName(button: ButtonEntity) = button.buttonName.contains(query, ignoreCase = true)
    val order = compareByDescending<ButtonEntity> { inName(it) }.then(byCount(usage))
    return sections
        .map { section ->
            section.copy(
                buttons = section.buttons
                    .filter { inName(it) || it.pasteValue.contains(query, ignoreCase = true) }
                    .sortedWith(order)
            )
        }
        .filter { it.buttons.isNotEmpty() }
        .sortedWith { a, b -> order.compare(a.buttons.first(), b.buttons.first()) }
}
