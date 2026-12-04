package org.mingy.gost;

import java.io.IOException;
import java.io.Reader;

final class BoundedLines {
    private static final int MAX_LINE = 4096;

    interface Sink { void line(String text); }

    private BoundedLines() { }

    static void drain(Reader input, Sink sink) throws IOException {
        char[] block = new char[1024];
        char[] line = new char[MAX_LINE];
        int length = 0;
        boolean skipLF = false, dropping = false;
        int count;
        while ((count = input.read(block)) != -1) {
            for (int i = 0; i < count; i++) {
                char c = block[i];
                if (skipLF) {
                    skipLF = false;
                    if (c == '\n') continue;
                }
                if (c == '\r' || c == '\n') {
                    sink.line(new String(line, 0, length));
                    length = 0;
                    dropping = false;
                    skipLF = c == '\r';
                } else if (!dropping) {
                    if (length < MAX_LINE) {
                        line[length++] = c;
                    } else {
                        // Drop both halves if the first discarded char completes a pair.
                        if (Character.isSurrogatePair(line[length - 1], c)) length--;
                        dropping = true;
                    }
                }
            }
        }
        if (length > 0) sink.line(new String(line, 0, length));
    }
}
