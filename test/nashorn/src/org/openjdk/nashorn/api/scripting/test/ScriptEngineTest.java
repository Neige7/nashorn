/*
 * Copyright (c) 2010, 2013, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

package org.openjdk.nashorn.api.scripting.test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.script.Bindings;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.Invocable;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import javax.script.SimpleScriptContext;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.api.scripting.ScriptObjectMirror;
import org.testng.annotations.Test;

/**
 * Tests for JSR-223 script engine for Nashorn.
 *
 * @test
 * @build org.openjdk.nashorn.api.scripting.test.Window org.openjdk.nashorn.api.scripting.test.WindowEventHandler org.openjdk.nashorn.api.scripting.test.VariableArityTestInterface org.openjdk.nashorn.api.scripting.test.ScriptEngineTest
 * @run testng/othervm org.openjdk.nashorn.api.scripting.test.ScriptEngineTest
 */
@SuppressWarnings("javadoc")
public class ScriptEngineTest {

    private static void log(final String msg) {
        org.testng.Reporter.log(msg, true);
    }

    @Test
    public void argumentsTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        final String[] args = new String[] { "hello", "world" };
        try {
            e.put("arguments", args);
            final Object arg0 = e.eval("arguments[0]");
            final Object arg1 = e.eval("arguments[1]");
            assertEquals(args[0], arg0);
            assertEquals(args[1], arg1);
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void argumentsWithTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        final String[] args = new String[] { "hello", "world" };
        try {
            e.put("arguments", args);
            final Object arg0 = e.eval("var imports = new JavaImporter(java.io); " +
                    " with(imports) { arguments[0] }");
            final Object arg1 = e.eval("var imports = new JavaImporter(java.util, java.io); " +
                    " with(imports) { arguments[1] }");
            assertEquals(args[0], arg0);
            assertEquals(args[1], arg1);
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void compiledArrayLiteralCopies() throws Exception {
        for (final String mode : new String[] {"auto", "false"}) {
            final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine("--anonymous-classes=" + mode);
            engine.put("marker", new Object());
            final CompiledScript script = ((Compilable)engine).compile(
                    "(function(x) { var a = [x, 's', , null], b = [1, 2, 3], c = [0.5, -0, 2.5];" +
                    "  var ok = a[0] === marker && a[1] === 's' && !(2 in a) && a[3] === null &&" +
                    "    b[0] === 1 && b[2] === 3 && c[0] === 0.5 && 1/c[1] === -Infinity;" +
                    "  a[1] = a[2] = b[0] = c[0] = 42; return ok; })(marker)");
            for (int i = 0; i < 20; i++) {
                assertEquals(script.eval(), true);
            }
        }
    }

    private static final class ImportLoader extends ClassLoader {
        int lookups;
        boolean hideMap;
        boolean failMap;

        @Override
        public Class<?> loadClass(final String name) throws ClassNotFoundException {
            if (name.endsWith("optionalValue") || name.endsWith("__noSuchProperty__")) {
                lookups++;
            }
            if (name.equals("java.util.HashMap")) {
                if (hideMap) {
                    throw new ClassNotFoundException(name);
                }
                if (failMap) {
                    throw new IllegalStateException(name);
                }
            }
            return super.loadClass(name);
        }
    }

    @Test
    public void repeatedImportMiss() throws Exception {
        for (final boolean compat : new boolean[] {false, true}) {
            final ImportLoader loader = new ImportLoader();
            final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(
                    new String[] {"--cache-import-misses"}, loader);
            engine.eval(compat ? "load('nashorn:mozilla_compat.js'); importPackage(java.util, java.io)" :
                    "var imports = new JavaImporter(java.util, java.io)");
            final String scope = compat ? "" : "with (imports) ";
            final CompiledScript read = ((Compilable)engine).compile(scope + "{ typeof optionalValue }");
            engine.eval("function check() { " + scope + "{ return typeof optionalValue } }");
            assertEquals(read.eval(), "undefined");
            assertTrue(loader.lookups > 0);
            final int lookups = loader.lookups;
            assertEquals(read.eval(), "undefined");
            assertEquals(((Invocable)engine).invokeFunction("check"), "undefined");
            assertEquals(loader.lookups, lookups);

            // A failed class lookup must never hide a new binding or a property on the importer.
            engine.put("optionalValue", 42);
            assertEquals(read.eval(), "number");
            if (!compat) {
                engine.eval("imports.optionalValue = 'local'");
                assertEquals(read.eval(), "string");
                engine.eval("delete imports.optionalValue");
                assertEquals(read.eval(), "number");
            }
        }
    }

    @Test
    public void compiledImporterAcrossGlobals() throws Exception {
        final ImportLoader loader = new ImportLoader();
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(loader);
        final ScriptContext first = engine.getContext();
        final ScriptContext second = new SimpleScriptContext();
        second.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        for (final ScriptContext context : new ScriptContext[] {first, second}) {
            engine.eval("var imports = new JavaImporter(java.util, java.io)", context);
        }
        final CompiledScript read = ((Compilable)engine).compile("with (imports) { optionalValue }");
        for (final ScriptContext context : new ScriptContext[] {first, second}) {
            final int before = loader.lookups;
            try {
                read.eval(context);
                fail("Expected an unresolved name");
            } catch (final ScriptException expected) {
                assertTrue(expected.getMessage().contains("ReferenceError"));
            }
            assertTrue(loader.lookups > before);
            context.setAttribute("optionalValue", context == first ? "first" : "second", ScriptContext.ENGINE_SCOPE);
            assertSame(engine.getContext(), first);
        }
        assertEquals(read.eval(second), "second");
        assertEquals(read.eval(), "first");
        assertEquals(read.eval(second), "second");
    }

    @Test
    public void importPackageFallbackAndOrder() throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine("--cache-import-misses");
        engine.eval("var fallback = 0; function __noSuchProperty__(key) { return ++fallback }" +
                "load('nashorn:mozilla_compat.js'); importPackage('java.sql')");
        assertEquals(engine.eval("fallback = 0; unresolved; unresolved === 2"), true);
        assertEquals(engine.eval("typeof HashMap"), "number");
        engine.eval("importPackage(java.util, 'java.util', 'java.util.Map')");
        assertEquals(engine.eval("HashMap === java.util.HashMap && Entry === java.util.Map.Entry"), true);
        assertEquals(engine.eval("Date === java.sql.Date"), false); // existing JS Date wins
        assertEquals(engine.eval("delete this.Date; Date === java.sql.Date"), true);
        assertEquals(engine.eval("with (new JavaImporter(java.sql, java.util)) { Date === java.util.Date }"), true);
        assertEquals(engine.eval("importClass(java.util.Date); Date === java.util.Date"), true);
    }

    @Test
    public void importPackageRetry() throws Exception {
        final ImportLoader loader = new ImportLoader();
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(
                new String[] {"--cache-import-misses"}, loader);
        engine.eval("load('nashorn:mozilla_compat.js'); importPackage('java.util')");
        loader.failMap = true;
        assertEquals(engine.eval("typeof HashMap"), "undefined");
        loader.failMap = false;
        assertEquals(engine.eval("HashMap === java.util.HashMap"), true);

        assertEquals(engine.eval("typeof optionalValue"), "undefined");
        engine.eval("var original = Java.type; Java.type = function(name) { return 42; }");
        assertEquals(engine.eval("optionalValue"), 42);
        engine.eval("Java.type = original; delete this.optionalValue");
        assertEquals(engine.eval("typeof optionalValue"), "undefined");
        try {
            engine.eval("optionalValue");
            fail("Expected a ReferenceError after a cached miss");
        } catch (final ScriptException expected) {
            assertTrue(expected.getMessage().contains("ReferenceError"));
        }
    }

    @Test
    public void importPackageContextSwitch() throws Exception {
        final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine("--cache-import-misses");
        final ScriptContext first = engine.getContext();
        final ScriptContext second = new SimpleScriptContext();
        second.setBindings(first.getBindings(ScriptContext.ENGINE_SCOPE), ScriptContext.ENGINE_SCOPE);
        engine.eval("load('nashorn:mozilla_compat.js'); importPackage('java.util')");
        final CompiledScript read = ((Compilable)engine).compile("context");
        assertSame(read.eval(first), first);
        assertSame(read.eval(second), second);
        assertSame(read.eval(first), first);
    }

    @Test
    public void dynamicImportVisibility() throws Exception {
        for (final boolean compat : new boolean[] {false, true}) {
            final String init = compat ? "load('nashorn:mozilla_compat.js'); importPackage('java.util')" :
                    "var imports = new JavaImporter(java.util)";
            final String script = compat ? "typeof HashMap" : "with (imports) { typeof HashMap }";
            final ImportLoader loader = new ImportLoader();
            loader.hideMap = true;
            final NashornScriptEngineFactory factory = new NashornScriptEngineFactory();
            final ScriptEngine engine = factory.getScriptEngine(loader);
            engine.eval(init);
            final CompiledScript read = ((Compilable)engine).compile(script);
            assertEquals(read.eval(), "undefined");
            loader.hideMap = false;
            assertEquals(read.eval(), "function");

            final AtomicBoolean visible = new AtomicBoolean();
            final ScriptEngine filtered = factory.getScriptEngine(new String[] {"--cache-import-misses"}, loader,
                    name -> !name.equals("java.util.HashMap") || visible.get());
            filtered.eval(init);
            final CompiledScript check = ((Compilable)filtered).compile(script);
            assertEquals(check.eval(), "undefined");
            visible.set(true);
            assertEquals(check.eval(), "function");
        }
    }

    @Test
    public void argumentsEmptyTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        try {
            assertEquals(e.eval("arguments instanceof Array"), true);
            assertEquals(e.eval("arguments.length == 0"), true);
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void factoryTests() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        assertNotNull(e);

        final ScriptEngineFactory fac = e.getFactory();

        assertEquals(fac.getLanguageName(), "ECMAScript");
        assertEquals(fac.getParameter(ScriptEngine.NAME), "javascript");
        assertEquals(fac.getLanguageVersion(), "ECMA - 262 Edition 5.1");
        assertEquals(fac.getEngineName(), "OpenJDK Nashorn");
        assertEquals(fac.getOutputStatement("context"), "print(\"context\")");
        assertEquals(fac.getOutputStatement("\"\\\b\f\n\r\t"), "print(\"\\\"\\\\\\b\\f\\n\\r\\t\")");
        assertEquals(fac.getProgram("print('hello')", "print('world')"), "print('hello');print('world');");
        assertEquals(fac.getParameter(ScriptEngine.NAME), "javascript");

        assertTrue(fac.getExtensions().stream().anyMatch(ext -> ext.equals("js")));
        final String str = fac.getMethodCallSyntax("obj", "foo", "x");
        assertEquals(str, "obj.foo(x)");

        boolean seenNashorn = false, seenJavaScript = false, seenECMAScript = false;
        for (final String name : fac.getNames()) {
            switch (name) {
                case "nashorn": seenNashorn = true; break;
                case "javascript": seenJavaScript = true; break;
                case "ECMAScript": seenECMAScript = true; break;
            default:
                break;
            }
        }

        assertTrue(seenNashorn);
        assertTrue(seenJavaScript);
        assertTrue(seenECMAScript);

        boolean seenAppJS = false, seenAppECMA = false, seenTextJS = false, seenTextECMA = false;
        for (final String mime : fac.getMimeTypes()) {
            switch (mime) {
                case "application/javascript": seenAppJS = true; break;
                case "application/ecmascript": seenAppECMA = true; break;
                case "text/javascript": seenTextJS = true; break;
                case "text/ecmascript": seenTextECMA = true; break;
            default:
                break;
            }
        }

        assertTrue(seenAppJS);
        assertTrue(seenAppECMA);
        assertTrue(seenTextJS);
        assertTrue(seenTextECMA);
    }

    @Test
    public void evalTests() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        e.put(ScriptEngine.FILENAME, "myfile.js");

        try {
            e.eval("print('hello')");
        } catch (final ScriptException se) {
            fail(se.getMessage());
        }
        try {
            e.eval("print('hello)");
            fail("script exception expected");
        } catch (final ScriptException se) {
            assertEquals(se.getLineNumber(), 1);
            assertEquals(se.getColumnNumber(), 13);
            assertEquals(se.getFileName(), "myfile.js");
            // se.printStackTrace();
        }

        try {
            Object obj = e.eval("34 + 41");
            assertEquals(((Number) obj).doubleValue(), 34.0 + 41.0);
            obj = e.eval("x = 5");
            assertEquals(((Number) obj).doubleValue(), 5.0);
        } catch (final ScriptException se) {
            se.printStackTrace();
            fail(se.getMessage());
        }
    }

