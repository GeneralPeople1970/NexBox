package top.niunaijun.blackbox.xposed;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.Assert.*;

public class ModuleMetadataTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File apk(Map<String, String> files) throws IOException {
        File file = tmp.newFile();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return file;
    }
    private ModuleMetadata modern(String props) throws IOException {
        return ModuleMetadata.read(apk(Map.of(ModuleMetadata.MODERN_ENTRY, "# entry\ncom.test.Module\n",
                "META-INF/xposed/module.prop", props)).getPath());
    }
    @Test public void readsModern102WithoutManifestMetadata() throws Exception {
        var meta = modern("minApiVersion=102\ntargetApiVersion=102");
        assertTrue(meta.modern);
        assertEquals(102, meta.minApi);
        assertTrue(meta.protective);
        assertEquals(List.of("com.test.Module"), meta.entries);
    }
    @Test public void accepts101AndNewerTargetWithSupportedMinimum() throws Exception {
        assertEquals(101, modern("minApiVersion=101\ntargetApiVersion=103").minApi);
    }
    @Test public void rejectsUnsupportedMinApi() {
        assertThrows(IOException.class, () -> modern("minApiVersion=103\ntargetApiVersion=103"));
        assertThrows(IOException.class, () -> modern("minApiVersion=100\ntargetApiVersion=102"));
    }
    @Test public void rejectsMissingReversedAndMalformedVersions() {
        for (String props : List.of("", "minApiVersion=102", "minApiVersion=102\ntargetApiVersion=101",
                "minApiVersion=foo\ntargetApiVersion=102", "minApiVersion=2147483648\ntargetApiVersion=102"))
            assertThrows(IOException.class, () -> modern(props));
    }
    @Test public void prefersModernOverLegacyInDualApk() throws Exception {
        var meta = ModuleMetadata.read(apk(Map.of(ModuleMetadata.MODERN_ENTRY, "com.test.Modern",
                "META-INF/xposed/module.prop", "minApiVersion=102\ntargetApiVersion=102",
                "assets/xposed_init", "com.test.Legacy")).getPath());
        assertTrue(meta.modern);
        assertEquals(List.of("com.test.Modern"), meta.entries);
    }
    @Test public void legacyStillWorks() throws Exception {
        File file = apk(Map.of("assets/xposed_init", "com.test.Legacy"));
        assertFalse(ModuleMetadata.read(file.getPath()).modern);
        assertEquals(List.of("com.test.Legacy"), ModuleEntries.read(file.getPath()));
    }
    @Test public void validatesScopeAndExceptionPolicy() throws Exception {
        File file = apk(Map.of(ModuleMetadata.MODERN_ENTRY, "com.test.Module",
                "META-INF/xposed/module.prop", "minApiVersion=101\ntargetApiVersion=102\nstaticScope=true\nexceptionMode=passthrough",
                "META-INF/xposed/scope.list", "# recommended\ncom.test.app\nandroid\ncom.test.app # duplicate"));
        var meta = ModuleMetadata.read(file.getPath());
        assertTrue(meta.staticScope);
        assertFalse(meta.protective);
        assertEquals(List.of("com.test.app", "android"), meta.scope);
        assertThrows(IOException.class, () -> modern("minApiVersion=102\ntargetApiVersion=102\nexceptionMode=bad"));
    }
    @Test public void rejectsOversizedOrMissingMetadata() throws Exception {
        assertThrows(IOException.class, () -> modern("x".repeat(65537)));
        File file = apk(Map.of(ModuleMetadata.MODERN_ENTRY, "com.test.Module"));
        assertTrue(ModuleMetadata.hasModernEntry(file.getPath()));
        assertThrows(IOException.class, () -> ModuleMetadata.read(file.getPath()));
        assertFalse(ModuleMetadata.hasModernEntry("missing.apk"));
    }
    @Test public void legacyPreflightAndServerUseIdenticalValidation() throws Exception {
        assertEquals(93, ModuleMetadata.legacyMinimum(" 93 "));
        assertEquals(82, ModuleMetadata.legacyMinimum(82));
        assertEquals(0, ModuleMetadata.legacyMinimum(null));
        for (Object invalid : List.of("foo", -1, 102, "93.5"))
            assertThrows(IOException.class, () -> ModuleMetadata.legacyMinimum(invalid));
        assertTrue(ModuleMetadata.declaresLegacy(true));
        assertTrue(ModuleMetadata.declaresLegacy("true"));
        assertTrue(ModuleMetadata.declaresLegacy(1));
        assertFalse(ModuleMetadata.declaresLegacy(false));
        assertFalse(ModuleMetadata.declaresLegacy(null));
    }
}
