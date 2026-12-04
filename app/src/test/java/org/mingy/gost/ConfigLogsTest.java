package org.mingy.gost;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** 【Hermes 测试标注】纯 JVM 测试：存储边界、快照版本和并发可见性。 */
public class ConfigLogsTest {
    private final ConfigLogs logs = new ConfigLogs();

    @Test public void clearPublishesNewEmptySnapshotOnlyForThatKey() {
        ConfigLogs.Snapshot empty = logs.read("a", -1);
        assertEquals("", empty.text);
        assertNull(logs.read("a", empty.version));
        logs.append("a", "one");
        ConfigLogs.Snapshot before = logs.read("a", empty.version);
        assertTrue(before.version > empty.version);
        logs.append("b", "other");
        assertNull(logs.read("a", before.version));
        logs.clear("a");
        ConfigLogs.Snapshot cleared = logs.read("a", before.version);
        assertTrue(cleared.version > before.version);
        assertEquals("", cleared.text);
        assertNull(logs.read("a", cleared.version));
        logs.append("a", "two");
        ConfigLogs.Snapshot after = logs.read("a", cleared.version);
        assertTrue(after.version > cleared.version);
        assertEquals("two\n", after.text);
        assertEquals("one\n", before.text);
        assertEquals("other\n", logs.read("b", -1).text);
    }

    @Test public void keepsNewest500LinesIncludingEmptyLines() {
        for (int i = 0; i < 500; i++) logs.append("a", Integer.toString(i));
        logs.append("a", "");
        StringBuilder expected = new StringBuilder();
        for (int i = 1; i < 500; i++) expected.append(i).append('\n');
        assertEquals(expected.append('\n').toString(), logs.read("a", -1).text);
    }

    @Test public void exactCharacterBudgetIncludesEveryTerminatingNewline() {
        String line = "界".repeat(4095);
        for (int i = 0; i < 16; i++) logs.append("a", line);
        String full = (line + "\n").repeat(16);
        assertEquals(65536, full.length());
        assertEquals(full, logs.read("a", -1).text);
        logs.append("a", "");
        assertEquals(full.substring(4096) + "\n", logs.read("a", -1).text);
    }

    @Test public void capsEachLineWithoutBreakingSurrogatePairs() {
        String prefix = "x".repeat(4096);
        logs.append("a", prefix + "y".repeat(100000));
        String shorter = prefix.substring(1);
        logs.append("a", shorter + "🚀");
        assertEquals(prefix + "\n" + shorter + "\n", logs.read("a", -1).text);
    }

    @Test public void embeddedTerminatorsCannotBypassLineLimit() {
        logs.append("a", "one\rtwo\nthree");
        assertEquals("one two three\n", logs.read("a", -1).text);
    }

    @Test public void lruRefreshesOnReadAndEvictedCursorsStillSeeNewerVersions() {
        logs.append("hot", "keep");
        logs.append("cold", "old");
        ConfigLogs.Snapshot old = logs.read("cold", -1);
        for (int i = 2; i < 32; i++) logs.append("key" + i, "filler");
        ConfigLogs.Snapshot hot = logs.read("hot", -1);
        logs.append("overflow", "new");
        assertEquals("keep\n", logs.read("hot", -1).text);
        assertNull(logs.read("hot", hot.version));
        ConfigLogs.Snapshot reset = logs.read("cold", old.version);
        assertTrue(reset.version > old.version);
        assertEquals("", reset.text);
        assertNull(logs.read("cold", reset.version));
        logs.append("cold", "reborn");
        ConfigLogs.Snapshot reborn = logs.read("cold", reset.version);
        assertTrue(reborn.version > reset.version);
        assertEquals("reborn\n", reborn.text);
    }

    @Test public void concurrentAppendsPreserveAllLinesAndSnapshotsHaveMatchingVersions() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> workers = new ArrayList<>();
        Set<String> expected = new HashSet<>();
        try {
            for (int w = 0; w < 4; w++) {
                final String prefix = w + ":";
                for (int i = 0; i < 100; i++) expected.add(prefix + i);
                workers.add(pool.submit(() -> {
                    start.await();
                    long cursor = -1;
                    int lastLength = 0;
                    for (int i = 0; i < 100; i++) {
                        logs.append("shared", prefix + i);
                        ConfigLogs.Snapshot snap = logs.read("shared", cursor);
                        assertTrue(snap.version > cursor);
                        assertTrue(snap.text.length() > lastLength);
                        assertTrue(snap.text.endsWith("\n"));
                        cursor = snap.version;
                        lastLength = snap.text.length();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> worker : workers) worker.get(10, TimeUnit.SECONDS);
            String[] lines = logs.read("shared", -1).text.split("\n");
            assertEquals(expected.size(), lines.length);
            assertEquals(expected, new HashSet<>(Arrays.asList(lines)));
        } finally {
            pool.shutdownNow();
        }
    }
}
