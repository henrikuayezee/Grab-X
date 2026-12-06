package io.github.henrikuayezee.grab.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The user's explicit light/dark choice. Until they make one, the app follows the phone. */
enum class ThemeChoice { SYSTEM, LIGHT, DARK }

private val Context.store by preferencesDataStore("settings")

class Settings(private val context: Context) {
    private val themeKey = stringPreferencesKey("theme")
    private val importedKey = booleanPreferencesKey("legacy_imported")
    private val dynamicKey = booleanPreferencesKey("dynamic_color")
    private val libraryListKey = booleanPreferencesKey("library_list")

    val theme: Flow<ThemeChoice> = context.store.data.map {
        when (it[themeKey]) {
            "light" -> ThemeChoice.LIGHT
            "dark" -> ThemeChoice.DARK
            else -> ThemeChoice.SYSTEM
        }
    }

    suspend fun setTheme(choice: ThemeChoice) {
        context.store.edit {
            if (choice == ThemeChoice.SYSTEM) it.remove(themeKey) else it[themeKey] = choice.name.lowercase()
        }
    }

    /** Colours taken from the wallpaper (Android 12+). On by default. */
    val dynamicColor: Flow<Boolean> = context.store.data.map { it[dynamicKey] ?: true }

    suspend fun setDynamicColor(on: Boolean) {
        context.store.edit { it[dynamicKey] = on }
    }

    /** Library shown as a compact list instead of the thumbnail grid. Grid by default. */
    val libraryAsList: Flow<Boolean> = context.store.data.map { it[libraryListKey] ?: false }

    suspend fun setLibraryAsList(on: Boolean) {
        context.store.edit { it[libraryListKey] = on }
    }

    suspend fun legacyImported(): Boolean = context.store.data.first()[importedKey] == true

    suspend fun markLegacyImported() {
        context.store.edit { it[importedKey] = true }
    }
}
