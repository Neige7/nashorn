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
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotSame;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import org.openjdk.nashorn.api.javaaccess.test.Person;
import org.openjdk.nashorn.api.javaaccess.test.SharedObject;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.testng.annotations.Test;

/**
 * Test that we can create multiple, independent script engines and use those
 * independently.
 *
 * @test
 * @build org.openjdk.nashorn.api.javaaccess.test.Person org.openjdk.nashorn.api.javaaccess.test.SharedObject org.openjdk.nashorn.api.scripting.test.WindowEventHandler
 * @run testng org.openjdk.nashorn.api.scripting.test.MultipleEngineTest
 */
@SuppressWarnings("javadoc")
public class MultipleEngineTest {
    @Test
    public void createAndUseManyEngine() throws ScriptException {
        final ScriptEngineManager m = new ScriptEngineManager();

        final ScriptEngine e1 = m.getEngineByName("nashorn");
        final ScriptEngine e2 = m.getEngineByName("nashorn");
        e1.eval("var x = 33; Object.prototype.tag = 'one'");
        assertEquals(e2.eval("typeof x"), "undefined");
        assertEquals(e2.eval("typeof ({}).tag"), "undefined");
        e2.eval("var x = 44; var secondOnly = true; Object.prototype.tag = 'two'");
        assertEquals(e1.eval("typeof secondOnly"), "undefined");
        assertEquals(e1.eval("x + ({}).tag"), "33one");
        assertEquals(e2.eval("x + ({}).tag"), "44two");
    }

    private static final class PluginLoader extends ClassLoader {
        PluginLoader() throws IOException {
            super(MultipleEngineTest.class.getClassLoader());
            for (final Class<?> type : new Class<?>[] { Person.class, SharedObject.class, WindowEventHandler.class }) {
                try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
                    final byte[] bytes = in.readAllBytes();
                    defineClass(type.getName(), bytes, 0, bytes.length);
                }
            }
        }
    }

    private static final String PLUGIN_SETUP =
            "var P = Java.type('" + Person.class.getName() + "');" +
            "var Host = Java.type('" + SharedObject.class.getName() + "');" +
            "var Handler = Java.type('" + WindowEventHandler.class.getName() + "');" +
            "var person = new P(21); var host = new Host();" +
            "var callback = new Handler(function() { return host.overloadedMethod(person) === 42 });";
    private static final String PLUGIN_SCRIPT = PLUGIN_SETUP + "callback.loaded()";

    @Test
    public void pluginClassIsolation() throws Exception {
        final NashornScriptEngineFactory factory = new NashornScriptEngineFactory();
        final PluginLoader first = new PluginLoader();
        final PluginLoader second = new PluginLoader();
        final ScriptEngine a = factory.getScriptEngine(first);
        final ScriptEngine b = factory.getScriptEngine(second);
        assertEquals(a.eval(PLUGIN_SCRIPT), true);
        assertEquals(b.eval(PLUGIN_SCRIPT), true);
        assertSame(a.get("person").getClass().getClassLoader(), first);
        assertSame(b.get("person").getClass().getClassLoader(), second);
        assertNotSame(a.get("person").getClass(), b.get("person").getClass());
        final Class<?> handler = first.loadClass(WindowEventHandler.class.getName());
        assertTrue(handler.isInstance(a.get("callback")));
        assertFalse(handler.isInstance(b.get("callback")));
        a.eval("Host.publicStaticObject.id = 7");
        assertEquals(b.eval("Host.publicStaticObject.id"), 512);
        assertEquals(a.eval("Host.publicStaticObject.id"), 7);
    }

    // Keep all strong references to the retiring plugin in this stack frame.
    private static WeakReference<ClassLoader> runPlugin(final ReferenceQueue<ClassLoader> queue, final String expression) throws Exception {
        final PluginLoader loader = new PluginLoader();
        final Thread thread = Thread.currentThread();
        final ClassLoader previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            final ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine();
            final CompiledScript script = ((Compilable)engine).compile(PLUGIN_SETUP + expression);
            assertEquals(script.eval(), true);
            assertSame(engine.get("person").getClass().getClassLoader(), loader);
            return new WeakReference<>(loader, queue);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    @Test
    public void pluginUnload() throws Exception {
        // Allow soft references to expire without changing GC policy for other tests.
        final List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-XX:SoftRefLRUPolicyMSPerMB=0", "-cp", System.getProperty("java.class.path")));
        final String modules = System.getProperty("jdk.module.path");
        if (modules != null) {
            command.addAll(List.of("--module-path", modules, "--add-modules", "org.openjdk.nashorn"));
        }
        command.add(MultipleEngineTest.class.getName());
        final Process process = new ProcessBuilder(command).inheritIO().start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Plugin unload check timed out");
        }
        assertEquals(process.exitValue(), 0);
    }

    public static void main(final String[] args) throws Exception {
        final ScriptEngine live = new NashornScriptEngineFactory().getScriptEngine(new PluginLoader());
        assertEquals(live.eval(PLUGIN_SCRIPT), true);
        // Check the last linked plugin before any subsequent adaptation can evict it.
        checkUnload("callback.loaded()");
        checkUnload("host.overloadedMethod(person) === 42");
        checkUnload("Java.to([person], P.class.getName() + '[]')[0] === person");
        assertEquals(live.eval("callback.loaded()"), true);
    }

    private static void checkUnload(final String expression) throws Exception {
        final ReferenceQueue<ClassLoader> queue = new ReferenceQueue<>();
        final WeakReference<ClassLoader> retired = runPlugin(queue, expression);
        Reference<? extends ClassLoader> collected = null;
        for (int i = 0; i < 40 && collected == null; i++) {
            System.gc();
            collected = queue.remove(100);
        }
        assertSame(collected, retired, "Plugin loader was not collected after " + expression);
    }
}
