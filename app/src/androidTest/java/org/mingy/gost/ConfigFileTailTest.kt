package org.mingy.gost

import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

// Instrumented JUnit: exercise the real Android JSON reader and file descriptors.
class ConfigFileTailTest {
    private lateinit var base: File
    private lateinit var dir: File
    private val launch get() = File(dir, "example.launch")
    private val json get() = File(dir, "nested/config.json")
    private val log get() = File(dir, "current.log")
    private fun read() = ConfigFileTail.read(dir, launch.name)

    @Before fun setup() {
        base = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, UUID.randomUUID().toString())
        dir = File(base, "config")
        check(json.parentFile!!.mkdirs())
        launch.writeText("-C\nnested/config.json")
        output("current.log")
        log.writeText("新日志\n")
    }

    @After fun cleanup() { base.deleteRecursively() }
    private fun output(path: String) = json.writeText("""{"log":{"output":"$path"}}""")
    private fun rejects(reason: String, action: () -> Unit = { read() }) {
        try { action(); throw AssertionError("应拒绝：$reason") }
        catch (e: IOException) { assertTrue(e.message, e.message.orEmpty().contains(reason)) }
    }

    @Test fun usesWorkingDirectoryAndOnlyCurrentFile() {
        File(dir, "current.log.1").writeText("旧日志")
        assertEquals("新日志\n", read())
        check(log.delete())
        rejects("找不到")
    }

    @Test fun rejectsTraversalAndSymlinksAtEveryStage() {
        val other = File(base, "config-other").apply { mkdir() }
        val foreign = File(other, "other.log").apply { writeText("其它目录") }
        rejects("启动文件名") { ConfigFileTail.read(dir, "../config-other/other.launch") }
        output("../config-other/other.log")
        rejects("目录")
        output("link.log")
        Os.symlink(foreign.path, File(dir, "link.log").path)
        rejects("目录")
        launch.writeText("-C ../config-other/other.json")
        rejects("目录")
        launch.delete()
        Os.symlink(File(other, "other.launch").path, launch.path)
        File(other, "other.launch").writeText("-C nested/config.json")
        rejects("目录")
    }

    @Test fun dropsSplitUtf8LineBeforeDecodingTail() {
        // EOF minus 64 KiB is byte 2, inside the three-byte first character.
        log.writeText("界" + "x".repeat(65526) + "\n结束\n!")
        assertEquals("结束\n!", read())
        log.writeText("x".repeat(65536))
        assertEquals(log.readText(), read())
    }

    @Test fun rejectsUnsupportedSinksAndFormats() {
        for (sink in listOf("stderr", "stdout", "none")) { output(sink); rejects(sink) }
        launch.writeText("-C a.json -C b.json")
        rejects("多配置")
        launch.writeText("-C a.yaml")
        rejects("YAML")
    }

    @Test fun rejectsOversizeInputsAndNonRegularOutput() {
        launch.appendText(" ".repeat(65536)); rejects("64 KiB")
        launch.writeText("-C nested/config.json")
        json.appendText(" ".repeat(65536)); rejects("64 KiB")
        output("nested"); rejects("普通文件")
    }
}
