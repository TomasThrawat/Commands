package com.hyouka.commands

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject

data class Change(
    val section: String,
    val key: String,
    val previousValue: String,
    val currentValue: String,
    val timestamp: String = LocalDateTime.now().toString(),
)

data class AppData(
    val lastCommand: String = "",
    val changes: List<Change> = emptyList(),
)

/** Same preference file and keys as the previous release. */
class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("commands_app_preferences", Context.MODE_PRIVATE)

    fun load() = AppData(
        lastCommand = prefs.getString("lastCommand", "").orEmpty(),
        changes = runCatching { changes(JSONArray(prefs.getString("changesJson", "[]"))) }.getOrDefault(emptyList()),
    )

    fun save(data: AppData) {
        prefs.edit()
            .putString("lastCommand", data.lastCommand.take(4096))
            .putString("changesJson", changesJson(data.changes).toString())
            // Drop values left behind by the removed menu features.
            .remove("historyJson").remove("themeMode").remove("fontScale")
            .apply()
    }

    /** Writes a new file in Downloads; existing files are never deleted. */
    fun saveToDownloads(content: String, name: String, mime: String) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Unable to create $name.")
        try {
            val output = resolver.openOutputStream(uri) ?: error("Unable to open $name.")
            output.use { it.write(content.toByteArray()) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun <T> JSONArray.objects(map: (JSONObject) -> T) = (0 until length()).map { map(getJSONObject(it)) }

    private fun changes(array: JSONArray) = array.objects {
        Change(
            it.optString("section"),
            it.optString("key"),
            it.optString("previousValue"),
            it.optString("currentValue"),
            it.optString("timestamp"),
        )
    }.take(100)

    private fun changesJson(items: List<Change>) = JSONArray(items.map {
        JSONObject().put("section", it.section).put("key", it.key).put("previousValue", it.previousValue)
            .put("currentValue", it.currentValue).put("timestamp", it.timestamp)
    })
}
