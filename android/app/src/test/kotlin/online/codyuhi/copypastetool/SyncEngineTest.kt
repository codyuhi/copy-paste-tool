package online.codyuhi.copypastetool

import kotlinx.coroutines.test.runTest
import online.codyuhi.copypastetool.data.db.ButtonEntity
import online.codyuhi.copypastetool.data.db.SectionEntity
import online.codyuhi.copypastetool.data.model.CopyButton
import online.codyuhi.copypastetool.data.model.CopySection
import online.codyuhi.copypastetool.data.model.FavoriteButton
import online.codyuhi.copypastetool.data.model.UserDataPayload
import online.codyuhi.copypastetool.data.sync.SyncEngine
import online.codyuhi.copypastetool.data.sync.SyncRemote
import online.codyuhi.copypastetool.data.sync.SyncState
import online.codyuhi.copypastetool.data.sync.SyncStore
import online.codyuhi.copypastetool.data.sync.sameLibrary
import online.codyuhi.copypastetool.data.sync.toPayload
import online.codyuhi.copypastetool.data.sync.toRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun lib(vararg values: String, revision: Long? = null) = UserDataPayload(
    sections = if (values.isEmpty()) emptyList() else listOf(
        CopySection("S", values.map { CopyButton(it, it, id = it) }, id = "s")
    ),
    revision = revision
)

private fun UserDataPayload.values() = sections.flatMap { s -> s.sectionButtons.map { it.pasteValue } }

private class FakeStore(var data: UserDataPayload, var state: SyncState?) : SyncStore {
    override suspend fun state() = state
    override suspend fun setState(state: SyncState?) { this.state = state }
    override suspend fun snapshot() = data
    override suspend fun replaceIfUnchanged(expected: UserDataPayload, state: SyncState): Boolean {
        if (!data.sameLibrary(expected)) return false
        data = checkNotNull(state.base)
        this.state = state
        return true
    }
}

private data class Save(val local: UserDataPayload, val revision: Long, val base: UserDataPayload?)

private class FakeRemote(var server: UserDataPayload) : SyncRemote {
    val saves = mutableListOf<Save>()
    var fetches = 0
    var duringRequest: () -> Unit = {}

    override suspend fun fetch(): UserDataPayload {
        fetches++
        return server.also { duringRequest() }
    }

    override suspend fun save(local: UserDataPayload, revision: Long, base: UserDataPayload?): UserDataPayload {
        saves += Save(local, revision, base)
        server = local.copy(revision = (server.revision ?: 0) + 1)
        return server.also { duringRequest() }
    }
}

class SyncEngineTest {

    private fun synced(vararg values: String) = SyncState("u", 3, lib(*values, revision = 3))

    @Test
    fun backgroundSyncWithoutEditsDoesNotContactTheServer() = runTest {
        val store = FakeStore(lib("a"), synced("a"))
        val remote = FakeRemote(lib("web edit", revision = 4))
        assertFalse(SyncEngine(store, remote).sync("u", pull = false))
        assertEquals(0, remote.fetches + remote.saves.size)
    }

    @Test
    fun openingTheAppFetchesWebEditsAndUploadsNothing() = runTest {
        val store = FakeStore(lib("a"), synced("a"))
        val remote = FakeRemote(lib("web edit", revision = 4))
        assertTrue(SyncEngine(store, remote).sync("u", pull = true))
        assertEquals(listOf("web edit"), store.data.values())
        assertEquals(4L, store.state?.revision)
        assertTrue(remote.saves.isEmpty())
    }

    @Test
    fun editsAreSentWithTheVersionTheyAreBasedOn() = runTest {
        val store = FakeStore(lib("a", "phone"), synced("a"))
        val remote = FakeRemote(lib("a", revision = 3))
        SyncEngine(store, remote).sync("u", pull = false)
        assertEquals(listOf(Save(lib("a", "phone"), 3, lib("a", revision = 3))), remote.saves)
    }

    @Test
    fun clearAllIsSentAndReceived() = runTest {
        val cleared = FakeStore(lib(), synced("a"))
        val remote = FakeRemote(lib("a", revision = 3))
        SyncEngine(cleared, remote).sync("u", pull = false)
        assertEquals(1, remote.saves.size)

        val other = FakeStore(lib("a"), synced("a"))
        SyncEngine(other, remote).sync("u", pull = true)
        assertTrue(other.data.sections.isEmpty())
    }

