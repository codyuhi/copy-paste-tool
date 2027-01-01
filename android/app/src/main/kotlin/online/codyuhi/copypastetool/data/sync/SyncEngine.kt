package online.codyuhi.copypastetool.data.sync

import online.codyuhi.copypastetool.data.model.UserDataPayload

/**
 * What this phone last synced with. [base] is the server's content at [revision];
 * local data that differs from it has unsent edits. It is null for data stored by
 * app versions before 1.2, which has never been synced with IDs. [userId] is empty
 * in that case too.
 */
data class SyncState(
    val userId: String,
    val revision: Long,
    val base: UserDataPayload?,
)

interface SyncStore {
    suspend fun state(): SyncState?
    suspend fun setState(state: SyncState?)
    suspend fun snapshot(): UserDataPayload

    /** Stores [state] and its content, unless local data no longer equals [expected]. */
    suspend fun replaceIfUnchanged(expected: UserDataPayload, state: SyncState): Boolean
}

interface SyncRemote {
    suspend fun fetch(): UserDataPayload

    /** Saves [local]. The server merges it when [revision] is not the newest. */
    suspend fun save(local: UserDataPayload, revision: Long, base: UserDataPayload?): UserDataPayload
}

fun UserDataPayload.sameLibrary(other: UserDataPayload): Boolean =
    sections == other.sections && favorites.map { it.snippetId } == other.favorites.map { it.snippetId }

/** Two-way sync. Callers must not run two syncs at the same time. */
class SyncEngine(
    private val store: SyncStore,
    private val remote: SyncRemote,
) {
    /**
     * Sends unsent edits. When there are none, fetches newer data if [pull] is set
     * and otherwise does not contact the server. Returns whether it was contacted.
     */
    suspend fun sync(userId: String, pull: Boolean): Boolean {
        repeat(MAX_ROUNDS) { round ->
            when (syncOnce(userId, pull)) {
                Outcome.NothingToDo -> return round > 0
                Outcome.Synced -> return true
                Outcome.EditedMeanwhile -> Unit
            }
        }
        // Still being edited. The next edit, app open or background run continues.
        return true
    }

    private enum class Outcome { NothingToDo, Synced, EditedMeanwhile }

    private suspend fun syncOnce(userId: String, pull: Boolean): Outcome {
        val state = store.state()?.takeIf { it.userId.isEmpty() || it.userId == userId }
        val local = store.snapshot()
        var saved = false

        suspend fun save(revision: Long, base: UserDataPayload?): UserDataPayload {
            saved = true
            return remote.save(local, revision, base)
        }

        val result = when {
            // Just signed in: the account's data replaces what is on the phone,
            // unless the account is still empty.
            state == null -> {
                val account = remote.fetch()
                if (account.sections.isEmpty() && local.sections.isNotEmpty()) save(0, null) else account
            }
            state.base == null -> save(0, null)
            !local.sameLibrary(state.base) -> save(state.revision, state.base)
            pull -> remote.fetch()
            else -> return Outcome.NothingToDo
        }
        // Every real answer has a revision. Anything else must not replace local data.
        val revision = checkNotNull(result.revision) { "Unexpected answer from the server" }

        if (store.replaceIfUnchanged(local, SyncState(userId, revision, result))) return Outcome.Synced

        // Edited while the request was running. Those edits build on what was sent, so
        // make that the base and go again; the server merges the rest.
        if (saved || state == null) {
            store.setState(SyncState(userId, state?.revision ?: 0, local))
        }
        return Outcome.EditedMeanwhile
    }

    private companion object {
        const val MAX_ROUNDS = 5
    }
}
