package online.codyuhi.copypastetool

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import online.codyuhi.copypastetool.data.repository.SessionKeys
import online.codyuhi.copypastetool.data.repository.SessionMigration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionMigrationTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val theme = stringPreferencesKey("theme_mode")

    private fun file(name: String) = File(folder.root, "$name.preferences_pb")

    private fun session(settings: DataStore<Preferences>) =
        PreferenceDataStoreFactory.create(migrations = listOf(SessionMigration(settings))) { file("session") }

    @Test
    fun movesTheSessionOutOfTheBackedUpSettings() = runBlocking {
        val settings = PreferenceDataStoreFactory.create { file("settings") }
        settings.edit {
            it[theme] = "Dark"
            it[SessionKeys.AUTH_TOKEN] = "secret-token"
            it[SessionKeys.USERNAME] = "someone"
            it[SessionKeys.USER_ID] = "u1"
        }

        val moved = session(settings).data.first()

        assertEquals(listOf("secret-token", "someone", "u1"), SessionKeys.ALL.map { moved[it] })
        assertEquals("Dark", settings.data.first()[theme])
        assertFalse(file("settings").readText(Charsets.ISO_8859_1).contains("secret-token"))
    }

    @Test
    fun startsSignedOutWithoutAnOldSession() = runBlocking {
        val settings = PreferenceDataStoreFactory.create { file("settings") }
        assertEquals(emptyMap<Preferences.Key<*>, Any>(), session(settings).data.first().asMap())
    }
}