    @Test
    public void compileTests() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        CompiledScript script = null;

        try {
            script = ((Compilable)e).compile("print('hello')");
        } catch (final ScriptException se) {
            fail(se.getMessage());
        }

        try {
            script.eval();
        } catch (final ScriptException | NullPointerException se) {
            se.printStackTrace();
            fail(se.getMessage());
        }

        // try to compile from a Reader
        try {
            script = ((Compilable)e).compile(new StringReader("print('world')"));
        } catch (final ScriptException se) {
            fail(se.getMessage());
        }

        try {
            script.eval();
        } catch (final ScriptException | NullPointerException se) {
            se.printStackTrace();
            fail(se.getMessage());
        }
    }

    @Test
    public void compileAndEvalInDiffContextTest() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine engine = m.getEngineByName("js");
        final Compilable compilable = (Compilable) engine;
        final CompiledScript compiledScript = compilable.compile("foo");
        final ScriptContext ctxt = new SimpleScriptContext();
        ctxt.setAttribute("foo", "hello", ScriptContext.ENGINE_SCOPE);
        assertEquals(compiledScript.eval(ctxt), "hello");
    }

    @Test
    public void mapListAndReadOnlyViews() throws ScriptException {
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        final List<String> items = new ArrayList<>(Arrays.asList("one", "two"));
        final Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("size", "key");
        data.put("empty", null);
        engine.put("data", data);
        engine.put("view", Collections.unmodifiableList(items));
        assertEquals(engine.eval("data.get('size')"), "key");
        assertEquals(engine.eval("data.size()"), data.size());
        assertEquals(engine.eval("data.containsKey('empty') && data.get('empty') === null && !data.containsKey('missing')"), true);
        engine.eval("data.items[0] = 'changed'; data.items.add('three'); data.put('last', data.items[2])");
        assertEquals(items, Arrays.asList("changed", "two", "three"));
        assertEquals(data.get("last"), "three");
        items.set(1, "java");
        assertEquals(engine.eval("view[1]"), "java");
        try {
            engine.eval("view.add('forbidden')");
            fail("Expected an unmodifiable list");
        } catch (final UnsupportedOperationException expected) {
            assertEquals(items, Arrays.asList("changed", "java", "three"));
        }
    }

    @Test
    public void setAndArrayCopy() throws ScriptException {
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        final Set<String> set = new LinkedHashSet<>();
        set.add("first");
        engine.put("set", set);
        assertEquals(engine.eval("set.add('first')"), false);
        assertEquals(engine.eval("set.add('second')"), true);
        assertEquals(engine.eval("var copy = Java.from(set); copy.join()"), "first,second");
        engine.eval("copy[0] = 'local'; set.remove('second')");
        assertEquals(set, Collections.singleton("first"));
        assertEquals(engine.eval("copy.join()"), "local,second");
        assertEquals(engine.eval("try { Java.to(copy, 'java.util.Set'); false } catch (err) { err instanceof TypeError }"), true);
    }

    @Test
    public void listViewAndShallowCopy() throws ScriptException {
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        engine.eval("var values = [{id: 1}, 2]; var view = Java.to(values, 'java.util.List'); var copy = Java.from(view)");
        engine.eval("view.set(1, 3); values.push(4); copy[0].id = 5");
        assertEquals(engine.eval("values[1]"), 3);
        assertEquals(engine.eval("view.size()"), 3);
        assertEquals(engine.eval("copy.length"), 2);
        assertEquals(engine.eval("copy[1]"), 2);
        assertEquals(engine.eval("values[0].id"), 5);
    }

    @Test
    public void compiledScriptReuseAfterFailure() throws ScriptException {
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        final ScriptContext original = engine.getContext();
        final Bindings[] scopes = { engine.createBindings(), engine.createBindings() };
        final CompiledScript script = ((Compilable)engine).compile(
                "if (reject) throw new Error('rejected'); ++count; host");
        final int[] counts = { 0, 10000 };
        for (int i = 0; i < scopes.length; i++) {
            scopes[i].put("count", counts[i]);
        }
        for (int i = 0; i < 2000; i++) {
            final int index = i % 2;
            final Bindings scope = scopes[index];
            final Object host = i % 4 < 2 ? new StringBuilder() : new Object();
            scope.put("host", host);
            if (i % 101 == 0) {
                scope.put("reject", true);
                try {
                    script.eval(scope);
                    fail("Expected script failure");
                } catch (final ScriptException ex) {
                    assertTrue(ex.getMessage().contains("rejected"));
                }
                assertSame(engine.getContext(), original);
            }
            scope.put("reject", false);
            assertSame(script.eval(scope), host);
            assertEquals(((Number)scope.get("count")).intValue(), ++counts[index]);
        }
        assertSame(engine.getContext(), original);
        assertEquals(engine.eval("typeof count"), "undefined");
    }

    @Test
    public void nestedCompiledScriptRestoresContext() throws ScriptException {
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        final Compilable compiler = (Compilable)engine;
        final CompiledScript inner = compiler.compile("print('inner'); throw new Error('inner failure')");
        final CompiledScript outer = compiler.compile("print('before'); invokeInner.call(); print('after'); context");
        final ScriptContext caller = engine.getContext();
        for (final Bindings bindings : new Bindings[] { caller.getBindings(ScriptContext.ENGINE_SCOPE), engine.createBindings() }) {
            final ScriptContext nested = new SimpleScriptContext();
            nested.setBindings(bindings, ScriptContext.ENGINE_SCOPE);
            final StringWriter outerOutput = new StringWriter();
            final StringWriter innerOutput = new StringWriter();
            caller.setWriter(outerOutput);
            nested.setWriter(innerOutput);
            engine.put("invokeInner", (Callable<Void>)() -> {
                try {
                    inner.eval(nested);
                    fail("Expected nested failure");
                } catch (final ScriptException ex) {
                    assertTrue(ex.getMessage().contains("inner failure"));
                }
                return null;
            });
            assertSame(outer.eval(), caller);
            assertEquals(innerOutput.toString().trim(), "inner");
            assertEquals(outerOutput.toString().trim(), "before" + System.lineSeparator() + "after");
        }
    }

    @Test
    public void accessGlobalTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        try {
            e.eval("var x = 'hello'");
            assertEquals(e.get("x"), "hello");
        } catch (final ScriptException exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void exposeGlobalTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        try {
            e.put("y", "foo");
            e.eval("print(y)");
        } catch (final ScriptException exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void putGlobalFunctionTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        e.put("callable", new Callable<String>() {
            @Override
            public String call() throws Exception {
                return "callable was called";
            }
        });

        try {
            e.eval("print(callable.call())");
        } catch (final ScriptException exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void windowAlertTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final Window window = new Window();

        try {
            e.put("window", window);
            e.eval("print(window.alert)");
            e.eval("window.alert('calling window.alert...')");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void windowLocationTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final Window window = new Window();

        try {
            e.put("window", window);
            e.eval("print(window.location)");
            final Object locationValue = e.eval("window.getLocation()");
            assertEquals(locationValue, "http://localhost:8080/window");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void windowItemTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final Window window = new Window();

        try {
            e.put("window", window);
            final String item1 = (String)e.eval("window.item(65535)");
            assertEquals(item1, "ffff");
            final String item2 = (String)e.eval("window.item(255)");
            assertEquals(item2, "ff");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void windowEventTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final Window window = new Window();

        try {
            e.put("window", window);
            e.eval("window.onload = function() { print('window load event fired'); return true }");
            assertTrue((Boolean)e.eval("window.onload.loaded()"));
            final WindowEventHandler handler = window.getOnload();
            assertNotNull(handler);
            assertTrue(handler.loaded());
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void throwTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        e.put(ScriptEngine.FILENAME, "throwtest.js");

        try {
            e.eval("throw 'foo'");
        } catch (final ScriptException exp) {
            log(exp.getMessage());
            assertEquals(exp.getMessage(), "foo in throwtest.js at line number 1 at column number 0");
            assertEquals(exp.getFileName(), "throwtest.js");
            assertEquals(exp.getLineNumber(), 1);
        }
    }

    @Test
    public void setTimeoutTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final Window window = new Window();

        try {
            final Class<?>[] setTimeoutParamTypes = { Window.class, String.class, int.class };
            final Method setTimeout = Window.class.getDeclaredMethod("setTimeout", setTimeoutParamTypes);
            assertNotNull(setTimeout);
            e.put("window", window);
            e.eval("window.setTimeout('foo()', 100)");

            // try to make setTimeout global
            e.put("setTimeout", setTimeout);
            // TODO: java.lang.ClassCastException: required class
            // java.lang.Integer but encountered class java.lang.Double
            // e.eval("setTimeout('foo2()', 200)");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void setWriterTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final StringWriter sw = new StringWriter();
        e.getContext().setWriter(sw);

        try {
            e.eval("print('hello world')");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
        assertEquals(sw.toString(), println("hello world"));
    }

    @Test
    public void redefineEchoTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        try {
            e.eval("var echo = {}; if (typeof echo !== 'object') { throw 'echo is a '+typeof echo; }");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }
    @Test
    public void noEnumerablePropertiesTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        try {
            e.eval("for (i in this) { throw 'found property: ' + i }");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void noRefErrorForGlobalThisAccessTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        try {
            e.eval("this.foo");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void refErrorForUndeclaredAccessTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        try {
            e.eval("try { print(foo); throw 'no ref error' } catch (e) { if (!(e instanceof ReferenceError)) throw e; }");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void typeErrorForGlobalThisCallTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        try {
            e.eval("try { this.foo() } catch(e) { if (! (e instanceof TypeError)) throw 'no type error' }");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    public void refErrorForUndeclaredCallTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        try {
            e.eval("try { foo() } catch(e) { if (! (e instanceof ReferenceError)) throw 'no ref error' }");
        } catch (final Exception exp) {
            exp.printStackTrace();
            fail(exp.getMessage());
        }
    }

    @Test
    // check that print function prints arg followed by newline char
    public void printTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final StringWriter sw = new StringWriter();
        e.getContext().setWriter(sw);
        try {
            e.eval("print('hello')");
        } catch (final Throwable t) {
            t.printStackTrace();
            fail(t.getMessage());
        }

        assertEquals(sw.toString(), println("hello"));
    }

    @Test
    // check that print prints all arguments (more than one)
    public void printManyTest() {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final StringWriter sw = new StringWriter();
        e.getContext().setWriter(sw);
        try {
            e.eval("print(34, true, 'hello')");
        } catch (final Throwable t) {
            t.printStackTrace();
            fail(t.getMessage());
        }

        assertEquals(sw.toString(), println("34 true hello"));
    }

    @Test
    public void scriptObjectAutoConversionTest() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        e.eval("obj = { foo: 'hello' }");
        e.put("Window", e.eval("Packages.org.openjdk.nashorn.api.scripting.test.Window"));
        assertEquals(e.eval("Window.funcJSObject(obj)"), "hello");
        assertEquals(e.eval("Window.funcScriptObjectMirror(obj)"), "hello");
        assertEquals(e.eval("Window.funcMap(obj)"), "hello");
        assertEquals(e.eval("Window.funcJSObject(obj)"), "hello");
    }

    // @bug 8032948: Nashorn linkages awry
    @Test
    public void checkProxyAccess() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        final boolean[] reached = new boolean[1];
        final Runnable r = (Runnable)Proxy.newProxyInstance(
            ScriptEngineTest.class.getClassLoader(),
            new Class[] { Runnable.class },
            new InvocationHandler() {
                @Override
                public Object invoke(final Object p, final Method mtd, final Object[] a) {
                    reached[0] = true;
                    return null;
                }
            });

        e.put("r", r);
        e.eval("r.run()");

        assertTrue(reached[0]);
    }

    // properties that can be read by any code
    private static final String[] PROP_NAMES = {
        "java.version",
        "java.vendor",
        "java.vendor.url",
        "java.class.version",
        "os.name",
        "os.version",
        "os.arch",
        "file.separator",
        "path.separator",
        "line.separator",
        "java.specification.version",
        "java.specification.vendor",
        "java.specification.name",
        "java.vm.specification.version",
        "java.vm.specification.vendor",
        "java.vm.specification.name",
        "java.vm.version",
        "java.vm.vendor",
        "java.vm.name"
    };

    // @bug 8033924: Default permissions are not given for eval code
    @Test
    public void checkPropertyReadPermissions() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        for (final String name : PROP_NAMES) {
            checkProperty(e, name);
        }
    }

    // @bug 8046013: TypeError: Cannot apply "with" to non script object
    @Test
    public void withOnMirrorTest() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        final Object obj = e.eval("({ foo: 'hello'})");
        final Object[] arr = new Object[1];
        arr[0] = obj;
        e.put("arr", arr);
        final Object res = e.eval("var res; with(arr[0]) { res = foo; }; res");
        assertEquals(res, "hello");
    }

    // @bug 8054223: Nashorn: AssertionError when use __DIR__ and ScriptEngine.eval()
    @Test
    public void check__DIR__Test() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");
        e.eval("__DIR__");
    }

    // @bug 8050432:javax.script.filename variable should not be enumerable
    // with nashorn engine's ENGINE_SCOPE bindings
    @Test
    public void enumerableGlobalsTest() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();
        final ScriptEngine e = m.getEngineByName("nashorn");

        e.put(ScriptEngine.FILENAME, "test");
        final Object enumerable = e.eval(
            "Object.getOwnPropertyDescriptor(this, " +
            " 'javax.script.filename').enumerable");
        assertEquals(enumerable, Boolean.FALSE);
    }

    public static class Context {
        private Object myobj;

        public void set(final Object o) {
            myobj = o;
        }

        public Object get() {
            return myobj;
        }
    }

    // @bug 8050977: Java8 Javascript Nashorn exception:
    // no current Global instance for nashorn
    @Test
    public void currentGlobalMissingTest() throws Exception {
        final ScriptEngineManager manager = new ScriptEngineManager();
        final ScriptEngine e = manager.getEngineByName("nashorn");

        final Context ctx = new Context();
        e.put("ctx", ctx);
        e.eval("var obj = { foo: function(str) { return str.toUpperCase() } }");
        e.eval("ctx.set(obj)");
        final Invocable inv = (Invocable)e;
        assertEquals("HELLO", inv.invokeMethod(ctx.get(), "foo", "hello"));
        // try object literal
        e.eval("ctx.set({ bar: function(str) { return str.toLowerCase() } })");
        assertEquals("hello", inv.invokeMethod(ctx.get(), "bar", "HELLO"));
        // try array literal
        e.eval("var arr = [ 'hello', 'world' ]");
        e.eval("ctx.set(arr)");
        assertEquals("helloworld", inv.invokeMethod(ctx.get(), "join", ""));
    }

    // @bug 8068524: NashornScriptEngineFactory.getParameter() throws IAE
    // for an unknown key, doesn't conform to the general spec
    @Test
    public void getParameterInvalidKeyTest() throws Exception {
        final ScriptEngineManager manager = new ScriptEngineManager();
        final ScriptEngine e = manager.getEngineByName("nashorn");
        // no exception expected here!
        final Object value = e.getFactory().getParameter("no value assigned to this key");
        assertNull(value);
    }

    // @bug JDK-8068889: ConsString arguments to a functional interface wasn't converted to string.
    @Test
    public void functionalInterfaceStringTest() throws Exception {
        final ScriptEngineManager manager = new ScriptEngineManager();
        final ScriptEngine e = manager.getEngineByName("nashorn");
        final AtomicBoolean invoked = new AtomicBoolean(false);
        e.put("f", new Function<String, String>() {
            @Override
            public String apply(final String t) {
                invoked.set(true);
                return t;
            }
        });
        assertEquals(e.eval("var x = 'a'; x += 'b'; f(x)"), "ab");
        assertTrue(invoked.get());
    }

    // @bug JDK-8068889: ScriptObject arguments to a functional interface wasn't converted to a mirror.
    @Test
    public void functionalInterfaceObjectTest() throws Exception {
        final ScriptEngineManager manager = new ScriptEngineManager();
        final ScriptEngine e = manager.getEngineByName("nashorn");
        final AtomicBoolean invoked = new AtomicBoolean(false);
        e.put("c", new Consumer<Object>() {
            @Override
            public void accept(final Object t) {
                assertTrue(t instanceof ScriptObjectMirror);
                assertEquals(((ScriptObjectMirror)t).get("a"), "xyz");
                invoked.set(true);
            }
        });
        e.eval("var x = 'xy'; x += 'z';c({a:x})");
        assertTrue(invoked.get());
    }

    @Test
    public void testLengthOnArrayLikeObjects() throws Exception {
        final ScriptEngine e = new ScriptEngineManager().getEngineByName("nashorn");
        final Object val = e.eval("var arr = { length: 1, 0: 1}; arr.length");

        assertTrue(Number.class.isAssignableFrom(val.getClass()));
        assertEquals(((Number) val).intValue(), 1);
    }

    // @bug JDK-8068603: NashornScriptEngine.put/get() impls don't conform to NPE, IAE spec assertions
    @Test
    public void illegalBindingsValuesTest() throws Exception {
        final ScriptEngineManager manager = new ScriptEngineManager();
        final ScriptEngine e = manager.getEngineByName("nashorn");

        try {
            e.put(null, "null-value");
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            e.put("", "empty-value");
            fail();
        } catch (final IllegalArgumentException x) {
            // expected
        }

        final Bindings b = e.getBindings(ScriptContext.ENGINE_SCOPE);
        assertTrue(b instanceof ScriptObjectMirror);

        try {
            b.put(null, "null-value");
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            b.put("", "empty-value");
            fail();
        } catch (final IllegalArgumentException x) {
            // expected
        }

        try {
            b.get(null);
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            b.get("");
            fail();
        } catch (final IllegalArgumentException x) {
            // expected
        }

        try {
            b.get(1);
            fail();
        } catch (final ClassCastException x) {
            // expected
        }

        try {
            b.remove(null);
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            b.remove("");
            fail();
        } catch (final IllegalArgumentException x) {
            // expected
        }

        try {
            b.remove(1);
            fail();
        } catch (final ClassCastException x) {
            // expected
        }

        try {
            b.containsKey(null);
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            b.containsKey("");
            fail();
        } catch (final IllegalArgumentException x) {
            // expected
        }

        try {
            b.containsKey(1);
            fail();
        } catch (final ClassCastException x) {
            // expected
        }

        try {
            b.putAll(null);
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            b.putAll(Collections.singletonMap((String)null, "null-value"));
            fail();
        } catch (final NullPointerException x) {
            // expected
        }

        try {
            b.putAll(Collections.singletonMap("", "empty-value"));
            fail();
        } catch (final IllegalArgumentException x) {
            // expected
        }
    }

    // @bug 8071989: NashornScriptEngine returns javax.script.ScriptContext instance
    // with insonsistent get/remove methods behavior for undefined attributes
    @Test
    public void testScriptContextGetRemoveUndefined() throws Exception {
        final ScriptEngineManager manager = new ScriptEngineManager();
        final ScriptEngine e = manager.getEngineByName("nashorn");
        final ScriptContext ctx = e.getContext();
        assertNull(ctx.getAttribute("undefinedname", ScriptContext.ENGINE_SCOPE));
        assertNull(ctx.removeAttribute("undefinedname", ScriptContext.ENGINE_SCOPE));
    }

    private static void checkProperty(final ScriptEngine e, final String name)
        throws ScriptException {
        final String value = System.getProperty(name);
        e.put("name", name);
        assertEquals(value, e.eval("java.lang.System.getProperty(name)"));
    }

    private static final String LINE_SEPARATOR = System.lineSeparator();

    // Returns String that would be the result of calling PrintWriter.println
    // of the given String. (This is to handle platform specific newline).
    private static String println(final String str) {
        return str + LINE_SEPARATOR;
    }
}
