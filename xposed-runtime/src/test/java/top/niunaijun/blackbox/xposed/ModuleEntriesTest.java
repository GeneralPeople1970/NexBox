package top.niunaijun.blackbox.xposed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.Test;

/**
 * The server-side inspector delegates to this parser, so these rules decide both what the module
 * list accepts and what the guest loader will be able to resolve.
 */
public class ModuleEntriesTest {

    private static InputStream utf8(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void parsesPlainEntries() throws Exception {
        List<String> entries = ModuleEntries.parse(utf8("com.example.One\ncom.example.Two\n"));
        assertEquals(2, entries.size());
        assertEquals("com.example.One", entries.get(0));
        assertEquals("com.example.Two", entries.get(1));
    }

    @Test
    public void handlesCrlfAndBlankLines() throws Exception {
        List<String> entries = ModuleEntries.parse(utf8("com.example.One\r\n\r\n   \r\ncom.example.Two\r\n"));
        assertEquals(List.of("com.example.One", "com.example.Two"), entries);
    }

    @Test
    public void stripsLeadingBom() throws Exception {
        List<String> entries = ModuleEntries.parse(utf8("\uFEFFcom.example.One\n"));
        assertEquals(List.of("com.example.One"), entries);
    }

    @Test
    public void skipsWholeLineComments() throws Exception {
        List<String> entries = ModuleEntries.parse(utf8("# a note\ncom.example.One\n"));
        assertEquals(List.of("com.example.One"), entries);
    }

    @Test
    public void truncatesInlineComments() throws Exception {
        List<String> entries = ModuleEntries.parse(utf8("com.example.One # why\n   # only a note\n"));
        assertEquals(List.of("com.example.One"), entries);
    }

    @Test
    public void removesDuplicateEntries() throws Exception {
        List<String> entries = ModuleEntries.parse(utf8("com.example.One\ncom.example.One\n"));
        assertEquals(List.of("com.example.One"), entries);
    }

    @Test
    public void rejectsUnqualifiedClassName() {
        // Class.forName can never resolve a bare name, so it must fail at inspection time.
        try {
            ModuleEntries.parse(utf8("NotQualified\n"));
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("class name"));
        }
    }

    @Test
    public void rejectsEmptyFile() {
        try {
            ModuleEntries.parse(utf8("# nothing but comments\n"));
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("no entry points"));
        }
    }

    @Test
    public void rejectsTooManyEntries() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i <= 256; i++) {
            text.append("com.example.C").append(i).append('\n');
        }
        try {
            ModuleEntries.parse(utf8(text.toString()));
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Too many"));
        }
    }

    @Test
    public void rejectsOversizedFile() {
        // One long line, so the limit has to be enforced while streaming rather than per line.
        StringBuilder text = new StringBuilder("com.example.");
        while (text.length() < 70000) {
            text.append('a');
        }
        try {
            ModuleEntries.parse(utf8(text.toString()));
            fail("expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("too large"));
        }
    }
}
