package org.moqui.mrfinance

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.text.DateFormat
import java.util.Date

/** This lives only inside the authenticated envelope. Each view keeps its last complete read. */
internal data class Dashboard(val savedAt: Long, val accounts: List<Account>, val rows: List<Entry>) {
    fun label() = "Saved " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(savedAt))
    fun save(state: JsonObject, book: String) {
        require(state.has(book))
        state.add("dashboard:$book", codec.toJsonTree(this))
    }
    companion object {
        private val codec = Gson()
        fun read(state: JsonObject, book: String): Dashboard? {
            if (!state.has(book)) return null
            return runCatching { codec.fromJson(state.get("dashboard:$book"),Dashboard::class.java) }.getOrNull()
        }
        fun clear(state: JsonObject, book: String) { state.remove("dashboard:$book") }
    }
}
