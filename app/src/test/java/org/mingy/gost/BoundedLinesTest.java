package org.mingy.gost;

import org.junit.Test;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class BoundedLinesTest {
    private static List<String> lines(Reader input) throws IOException {
        List<String> result = new ArrayList<>();
        BoundedLines.drain(input, result::add);
        return result;
    }

    @Test public void handlesAllTerminatorsAcrossSingleCharReadsAndFinalPartialLine() throws IOException {
        StringReader source = new StringReader("\r\nA\rB\n\rC\r\nlast") {
            @Override public int read(char[] buf, int off, int len) throws IOException {
                return super.read(buf, off, Math.min(1, len));
            }
        };
        assertEquals(Arrays.asList("", "A", "B", "", "C", "last"), lines(source));
        assertEquals(List.of(), lines(new StringReader("")));
        assertEquals(List.of(""), lines(new StringReader("\r\n")));
    }

    @Test public void preservesExactLimitAndTruncatesUnterminatedLineWithoutSplittingPair() throws IOException {
        String prefix = "x".repeat(4094);
        String pair = "\uD83D\uDE00";
        String exact = prefix + pair;
        List<String> result = lines(new StringReader(exact + "\n" + exact + "!\r" + prefix + "y" + pair + "z"));
        assertEquals(List.of(exact, exact, prefix + "y"), result);
    }

    @Test public void drainsOversizedLineAndResumesAtNextLine() throws IOException {
        Reader source = new Reader() {
            int remaining = 2_000_000;
            final StringReader tail = new StringReader("\r\nnext\n");
            @Override public int read(char[] buf, int off, int len) throws IOException {
                if (remaining == 0) return tail.read(buf, off, len);
                int n = Math.min(remaining, len);
                Arrays.fill(buf, off, off + n, 'x');
                remaining -= n;
                return n;
            }
            @Override public void close() { }
        };
        List<String> result = lines(source);
        assertEquals(2, result.size());
        assertEquals(4096, result.get(0).length());
        assertEquals("next", result.get(1));
    }
}
