package org.mingy.gost

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.nio.charset.Charset
import java.util.Random


class ShellService : LifecycleService() {
    private val _processThreads = MutableStateFlow(mutableMapOf<GostConfig, ShellThread>())
    val processThreads = _processThreads.asStateFlow()

    val configLogs = ConfigLogs()
    private val main = Handler(Looper.getMainLooper())

    // Binder given to clients
    private val binder = LocalBinder()

    // Random number generator
    private val mGenerator = Random()

    /** method for clients  */
    val randomNumber: Int
        get() = mGenerator.nextInt(100)

    /**
     * Class used for the client Binder.  Because we know this service always
     * runs in the same process as its clients, we don't need to deal with IPC.
     */
    inner class LocalBinder : Binder(), IBinder {
        // Return this instance of LocalService so clients can call public methods
        fun getService(): ShellService = this@ShellService
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        var gostConfig: ArrayList<GostConfig>? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.extras?.getParcelableArrayList(
                    IntentExtraKey.GostConfig, GostConfig::class.java
                )
            } else {
                @Suppress("DEPRECATION") intent?.extras?.getParcelableArrayList(IntentExtraKey.GostConfig)
            }
        if (gostConfig == null) {
            if (intent == null) {
                // 自动拉起
                val editor = getSharedPreferences("data", AppCompatActivity.MODE_PRIVATE)
                val auto_start = editor.getBoolean(PreferencesKey.AUTO_START, false)
                if (auto_start) {
                    val gostConfigSet = editor.getStringSet(PreferencesKey.AUTO_START_GOST_LIST, emptySet())
                    gostConfig = ArrayList(gostConfigSet?.map { GostConfig(it) } ?: emptyList())
                }
            }
            if (gostConfig.isNullOrEmpty()) {
                Log.e("gost", "gostConfig is null")
                Toast.makeText(this, "gostConfig is null", Toast.LENGTH_SHORT).show()
                return START_NOT_STICKY
            }
        }
        when (intent?.action) {
            ShellServiceAction.START -> {
                for (config in gostConfig) {
                    startGost(config)
                }
                Toast.makeText(this, getString(R.string.service_start_toast), Toast.LENGTH_SHORT)
                    .show()
                startForeground(1, showNotification())
                if (_processThreads.value.isEmpty()) stopSelf()
            }

            ShellServiceAction.STOP -> {
                for (config in gostConfig) {
                    stopGost(config)
                }
                if (_processThreads.value.isEmpty()) stopSelf()
            }
        }
        return START_STICKY
    }

    private fun startGost(config: GostConfig) {
        Log.d("gost", "Start config is $config")
        val dir = Commons.getDir(this)
        val file = config.getFile(this)
        if (config.fileName != file.name || !file.name.endsWith(".launch") || !file.isFile || file.length() > 64 * 1024) {
            configLogs.append(config.fileName, "Invalid launch file (expected .launch, at most 64 KiB)")
            Log.w("gost", "File is not exist, service won't start.")
            Toast.makeText(this, "File is not exist, service won't start.", Toast.LENGTH_SHORT).show()
            return
        }
        if (_processThreads.value.contains(config)) {
            Log.w("gost", "Gost is already running")
            Toast.makeText(this, "Gost is already running", Toast.LENGTH_SHORT).show()
            return
        }
        val ainfo = packageManager.getApplicationInfo(
            packageName, PackageManager.GET_SHARED_LIBRARY_FILES
        )
        val launch = try { file.readText(Charset.forName("UTF-8")) } catch (e: java.io.IOException) {
            configLogs.append(config.fileName, "Cannot read launch file: ${e.javaClass.simpleName}")
            return
        }
        val commandList =
            (listOf("${ainfo.nativeLibraryDir}/${BuildConfig.GostFileName}") + launch.trim().split("\\s+|\\r?\\n+".toRegex()).filter {
                !it.isEmpty()
            }).toList()
        // Launch arguments can contain passwords. Never print the command to logcat.
        try {
            val thread = ShellThread(commandList, dir, onFinished = { finished ->
                main.post { processFinished(config, finished) }
            }) { line ->
                configLogs.append(config.fileName, line)
            }
            _processThreads.update { it.toMutableMap().apply { put(config, thread) } }
            thread.start()
        } catch (e: Exception) {
            _processThreads.update { it.toMutableMap().apply { remove(config) } }
            configLogs.append(config.fileName, "Cannot start: ${e.javaClass.simpleName}")
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun stopGost(config: GostConfig) {
        // Keep the switch active until exit: a quick restart cannot overlap the old process.
        _processThreads.value[config]?.stopProcess()
    }

    private fun processFinished(config: GostConfig, thread: ShellThread) {
        if (_processThreads.value[config] !== thread) return
        _processThreads.update { it.toMutableMap().apply { remove(config) } }
        if (_processThreads.value.isEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
            else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
        } else startForeground(1, showNotification())
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!_processThreads.value.isEmpty()) {
            _processThreads.value.forEach {
                it.value.stopProcess()
            }
            _processThreads.value = mutableMapOf()
        }
    }

    private fun showNotification(): Notification {
        val pendingIntent: PendingIntent =
            Intent(this, MainActivity::class.java).let { notificationIntent ->
                PendingIntent.getActivity(this, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE)
            }
        val notification = NotificationCompat.Builder(this, "shell_bg")
            .setSmallIcon(R.mipmap.ic_launcher_foreground)
            .setContentTitle(getString(R.string.gost_notification_title)).setContentText(
                getString(
                    R.string.gost_notification_content, _processThreads.value.size
                )
            )
            //.setTicker("test")
            .setContentIntent(pendingIntent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return notification.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        } else {
            return notification.build()
        }
    }
}