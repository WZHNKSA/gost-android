package org.mingy.gost

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun ConfigLogScreen(name: String, store: ConfigLogs?, modifier: Modifier, export: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    var paused by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val context = LocalContext.current
    var fileMode by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var fileText by remember { mutableStateOf("") }
    var fileError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(name, fileMode, reload) {
        if (!fileMode) return@LaunchedEffect
        loading = true
        fileText = ""
        fileError = null
        try {
            fileText = withContext(Dispatchers.IO) { ConfigFileTail.read(Commons.getDir(context), name) }
        } catch (e: IOException) { fileError = e.message ?: context.getString(R.string.log_file_failed) }
          catch (_: SecurityException) { fileError = context.getString(R.string.log_file_failed) }
        finally { loading = false }
    }
    LaunchedEffect(name, store, owner, paused, fileMode) {
        if (store == null || paused || fileMode) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var version = -1L
            while (isActive) {
                store.read(name, version)?.let { snap ->
                    version = snap.version
                    text = snap.text
                }
                delay(500)
            }
        }
    }
    val displayed = if (fileMode) fileText else text
    val newestFirst = remember(displayed) {
        if (displayed.isEmpty()) emptyList() else displayed.trimEnd('\n', '\r').lines().takeLast(500).asReversed()
    }
    Column(modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !fileMode, onClick = { fileMode = false }, label = { Text(stringResource(R.string.console_source)) })
            FilterChip(selected = fileMode, onClick = { fileMode = true }, label = { Text(stringResource(R.string.file_source)) })
        }
        Text(stringResource(if (fileMode) R.string.log_file_hint else R.string.log_hint), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            if (fileMode) TextButton(enabled = !loading, onClick = { reload++ }) {
                Text(stringResource(R.string.log_refresh))
            } else TextButton(enabled = store != null, onClick = { paused = !paused }) {
                Text(stringResource(if (paused) R.string.log_resume else R.string.log_pause))
            }
            TextButton(enabled = displayed.isNotEmpty(), onClick = {
                val clip = ClipData.newPlainText(name, displayed)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                }
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
            }) {
                Text(stringResource(R.string.copy))
            }
            TextButton(enabled = displayed.isNotEmpty(), onClick = { export(displayed) }) {
                Text(stringResource(R.string.log_export))
            }
            if (!fileMode) TextButton(enabled = store != null, onClick = { store?.clear(name); text = "" }) {
                Text(stringResource(R.string.deleteButton))
            }
        }
        if (fileMode && loading) LinearProgressIndicator() else if (fileMode && fileError != null) {
            Text(fileError.orEmpty())
        } else if (newestFirst.isEmpty()) Text(stringResource(R.string.no_log)) else LazyColumn {
            items(newestFirst) { line ->
                SelectionContainer { Text(line.take(4096), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        }
    }
}
