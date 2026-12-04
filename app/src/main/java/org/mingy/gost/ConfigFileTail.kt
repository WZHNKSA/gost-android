package org.mingy.gost

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** One read-only snapshot. Call on an I/O thread; never follows rotation or schedules a refresh. */
object ConfigFileTail {
    private const val LIMIT = 64 * 1024
    private val whitespace = Regex("\\s+") // Same argv splitting as ShellService (not a shell).
    private class Problem(message: String) : IOException(message)
    private fun fail(message: String): Nothing = throw Problem(message)

    @JvmStatic
    @Throws(IOException::class)
    fun read(configDir: File, launchName: String): String {
        try {
            val root = configDir.canonicalFile
            if (!root.isDirectory) fail("找不到配置目录")
            if (File(launchName).name != launchName || !launchName.endsWith(".launch")) {
                fail("启动文件名必须是配置目录中的 .launch 文件名")
            }
            val launch = resolve(root, launchName)
            val args = snapshot(launch, "启动文件").trim().split(whitespace)
            val count = args.count { it == "-C" || it == "--C" || it.startsWith("-C=") || it.startsWith("--C=") }
            if (count > 1) fail("不支持多配置启动，请只指定一个 -C relative.json")
            // Do not guess which config a different or ambiguous command line would select.
            val index = args.indexOf("-C")
            val name = args.getOrNull(index + 1)
            if (index < 0 || name == null || name.startsWith('-') || args.indices.any {
                    it != index && it != index + 1 && args[it] != "-D" && args[it] != "-DD"
                }) fail("仅支持使用 -C relative.json 指定单个配置文件的启动参数")
            if (!name.endsWith(".json", ignoreCase = true)) fail("仅支持 JSON 配置，不支持 YAML 或其它格式")
            if (File(name).isAbsolute) fail("-C 必须使用相对配置目录的路径")
            val config = resolve(root, name)
            val output = logOutput(snapshot(config, "JSON 配置"))
            when (output.lowercase()) {
                "stderr", "stdout", "none" -> fail("log.output 为 $output，不是文件日志")
            }
            val log = resolve(root, output)
            if (log == config || log == launch || log.extension.lowercase() in setOf("launch", "json", "yaml", "yml")) {
                fail("不能将启动文件或配置文件作为日志展示")
            }
            if (log.extension.equals("gz", ignoreCase = true)) fail("仅支持当前活动日志，不读取压缩归档")
            return snapshot(log, "日志", tail = true)
        } catch (e: Problem) {
            throw e
        } catch (_: IOException) {
            fail("读取失败：文件可能已变更，请重试")
        } catch (_: SecurityException) {
            fail("没有权限读取配置目录中的文件")
        }
    }

    private fun resolve(root: File, path: String): File {
        if (path.isBlank() || '\u0000' in path) fail("文件路径无效")
        val file = File(path).let { if (it.isAbsolute) it else File(root, path) }.canonicalFile
        if (!file.path.startsWith(root.path + File.separator)) fail("拒绝读取配置目录之外的路径")
        return file
    }

    private fun logOutput(json: String): String {
        var output: String? = null
        var sawLog = false
        try {
            JsonReader(json.reader()).use { reader ->
                reader.beginObject()
                while (reader.hasNext()) {
                    if (reader.nextName() != "log") { reader.skipValue(); continue }
                    if (sawLog) fail("JSON 中存在重复的 log 配置")
                    sawLog = true
                    reader.beginObject()
                    while (reader.hasNext()) {
                        if (reader.nextName() != "output") { reader.skipValue(); continue }
                        if (output != null || reader.peek() != JsonToken.STRING) fail("log.output 必须是唯一的字符串路径")
                        output = reader.nextString()
                    }
                    reader.endObject()
                }
                reader.endObject()
                if (reader.peek() != JsonToken.END_DOCUMENT) fail("JSON 配置包含多余内容")
            }
        } catch (e: Problem) {
            throw e
        } catch (_: IOException) {
            fail("JSON 配置格式无效或尚未写完")
        } catch (_: IllegalStateException) {
            fail("JSON 配置格式无效，log 必须是对象")
        }
        return output?.takeIf { it.isNotBlank() } ?: fail("未设置 log.output 文件路径，默认使用 stderr")
    }

    private fun snapshot(file: File, label: String, tail: Boolean = false): String {
        try {
            // O_NONBLOCK avoids hanging even if a regular file is replaced with a FIFO before open.
            val fd = Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW, 0)
            try {
                val stat = Os.fstat(fd)
                if (!OsConstants.S_ISREG(stat.st_mode)) fail("$label 不是普通文件")
                // Recheck the opened descriptor, not just the pathname (parent symlink/rename race).
                ParcelFileDescriptor.dup(fd).use {
                    if (Os.readlink("/proc/self/fd/${it.fd}") != file.path) fail("$label 路径已变更，请重试")
                }
                val size = stat.st_size
                if (!tail && size > LIMIT) fail("$label 超过 64 KiB 上限")
                val bytes = ByteArray(minOf(size, LIMIT.toLong()).toInt())
                val start = size - bytes.size
                if (start > 0) Os.lseek(fd, start, OsConstants.SEEK_SET)
                var n = 0
                while (n < bytes.size) {
                    val count = Os.read(fd, bytes, n, bytes.size - n)
                    if (count <= 0) fail("$label 读取时被截断，请重试")
                    n += count
                }
                val current = Os.stat(file.path)
                if (current.st_dev != stat.st_dev || current.st_ino != stat.st_ino ||
                    current.st_size < size || (!tail && current.st_size != size)) fail("$label 已变更，请重试")
                // When the cut may bisect a line or UTF-8 code point, discard through LF as bytes.
                val from = if (start == 0L) 0 else {
                    val lf = bytes.indexOf(10.toByte())
                    if (lf < 0 || lf == bytes.lastIndex) fail("最近 64 KiB 只有被截断的日志行")
                    lf + 1
                }
                return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, from, n - from)).toString()
            } finally { Os.close(fd) }
        } catch (_: CharacterCodingException) {
            fail("$label 不是完整的 UTF-8 文本，若正在写入请重试")
        } catch (e: ErrnoException) {
            when (e.errno) {
                OsConstants.ENOENT, OsConstants.ENOTDIR -> fail("找不到$label，文件可能尚未生成或已轮转")
                OsConstants.EACCES, OsConstants.EPERM -> fail("没有权限读取$label")
                else -> fail("$label 正忙或无法读取，请重试")
            }
        }
    }
}
