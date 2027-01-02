package online.codyuhi.copypastetool.data.repository

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first

internal object SessionKeys {
    val AUTH_TOKEN = stringPreferencesKey("auth_token")
    val USERNAME = stringPreferencesKey("username")
    val USER_ID = stringPreferencesKey("user_id")
    val ALL = listOf(AUTH_TOKEN, USERNAME, USER_ID)
}

/** Until 1.5.0 the session was in [settings], which is backed up to the cloud. */
internal class SessionMigration(private val settings: DataStore<Preferences>) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        settings.data.first().let { old -> SessionKeys.ALL.any { it in old } }

    override suspend fun migrate(currentData: Preferences): Preferences {
        if (SessionKeys.AUTH_TOKEN in currentData) return currentData
        val old = settings.data.first()
        return currentData.toMutablePreferences().apply {
            SessionKeys.ALL.forEach { key -> old[key]?.let { this[key] = it } }
        }
    }

    override suspend fun cleanUp() {
        settings.edit { prefs -> SessionKeys.ALL.forEach { prefs.remove(it) } }
    }
}
