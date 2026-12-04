package org.mingy.gost

import androidx.activity.compose.BackHandler
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import android.widget.Toast
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.mingy.gost.ui.theme.GostTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


// Keep the user-selected snapshot across rotation, but never put logs in savedInstanceState.
class PendingLogExport : ViewModel() { var text: String? = null }

class MainActivity : ComponentActivity() {
    private val pendingExport by lazy { ViewModelProvider(this)[PendingLogExport::class.java] }
    private val saveLog = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val snapshot = pendingExport.text
        pendingExport.text = null
        if (uri != null) lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                if (snapshot == null) false else try {
                    contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(snapshot.toByteArray(Charsets.UTF_8))
                    } != null
                } catch (_: IOException) { false } catch (_: SecurityException) { false }
            }
            Toast.makeText(this@MainActivity, if (ok) R.string.log_saved else R.string.log_save_failed, Toast.LENGTH_LONG).show()
        }
    }

    private val isStartup = MutableStateFlow(false)
    private val gostConfigList = MutableStateFlow<List<GostConfig>>(emptyList())

    private lateinit var preferences: SharedPreferences

    private var boundService by mutableStateOf<ShellService?>(null)
    private var bindingRegistered = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, binder: IBinder) {
            boundService = (binder as ShellService.LocalBinder).getService()
        }
        override fun onServiceDisconnected(className: ComponentName) { boundService = null }
    }

    private val configActivityLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { activityResult ->
            updateConfigList()
        }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        preferences = getSharedPreferences("data", MODE_PRIVATE)
        isStartup.value = preferences.getBoolean(PreferencesKey.AUTO_START, false)

        checkConfig();
        updateConfigList()
        checkNotificationPermission()
        createBGNotificationChannel()

        enableEdgeToEdge()
        setContent {
            GostTheme {
                var selected by rememberSaveable { mutableStateOf<String?>(null) }
                val name = selected
                val service = boundService
                BackHandler(enabled = name != null) { selected = null }
                Scaffold(topBar = {
                    TopAppBar(title = { Text(if (name == null) "${getString(R.string.gost_for_android)} - ${BuildConfig.VERSION_NAME}/${BuildConfig.GostVersion}" else name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        navigationIcon = {
                            if (name != null) TextButton(onClick = { selected = null }) {
                                Text(stringResource(R.string.log_back))
                            }
                        })
                }) { padding ->
                    if (name == null) {
                        Box(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
                            MainContent(service) { selected = it }
                        }
                    } else {
                        key(name, service) {
                            ConfigLogScreen(name, service?.configLogs, Modifier.padding(padding)) { snapshot ->
                                pendingExport.text = snapshot
                                saveLog.launch("$name.log.txt")
                            }
                        }
                    }
                }
            }
        }
        bindingRegistered = bindService(Intent(this, ShellService::class.java), connection, BIND_AUTO_CREATE)
    }

    @Composable
    private fun MainContent(service: ShellService?, openLogs: (String) -> Unit) {
        val gostConfigList by gostConfigList.collectAsStateWithLifecycle(emptyList())
        val running = service?.processThreads?.collectAsStateWithLifecycle()?.value.orEmpty()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            if (gostConfigList.isEmpty()) {
                Text(
                    stringResource(R.string.no_config),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
            }
            if (gostConfigList.isNotEmpty()) {
                Text("Gost", style = MaterialTheme.typography.titleLarge)
            }
            gostConfigList.forEach { config ->
                GostConfigItem(config, config in running, service != null) { openLogs(config.fileName) }
            }
            HorizontalDivider(thickness = 2.dp, modifier = Modifier.padding(vertical = 16.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.auto_start_switch))
                Switch(checked = isStartup.collectAsStateWithLifecycle(false).value,
                    onCheckedChange = {
                        val editor = preferences.edit()
                        editor.putBoolean(PreferencesKey.AUTO_START, it)
                        editor.apply()
                        isStartup.value = it
                    })
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceAround,
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(onClick = {
                    startConfigActivity()
                }) { Text(stringResource(R.string.addConfigButton)) }
                Button(onClick = {
                    startActivity(Intent(this@MainActivity, AboutActivity::class.java))
                }) { Text(stringResource(R.string.aboutButton)) }
            }
        }
    }

    @Composable
    private fun GostConfigItem(config: GostConfig, isRunning: Boolean, connected: Boolean, openLogs: () -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = openLogs, modifier = Modifier.weight(1f)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(config.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.config_log), style = MaterialTheme.typography.labelSmall)
                }
            }
            IconButton(
                onClick = { startConfigActivity(config) },
                enabled = connected && !isRunning
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_pencil_24dp),
                    contentDescription = "编辑"
                )
            }
            IconButton(
                onClick = { deleteConfig(config) },
                enabled = connected && !isRunning,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_baseline_delete_24),
                    contentDescription = "删除"
                )
            }
            Switch(enabled = connected, checked = isRunning, onCheckedChange = {
                if (it) (startShell(config)) else (stopShell(config))
            })
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (bindingRegistered) {
            unbindService(connection)
            bindingRegistered = false
            boundService = null
        }
    }

    fun checkConfig() {
        val configDir = Commons.getDir(this)
        if (configDir.exists() && !configDir.isDirectory) {
            configDir.delete()
        }
        if (!configDir.exists()) configDir.mkdirs()
    }

    private fun deleteConfig(config: GostConfig) {
        val file = config.getFile(this)
        if (file.name == config.fileName && file.name.endsWith(".launch") && file.isFile) {
            if (file.delete()) boundService?.configLogs?.clear(config.fileName)
        }
        updateConfigList()
    }

    private fun startConfigActivity() {
        val currentDate = Date()
        val formatter = SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", Locale.getDefault())
        val formattedDateTime = formatter.format(currentDate)
        val fileName = "$formattedDateTime.launch"
        val config = GostConfig(fileName)
        val file = config.getFile(this)
        file.writeBytes(resources.assets.open(BuildConfig.GostConfigFileName).readBytes())
        startConfigActivity(config)
    }

    private fun startConfigActivity(config: GostConfig) {
        val intent = Intent(this, ConfigActivity::class.java)
        intent.putExtra(IntentExtraKey.GostConfig, config)
        configActivityLauncher.launch(intent)
    }

    private fun startShell(config: GostConfig) {
        val intent = Intent(this, ShellService::class.java)
        intent.setAction(ShellServiceAction.START)
        intent.putExtra(IntentExtraKey.GostConfig, arrayListOf(config))
        startService(intent)
    }

    private fun stopShell(config: GostConfig) {
        val intent = Intent(this, ShellService::class.java)
        intent.setAction(ShellServiceAction.STOP)
        intent.putExtra(IntentExtraKey.GostConfig, arrayListOf(config))
        startService(intent)
    }

    private fun checkNotificationPermission() {
        val requestPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            if (isGranted) {
                // Permission is granted. Continue the action or workflow in your
                // app.
            } else {
                // Explain to the user that the feature is unavailable because the
                // feature requires a permission that the user has denied. At the
                // same time, respect the user's decision. Don't link to system
                // settings in an effort to convince the user to change their
                // decision.
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun createBGNotificationChannel() {
        // Create the NotificationChannel, but only on API 26+ because
        // the NotificationChannel class is new and not in the support library
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = getString(R.string.notification_channel_name)
            val descriptionText = getString(R.string.notification_channel_desc)
            val importance = NotificationManager.IMPORTANCE_MIN
            val channel = NotificationChannel("shell_bg", name, importance).apply {
                description = descriptionText
            }
            // Register the channel with the system
            val notificationManager: NotificationManager =
                getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun updateConfigList() {
        val previous = gostConfigList.value
        gostConfigList.value = Commons.getDir(this).listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".launch") }
            .sortedBy { it.name }
            .map { GostConfig(it.name) }
        (previous - gostConfigList.value.toSet()).forEach { boundService?.configLogs?.clear(it.fileName) }
        // 检查自启动列表中是否含有已经删除的配置
        val autoStartList =
            preferences.getStringSet(PreferencesKey.AUTO_START_GOST_LIST, emptySet())?.filter {
                gostConfigList.value.contains(
                    GostConfig(it)
                )
            }
        with(preferences.edit()) {
            putStringSet(PreferencesKey.AUTO_START_GOST_LIST, autoStartList?.toSet())
            apply()
        }
    }
}