package org.mingy.gost;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Objects;

/**
 * Thread-safe in-memory log tails. At most 32 configurations are kept in access order;
 * inserting another discards the least recently used entry, including its version, so
 * abandoned configuration keys do not accumulate. Reading counts as access. Reading
 * an absent key creates an empty entry with a fresh version (also after eviction).
 * Versions come from one counter per store, not from counters reset on recreation.
 */
public final class ConfigLogs {
    private static final int MAX_CONFIGS = 32;
    private static final int MAX_LINES = 500;
    private static final int MAX_CHARS = 65536;
    private static final int MAX_LINE_CHARS = 4096;

    public static final class Snapshot {
        public final long version;
        public final String text;

        private Snapshot(long version, String text) {
            this.version = version;
            this.text = text;
        }
    }

    private static final class Entry {
        final ArrayDeque<String> lines = new ArrayDeque<>();
        int chars; // Includes one trailing LF per retained line.
        long version;
    }

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private long version;

    private Entry entryFor(String key) {
        Entry entry = entries.get(Objects.requireNonNull(key));
        if (entry == null) {
            if (entries.size() == MAX_CONFIGS) {
                entries.remove(entries.keySet().iterator().next());
            }
            entry = new Entry();
            entry.version = ++version;
            entries.put(key, entry);
        }
        return entry;
    }

    /** Appends one line. Limits use UTF-16 code units; embedded CR/LF become spaces. */
    public synchronized void append(String key, String line) {
        int end = Math.min(line.length(), MAX_LINE_CHARS);
        if (end < line.length() && Character.isSurrogatePair(line.charAt(end - 1), line.charAt(end))) {
            end--;
        }
        String kept = line.substring(0, end).replace('\r', ' ').replace('\n', ' ');
        Entry entry = entryFor(key);
        entry.lines.addLast(kept);
        entry.chars += kept.length() + 1;
        while (entry.lines.size() > MAX_LINES || entry.chars > MAX_CHARS) {
            entry.chars -= entry.lines.removeFirst().length() + 1;
        }
        entry.version = ++version;
    }

    /** Pass -1 initially, then the last version seen for this key in this store.
     * Returns the whole retained tail, or null without formatting if not newer. */
    public synchronized Snapshot read(String key, long afterVersion) {
        Entry entry = entryFor(key);
        if (entry.version <= afterVersion) return null;
        StringBuilder text = new StringBuilder(entry.chars);
        for (String line : entry.lines) text.append(line).append('\n');
        return new Snapshot(entry.version, text.toString());
    }

    /** Clears only this configuration. An absent or already empty log is unchanged. */
    public synchronized void clear(String key) {
        Entry entry = entries.get(Objects.requireNonNull(key));
        if (entry == null || entry.lines.isEmpty()) return;
        entry.lines.clear();
        entry.chars = 0;
        entry.version = ++version;
    }
}
