package com.nexbox.reflection;

import com.nexbox.reflection.annotation.BClassName;
import com.nexbox.reflection.annotation.BParamClass;
import com.nexbox.reflection.annotation.BParamClassName;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.annotation.processing.Filer;
import javax.annotation.processing.Messager;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class NexReflectionProcessorTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void generatedFilesHaveOneDeclaringOriginAndNoRawClassReturn() throws Exception {
        Compilation result = compile("input", false);
        assertTrue(result.diagnostics().toString(), result.success());
        assertEquals(6, result.origins().size());
        for (String owner : List.of("TextMirror", "NumberMirror")) {
            for (String generated : List.of("BR" + owner, owner + "Context", owner + "Static")) {
                assertEquals(List.of("fixture." + owner), result.origins().get("fixture." + generated));
            }
        }
        try (var generatedClasses = new URLClassLoader(new URL[]{result.classes().toUri().toURL()},
                BClassName.class.getClassLoader())) {
            Class<?> accessor = generatedClasses.loadClass("fixture.BRTextMirror");
            assertEquals("java.lang.Class<?>", accessor.getMethod("getRealClass")
                    .getGenericReturnType().getTypeName());
            Class<?> textStatic = generatedClasses.loadClass("fixture.TextMirrorStatic");
            assertEquals("java.lang.Object", textStatic.getMethod("valueOf", Object.class)
                    .getParameters()[0].getAnnotation(BParamClassName.class).value());
            Class<?> numberStatic = generatedClasses.loadClass("fixture.NumberMirrorStatic");
            assertEquals(int.class, numberStatic.getMethod("create", int.class)
                    .getParameters()[0].getAnnotation(BParamClass.class).value());
        }
        try (var metadata = NexReflectionProcessor.class.getClassLoader().getResourceAsStream(
                "META-INF/gradle/incremental.annotation.processors")) {
            assertNotNull(metadata);
            assertEquals("com.nexbox.reflection.NexReflectionProcessor,isolating",
                    new String(metadata.readAllBytes(), StandardCharsets.UTF_8).trim());
        }
    }

    @Test
    public void inputParameterRenamesDoNotChangeGeneratedSources() throws Exception {
        Compilation first = compile("input", false);
        Compilation renamed = compile("renamed", false);
        assertTrue(first.diagnostics().toString(), first.success());
        assertTrue(renamed.diagnostics().toString(), renamed.success());
        assertEquals(first.generated(), renamed.generated());
    }

    @Test
    public void filerFailureFailsCompilationWithAnErrorDiagnostic() throws Exception {
        Compilation result = compile("input", true);
        assertFalse(result.success());
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.getKind() == Diagnostic.Kind.ERROR
                        && diagnostic.getMessage(Locale.ROOT).contains("synthetic write failure")));
    }

    private Compilation compile(String parameterName, boolean failWrites) throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("Processor regression coverage requires a JDK", compiler);
        Path directory = temporary.newFolder().toPath();
        Path generated = Files.createDirectory(directory.resolve("generated"));
        Path classes = Files.createDirectory(directory.resolve("classes"));
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        RecordingProcessor processor = new RecordingProcessor(failWrites);
        String reflectionClasses = Path.of(BClassName.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI()).toString();
        String textMirror = """
                package fixture;
                import com.nexbox.reflection.annotation.*;
                @BClassName("java.lang.String")
                public interface TextMirror {
                    @BMethod int length();
                    @BField byte[] value();
                    @BStaticMethod String valueOf(@BParamClassName("java.lang.Object") Object %s);
                }
                """.formatted(parameterName);
        String numberMirror = """
                package fixture;
                import com.nexbox.reflection.annotation.*;
                @BClass(Integer.class)
                public interface NumberMirror {
                    @BConstructor Integer create(@BParamClass(int.class) int value);
                }
                """;
        boolean success;
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            files.setLocationFromPaths(StandardLocation.SOURCE_OUTPUT, List.of(generated));
            files.setLocationFromPaths(StandardLocation.CLASS_OUTPUT, List.of(classes));
            var task = compiler.getTask(null, files, diagnostics,
                    List.of("--release", "17", "-classpath", reflectionClasses, "-Xlint:rawtypes", "-Werror"),
                    null, List.of(source("fixture.TextMirror", textMirror),
                            source("fixture.NumberMirror", numberMirror)));
            task.setProcessors(List.of(processor));
            success = task.call();
        }
        Map<String, String> generatedSources = new LinkedHashMap<>();
        try (var paths = Files.walk(generated)) {
            for (Path path : paths.filter(Files::isRegularFile).sorted().toList()) {
                generatedSources.put(generated.relativize(path).toString().replace('\\', '/'),
                        Files.readString(path));
            }
        }
        return new Compilation(success, diagnostics.getDiagnostics(), generatedSources, processor.origins, classes);
    }

    private static JavaFileObject source(String name, String contents) {
        return new SimpleJavaFileObject(URI.create("string:///" + name.replace('.', '/') + ".java"),
                JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return contents;
            }
        };
    }

    private record Compilation(boolean success, List<Diagnostic<? extends JavaFileObject>> diagnostics,
                               Map<String, String> generated, Map<String, List<String>> origins, Path classes) {}

    private static final class RecordingProcessor extends NexReflectionProcessor {
        private final Map<String, List<String>> origins = new LinkedHashMap<>();
        private final boolean failWrites;

        private RecordingProcessor(boolean failWrites) {
            this.failWrites = failWrites;
        }

        @Override
        public synchronized void init(ProcessingEnvironment environment) {
            Filer delegate = environment.getFiler();
            Filer recording = new Filer() {
                @Override
                public JavaFileObject createSourceFile(CharSequence name, Element... originatingElements)
                        throws IOException {
                    origins.put(name.toString(), Arrays.stream(originatingElements).map(Element::toString).toList());
                    if (failWrites) throw new IOException("synthetic write failure");
                    return delegate.createSourceFile(name, originatingElements);
                }

                @Override
                public JavaFileObject createClassFile(CharSequence name, Element... originatingElements)
                        throws IOException {
                    return delegate.createClassFile(name, originatingElements);
                }

                @Override
                public FileObject createResource(JavaFileManager.Location location, CharSequence moduleAndPackage,
                                                 CharSequence relativeName, Element... originatingElements)
                        throws IOException {
                    return delegate.createResource(location, moduleAndPackage, relativeName, originatingElements);
                }

                @Override
                public FileObject getResource(JavaFileManager.Location location, CharSequence moduleAndPackage,
                                              CharSequence relativeName) throws IOException {
                    return delegate.getResource(location, moduleAndPackage, relativeName);
                }
            };
            super.init(new ProcessingEnvironment() {
                @Override public Map<String, String> getOptions() { return environment.getOptions(); }
                @Override public Messager getMessager() { return environment.getMessager(); }
                @Override public Filer getFiler() { return recording; }
                @Override public Elements getElementUtils() { return environment.getElementUtils(); }
                @Override public Types getTypeUtils() { return environment.getTypeUtils(); }
                @Override public SourceVersion getSourceVersion() { return environment.getSourceVersion(); }
                @Override public Locale getLocale() { return environment.getLocale(); }
            });
        }
    }
}
