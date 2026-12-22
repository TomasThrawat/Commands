package com.hyouka.commands

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

@Composable
fun CommandsApp(model: MainViewModel) {
    val dark = when (model.data.theme) {
        ThemeChoice.dark -> true
        ThemeChoice.light -> false
        ThemeChoice.system -> isSystemInDarkTheme()
    }
    val back = if (dark) Color.Black else Color.White
    val fore = if (dark) Color.White else Color.Black
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = fore, onPrimary = back, secondary = fore, onSecondary = back,
        background = back, onBackground = fore, surface = back, onSurface = fore,
        onSurfaceVariant = fore, surfaceContainer = back, surfaceContainerHigh = back,
        surfaceContainerHighest = back, outline = fore,
    )
    val activity = LocalContext.current as ComponentActivity
    LaunchedEffect(dark) {
        val style =
            if (dark) SystemBarStyle.dark(Color.Transparent.toArgb())
            else SystemBarStyle.light(Color.Transparent.toArgb(), Color.Transparent.toArgb())
        activity.enableEdgeToEdge(style, style)
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * model.data.fontScale)
    ) {
        MaterialTheme(colorScheme = colors) { Home(model) }
    }
}

private enum class Sheet { NONE, PREFERENCES, HISTORY, DIAGNOSTICS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(model: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var menu by remember { mutableStateOf(false) }
    var sectionMenu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var backup by remember { mutableStateOf<AppData?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.readBackup(uri) { backup = it }
    }
    LaunchedEffect(Unit) { model.messages.collect { snackbar.showSnackbar(it) } }
    val status = model.status

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(title = { Text("Commands") }, actions = {
                TextButton(onClick = { menu = true }) { Text("Menu") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    fun pick(action: () -> Unit) = { menu = false; action() }
                    Item("App preferences", pick { sheet = Sheet.PREFERENCES })
                    Item("Command history", pick { sheet = Sheet.HISTORY })
                    Item("Export backup", pick(model::exportBackup))
                    Item("Import backup", pick { picker.launch(arrayOf("application/json")) })
                    Item("Shizuku diagnostics", pick { model.refresh(); sheet = Sheet.DIAGNOSTICS })
                }
            })
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!status.ready) {
                Text(status.message)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.running) OutlinedButton(model::requestPermission) { Text("Grant") }
                    OutlinedButton(model::refresh) { Text("Refresh") }
                }
            }
            Box {
                OutlinedButton(
                    onClick = { sectionMenu = true },
                    enabled = status.ready && !model.running,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Choose settings section") }
                DropdownMenu(sectionMenu, onDismissRequest = { sectionMenu = false }) {
                    Section.entries.forEach {
                        Item(it.title) { sectionMenu = false; model.open(it) }
                    }
                }
            }
            HorizontalDivider()
            OutlinedTextField(
                value = model.command,
                onValueChange = model::edit,
                modifier = Modifier.fillMaxWidth(),
                enabled = !model.running,
                placeholder = { Text("Enter a shell command") },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                maxLines = 5,
            )
            OutlinedButton(
                onClick = {
                    when {
                        model.running -> model.stop()
                        requiresConfirmation(model.command) -> confirm = true
                        else -> model.run()
                    }
                },
                enabled = model.running || (status.ready && model.command.isNotBlank()),
                modifier = Modifier.align(Alignment.End),
            ) { Text(if (model.running) "Stop" else "Run") }
            HorizontalDivider()
            Text("Output", style = MaterialTheme.typography.titleMedium)
            if (model.running) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.fillMaxWidth().height(260.dp).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(model.output, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
            }
            OutlinedButton(
                onClick = model::saveOutput,
                enabled = model.output.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save output") }
        }
    }

    if (confirm) Confirm(
        "Confirm command",
        "This command can change device settings or remove data.\n\n${model.command}",
        "Run command",
        onDismiss = { confirm = false },
    ) { model.run() }

    backup?.let { data ->
        Confirm(
            "Restore app backup?",
            "${data.history.size} history items. This replaces app preferences and history only.",
            "Restore",
            onDismiss = { backup = null },
        ) { model.restore(data) }
    }

    when (sheet) {
        Sheet.NONE -> Unit
        Sheet.PREFERENCES -> Preferences(model) { sheet = Sheet.NONE }
        Sheet.HISTORY -> History(model) { sheet = Sheet.NONE }
        Sheet.DIAGNOSTICS -> Info("Shizuku diagnostics", { sheet = Sheet.NONE }) {
            Text(
                "Installed: ${yes(status.installed)}\nService running: ${yes(status.running)}\n" +
                    "Permission granted: ${yes(status.permission)}\n" +
                    "UserService connected: ${yes(status.connected)}\n\n${status.message}"
            )
        }
    }

    model.sectionState?.let { SectionDialog(model, it, snackbar) }
}

