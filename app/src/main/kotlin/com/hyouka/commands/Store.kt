package com.hyouka.commands

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject

enum class ThemeChoice { dark, light, system }

data class HistoryItem(
    val command: String,
    val output: String,
    val exitCode: Int,
    val cancelled: Boolean,
    val timestamp: String = LocalDateTime.now().toString(),
)

data class Change(
    val section: String,
    val key: String,
    val previousValue: String,
    val currentValue: String,
    val timestamp: String = LocalDateTime.now().toString(),
)

data class AppData(
    val theme: ThemeChoice = ThemeChoice.dark,
    val fontScale: Float = 1f,
    val lastCommand: String = "",
    val history: List<HistoryItem> = emptyList(),
    val changes: List<Change> = emptyList(),
)

private const val MAX_BACKUP_BYTES = 512 * 1024

/** Same preference file, keys and backup schema as the previous release. */
class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("commands_app_preferences", Context.MODE_PRIVATE)

    fun load() = AppData(
        theme = ThemeChoice.entries.find { it.name == prefs.getString("themeMode", null) } ?: ThemeChoice.dark,
        fontScale = prefs.getFloat("fontScale", 1f).coerceIn(0.85f, 1.4f),
        lastCommand = prefs.getString("lastCommand", "").orEmpty(),
        history = runCatching { history(JSONArray(prefs.getString("historyJson", "[]"))) }.getOrDefault(emptyList()),
        changes = runCatching { changes(JSONArray(prefs.getString("changesJson", "[]"))) }.getOrDefault(emptyList()),
    )

    fun save(data: AppData) {
        prefs.edit()
            .putString("themeMode", data.theme.name)
            .putFloat("fontScale", data.fontScale)
            .putString("lastCommand", data.lastCommand.take(4096))
            .putString("historyJson", json(data.history).toString())
            .putString("changesJson", changesJson(data.changes).toString())
            .apply()
    }

    fun backup(data: AppData): String = JSONObject()
        .put("schemaVersion", 1)
        .put("createdAt", LocalDateTime.now().toString())
        .put("themeMode", data.theme.name)
        .put("fontScale", data.fontScale.toDouble())
        .put("lastCommand", data.lastCommand)
        .put("history", json(data.history))
        .put("changes", changesJson(data.changes))
        .toString()

    fun parseBackup(content: String): AppData {
        val root = JSONObject(content)
        require(root.getInt("schemaVersion") == 1) { "Unsupported backup version." }
        val history = root.getJSONArray("history")
        val changes = root.getJSONArray("changes")
        require(history.length() <= 20 && changes.length() <= 100) { "Backup has too many items." }
        val scale = root.getDouble("fontScale").toFloat()
        require(scale.isFinite()) { "Invalid text size." }
        return AppData(
            ThemeChoice.valueOf(root.getString("themeMode")),
            scale.coerceIn(0.85f, 1.4f),
            root.optString("lastCommand").take(4096),
            history(history),
            changes(changes),
        )
    }

    fun read(uri: Uri): String {
        val input = context.contentResolver.openInputStream(uri) ?: error("Unable to open the file.")
        return input.use {
            val bytes = it.readNBytes(MAX_BACKUP_BYTES + 1)
            require(bytes.size <= MAX_BACKUP_BYTES) { "Backup exceeds the 512 KiB limit." }
            bytes.decodeToString()
        }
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

    private fun history(array: JSONArray) = array.objects {
        HistoryItem(
            it.optString("command").take(4096),
            it.optString("output").take(4000),
            it.optInt("exitCode", -1),
            it.optBoolean("cancelled"),
            it.optString("timestamp"),
        )
    }.take(20)

    private fun changes(array: JSONArray) = array.objects {
        Change(
            it.optString("section"),
            it.optString("key"),
            it.optString("previousValue"),
            it.optString("currentValue"),
            it.optString("timestamp"),
        )
    }.take(100)

    private fun json(items: List<HistoryItem>) = JSONArray(items.map {
        JSONObject().put("command", it.command).put("output", it.output).put("exitCode", it.exitCode)
            .put("cancelled", it.cancelled).put("timestamp", it.timestamp)
    })

    private fun changesJson(items: List<Change>) = JSONArray(items.map {
        JSONObject().put("section", it.section).put("key", it.key).put("previousValue", it.previousValue)
            .put("currentValue", it.currentValue).put("timestamp", it.timestamp)
    })
}
