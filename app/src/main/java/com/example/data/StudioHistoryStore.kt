package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.RecentProjectRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.studioDataStore by preferencesDataStore(name = "video_hdr_plus_store")

class StudioHistoryStore(private val context: Context) {

    private val recentKey = stringPreferencesKey("recent_exports_json")
    private val json = Json { ignoreUnknownKeys = true }

    val recentProjects: Flow<List<RecentProjectRecord>> = context.studioDataStore.data.map { prefs ->
        val raw = prefs[recentKey] ?: return@map emptyList()
        runCatching { json.decodeFromString<List<RecentProjectRecord>>(raw) }
            .getOrDefault(emptyList())
    }

    suspend fun addRecentProject(record: RecentProjectRecord) {
        context.studioDataStore.edit { prefs ->
            val current = prefs[recentKey]?.let {
                runCatching { json.decodeFromString<List<RecentProjectRecord>>(it) }.getOrDefault(emptyList())
            } ?: emptyList()
            val updated = (listOf(record) + current.filterNot { it.uriString == record.uriString }).take(12)
            prefs[recentKey] = json.encodeToString(updated)
        }
    }

    suspend fun clearHistory() {
        context.studioDataStore.edit { prefs ->
            prefs.remove(recentKey)
        }
    }
}