private fun yes(value: Boolean) = if (value) "Yes" else "No"

@Composable
private fun Item(text: String, onClick: () -> Unit) = DropdownMenuItem(text = { Text(text) }, onClick = onClick)

@Composable
private fun Confirm(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton({ onDismiss(); onConfirm() }) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Info(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = content,
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

@Composable
private fun Preferences(model: MainViewModel, onDismiss: () -> Unit) {
    var theme by remember { mutableStateOf(model.data.theme) }
    var scale by remember { mutableFloatStateOf(model.data.fontScale) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("App preferences") },
        text = {
            Column {
                ThemeChoice.entries.forEach { choice ->
                    Row(
                        Modifier.fillMaxWidth().clickable { theme = choice },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(theme == choice, onClick = { theme = choice })
                        Text(choice.name.replaceFirstChar { it.uppercase() })
                    }
                }
                Text("Text size: ${(scale * 100).roundToInt()}%")
                Slider(scale, { scale = it }, valueRange = 0.85f..1.4f, steps = 10)
            }
        },
        confirmButton = { TextButton({ model.setAppearance(theme, scale); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun History(model: MainViewModel, onDismiss: () -> Unit) {
    var clearing by remember { mutableStateOf(false) }
    val history = model.data.history
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Command history") },
        text = {
            if (history.isEmpty()) Text("No commands saved yet.")
            else LazyColumn {
                items(history) { item ->
                    val result = when {
                        item.cancelled -> "Cancelled"
                        item.exitCode == 0 -> "Success"
                        else -> "Exit ${item.exitCode}"
                    }
                    Column(
                        Modifier.fillMaxWidth().clickable(enabled = !model.running) {
                            model.edit(item.command)
                            model.message("Command loaded. Review it before running.")
                            onDismiss()
                        }.padding(vertical = 8.dp)
                    ) {
                        Text(item.command, maxLines = 2, fontFamily = FontFamily.Monospace)
                        Text("${item.timestamp.replace('T', ' ').substringBefore('.')} · $result", fontSize = 11.sp)
                        Text(item.output, maxLines = 2, fontSize = 11.sp)
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        dismissButton = {
            if (history.isNotEmpty()) TextButton({ clearing = true }) { Text("Clear history") }
        },
    )
    if (clearing) Confirm(
        "Clear command history?",
        "This removes the saved history from this device.",
        "Clear",
        onDismiss = { clearing = false },
        onConfirm = model::clearHistory,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SectionDialog(model: MainViewModel, state: SectionState, snackbar: SnackbarHostState) {
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Entry?>(null) }
    var deleting by remember { mutableStateOf<Entry?>(null) }
    val section = state.section
    val visible = remember(state.entries, query) {
        state.entries.filter { it.key.contains(query, true) || it.value.contains(query, true) }
    }
    Dialog(model::closeSection, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(section.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(model::reload, enabled = !state.loading) { Text("Refresh") }
                    TextButton(model::closeSection) { Text("Close") }
                }
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Search by key or value") }, singleLine = true,
                )
                Text("Tap to edit · Long-press to delete · ${visible.size} results", fontSize = 11.sp)
                // The home snackbar sits behind this full-screen dialog, so show it here too.
                SnackbarHost(snackbar)
                when {
                    state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.error != null -> Text(state.error)
                    visible.isEmpty() -> Text("No matching values.")
                    else -> LazyColumn(Modifier.weight(1f)) {
                        items(visible) { entry ->
                            val change = model.data.changes.firstOrNull {
                                it.section == section.title && it.key == entry.key
                            }
                            Column(
                                Modifier.fillMaxWidth().combinedClickable(
                                    onClick = { editing = entry },
                                    onLongClick = {
                                        if (section.isReadOnly(entry.key)) model.message("ro.* properties are read-only.")
                                        else deleting = entry
                                    },
                                ).padding(vertical = 8.dp)
                            ) {
                                Text(entry.key, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                Text(entry.value.ifEmpty { "(empty)" }, fontSize = 12.sp)
                                if (change != null) {
                                    Text("Before: ${change.previousValue} → Now: ${change.currentValue}", fontSize = 10.sp)
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
    editing?.let { entry ->
        var value by remember(entry) { mutableStateOf(entry.value) }
        val readOnly = section.isReadOnly(entry.key)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(entry.key) },
            text = {
                OutlinedTextField(value, { value = it }, readOnly = readOnly, maxLines = 8)
            },
            confirmButton = {
                if (!readOnly) TextButton({ model.change(section, entry, value); editing = null }) { Text("Apply") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { entry ->
        Confirm(
            "Delete setting?",
            "Delete \"${entry.key}\" from ${section.title}?",
            "Delete",
            onDismiss = { deleting = null },
        ) { model.change(section, entry, null) }
    }
}
