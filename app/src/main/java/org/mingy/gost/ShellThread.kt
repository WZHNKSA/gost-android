package org.mingy.gost

import android.os.Build
import java.io.File
import java.io.InterruptedIOException

class ShellThread(
    val command: List<String>,
    val dir: File,
    val envp: Map<String, String> = emptyMap(),
    val onFinished: (ShellThread) -> Unit = {},
    val outputCallback: (text: String) -> Unit
) : Thread() {
    @Volatile private var process: Process? = null
    @Volatile private var stopRequested = false

    override fun run() {
        try {
            val processBuilder = ProcessBuilder(command)
            processBuilder.directory(dir)
            envp.forEach { (key, value) ->
                processBuilder.environment()[key] = value
            }
            processBuilder.redirectErrorStream(true) // 合并错误流

            if (stopRequested) return
            val child = processBuilder.start()
            process = child
            // A stop during start() could not see the child. Finally will destroy it.
            if (stopRequested) return

            // 处理输出流
            child.inputStream.reader(Charsets.UTF_8).use { reader ->
                try {
                    BoundedLines.drain(reader, outputCallback)
                } catch (e: InterruptedIOException) {
                    // 线程被中断
                    outputCallback("Thread interrupted: ${e.message}")
                }
            }

            // 等待进程结束并读取退出码
            val exitCode = child.waitFor()
            outputCallback("Process exited with code: $exitCode")

        } catch (e: Exception) {
            e.printStackTrace()
            outputCallback("Error: ${e.javaClass.simpleName} - ${e.message}")
        } finally {
            try {
                stopProcess()
            } finally {
                onFinished(this)
            }
        }
    }

    fun stopProcess() {
        stopRequested = true
        val child = process ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                child.destroyForcibly()
            } else {
                child.destroy()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            outputCallback("Error stopping process: ${e.message}")
        }
    }
}