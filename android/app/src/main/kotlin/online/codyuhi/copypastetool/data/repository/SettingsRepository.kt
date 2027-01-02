package online.codyuhi.copypastetool.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import online.codyuhi.copypastetool.ui.theme.ThemeMode

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Who is signed in. In its own file so that cloud backups can leave it out. */
private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "session",
    produceMigrations = { listOf(SessionMigration(it.dataStore)) }
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LAST_SYNC_TIME = longPreferencesKey("last_sync_time")
        val TEMPLATE_VALUES = stringPreferencesKey("template_values")
        val LOCAL_NETWORK_GRANTED = booleanPreferencesKey("local_network_granted")
    }

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        when (prefs[Keys.THEME_MODE]) {
            ThemeMode.Light.name -> ThemeMode.Light
            ThemeMode.Dark.name -> ThemeMode.Dark
            else -> ThemeMode.System
        }
    }

    val authToken: Flow<String?> = context.sessionDataStore.data.map { prefs ->
        prefs[SessionKeys.AUTH_TOKEN]
    }

    val username: Flow<String?> = context.sessionDataStore.data.map { prefs ->
        prefs[SessionKeys.USERNAME]
    }

    val userId: Flow<String?> = context.sessionDataStore.data.map { prefs ->
        prefs[SessionKeys.USER_ID]
    }

    val lastSyncTime: Flow<Long?> = context.dataStore.data.map { prefs ->
        prefs[Keys.LAST_SYNC_TIME]
    }

    val hasLocalNetworkAccess: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[Keys.LOCAL_NETWORK_GRANTED] ?: false
    }

    /** The values last entered for snippet placeholders, by name. */
    val templateValues: Flow<Map<String, String>> = context.dataStore.data.map { prefs -> decodeValues(prefs[Keys.TEMPLATE_VALUES]) }

    suspend fun rememberTemplateValues(values: Map<String, String>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.TEMPLATE_VALUES] = Json.encodeToString(decodeValues(prefs[Keys.TEMPLATE_VALUES]) + values)
        }
    }

    private fun decodeValues(json: String?): Map<String, String> =
        json?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }.orEmpty()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun setAuth(token: String, username: String, userId: String) {
        context.sessionDataStore.edit { prefs ->
            prefs[SessionKeys.AUTH_TOKEN] = token
            prefs[SessionKeys.USERNAME] = username
            prefs[SessionKeys.USER_ID] = userId
        }
    }

    suspend fun clearAuth() {
        context.sessionDataStore.edit { prefs ->
            prefs.remove(SessionKeys.AUTH_TOKEN)
            prefs.remove(SessionKeys.USERNAME)
            prefs.remove(SessionKeys.USER_ID)
        }
    }

    suspend fun setLastSyncTime(timestamp: Long) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_TIME] = timestamp
        }
    }

    suspend fun setLocalNetworkAccess(granted: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LOCAL_NETWORK_GRANTED] = granted
        }
    }
}
