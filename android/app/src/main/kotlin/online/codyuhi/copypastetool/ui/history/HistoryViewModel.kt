package online.codyuhi.copypastetool.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.model.HistoryItem
import online.codyuhi.copypastetool.data.repository.CopyPasteRepository
import online.codyuhi.copypastetool.data.sync.SyncHttpException

/** [snippetUid] is null for the trash and set for the earlier versions of a snippet. */
data class HistoryUiState(
    val title: String,
    val snippetUid: String? = null,
    val items: List<HistoryItem>? = null,
    val busy: Boolean = true,
    val error: String? = null,
    val message: String? = null,
) {
    val isTrash: Boolean get() = snippetUid == null
}

/** The open trash or version list, or null. It is never stored on the phone. */
class HistoryViewModel(private val repository: CopyPasteRepository) : ViewModel() {
    private val _uiState = MutableStateFlow<HistoryUiState?>(null)
    val uiState: StateFlow<HistoryUiState?> = _uiState.asStateFlow()
    private var job: Job? = null

    init {
        // Nothing may stay on screen or in memory when lihim opens or closes.
        viewModelScope.launch { repository.isLihim.drop(1).collect { close() } }
    }

    fun openTrash() = open(HistoryUiState(title = "Trash"))

    fun openVersions(snippet: ButtonEntity) = open(HistoryUiState(title = "History of \"${snippet.buttonName}\"", snippetUid = snippet.uid))

    private fun open(state: HistoryUiState) {
        close()
        _uiState.value = state
        reload()
    }

    fun close() {
        job?.cancel()
        _uiState.value = null
    }

    fun reload() = run(null) {}

    fun restore(item: HistoryItem) = run("Restored \"${item.title}\"") { repository.restore(item) }

    fun deleteForever(item: HistoryItem) = run("Permanently deleted \"${item.title}\"") { repository.deleteForever(item) }

    fun emptyTrash() = run("Trash emptied") { repository.emptyTrash() }

    fun clearMessage() = _uiState.update { it?.copy(message = null) }

    private fun run(done: String?, action: suspend () -> Unit) {
        val snippetUid = (_uiState.value ?: return).snippetUid
        job?.cancel()
        _uiState.update { it?.copy(busy = true, error = null) }
        job = viewModelScope.launch {
            var message = done
            try {
                try {
                    action()
                } catch (e: SyncHttpException) {
                    if (e.code != 404) throw e
                    message = "This item has expired or was already removed"
                }
                val items = if (snippetUid == null) repository.trash() else repository.versions(snippetUid)
                _uiState.update { it?.copy(items = items, busy = false, message = message) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = if (e is SyncHttpException) "The server answered with HTTP ${e.code}." else "Could not reach the server. Try again when you are online."
                _uiState.update { it?.copy(busy = false, error = error) }
            }
        }
    }
}
