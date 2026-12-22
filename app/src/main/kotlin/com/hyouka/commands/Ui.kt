package com.hyouka.commands

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CommandsApp(model: MainViewModel) {
    val colors = darkColorScheme(
        primary = Color.White, onPrimary = Color.Black, secondary = Color.White, onSecondary = Color.Black,
        background = Color.Black, onBackground = Color.White, surface = Color.Black, onSurface = Color.White,
        onSurfaceVariant = Color.White, surfaceContainer = Color.Black, surfaceContainerHigh = Color.Black,
        surfaceContainerHighest = Color.Black, outline = Color.White,
    )
    MaterialTheme(colorScheme = colors) { Home(model) }
}

/** Keeps typed and shown text left-to-right, even on an Arabic phone or with Arabic input. */
private val ltr = TextStyle(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(model: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    var sectionMenu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { model.messages.collect { snackbar.showSnackbar(it) } }
    val status = model.status
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Commands") }) },
        bottomBar = {
            OutlinedButton(
                onClick = model::saveOutput,
                enabled = model.output.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text("Save output") }
        },
    ) { padding ->
        // Triggers only when the page is already scrolled to the top.
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    model.refresh()
                    delay(500)
                    refreshing = false
                }
            },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
        Column(
            Modifier.fillMaxSize().imePadding()
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!status.ready) {
                Text(status.message)
                if (status.running) OutlinedButton(model::requestPermission) { Text("Grant") }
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
                textStyle = LocalTextStyle.current.merge(ltr).copy(fontFamily = FontFamily.Monospace),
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
                    Text(model.output, Modifier.fillMaxWidth(), style = ltr, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
            }
        }
        }
    }

    if (confirm) Confirm(
        "Confirm command",
        "This command can change device settings or remove data.\n\n${model.command}",
        "Run command",
        onDismiss = { confirm = false },
    ) { model.run() }

    model.sectionState?.let { SectionDialog(model, it, snackbar) }
}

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

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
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
                    TextButton(model::closeSection) { Text("Close") }
                }
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth(),
                    placeholder = { Text("Search by key or value") }, singleLine = true,
                    textStyle = LocalTextStyle.current.merge(ltr),
                )
                Text("Tap to edit · Long-press to delete · ${visible.size} results", fontSize = 11.sp)
                // The home snackbar sits behind this full-screen dialog, so show it here too.
                SnackbarHost(snackbar)
                PullToRefreshBox(
                    isRefreshing = state.loading,
                    onRefresh = model::reload,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) {
                    // Messages are list items so that pulling also works on an error or empty list.
                    LazyColumn(Modifier.fillMaxSize()) {
                        val note = when {
                            state.error != null -> state.error
                            !state.loading && visible.isEmpty() -> "No matching values."
                            else -> null
                        }
                        if (note != null) item { Text(note) }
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
                                Text(entry.key, style = ltr, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                Text(entry.value.ifEmpty { "(empty)" }, style = ltr, fontSize = 12.sp)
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
                OutlinedTextField(
                    value, { value = it }, readOnly = readOnly, maxLines = 8,
                    textStyle = LocalTextStyle.current.merge(ltr),
                )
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