    @Test
    fun editDuringASaveIsSentNext() = runTest {
        val store = FakeStore(lib("a", "one"), synced("a"))
        val remote = FakeRemote(lib("a", revision = 3))
        remote.duringRequest = {
            remote.duringRequest = {}
            store.data = lib("a", "one", "two")
        }
        SyncEngine(store, remote).sync("u", pull = false)
        assertEquals(2, remote.saves.size)
        assertEquals(listOf("a", "one"), remote.saves[1].base?.values())
        assertEquals(listOf("a", "one", "two"), remote.server.values())
        assertEquals(listOf("a", "one", "two"), store.data.values())
    }

    @Test
    fun editDuringAFetchIsNotLost() = runTest {
        val store = FakeStore(lib("a"), synced("a"))
        val remote = FakeRemote(lib("a", revision = 4))
        remote.duringRequest = {
            remote.duringRequest = {}
            store.data = lib("a", "typed")
        }
        SyncEngine(store, remote).sync("u", pull = true)
        assertEquals(listOf("a", "typed"), remote.server.values())
        assertEquals(3L, remote.saves.single().revision)
    }

    @Test
    fun firstSyncAfterUpgradeAsksTheServerToMergeByContent() = runTest {
        val store = FakeStore(lib("old"), SyncState("", 0, null))
        val remote = FakeRemote(lib("old", revision = 3))
        SyncEngine(store, remote).sync("u", pull = false)
        val save = remote.saves.single()
        assertEquals(0L, save.revision)
        assertNull(save.base)
        assertEquals("u", store.state?.userId)
    }

    @Test
    fun signingInUsesTheAccountsDataUnlessItIsEmpty() = runTest {
        val phone = FakeStore(lib("example"), null)
        val account = FakeRemote(lib("mine", revision = 3))
        SyncEngine(phone, account).sync("u", pull = true)
        assertEquals(listOf("mine"), phone.data.values())
        assertTrue(account.saves.isEmpty())

        val newAccount = FakeRemote(lib(revision = 1))
        SyncEngine(FakeStore(lib("example"), null), newAccount).sync("u", pull = true)
        assertEquals(listOf("example"), newAccount.server.values())
    }

    @Test
    fun anAnswerWithoutARevisionNeverReplacesLocalData() = runTest {
        val store = FakeStore(lib("a"), synced("a"))
        val result = runCatching { SyncEngine(store, FakeRemote(UserDataPayload())).sync("u", pull = true) }
        assertTrue(result.isFailure)
        assertEquals(listOf("a"), store.data.values())
    }

    @Test
    fun rowsRoundTripAndKeepRowIdsAndFavoriteOrder() {
        fun fav(id: String, section: Int, button: Int) = FavoriteButton(id, id, section, button, id)
        val data = UserDataPayload(
            sections = listOf(
                CopySection("A", listOf(CopyButton("x", "x", "x"), CopyButton("y", "y", "y")), id = "a"),
                CopySection("B", listOf(CopyButton("z", "z", "z")), id = "b")
            ),
            favorites = listOf(fav("z", 1, 0), fav("x", 0, 0))
        )
        val rows = toRows(
            data,
            listOf(SectionEntity(id = 7, name = "old name", uid = "b")),
            listOf(ButtonEntity(id = 9, sectionId = 7, buttonName = "z", pasteValue = "old", uid = "z"))
        )
        assertEquals(listOf(0L, 7L), rows.map { it.first.id })
        assertEquals(9L, rows[1].second.single().id)

        val sections = rows.mapIndexed { i, r -> r.first.copy(id = i + 1L) }
        val buttons = rows.flatMapIndexed { i, r -> r.second.map { it.copy(sectionId = i + 1L) } }
        assertEquals(data, toPayload(sections, buttons, data.favorites))

        val withNew = buttons.map { if (it.uid == "y") it.copy(isFavorite = true) else it }
        assertEquals(listOf("z", "x", "y"), toPayload(sections, withNew, data.favorites).favorites.map { it.snippetId })
    }
}
