package online.codyuhi.copypastetool.data.sync

import androidx.room.withTransaction
import kotlinx.serialization.json.Json
import online.codyuhi.copypastetool.data.db.AppDatabase
import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.db.SectionEntity
import online.codyuhi.copypastetool.data.db.SyncStateEntity
import online.codyuhi.copypastetool.data.model.CopyButton
import online.codyuhi.copypastetool.data.model.CopySection
import online.codyuhi.copypastetool.data.model.FavoriteButton
import online.codyuhi.copypastetool.data.model.UserDataPayload

class RoomSyncStore(
    private val database: AppDatabase,
    private val json: Json,
) : SyncStore {
    private val dao = database.copyPasteDao()

    override suspend fun state(): SyncState? = dao.getSyncState()?.let { row ->
        SyncState(
            userId = row.userId,
            revision = row.revision,
            base = row.baseJson?.let { json.decodeFromString<UserDataPayload>(it) }
        )
    }

    override suspend fun setState(state: SyncState?) {
        if (state == null) {
            dao.clearSyncState()
        } else {
            dao.setSyncState(
                SyncStateEntity(
                    userId = state.userId,
                    revision = state.revision,
                    baseJson = state.base?.let { json.encodeToString(UserDataPayload.serializer(), it) }
                )
            )
        }
    }

    override suspend fun snapshot(): UserDataPayload = database.withTransaction {
        toPayload(dao.getSections(), dao.getButtons(), state()?.base?.favorites.orEmpty())
    }

    override suspend fun replaceIfUnchanged(expected: UserDataPayload, state: SyncState): Boolean =
        database.withTransaction {
            if (!snapshot().sameLibrary(expected)) return@withTransaction false
            val data = checkNotNull(state.base)
            val sections = dao.getSections()
            val buttons = dao.getButtons()
            if (!data.sameLibrary(expected)) {
                val rows = toRows(data, sections, buttons)
                dao.clearButtons()
                dao.clearSections()
                for ((section, sectionButtons) in rows) {
                    val sectionId = dao.insertSection(section)
                    dao.insertButtons(sectionButtons.map { it.copy(sectionId = sectionId) })
                }
            }
            setState(state)
            true
        }
}

/**
 * Builds the library to upload. Room only stores whether a snippet is a favorite, so
 * the order comes from [previousFavorites]; new favorites go last.
 */
fun toPayload(
    sections: List<SectionEntity>,
    buttons: List<ButtonEntity>,
    previousFavorites: List<FavoriteButton>,
): UserDataPayload {
    val bySection = buttons.groupBy { it.sectionId }
    val favorites = mutableListOf<FavoriteButton>()
    val payloadSections = sections.mapIndexed { sectionIdx, section ->
        CopySection(
            id = section.uid,
            sectionName = section.name,
            sectionButtons = bySection[section.id].orEmpty().mapIndexed { buttonIdx, button ->
                if (button.isFavorite) {
                    favorites += FavoriteButton(button.buttonName, button.pasteValue, sectionIdx, buttonIdx, button.uid)
                }
                CopyButton(id = button.uid, buttonName = button.buttonName, pasteValue = button.pasteValue)
            }
        )
    }
    val order = previousFavorites.withIndex().associate { (idx, fav) -> fav.snippetId to idx }
    return UserDataPayload(
        sections = payloadSections,
        favorites = favorites.sortedBy { order[it.snippetId] ?: Int.MAX_VALUE }
    )
}

/**
 * Turns server data into rows. Known items keep their row ID, so an open edit dialog
 * or section filter still points at the same item after a sync.
 */
fun toRows(
    data: UserDataPayload,
    existingSections: List<SectionEntity>,
    existingButtons: List<ButtonEntity>,
): List<Pair<SectionEntity, List<ButtonEntity>>> {
    val sectionIds = existingSections.filter { it.uid.isNotEmpty() }.associate { it.uid to it.id }
    val buttonIds = existingButtons.filter { it.uid.isNotEmpty() }.associate { it.uid to it.id }
    val favorites = data.favorites.map { it.snippetId }.toSet()
    return data.sections.mapIndexed { sectionIdx, section ->
        SectionEntity(
            id = sectionIds[section.id] ?: 0,
            name = section.sectionName,
            sortOrder = sectionIdx,
            uid = section.id
        ) to section.sectionButtons.mapIndexed { buttonIdx, button ->
            ButtonEntity(
                id = buttonIds[button.id] ?: 0,
                sectionId = 0,
                buttonName = button.buttonName,
                pasteValue = button.pasteValue,
                sortOrder = buttonIdx,
                isFavorite = button.id in favorites,
                uid = button.id
            )
        }
    }
}
