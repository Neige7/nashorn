package org.openjdk.nashorn.api.scripting.test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.io.DataInputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
import javax.tools.ToolProvider;
import javax.xml.parsers.DocumentBuilderFactory;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.beans.BeansLinker;
import org.openjdk.nashorn.internal.dynalink.linker.GuardingDynamicLinkerExporter;
import org.testng.SkipException;
import org.testng.annotations.Test;

public class EngineCompatibilityTest {
    @Test
    public void singleEngineJar() throws Exception {
        final URL engine = NashornScriptEngineFactory.class.getProtectionDomain().getCodeSource().getLocation();
        assertEquals(DynamicLinker.class.getProtectionDomain().getCodeSource().getLocation(), engine);
        try (JarFile jar = new JarFile(Paths.get(engine.toURI()).toFile())) {
            assertNotNull(jar.getEntry("META-INF/services/" + ScriptEngineFactory.class.getName()));
            assertNotNull(jar.getEntry("META-INF/services/" + GuardingDynamicLinkerExporter.class.getName()));
            assertNotNull(jar.getEntry("META-INF/dynalink.md"));
            final Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                final JarEntry entry = entries.nextElement();
                final String name = entry.getName();
                assertFalse(name.startsWith("META-INF/versions/") || name.equals("module-info.class"), name);
                if (name.endsWith(".class")) {
                    try (DataInputStream data = new DataInputStream(jar.getInputStream(entry))) {
                        assertEquals(data.readInt(), 0xcafebabe, name);
                        data.readUnsignedShort();
                        assertTrue(data.readUnsignedShort() <= 52, name);
                    }
                }
            }
        }
    }

    @Test
    public void exportedMembersOnly() throws Exception {
        if (Double.parseDouble(System.getProperty("java.specification.version")) < 9) {
            throw new SkipException("Requires named modules");
        }
        // A public class in java.base with no unqualified export.
        final Class<?> internal = Class.forName("jdk.internal.loader.ClassLoaders");
        assertNotNull(internal.getMethod("appClassLoader"));
        assertFalse(BeansLinker.getStaticMethodNames(internal).contains("appClassLoader"));
        assertTrue(BeansLinker.getStaticMethodNames(String.class).contains("valueOf"));

        // The JDK's XML implementation lives in an unexported package.
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
        engine.put("doc", DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument());
        assertEquals(engine.eval("doc.nodeType === 9 && doc.createElement('ok').tagName === 'ok'"), true);
    }

    @Test
    public void recordComponents() throws Exception {
        if (Double.parseDouble(System.getProperty("java.specification.version")) < 16) {
            throw new SkipException("Requires records");
        }
        final Path dir = Files.createTempDirectory("nashorn-record");
        final Path source = dir.resolve("Item.java");
        try {
            Files.write(source, Arrays.asList(
                    "public record Item(int value, boolean ready, String text) {",
                    "    public int getValue() { return -1; }",
                    "    public boolean isReady() { return false; }",
                    "    public static Object hidden() { return new Hidden(7, 9); }",
                    "}",
                    "record Hidden(int getAsInt, int secret) implements java.util.function.IntSupplier {}"),
                    StandardCharsets.UTF_8);
            assertEquals(ToolProvider.getSystemJavaCompiler().run(null, null, null,
                    "-proc:none", "-d", dir.toString(), source.toString()), 0);
            try (URLClassLoader loader = new URLClassLoader(new URL[] {dir.toUri().toURL()})) {
                final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(loader);
                engine.eval("var Item = Java.type('Item'), item = new Item(42, true, 'ok')");
                assertEquals(engine.eval("item.value === 42 && item.value() === 42 && item.getValue() === -1"), true);
                assertEquals(engine.eval("item.ready && !item.isReady() && item.text === 'ok'"), true);
                assertEquals(engine.eval("var hidden = Item.hidden(); hidden.getAsInt === 7 && " +
                        "hidden.getAsInt() === 7 && typeof hidden.secret === 'undefined'"), true);
                assertEquals(engine.eval("typeof Item.value"), "undefined");
            }
        } finally {
            Files.deleteIfExists(dir.resolve("Hidden.class"));
            Files.deleteIfExists(dir.resolve("Item.class"));
            Files.deleteIfExists(source);
            Files.deleteIfExists(dir);
        }
    }

    @Test
    public void importerQualifiedNames() throws Exception {
        final List<String> names = new ArrayList<>();
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(name -> {
            if (name.endsWith("MissingType")) {
                names.add(name);
            }
            return true;
        });
        engine.eval("var imports = new JavaImporter(Packages, java.util, java.io)");
        final CompiledScript read = ((Compilable) engine).compile("with (imports) { typeof MissingType }");
        for (int i = 0; i < 2; i++) {
            names.clear();
            assertEquals(read.eval(), "undefined");
            assertEquals(names, Arrays.asList("java.io.MissingType", "java.util.MissingType", "MissingType"));
        }
        assertEquals(engine.eval("imports.File === java.io.File && imports.HashMap === java.util.HashMap"), true);
    }
}
