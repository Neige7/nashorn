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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import org.openjdk.nashorn.api.javaaccess.test.Person;
import org.openjdk.nashorn.api.javaaccess.test.SharedObject;
import org.openjdk.nashorn.api.scripting.NashornScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.internal.dynalink.CallSiteDescriptor;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.DynamicLinkerFactory;
import org.openjdk.nashorn.internal.dynalink.StandardOperation;
import org.openjdk.nashorn.internal.dynalink.linker.GuardedInvocation;
import org.openjdk.nashorn.internal.dynalink.linker.LinkerServices;
import org.openjdk.nashorn.internal.dynalink.support.SimpleRelinkableCallSite;
import org.openjdk.nashorn.internal.runtime.linker.Bootstrap;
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
        assertSame(e1.getFactory().getClass(), NashornScriptEngineFactory.class);
        assertSame(e2.getFactory().getClass(), NashornScriptEngineFactory.class);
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
                    final ByteArrayOutputStream out = new ByteArrayOutputStream();
                    final byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) != -1;) {
                        out.write(buffer, 0, n);
                    }
                    final byte[] bytes = out.toByteArray();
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

    // Hide the host engine while sharing ASM and the test classes.
    private static ClassLoader bundledParent() {
        return new ClassLoader(NashornScriptEngineFactory.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.openjdk.nashorn.") && !name.contains(".test.")) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        };
    }

    private static URLClassLoader bundledLoader(final ClassLoader parent) {
        final URL jar = NashornScriptEngineFactory.class.getProtectionDomain().getCodeSource().getLocation();
        return new URLClassLoader(new URL[] { jar }, parent);
    }

    private static ScriptEngine bundledEngine(final URLClassLoader loader) throws Exception {
        final ScriptEngineFactory factory = (ScriptEngineFactory)loader.loadClass(NashornScriptEngineFactory.class.getName())
                .getDeclaredConstructor().newInstance();
        assertSame(factory.getClass().getClassLoader(), loader);
        return factory.getScriptEngine();
    }

    @Test
    public void bundledClassStatic() throws Exception {
        final ClassLoader parent = bundledParent();
        final Thread thread = Thread.currentThread();
        final ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader first = bundledLoader(parent); URLClassLoader second = bundledLoader(parent)) {
            thread.setContextClassLoader(first);
            final ScriptEngine a = bundledEngine(first);
            a.put("klass", String.class);
            final CompiledScript read = ((Compilable)a).compile("klass.static");
            final Object stringType = read.eval();
            assertSame(stringType.getClass().getClassLoader(), first);
            assertSame(a.eval("Java.type('java.lang.String')"), stringType);

            thread.setContextClassLoader(second);
            final ScriptEngine b = bundledEngine(second);
            b.put("klass", String.class);
            b.put("key", "static");
            final Object otherType = b.eval("klass.static");
            assertSame(otherType.getClass().getClassLoader(), second);
            assertSame(b.eval("klass[key]"), otherType);
            assertSame(b.eval("klass.static.class"), String.class);
            b.put("klass", Integer.class);
            assertEquals(b.eval("klass[key].parseInt('42')"), 42);

            // Reuse the first call site with the other plugin as context loader.
            assertSame(read.eval(), stringType);
            a.put("klass", a.getFactory().getClass());
            b.put("klass", b.getFactory().getClass());
            assertNotSame(a.get("klass"), b.get("klass"));
            assertSame(a.eval("klass.static.class"), a.get("klass"));
            assertSame(b.eval("klass.static.class"), b.get("klass"));
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    private static WeakReference<ClassLoader> runBundledEngine(final ReferenceQueue<ClassLoader> queue) throws Exception {
        final Thread thread = Thread.currentThread();
        final ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader loader = bundledLoader(bundledParent())) {
            thread.setContextClassLoader(loader);
            final ScriptEngine engine = bundledEngine(loader);
            // This parent-loaded class outlives the bundled engine, unlike its bean linker.
            engine.put("hostPerson", new Person(42));
            assertEquals(engine.eval("hostPerson.id + hostPerson.id === 84"), true);
            assertEquals(engine.eval("var a = new java.util.ArrayList(); a.add('ok');" +
                    "var f = new java.util.function.Supplier(function() { return a.get(0) });" +
                    "f.get().length === 2"), true);
            engine.eval("var A = Java.type('java.util.ArrayList');" +
                    "var inc = new java.util.function.IntUnaryOperator(function(x) { return x + 1 });" +
                    "Java.registerExtension(A, 'answer', function(i) { return inc.applyAsInt(this.get(i).length) })");
            assertEquals(((Compilable)engine).compile(
                    "a.answer(0) === 3 && Java.to([1, 2], 'int[]')[1] === 2").eval(), true);
            assertEquals(engine.eval("A.class.static === A"), true);
            return new WeakReference<>(loader, queue);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    @Test
    public void pluginUnload() throws Exception {
        // Isolate the host and its caches, keeping the JVM's default soft-reference policy.
        final List<String> command = new ArrayList<>(Arrays.asList(
                Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path")));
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
        final ReferenceQueue<ClassLoader> queue = new ReferenceQueue<>();
        final DynamicLinkerFactory factory = new DynamicLinkerFactory();
        factory.setClassLoader(null);
        final LinkerServices services = factory.createLinker().getLinkerServices();
        final Class<?> liveType = live.get("person").getClass();
        final MethodHandle liveCast = services.getTypeConverter(Object.class, liveType);
        awaitUnload(queue, cachePluginCast(queue, services, liveType), "cached plugin converter");
        assertSame(services.getTypeConverter(Object.class, liveType), liveCast);
        final LinkerServices nashorn = Bootstrap.createDynamicLinker(null, 8).getLinkerServices();
        final MethodHandle fromHost = nashorn.getTypeConverter(java.io.Serializable.class, liveType);
        awaitUnload(queue, cachePluginCast(queue, nashorn, liveType), "plugin converter with Nashorn factories");
        assertSame(nashorn.getTypeConverter(java.io.Serializable.class, liveType), fromHost);
        final MethodHandle guard = MethodHandles.dropArguments(MethodHandles.constant(boolean.class, false), 0, Object.class);
        factory.setPrioritizedLinker((request, linkerServices) -> new GuardedInvocation(MethodHandles.identity(Object.class), guard));
        factory.setUnstableRelinkThreshold(1);
        final DynamicLinker linker = factory.createLinker();
        awaitUnload(queue, relinkPlugin(queue, factory, linker), "unstable call site and replaced linker");
        assertNotSame(linker.getLinkerServices(), factory.createLinker().getLinkerServices());
        final CompiledScript staticType = ((Compilable)live).compile("P.class.static === P");
        assertEquals(staticType.eval(), true);
        awaitUnload(queue, runBundledEngine(queue), "bundled engine with Class.static");
        assertEquals(staticType.eval(), true);
        final NashornScriptEngine engine = (NashornScriptEngine)live;
        final CompiledScript compiled = engine.compile("var held = plugin.extra; plugin.extra() + plugin[key]() + 'x'.tag()");
        awaitUnload(queue, runExtensions(queue, engine, compiled), "unregistered extensions");
        // The same script, engine, saved method and another plugin all remain live.
        assertEquals(engine.eval("typeof held"), "function");
        assertEquals(compiled.eval(), "live!live!ok");
        final CompiledScript register = engine.compile(
                "var retiringStatic = retiringType.static;" +
                "Java.registerExtension(retiringStatic, 'info', function(){return 'old'});" +
                "Java.registerExtension(P, 'info', function(){return 'live'});" +
                "var S = Java.type('java.lang.String');" +
                "Java.registerExtension(S, 'tagged', function(){return 'ok'});" +
                "(function(captured) {" +
                "  Java.registerExtension(S, 'tagged', function(value){return captured === value ? 'same' : 'bad'});" +
                "  Java.registerExtension(S, 'replaced', function(){return captured});" +
                "})(plugin)");
        final CompiledScript captured = engine.compile("'x'.tagged(plugin) + '/' + ('x'.replaced() === plugin)");
        final CompiledScript invoke = engine.compile("var savedInfo = plugin.info, savedTag = 'x'.tagged;" +
                "plugin.info() + plugin[which]() + 'x'.tagged() + 'x'.replaced()");
        awaitUnload(queue, runScriptExtensions(queue, engine, register, invoke, captured), "unregistered script overloads");
        assertEquals(engine.eval("typeof savedInfo + '/' + typeof savedTag"), "function/function");
        assertEquals(invoke.eval(), "liveliveoknew");
        engine.eval("Java.registerExtension(S,'tagged',function(value){return 'live'})");
        assertEquals(captured.eval(), "live/false");
        assertEquals(live.eval("callback.loaded()"), true);
    }

    private static WeakReference<ClassLoader> relinkPlugin(final ReferenceQueue<ClassLoader> queue,
            final DynamicLinkerFactory factory, final DynamicLinker linker) throws Exception {
        final PluginLoader retiring = new PluginLoader();
        final Class<?> type = retiring.loadClass(Person.class.getName());
        // Only the discarded site and the replaced registration may retain this class.
        final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.publicLookup(),
                StandardOperation.GET.named(type), MethodType.methodType(Object.class, Object.class));
        final MethodHandle invoke = linker.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker();
        try {
            for (int i = 0; i < 4; i++) {
                assertSame(invoke.invokeExact((Object)type), type);
            }
        } catch (final Throwable t) {
            throw new AssertionError(t);
        }
        factory.setPrioritizedLinker((request, services) -> new GuardedInvocation(MethodHandles.constant(Class.class, type)));
        factory.createLinker();
        factory.setPrioritizedLinkers();
        return new WeakReference<>(retiring, queue);
    }

    private static WeakReference<ClassLoader> cachePluginCast(final ReferenceQueue<ClassLoader> queue,
            final LinkerServices services, final Class<?> liveType) throws Exception {
        final PluginLoader retiring = new PluginLoader();
        final Class<?> type = retiring.loadClass(Person.class.getName());
        final MethodHandle cast = services.getTypeConverter(Object.class, type);
        assertSame(cast.type().returnType(), type);
        assertSame(services.getTypeConverter(Object.class, type), cast);
        final MethodHandle reverse = services.getTypeConverter(type, Object.class);
        assertSame(reverse.type().parameterType(0), type);
        assertSame(services.getTypeConverter(type, Object.class), reverse);
        // Warm both ordinary maps and cross two unrelated loaders with the same binary name.
        final MethodHandle fromHost = services.getTypeConverter(java.io.Serializable.class, type);
        final MethodHandle toHost = services.getTypeConverter(type, java.io.Serializable.class);
        // Fill the first reverse slot and promote both maps while the plugin is still live.
        assertSame(services.getTypeConverter(Cloneable.class, type).type().returnType(), type);
        assertSame(services.getTypeConverter(type, Cloneable.class).type().parameterType(0), type);
        assertSame(services.getTypeConverter(Comparable.class, type).type().returnType(), type);
        assertSame(services.getTypeConverter(type, Comparable.class).type().parameterType(0), type);
        assertSame(services.getTypeConverter(Object.class, type), cast);
        assertSame(services.getTypeConverter(type, Object.class), reverse);
        assertFalse(services.canConvert(java.io.Serializable.class, type));
        assertSame(services.getTypeConverter(java.io.Serializable.class, type), fromHost);
        assertSame(services.getTypeConverter(type, java.io.Serializable.class), toHost);
        assertSame(services.getTypeConverter(liveType, type).type().returnType(), type);
        assertSame(services.getTypeConverter(type, liveType).type().returnType(), liveType);
        // Leave the last adaptation pointing at a retiring array class until the GC check.
        final Class<?> arrayType = java.lang.reflect.Array.newInstance(type, 0).getClass();
        assertSame(services.getTypeConverter(Object.class, arrayType).type().returnType(), arrayType);
        return new WeakReference<>(retiring, queue);
    }

    private static WeakReference<ClassLoader> runScriptExtensions(final ReferenceQueue<ClassLoader> queue,
            final NashornScriptEngine engine, final CompiledScript register, final CompiledScript invoke,
            final CompiledScript captured) throws Exception {
        final PluginLoader retiring = new PluginLoader();
        final Class<?> type = retiring.loadClass(Person.class.getName());
        engine.put("retiringType", type);
        engine.put("plugin", type.getConstructor(int.class).newInstance(6));
        engine.put("which", "info");
        register.eval();
        // Keep both linked call sites dormant until after the old loader has been reclaimed.
        assertEquals(captured.eval(), "same/true");
        engine.eval("Java.registerExtension(S, 'replaced', function(){return 'new'})");
        assertEquals(invoke.eval(), "oldoldoknew");
        assertEquals(engine.eval("Java.unregisterExtension(S, 'tagged', 1) && " +
                "Java.unregisterExtension(retiringType, 'info')"), true);
        engine.put("retiringType", null);
        engine.put("retiringStatic", null);
        engine.put("plugin", engine.get("person"));
        return new WeakReference<>(retiring, queue);
    }

    private static WeakReference<ClassLoader> runExtensions(final ReferenceQueue<ClassLoader> queue,
            final NashornScriptEngine engine, final CompiledScript compiled) throws Exception {
        final PluginLoader retiring = new PluginLoader();
        final Class<?> type = retiring.loadClass(Person.class.getName());
        final Object plugin = type.getConstructor(int.class).newInstance(5);
        final Object live = engine.get("person");
        assertNotSame(live.getClass(), type);
        engine.put("key", "extra");
        engine.put("plugin", plugin);
        engine.registerExtension(live.getClass(), "extra", (self, args) -> "live!");
        engine.registerExtension(String.class, "tag", (self, args) -> plugin == null ? "bad" : "tag");
        // Keep the compiled script alive after its named and indexed getters have repeatedly relinked.
        for (int i = 0; i < 32; i++) {
            engine.registerExtension(type, "extra", (self, args) -> self == plugin ? "old" : "wrong");
            assertEquals(compiled.eval(), "oldoldtag");
            assertTrue(engine.unregisterExtension(type, "extra"));
        }
        engine.registerExtension(String.class, "tag", (self, args) -> "ok");
        engine.put("plugin", live);
        return new WeakReference<>(retiring, queue);
    }

    private static void checkUnload(final String expression) throws Exception {
        final ReferenceQueue<ClassLoader> queue = new ReferenceQueue<>();
        awaitUnload(queue, runPlugin(queue, expression), expression);
    }

    private static void awaitUnload(final ReferenceQueue<ClassLoader> queue, final WeakReference<ClassLoader> retired,
            final String expression) throws Exception {
        Reference<? extends ClassLoader> collected = null;
        for (int i = 0; i < 40 && collected == null; i++) {
            System.gc();
            collected = queue.remove(100);
        }
        assertSame(collected, retired, "Plugin loader was not collected after " + expression);
    }
}
