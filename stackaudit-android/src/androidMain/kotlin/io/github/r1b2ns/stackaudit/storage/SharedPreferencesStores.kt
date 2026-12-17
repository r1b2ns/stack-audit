package io.github.r1b2ns.stackaudit.storage

import android.content.SharedPreferences
import io.github.r1b2ns.stackaudit.StackAudit
import io.github.r1b2ns.stackaudit.StorageBrowser
import io.github.r1b2ns.stackaudit.StorageEditor
import io.github.r1b2ns.stackaudit.StorageEntry
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class SharedPreferencesStores : StorageEditor, StorageBrowser {
    private val stores = ConcurrentHashMap<String, SharedPreferences>()

    fun add(
        name: String,
        preferences: SharedPreferences,
    ) {
        stores[name] = preferences
    }

    override fun stores(): List<String> = stores.keys.sorted()

    override fun entries(store: String): List<StorageEntry> {
        val preferences = stores[store] ?: return emptyList()
        return preferences.all
            .entries
            .sortedBy { it.key }
            .mapNotNull { (key, value) ->
                value?.let { StorageEntry(key, AuditedSharedPreferences.describe(it).orEmpty(), AuditedSharedPreferences.typeOf(it)) }
            }
    }

    override fun canEdit(
        store: String,
        key: String,
    ): Boolean {
        val preferences = stores[store] ?: return false
        return isEditable(preferences.all[key])
    }

    override fun write(
        store: String,
        key: String,
        value: String,
    ): Boolean {
        val preferences = stores[store] ?: return false
        val current = preferences.all[key]
        if (!isEditable(current)) return false
        val editor = preferences.edit()
        val text = value.trim()
        when (current) {
            null, is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, parseBoolean(text) ?: return false)
            is Int -> editor.putInt(key, text.toIntOrNull() ?: return false)
            is Long -> editor.putLong(key, text.toLongOrNull() ?: return false)
            is Float -> editor.putFloat(key, text.toFloatOrNull() ?: return false)
            else -> return false
        }
        editor.apply()
        return true
    }

    companion object {
        const val SOURCE = "shared_preferences"

        private val registered = AtomicBoolean(false)

        val shared: SharedPreferencesStores = SharedPreferencesStores()

        fun track(
            name: String,
            preferences: SharedPreferences,
        ) {
            shared.add(name, preferences)
            if (registered.compareAndSet(false, true)) {
                StackAudit.registerStorageEditor(SOURCE, shared)
                StackAudit.registerStorageBrowser(SOURCE, shared)
            }
        }

        fun isEditable(current: Any?): Boolean = current == null || current is String || current is Boolean || current is Int || current is Long || current is Float

        fun parseBoolean(text: String): Boolean? =
            when (text.lowercase()) {
                "true", "yes", "1" -> true
                "false", "no", "0" -> false
                else -> null
            }
    }
}
