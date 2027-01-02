package online.codyuhi.copypastetool.ui.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.db.SectionEntity
import online.codyuhi.copypastetool.data.model.Usage
import online.codyuhi.copypastetool.data.repository.CopyPasteRepository
import online.codyuhi.copypastetool.domain.mostUsedSnippets
import online.codyuhi.copypastetool.domain.recentSnippets

enum class QuickList(val title: String) { Favorites("Favorites"), Recent("Recent"), MostUsed("Most used") }

data class FavoritesUiState(
    val snippets: List<ButtonEntity> = emptyList(),
    /** Null in lihim, where usage is not recorded and only favorites are listed. */
    val selectedList: QuickList? = QuickList.Favorites,
    val usage: Map<String, Usage> = emptyMap(),
    val allSections: List<SectionEntity> = emptyList(),
    val searchQuery: String = "",
    val toastMessage: String? = null,
)

class FavoritesViewModel(
    private val repository: CopyPasteRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    private val _toastMessage = MutableStateFlow<String?>(null)

    private val _selectedList = MutableStateFlow(QuickList.Favorites)

    private data class Lists(
        val selected: QuickList?,
        val snippets: List<ButtonEntity>,
        val sections: List<SectionEntity>,
        val usage: Map<String, Usage>,
    )

    private val lists = combine(
        repository.favorites,
        repository.sectionsWithButtons,
        repository.usage,
        _selectedList,
        repository.isLihim
    ) { favorites, sections, usage, selected, lihim ->
        val all = sections.flatMap { it.buttons }
        val snippets = when (selected.takeUnless { lihim }) {
            QuickList.Recent -> recentSnippets(all, usage)
            QuickList.MostUsed -> mostUsedSnippets(all, usage)
            else -> favorites
        }
        Lists(selected.takeUnless { lihim }, snippets, sections.map { it.section }, usage)
    }

    val uiState: StateFlow<FavoritesUiState> = combine(lists, _searchQuery, _toastMessage) { lists, query, toast ->
        FavoritesUiState(
            snippets = lists.snippets.filter {
                query.isBlank() ||
                    it.buttonName.contains(query, ignoreCase = true) ||
                    it.pasteValue.contains(query, ignoreCase = true)
            },
            selectedList = lists.selected,
            usage = lists.usage,
            allSections = lists.sections,
            searchQuery = query,
            toastMessage = toast
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = FavoritesUiState()
    )

    fun onSelectList(list: QuickList) {
        _selectedList.value = list
    }

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun onSnippetCopied(button: ButtonEntity) {
        repository.recordCopy(button.uid)
        _toastMessage.value = "Copied \"${button.buttonName}\" to clipboard"
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun toggleFavorite(buttonId: Long, isFavorite: Boolean) {
        viewModelScope.launch {
            repository.toggleFavorite(buttonId, isFavorite)
        }
    }

    fun updateSnippet(buttonId: Long, name: String, value: String, sectionId: Long, isFavorite: Boolean) {
        viewModelScope.launch {
            repository.updateButton(buttonId, name, value, sectionId, isFavorite)
            _toastMessage.value = "Updated \"$name\""
        }
    }

    fun deleteSnippet(buttonId: Long) {
        viewModelScope.launch {
            repository.deleteButton(buttonId)
            _toastMessage.value = "Deleted snippet"
        }
    }
}
