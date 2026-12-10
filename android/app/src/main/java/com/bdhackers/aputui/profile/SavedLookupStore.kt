package com.bdhackers.aputui.profile

import android.content.Context

data class SavedIntake(val code: String, val group: String?)

/** Stores only public intake codes the student chose to keep. No credentials or tokens. */
interface SavedLookupStore {
    fun load(): List<SavedIntake>
    fun save(code: String, group: String?)
    fun remove(code: String)
    fun clear()
}

class SharedPreferencesSavedLookupStore(context: Context) : SavedLookupStore {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun load(): List<SavedIntake> =
        preferences.getString(KEY, "").orEmpty()
            .split(ENTRY_SEPARATOR)
            .mapNotNull { entry -> decode(entry) }

    override fun save(code: String, group: String?) {
        val value = code.trim().uppercase()
        if (value.isBlank()) return
        val next = load().filterNot { intakeKey(it.code) == intakeKey(value) }.toMutableList()
        next += SavedIntake(value, group?.takeIf { it.isNotBlank() })
        write(next.takeLast(HISTORY_LIMIT))
    }

    override fun remove(code: String) {
        val value = code.trim().uppercase()
        write(load().filterNot { intakeKey(it.code) == intakeKey(value) })
    }

    override fun clear() = write(emptyList())

    private fun write(entries: List<SavedIntake>) {
        preferences.edit().putString(KEY, entries.joinToString(ENTRY_SEPARATOR) { encode(it) }).apply()
    }

    private fun decode(entry: String): SavedIntake? {
        val parts = entry.split(FIELD_SEPARATOR, limit = 2)
        val code = parts.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return SavedIntake(code, parts.getOrNull(1)?.takeIf { it.isNotBlank() })
    }

    private fun encode(entry: SavedIntake): String =
        entry.code + FIELD_SEPARATOR + entry.group.orEmpty()

    private companion object {
        const val PREFERENCES = "apchase_saved_lookups"
        const val KEY = "intakes"
        const val HISTORY_LIMIT = 5
        const val ENTRY_SEPARATOR = ";"
        const val FIELD_SEPARATOR = "|"
    }
}
