package online.codyuhi.copypastetool.data.repository

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import online.codyuhi.copypastetool.data.api.CopyPasteApi
import online.codyuhi.copypastetool.data.api.SablierInterceptor
import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.db.CopyPasteDao
import online.codyuhi.copypastetool.data.db.SectionEntity
import online.codyuhi.copypastetool.data.model.HistoryItem
import online.codyuhi.copypastetool.data.model.LoginRequest
import online.codyuhi.copypastetool.data.model.RegisterRequest
import online.codyuhi.copypastetool.data.model.Usage
import online.codyuhi.copypastetool.data.sync.ApiSyncRemote
import online.codyuhi.copypastetool.data.sync.SyncEngine
import online.codyuhi.copypastetool.data.sync.SyncHttpException
import online.codyuhi.copypastetool.data.sync.SyncStore
import online.codyuhi.copypastetool.domain.NamedText
import retrofit2.Response
import java.io.IOException
import java.util.UUID

data class SectionWithButtons(
    val section: SectionEntity,
    val buttons: List<ButtonEntity>
)

/** [all] is what a snippet can insert, in the order the app looks names up. */
data class StoredSnippets(val favorites: List<ButtonEntity>, val all: List<NamedText>)

sealed interface SyncStatus {
    object Idle : SyncStatus
    object Syncing : SyncStatus
    data class Success(val message: String = "Synced with homelab") : SyncStatus
    data class Error(val message: String) : SyncStatus
}

