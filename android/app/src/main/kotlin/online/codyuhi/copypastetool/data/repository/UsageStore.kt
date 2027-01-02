package online.codyuhi.copypastetool.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import online.codyuhi.copypastetool.data.model.Usage
import online.codyuhi.copypastetool.data.model.UsageState
import java.util.UUID

/**
 * Not part of the settings store on purpose: that one is backed up, and a restored
 * copy of the device ID would make two phones overwrite each other's totals.
 */
private val Context.usageDataStore: DataStore<Preferences> by preferencesDataStore(name = "usage")

class UsageStore(private val context: Context) {
    val totals: Flow<Map<String, Usage>> = context.usageDataStore.data.map { decode(it)?.totals.orEmpty() }

    suspend fun update(change: (UsageState) -> UsageState): UsageState {
        lateinit var result: UsageState
        context.usageDataStore.edit { prefs ->
            result = change(decode(prefs) ?: UsageState(deviceId = UUID.randomUUID().toString()))
            prefs[STATE] = Json.encodeToString(result)
        }
        return result
    }

    private fun decode(prefs: Preferences): UsageState? =
        prefs[STATE]?.let { runCatching { Json.decodeFromString<UsageState>(it) }.getOrNull() }

    private companion object {
        val STATE = stringPreferencesKey("state")
    }
}
