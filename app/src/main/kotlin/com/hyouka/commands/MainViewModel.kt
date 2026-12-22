package com.hyouka.commands

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

data class SectionState(
    val section: Section,
    val entries: List<Entry> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val shell = ShellClient(app)

    var data by mutableStateOf(store.load())
        private set
    var status by mutableStateOf(shell.status())
        private set
    var command by mutableStateOf(data.lastCommand)
        private set
    var output by mutableStateOf("")
        private set
    var running by mutableStateOf(false)
        private set
    var sectionState by mutableStateOf<SectionState?>(null)
        private set

    private val messageChannel = Channel<String>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    private val onBinder = Shizuku.OnBinderReceivedListener { refresh() }
    private val onDead = Shizuku.OnBinderDeadListener { refresh() }
    private val onPermission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    init {
        Shizuku.addBinderReceivedListenerSticky(onBinder)
        Shizuku.addBinderDeadListener(onDead)
        Shizuku.addRequestPermissionResultListener(onPermission)
    }

    override fun onCleared() {
        Shizuku.removeBinderReceivedListener(onBinder)
        Shizuku.removeBinderDeadListener(onDead)
        Shizuku.removeRequestPermissionResultListener(onPermission)
        shell.close()
    }

    fun message(text: String) {
        messageChannel.trySend(text)
    }

    fun refresh() {
        status = shell.status()
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(4401) }.onFailure { message(it.message ?: "Request failed.") }
    }

    private fun update(new: AppData) {
        data = new
        store.save(new)
    }

    fun edit(text: String) {
        command = text
        update(data.copy(lastCommand = text.take(4096)))
    }

    fun setAppearance(theme: ThemeChoice, scale: Float) = update(data.copy(theme = theme, fontScale = scale))

    fun clearHistory() = update(data.copy(history = emptyList()))

    fun run() {
        val text = command.trim()
        if (text.isEmpty() || running) return
        running = true
        output = ""
        viewModelScope.launch {
            var exit = -1
            var cancelled = false
            output = try {
                val r = shell.run(text)
                exit = r.exitCode
                cancelled = r.cancelled
                listOfNotNull(
                    r.stdout.trimEnd().ifEmpty { null },
                    r.stderr.trimEnd().ifEmpty { null },
                    when {
                        r.cancelled -> "Command cancelled."
                        r.exitCode != 0 -> "Command failed with exit code ${r.exitCode}."
                        else -> null
                    },
                ).joinToString("\n")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: e.toString()
            }
            running = false
            val item = HistoryItem(text, output.take(4000), exit, cancelled)
            update(data.copy(history = (listOf(item) + data.history).take(20)))
            refresh()
        }
    }

    fun stop() {
        viewModelScope.launch { if (!shell.cancel()) message("Nothing to stop yet.") }
    }

    fun open(section: Section) {
        sectionState = SectionState(section)
        reload()
    }

    fun closeSection() {
        sectionState = null
    }

    fun reload() {
        val section = sectionState?.section ?: return
        sectionState = sectionState?.copy(loading = true, error = null)
        viewModelScope.launch {
            val next = try {
                val r = shell.run(section.listCommand)
                if (r.exitCode != 0 && r.stdout.isBlank()) {
                    SectionState(section, loading = false, error = failure(r))
                } else {
                    val entries = withContext(Dispatchers.Default) { parseEntries(section, r.stdout) }
                    SectionState(section, entries, loading = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SectionState(section, loading = false, error = e.message ?: e.toString())
            }
            // Ignore results for a section that was closed or replaced meanwhile.
            if (sectionState?.section == section) sectionState = next
        }
    }

    private fun failure(r: CommandResult) =
        r.stderr.trim().ifEmpty { r.stdout.trim() }.ifEmpty { "Command failed with exit code ${r.exitCode}." }

    /** Writes (value != null) or deletes a setting, then reads it back to verify. */
    fun change(section: Section, entry: Entry, value: String?) {
        if (section.isReadOnly(entry.key)) return message("ro.* properties are read-only.")
        viewModelScope.launch {
            try {
                val result = shell.run(
                    if (value == null) section.delete(entry.key) else section.put(entry.key, value)
                )
                if (result.exitCode != 0) return@launch message(failure(result))
                val check = shell.run(section.get(entry.key))
                if (check.exitCode != 0) return@launch message("Applied, but verification failed.")
                val actual = check.stdout.removeSuffix("\n")
                val verified =
                    if (value == null) actual.isEmpty() || (section != Section.PROP && actual == "null")
                    else actual == value
                message(if (verified) "Applied and verified." else "The system returned a different value.")
                val now = if (value == null && verified) "(deleted)" else actual
                if (now != entry.value) {
                    val record = Change(section.title, entry.key, entry.value, now)
                    update(data.copy(changes = (listOf(record) + data.changes).take(100)))
                }
                reload()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(e.message ?: e.toString())
            }
        }
    }

    private fun io(failure: String, block: () -> String) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching(block).getOrElse { "$failure: ${it.message}" }
            }
            message(text)
        }
    }

    fun saveOutput() {
        val content = output
        io("Save failed") {
            val name = "commands-${System.currentTimeMillis()}.txt"
            store.saveToDownloads(content, name, "text/plain")
            "Saved $name in Downloads."
        }
    }

    fun exportBackup() {
        val content = store.backup(data)
        io("Export failed") {
            val name = "commands-backup-${System.currentTimeMillis()}.json"
            store.saveToDownloads(content, name, "application/json")
            "Saved $name in Downloads."
        }
    }

    fun readBackup(uri: Uri, onReady: (AppData) -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { store.parseBackup(store.read(uri)) } }
                .onSuccess(onReady)
                .onFailure { message("Invalid backup: ${it.message}") }
        }
    }

    fun restore(backup: AppData) {
        update(backup)
        command = backup.lastCommand
        message("Preferences and history restored.")
    }
}