class CopyPasteRepository(
    private val copyPasteDao: CopyPasteDao,
    private val syncStore: SyncStore,
    private val api: CopyPasteApi,
    private val settingsRepository: SettingsRepository,
    private val sablierInterceptor: SablierInterceptor,
    private val usageStore: UsageStore,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
    private val lihimStore: LihimStore = LihimStore(),
) {
    val isWaking: StateFlow<Boolean> = sablierInterceptor.isWaking

    private val _syncStatus = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    // While true, every read and write goes to the in-memory lihim store instead
    // of Room, so the screens show only lihim content.
    private val _isLihim = MutableStateFlow(false)
    val isLihim: StateFlow<Boolean> = _isLihim.asStateFlow()
    private val lihimPushLock = Mutex()
    @Volatile private var lihimUnsaved = false
    private val syncLock = Mutex()

    private val roomSectionsWithButtons: Flow<List<SectionWithButtons>> =
        combine(copyPasteDao.observeSections(), copyPasteDao.observeButtons()) { sections, buttons ->
            val buttonsBySection = buttons.groupBy { it.sectionId }
            sections.map { section ->
                SectionWithButtons(
                    section = section,
                    buttons = buttonsBySection[section.id] ?: emptyList()
                )
            }
        }

    val sectionsWithButtons: Flow<List<SectionWithButtons>> =
        combine(_isLihim, roomSectionsWithButtons, lihimStore.sections) { lihim, room, hidden ->
            if (lihim) hidden else room
        }

    val favorites: Flow<List<ButtonEntity>> =
        combine(_isLihim, copyPasteDao.observeFavorites(), lihimStore.sections) { lihim, room, hidden ->
            if (lihim) lihimStore.favorites(hidden) else room
        }

    /**
     * The saved library, also while lihim is open. The home screen widget reads this,
     * and it must never be given [sectionsWithButtons] or [favorites].
     */
    val storedSnippets: Flow<StoredSnippets> =
        combine(roomSectionsWithButtons, copyPasteDao.observeFavorites()) { sections, favorites ->
            StoredSnippets(
                favorites = favorites,
                all = sections.flatMap { s -> s.buttons.map { NamedText(it.buttonName, it.pasteValue) } }
            )
        }

    /** Copies per snippet ID, from all devices. Nothing copied in lihim is counted. */
    val usage: Flow<Map<String, Usage>> = usageStore.totals

    /** Counts a copy. It is sent along with the next sync that contacts the server. */
    fun recordCopy(snippetUid: String) {
        if (_isLihim.value || snippetUid.isEmpty()) return
        scope.launch { recordStoredCopy(snippetUid) }
    }

    /** Counts a copy of one of the [storedSnippets]. */
    suspend fun recordStoredCopy(snippetUid: String) {
        if (snippetUid.isNotEmpty()) usageStore.update { it.recorded(snippetUid, System.currentTimeMillis()) }
    }

    /** Forgets all usage on every device. Without an account there is only this one. */
    suspend fun clearUsage() = syncLock.withLock {
        val userId = settingsRepository.userId.firstOrNull().orEmpty()
        val epoch = if (userId.isEmpty()) null else api.clearUsage(authHeader()).orThrow().epoch
        usageStore.update { it.copy(userId = userId, epoch = epoch, own = emptyMap(), others = emptyMap()) }
    }

    private suspend fun syncUsage(auth: String, userId: String) {
        try {
            val sent = usageStore.update { it.forUser(userId) { UUID.randomUUID().toString() } }
            val answer = api.putUsage(auth, sent.toUpload()).orThrow()
            usageStore.update { it.synced(sent, answer) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The totals go out with a later sync. The library itself was synced.
            Log.w("CopyPasteRepository", "Usage sync failed: ${e.message}")
        }
    }

    val templateValues: Flow<Map<String, String>> = settingsRepository.templateValues

    /** Remembers entered placeholder values, except in lihim: those never reach the disk. */
    suspend fun rememberTemplateValues(values: Map<String, String>) {
        if (!_isLihim.value) settingsRepository.rememberTemplateValues(values)
    }

    /**
     * Fetches and shows the lihim set. Returns false (and changes nothing) when the
     * server refuses, which it does with a 404 for anyone but a signed-in admin.
     */
    suspend fun openLihim(): Boolean {
        val token = settingsRepository.authToken.firstOrNull()
        if (token.isNullOrBlank()) return false
        return try {
            val res = api.getLihimData("Bearer $token")
            val body = res.body()
            if (res.isSuccessful && body != null) {
                lihimUnsaved = false
                lihimStore.load(body)
                _isLihim.value = true
                _syncStatus.value = SyncStatus.Idle
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun closeLihim() {
        if (!_isLihim.value) return
        _isLihim.value = false
        lihimUnsaved = false
        lihimStore.clear()
        _syncStatus.value = SyncStatus.Idle
    }

    private fun pushLihim() {
        lihimUnsaved = true
        scope.launch { lihimPushLock.withLock { saveLihim() } }
    }

    /** Callers hold [lihimPushLock]. */
    private suspend fun saveLihim() {
        if (!_isLihim.value) return
        val token = settingsRepository.authToken.firstOrNull()
        if (token.isNullOrBlank()) return
        _syncStatus.value = SyncStatus.Syncing
        lihimUnsaved = false
        _syncStatus.value = try {
            val res = api.putLihimData("Bearer $token", lihimStore.toPayload())
            if (res.isSuccessful) SyncStatus.Success("Saved") else SyncStatus.Error("Save failed: HTTP ${res.code()}")
        } catch (e: Exception) {
            SyncStatus.Error(e.message ?: "Failed to connect to homelab")
        }
        if (_syncStatus.value is SyncStatus.Error) lihimUnsaved = true
    }

    // Trash and earlier versions exist only on the server, which also expires them.
    // Unsent edits are sent first, so a snippet deleted a moment ago is listed.

    suspend fun trash(): List<HistoryItem> = history("trash")

    suspend fun versions(snippetUid: String): List<HistoryItem> = history("snippets/$snippetUid/versions")

    private suspend fun history(path: String): List<HistoryItem> {
        sendEdits()
        return api.getHistory(authHeader(), historyUrl(path)).orThrow().items
    }

    /** Puts [item] back on the server and then shows the result here. */
    suspend fun restore(item: HistoryItem) {
        val lihim = _isLihim.value
        sendEdits()
        api.restoreHistory(authHeader(), historyUrl("history/${item.id}/restore", lihim)).orThrow()
        if (!lihim) {
            syncWithServer(quiet = true).getOrThrow()
            return
        }
        lihimPushLock.withLock {
            val data = api.getLihimData(authHeader()).orThrow()
            if (_isLihim.value && !lihimUnsaved) lihimStore.load(data)
        }
    }

    suspend fun deleteForever(item: HistoryItem) {
        api.deleteHistory(authHeader(), historyUrl("history/${item.id}")).orThrow()
    }

    suspend fun emptyTrash() {
        api.deleteHistory(authHeader(), historyUrl("trash")).orThrow()
    }

    private suspend fun sendEdits() {
        if (_isLihim.value) {
            lihimPushLock.withLock {
                if (lihimUnsaved) saveLihim()
                if (lihimUnsaved) throw IOException("Unsaved edits could not be sent")
            }
        } else {
            syncWithServer(pull = false, quiet = true).getOrThrow()
        }
    }

    private suspend fun authHeader() = "Bearer ${settingsRepository.authToken.firstOrNull().orEmpty()}"

    private fun historyUrl(path: String, lihim: Boolean = _isLihim.value) = if (lihim) "api/lihim/$path" else "api/$path"

    private fun <T> Response<T>.orThrow(): T = body()?.takeIf { isSuccessful } ?: throw SyncHttpException(code())

    suspend fun addSection(name: String): Long {
        if (_isLihim.value) return lihimStore.addSection(name).also { pushLihim() }
        val count = copyPasteDao.getSections().size
        val id = copyPasteDao.insertSection(
            SectionEntity(
                name = name.trim(),
                sortOrder = count
            )
        )
        triggerSyncAfterMutation()
        return id
    }

    suspend fun updateSection(sectionId: Long, name: String) {
        if (_isLihim.value) {
            lihimStore.updateSection(sectionId, name)
            pushLihim()
            return
        }
        val existing = copyPasteDao.getSectionById(sectionId) ?: return
        copyPasteDao.updateSection(existing.copy(name = name.trim()))
        triggerSyncAfterMutation()
    }

    suspend fun deleteSection(sectionId: Long) {
        if (_isLihim.value) {
            lihimStore.deleteSection(sectionId)
            pushLihim()
            return
        }
        copyPasteDao.deleteSection(sectionId)
        triggerSyncAfterMutation()
    }

    suspend fun addButton(sectionId: Long, name: String, pasteValue: String): Long {
        if (_isLihim.value) return lihimStore.addButton(sectionId, name, pasteValue).also { pushLihim() }
        val count = copyPasteDao.getButtons().count { it.sectionId == sectionId }
        val id = copyPasteDao.insertButton(
            ButtonEntity(
                sectionId = sectionId,
                buttonName = name.trim(),
                pasteValue = pasteValue,
                sortOrder = count,
                isFavorite = false
            )
        )
        triggerSyncAfterMutation()
        return id
    }

    /** Changing the section moves the snippet to the end of the new one. */
    suspend fun updateButton(buttonId: Long, name: String, pasteValue: String, sectionId: Long, isFavorite: Boolean) {
        if (_isLihim.value) {
            lihimStore.updateButton(buttonId) { it.copy(buttonName = name.trim(), pasteValue = pasteValue, isFavorite = isFavorite) }
            lihimStore.moveButton(buttonId, sectionId)
            pushLihim()
            return
        }
        val existing = copyPasteDao.getButtonById(buttonId) ?: return
        // The chosen section may have been deleted by a sync in the meantime.
        val moves = sectionId != existing.sectionId && copyPasteDao.getSectionById(sectionId) != null
        copyPasteDao.updateButton(
            existing.copy(
                buttonName = name.trim(),
                pasteValue = pasteValue,
                isFavorite = isFavorite,
                sectionId = if (moves) sectionId else existing.sectionId,
                sortOrder = if (moves) nextSortOrder(sectionId) else existing.sortOrder
            )
        )
        triggerSyncAfterMutation()
    }

    private suspend fun nextSortOrder(sectionId: Long): Int =
        (copyPasteDao.getButtons().filter { it.sectionId == sectionId }.maxOfOrNull { it.sortOrder } ?: -1) + 1

    suspend fun deleteButton(buttonId: Long) {
        if (_isLihim.value) {
            lihimStore.deleteButton(buttonId)
            pushLihim()
            return
        }
        copyPasteDao.deleteButton(buttonId)
        triggerSyncAfterMutation()
    }

    suspend fun toggleFavorite(buttonId: Long, isFavorite: Boolean) {
        if (_isLihim.value) {
            lihimStore.updateButton(buttonId) { it.copy(isFavorite = isFavorite) }
            pushLihim()
            return
        }
        copyPasteDao.setFavorite(buttonId, isFavorite)
        triggerSyncAfterMutation()
    }

    suspend fun seedDefaultsIfEmpty() {
        // An empty library is a valid synced state ("clear all"), so only a phone that
        // has never had an account gets the examples.
        if (syncStore.state() != null || !settingsRepository.authToken.firstOrNull().isNullOrBlank()) return
        val existingSections = copyPasteDao.getSections()
        if (existingSections.isEmpty()) {
            val starterData = listOf(
                Pair(
                    SectionEntity(name = "Customer Support", sortOrder = 0),
                    listOf(
                        ButtonEntity(sectionId = 0, buttonName = "Greeting", pasteValue = "Hello! Thanks for reaching out. How can I help you today?", sortOrder = 0, isFavorite = true),
                        ButtonEntity(sectionId = 0, buttonName = "Closing", pasteValue = "Please let me know if you have any additional questions. Have a wonderful day!", sortOrder = 1, isFavorite = true),
                        ButtonEntity(sectionId = 0, buttonName = "Hold", pasteValue = "Thank you for your patience while I look into this for you. I will be right back with an update.", sortOrder = 2)
                    )
                ),
                Pair(
                    SectionEntity(name = "Common Links", sortOrder = 1),
                    listOf(
                        ButtonEntity(sectionId = 0, buttonName = "Home Portal", pasteValue = "https://home.lan.codyuhi.online", sortOrder = 0, isFavorite = true),
                        ButtonEntity(sectionId = 0, buttonName = "Tasks", pasteValue = "https://tasks.lan.codyuhi.online", sortOrder = 1),
                        ButtonEntity(sectionId = 0, buttonName = "Blog", pasteValue = "https://blog.lan.codyuhi.online", sortOrder = 2)
                    )
                ),
                Pair(
                    SectionEntity(name = "Code & Shell", sortOrder = 2),
                    listOf(
                        ButtonEntity(sectionId = 0, buttonName = "Git Status", pasteValue = "git status --short", sortOrder = 0),
                        ButtonEntity(sectionId = 0, buttonName = "K8s Pods", pasteValue = "kubectl get pods -A", sortOrder = 1)
                    )
                )
            )
            copyPasteDao.replaceAll(starterData)
        }
    }

    private fun triggerSyncAfterMutation() {
        scope.launch {
            val token = settingsRepository.authToken.firstOrNull()
            if (!token.isNullOrBlank()) {
                syncWithServer()
            }
        }
    }

    /**
     * Sends unsent edits and, with [pull], fetches changes from other devices.
     * A [quiet] sync does not show its progress or connection problems.
     */
    suspend fun syncWithServer(pull: Boolean = true, quiet: Boolean = false): Result<Unit> {
        // Room is untouched while lihim is open, so a sync then means "save lihim".
        if (_isLihim.value) {
            pushLihim()
            return Result.success(Unit)
        }
        return syncLock.withLock {
            val token = settingsRepository.authToken.firstOrNull()
            val userId = settingsRepository.userId.firstOrNull()
            if (token.isNullOrBlank() || userId.isNullOrBlank()) {
                _syncStatus.value = SyncStatus.Idle
                return@withLock Result.success(Unit)
            }

            if (!quiet) _syncStatus.value = SyncStatus.Syncing
            try {
                val contacted = SyncEngine(syncStore, ApiSyncRemote(api, "Bearer $token")).sync(userId, pull)
                if (contacted) {
                    settingsRepository.setLastSyncTime(System.currentTimeMillis())
                    syncUsage("Bearer $token", userId)
                }
                _syncStatus.value = if (quiet) SyncStatus.Idle else SyncStatus.Success("Synced with homelab")
                Result.success(Unit)
            } catch (e: CancellationException) {
                _syncStatus.value = SyncStatus.Idle
                throw e
            } catch (e: Exception) {
                if (e is SyncHttpException && e.code == 401) {
                    settingsRepository.clearAuth()
                }
                if (!quiet) {
                    _syncStatus.value = SyncStatus.Error(
                        if (e is SyncHttpException) "Sync failed: HTTP ${e.code}" else e.message ?: "Failed to connect to homelab"
                    )
                }
                Result.failure(e)
            }
        }
    }

    /** Called when the app comes to the foreground. */
    fun syncOnOpen() {
        scope.launch { syncWithServer(quiet = true) }
    }

    /**
     * Stores the session. Unsent edits survive when the same user signs in again;
     * another user's snippets are removed unless [keepLocal] is set.
     */
    private suspend fun startSession(token: String, username: String, userId: String, keepLocal: Boolean) {
        syncLock.withLock {
            val previous = syncStore.state()
            if (previous?.userId != userId) {
                syncStore.setState(null)
                if (!keepLocal && !previous?.userId.isNullOrEmpty()) copyPasteDao.replaceAll(emptyList())
            }
            settingsRepository.setAuth(token, username, userId)
        }
        syncWithServer()
    }

    suspend fun login(username: String, pass: String): Result<Unit> {
        return try {
            val res = api.login(LoginRequest(username = username, password = pass))
            if (res.isSuccessful && res.body() != null) {
                val body = res.body()!!
                startSession(body.token, body.user.username, body.user.id, keepLocal = false)
                Result.success(Unit)
            } else {
                val err = res.errorBody()?.string() ?: "Invalid credentials"
                Result.failure(Exception(err))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun register(username: String, pass: String): Result<Unit> {
        return try {
            val local = syncStore.snapshot()
            val res = api.register(
                RegisterRequest(
                    username = username,
                    password = pass,
                    initialSections = local.sections,
                    initialFavorites = local.favorites
                )
            )

            if (res.isSuccessful && res.body() != null) {
                val body = res.body()!!
                startSession(body.token, body.user.username, body.user.id, keepLocal = true)
                Result.success(Unit)
            } else {
                val err = res.errorBody()?.string() ?: "Registration failed"
                Result.failure(Exception(err))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logout() {
        closeLihim()
        val token = settingsRepository.authToken.firstOrNull()
        if (!token.isNullOrBlank()) {
            try {
                api.logout("Bearer $token")
            } catch (_: Exception) {
            }
        }
        settingsRepository.clearAuth()
        _syncStatus.value = SyncStatus.Idle
    }
}
