package com.xeq.app.data

import com.xeq.app.model.AppState
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Tiny JSON store in the app private storage. No database, no dependencies at runtime. */
class Store(private val file: File) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    fun load(): AppState {
        return try {
            if (!file.exists()) {
                val initial = AppState()
                save(initial)
                return initial
            }
            json.decodeFromString<AppState>(file.readText())
        } catch (_: Throwable) {
            AppState()
        }
    }

    fun save(state: AppState) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(state))
        } catch (_: Throwable) {
        }
    }

    /** Same JSON, for export/import through the storage framework. */
    fun encode(state: AppState): String = json.encodeToString(state)

    /** Null when the text is not a valid Xeq state. */
    fun decode(text: String): AppState? = try {
        json.decodeFromString<AppState>(text)
    } catch (_: Throwable) {
        null
    }
}
