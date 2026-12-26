/*
 * Copyright (c) 2016, Oracle and/or its affiliates. All rights reserved.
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
package org.openjdk.nashorn.internal.runtime.linker.test;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.invoke.CallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;
import javax.script.Bindings;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.Invocable;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptException;
import org.openjdk.nashorn.api.scripting.JSObject;
import org.openjdk.nashorn.api.scripting.NashornException;
import org.openjdk.nashorn.api.scripting.NashornScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.api.scripting.ScriptObjectMirror;
import org.openjdk.nashorn.internal.runtime.Context;
import org.openjdk.nashorn.internal.runtime.linker.Bootstrap;
import org.openjdk.nashorn.internal.runtime.linker.NashornCallSiteDescriptor;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.Test;

public class JavaAdapterTest {
    public interface TestConversions {
        public byte getByte(byte b);
        public short getShort(short b);
        public char getChar(char c);
        public int getInt(int i);
        public float getFloat(float f);
        public long getLong(long l);
        public double getDouble(double d);
    }

    @Test
    public static void testBlah() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.eval("new java.util.Comparator({})");
    }

    @Test
    public static void testConversions() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("TestConversionsClass", TestConversions.class);
        final TestConversions tc = (TestConversions)e.eval(
                "function id(x) { return x };" +
                "new TestConversionsClass.static({" +
                "  getByte: id, getShort: id, getChar: id, getInt: id," +
                "  getFloat: id, getLong: id, getDouble: id });");

        Assert.assertEquals(Byte.MIN_VALUE, tc.getByte(Byte.MIN_VALUE));
        Assert.assertEquals(Byte.MAX_VALUE, tc.getByte(Byte.MAX_VALUE));

        Assert.assertEquals(Short.MIN_VALUE, tc.getShort(Short.MIN_VALUE));
        Assert.assertEquals(Short.MAX_VALUE, tc.getShort(Short.MAX_VALUE));

        Assert.assertEquals(Character.MIN_VALUE, tc.getChar(Character.MIN_VALUE));
        Assert.assertEquals(Character.MAX_VALUE, tc.getChar(Character.MAX_VALUE));

        Assert.assertEquals(Integer.MIN_VALUE, tc.getInt(Integer.MIN_VALUE));
        Assert.assertEquals(Integer.MAX_VALUE, tc.getInt(Integer.MAX_VALUE));

        Assert.assertEquals(Long.MIN_VALUE, tc.getLong(Long.MIN_VALUE));
        Assert.assertEquals(Long.MAX_VALUE, tc.getLong(Long.MAX_VALUE));

        Assert.assertEquals(Float.MIN_VALUE, tc.getFloat(Float.MIN_VALUE));
        Assert.assertEquals(Float.MAX_VALUE, tc.getFloat(Float.MAX_VALUE));
        Assert.assertEquals(Float.MIN_NORMAL, tc.getFloat(Float.MIN_NORMAL));
        Assert.assertEquals(Float.POSITIVE_INFINITY, tc.getFloat(Float.POSITIVE_INFINITY));
        Assert.assertEquals(Float.NEGATIVE_INFINITY, tc.getFloat(Float.NEGATIVE_INFINITY));
        Assert.assertTrue(Float.isNaN(tc.getFloat(Float.NaN)));

        Assert.assertEquals(Double.MIN_VALUE, tc.getDouble(Double.MIN_VALUE));
        Assert.assertEquals(Double.MAX_VALUE, tc.getDouble(Double.MAX_VALUE));
        Assert.assertEquals(Double.MIN_NORMAL, tc.getDouble(Double.MIN_NORMAL));
        Assert.assertEquals(Double.POSITIVE_INFINITY, tc.getDouble(Double.POSITIVE_INFINITY));
        Assert.assertEquals(Double.NEGATIVE_INFINITY, tc.getDouble(Double.NEGATIVE_INFINITY));
        Assert.assertTrue(Double.isNaN(tc.getDouble(Double.NaN)));
    }

    private static ScriptEngine createEngine() {
        // Use no optimistic typing so we run faster; short-running tests.
        return new NashornScriptEngineFactory().getScriptEngine("-ot=false");
    }

    public interface Handler {
        int handle(int value);
        String handle(String value);
        int[] copy(int... values);
    }

    @Test
    public static void testOverloadedCallbackAndReplacement() throws ScriptException {
        final ScriptEngine e = createEngine();
        final Object delegate = e.eval("var impl = {offset: 3," +
                "handle: function(x) { return x === null ? 'null' : x + this.offset }," +
                "copy: function(xs) { return Java.from(xs).reverse() }}; impl");
        final Handler handler = ((Invocable)e).getInterface(delegate, Handler.class);
        Assert.assertNotNull(handler);
        Assert.assertEquals(handler.handle(5), 8);
        Assert.assertEquals(handler.handle("id"), "id3");
        Assert.assertEquals(handler.handle(null), "null");
        Assert.assertEquals(handler.copy(1, 2, 3), new int[] {3, 2, 1});
        Assert.assertEquals(handler.copy(), new int[0]);

        e.eval("impl.handle = function(x) { return this.offset + x }");
        Assert.assertEquals(handler.handle("id"), "3id");
        e.eval("delete impl.handle");
        Assert.assertNull(((Invocable)e).getInterface(delegate, Handler.class));
        try {
            handler.handle(1);
            Assert.fail("Missing method should fail on the existing adapter");
        } catch (final UnsupportedOperationException expected) {
            Assert.assertNull(Context.getGlobal());
        }
        e.eval("impl.handle = function(x) { return x * this.offset }");
        Assert.assertEquals(handler.handle(5), 15);
    }

    public static class Hook {
        final int initial;

        protected Hook(final int seed) {
            initial = transform(seed);
        }

        protected int transform(final int x) { return x + 1; }
        public final int call(final int x) { return transform(x); }
    }

    @Test
    public static void testProtectedHookAndTwoInterfaces() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Hook", Hook.class);
        final Hook hook = (Hook)e.eval(
                "var Ext = Java.extend(Hook.static, java.lang.Runnable, java.util.function.IntSupplier);" +
                "var obj = new Ext(7, {count: 0, run: function(){ this.count++ }," +
                "getAsInt: function(){ return this.count }, call: function(){ return -1 }," +
                "transform: function(x){ return Java.super(obj).transform(x) + this.count }}); obj");
        // The instance delegate isn't installed during the superclass constructor.
        Assert.assertEquals(hook.initial, 8);
        Assert.assertEquals(hook.call(3), 4);
        ((Runnable)hook).run();
        Assert.assertEquals(((IntSupplier)hook).getAsInt(), 1);
        Assert.assertEquals(hook.call(3), 5);
    }

    public static class ConstructorString {
        final String initial = toString();

        @Override public String toString() { return "base"; }
    }

    @Test
    public static void testConstructorToString() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Base", ConstructorString.class);
        e.eval("var Ext = Java.extend(Base.static), impl = {toString: function(){return 'js'}}");
        final ConstructorString empty = (ConstructorString)e.eval("new Ext({})");
        Assert.assertEquals(empty.initial, "base");
        Assert.assertEquals(empty.toString(), "base");
        final ConstructorString instance = (ConstructorString)e.eval("new Ext(impl)");
        Assert.assertEquals(instance.initial, "base");
        Assert.assertEquals(instance.toString(), "js");
        e.eval("delete impl.toString");
        Assert.assertEquals(instance.toString(), "base");
        final ConstructorString shared = (ConstructorString)e.eval(
                "new (Java.extend(Base.static, {toString: function(){return 'shared'}}))()");
        Assert.assertEquals(shared.initial, "shared");
        Assert.assertEquals(shared.toString(), "shared");
        Assert.assertNull(Context.getGlobal());
    }

    public abstract static class Task {
        private final String prefix;

        protected Task(final String prefix) { this.prefix = prefix; }
        protected Task(final int id) { this("id" + id); }
        protected abstract String name();
        public String label() { return prefix + ":" + name(); }
    }

    @Test
    public static void testAbstractClassAndOverridePrecedence() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Task", Task.class);
        e.eval("var Shared = Java.extend(Task.static, {name: function(){return 'shared'}});" +
                "var Ext = Java.extend(Shared)");
        final Task shared = (Task)e.eval("new Shared('a')");
        final Task fallback = (Task)e.eval("new Ext(7, {})");
        final Task override = (Task)e.eval("new Ext('b', {name: function(){return 'instance'}})");
        Assert.assertEquals(shared.label(), "a:shared");
        Assert.assertEquals(fallback.label(), "id7:shared");
        Assert.assertEquals(override.label(), "b:instance");
    }

    @Test
    public static void testBoundSuperMethodKeepsReceiver() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Task", Task.class);
        e.eval("var Ext = Java.extend(Task.static);" +
                "function make(prefix) {" +
                "  var obj = new Ext(prefix, {name: function(){return 'js'}," +
                "    label: function(){return '[' + baseLabel() + ']'}});" +
                "  var baseLabel = Java.super(obj).label; return obj;" +
                "}");
        final Task first = (Task)e.eval("make('one')");
        final Task second = (Task)e.eval("make('two')");
        Assert.assertEquals(first.label(), "[one:js]");
        Assert.assertEquals(second.label(), "[two:js]");
        Assert.assertEquals(first.label(), "[one:js]");
    }

    @Test
    public static void testSuperCallSiteReuse() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Task", Task.class);
        e.eval("var Ext = Java.extend(Task.static), impl = {name: function(){return 'js'}};" +
                "var a = new Ext('a', impl), b = new Ext('b', impl)");
        final Object first = e.eval("Java.super(a).label");
        final Object again = e.eval("Java.super(a).label");
        final Object second = e.eval("Java.super(b).label");
        Assert.assertNotSame(first, again);
        e.put("check", (ThrowingRunnable)() -> {
            final CallSite site = Bootstrap.bootstrap(MethodHandles.publicLookup(), "",
                    MethodType.methodType(Object.class, Object.class, Object.class), NashornCallSiteDescriptor.CALL);
            final MethodHandle call = site.dynamicInvoker();
            Assert.assertEquals(call.invoke(first, null), "a:js");
            final MethodHandle linked = site.getTarget();
            Assert.assertEquals(call.invoke(again, null), "a:js");
            Assert.assertSame(site.getTarget(), linked);
            Assert.assertEquals(call.invoke(second, null), "b:js");
            Assert.assertSame(site.getTarget(), linked);
        });
        e.eval("check.run()");
    }

    @Test
    public static void testSuperMethodDispatch() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.eval("var Ext = Java.extend(java.util.ArrayList), a = new Ext({}), b = new Ext({});" +
                "function invoke(fn, x){return fn(x)}" +
                "function dispatch(obj, name, x){return Java.super(obj)[name](x)}" +
                "var add = Java.super(a).add, prepend = Function.prototype.bind.call(add, null, 0)");
        Assert.assertEquals(e.eval("invoke(add, 'tail')"), true);
        e.eval("invoke(prepend, 'head')");
        Assert.assertEquals(e.eval("invoke(Java.super(b).add, 'other')"), true);
        Assert.assertEquals(e.eval("dispatch(a, 'get', 0)"), "head");
        Assert.assertEquals(e.eval("dispatch(b, 'get', 0)"), "other");
        Assert.assertEquals(e.eval("dispatch(a, 'indexOf', 'tail')"), 1);
        Assert.assertEquals(e.eval("dispatch(a, 'remove', 'tail')"), true);
        Assert.assertEquals(e.eval("dispatch(a, 'remove', 0)"), "head");
        Assert.assertEquals(e.eval("a.isEmpty() && b.size() === 1"), true);
        Assert.assertEquals(e.eval("typeof Java.super(a).missing"), "undefined");
        Assert.assertNull(Context.getGlobal());
    }

    @Test
    public static void testBoundJavaMethodsAndArguments() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.eval("var a = new java.util.ArrayList(), b = new java.util.ArrayList();" +
                "a.add('a'); b.add('b');" +
                "var getA = Function.prototype.bind.call(a.get, a)," +
                "    getB = Function.prototype.bind.call(a.get, b)," +
                "    addFirst = Function.prototype.bind.call(b.add, b, 0);" +
                "function invoke(fn, arg){ return fn(arg) }");
        Assert.assertEquals(e.eval("invoke(getA, 0)"), "a");
        Assert.assertEquals(e.eval("invoke(getB, 0)"), "b");
        e.eval("invoke(addFirst, 'new')");
        Assert.assertEquals(e.eval("invoke(getB, 0)"), "new");
        Assert.assertEquals(e.eval("invoke(getA, 0)"), "a");
    }

    @Test
    public static void testClassAndInstanceState() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.eval("var Type = java.util.function.IntSupplier;" +
                "function counter(){ return {n: 0, getAsInt: function(){return ++this.n}} }" +
                "var Ext = Java.extend(Type), impl = counter(), Shared = Java.extend(Type, impl)");
        final IntSupplier first = (IntSupplier)e.eval("new Ext(counter())");
        final IntSupplier second = (IntSupplier)e.eval("new Ext(counter())");
        Assert.assertSame(first.getClass(), second.getClass());
        Assert.assertEquals(first.getAsInt(), 1);
        Assert.assertEquals(second.getAsInt(), 1);
        Assert.assertEquals(first.getAsInt(), 2);

        final IntSupplier a = (IntSupplier)e.eval("new Shared()");
        final IntSupplier b = (IntSupplier)e.eval("new Shared()");
        Assert.assertSame(a.getClass(), b.getClass());
        Assert.assertEquals(a.getAsInt(), 1);
        Assert.assertEquals(b.getAsInt(), 2);
        final IntSupplier c = (IntSupplier)e.eval("new (Java.extend(Type, impl))()");
        Assert.assertNotSame(c.getClass(), a.getClass());
        Assert.assertEquals(c.getAsInt(), 3);
    }

    public interface DerivedSupplier extends IntSupplierWithDefault {}

    public interface ChildSupplier extends IntSupplierWithDefault {
        @Override default int get() { return 43; }
    }

    public interface RequiredSupplier extends ChildSupplier {
        @Override int get();
    }

    public interface RestoredSupplier extends RequiredSupplier {
        @Override default int get() { return 44; }
    }

    public static class InheritsDefault implements IntSupplierWithDefault {}
    public static class InheritsChild extends InheritsDefault implements ChildSupplier {}
    public static class BothSuppliers implements IntSupplierWithDefault, ChildSupplier {}

    public static class DeclaresMethod implements IntSupplierWithDefault {
        @Override public int get() { return 45; }
    }

    @Test
    public static void testMostSpecificDefault() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Parent", IntSupplierWithDefault.class);
        e.put("Child", ChildSupplier.class);
        e.put("Sibling", DerivedSupplier.class);
        final int expected = new BothSuppliers().get();
        for (final String types : new String[]{"Parent.static, Child.static", "Child.static, Parent.static",
                "Sibling.static, Child.static", "Child.static, Sibling.static"}) {
            final IntSupplierWithDefault supplier = (IntSupplierWithDefault)e.eval(
                    "var Ext = Java.extend(" + types + "), impl = {}, obj = new Ext(impl); obj");
            Assert.assertEquals(supplier.get(), expected, types);
            e.eval("impl.get = function(){return Java.super(obj).get() + 10}");
            Assert.assertEquals(supplier.get(), expected + 10, types);
            e.eval("delete impl.get");
            Assert.assertEquals(supplier.get(), expected, types);
            final IntSupplierWithDefault shared = (IntSupplierWithDefault)e.eval(
                    "new (Java.extend(" + types + ", {}))()");
            Assert.assertEquals(shared.get(), expected, types);
        }
    }

    @Test
    public static void testInheritedDefaultAndClassPriority() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Child", ChildSupplier.class);
        e.put("Base", InheritsDefault.class);
        e.put("Concrete", DeclaresMethod.class);
        final InheritsDefault inherited = (InheritsDefault)e.eval(
                "var obj = new (Java.extend(Base.static, Child.static))({}); obj");
        Assert.assertEquals(inherited.get(), new InheritsChild().get());
        Assert.assertEquals(e.eval("Java.super(obj).get()"), new InheritsChild().get());
        final DeclaresMethod concrete = (DeclaresMethod)e.eval(
                "var obj = new (Java.extend(Child.static, Concrete.static))({}); obj");
        Assert.assertEquals(concrete.get(), new DeclaresMethod().get());
        Assert.assertEquals(e.eval("Java.super(obj).get()"), new DeclaresMethod().get());
    }

    @Test
    public static void testReabstractedDefault() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Child", ChildSupplier.class);
        e.put("Required", RequiredSupplier.class);
        e.put("Restored", RestoredSupplier.class);
        for (final String types : new String[]{"Child.static, Required.static", "Required.static, Child.static"}) {
            final RequiredSupplier empty = (RequiredSupplier)e.eval(
                    "var Ext = Java.extend(" + types + "), obj = new Ext({}); obj");
            try {
                empty.get();
                Assert.fail("The subinterface redeclares get as abstract");
            } catch (final UnsupportedOperationException expected) {
                Assert.assertNull(Context.getGlobal());
            }
            Assert.assertEquals(e.eval("typeof Java.super(obj).get"), "undefined");
            final RequiredSupplier sam = (RequiredSupplier)e.eval("new Ext(function(){return 50})");
            Assert.assertEquals(sam.get(), 50);
            final RestoredSupplier restored = (RestoredSupplier)e.eval(
                    "new (Java.extend(" + types + ", Restored.static))({})");
            Assert.assertEquals(restored.get(), 44);
        }
        // Once get() has a default again, run() is the only abstract method.
        final Runnable action = (Runnable)e.eval(
                "var runs = 0; new (Java.extend(Required.static, Restored.static, java.lang.Runnable))(" +
                "function(){runs++})");
        action.run();
        Assert.assertEquals(e.eval("runs === 1"), true);
        Assert.assertEquals(((RestoredSupplier)action).get(), 44);
    }

    @Test
    public static void testInheritedDefaultAndSuper() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("Derived", DerivedSupplier.class);
        final DerivedSupplier s = (DerivedSupplier)e.eval(
                "var impl = {get: function(){return Java.super(obj).get() + 1}};" +
                "var obj = new Derived.static(impl); obj");
        Assert.assertEquals(s.get(), 43);
        e.eval("delete impl.get");
        Assert.assertEquals(s.get(), 42);
    }

    @Test
    public static void testSealedTypes() throws ScriptException {
        if (Double.parseDouble(System.getProperty("java.specification.version")) < 17) {
            throw new SkipException("Requires the sealed JDK types introduced in Java 17");
        }
        final ScriptEngine e = createEngine();
        e.eval("var Desc = Java.type('java.lang.constant.ConstantDesc')");
        for (final String expression : new String[]{"Java.extend(Desc)", "Java.extend(Desc, {})",
                "Java.extend(java.lang.Runnable, Desc)", "new Desc({})"}) {
            try {
                e.eval(expression);
                Assert.fail(expression);
            } catch (final ScriptException ex) {
                Assert.assertTrue(ex.getMessage().contains("TypeError"), ex.getMessage());
                Assert.assertTrue(ex.getMessage().contains("sealed"), ex.getMessage());
                Assert.assertTrue(ex.getMessage().contains("java.lang.constant.ConstantDesc"), ex.getMessage());
            }
            Assert.assertNull(Context.getGlobal());
        }
        Assert.assertEquals(e.eval("try { Java.extend(java.lang.reflect.Executable); false } catch (err) {" +
                "err instanceof TypeError && err.message.indexOf('sealed') >= 0 && " +
                "err.message.indexOf('java.lang.reflect.Executable') >= 0 }"), true);
        // A permitted non-sealed subclass can itself be extended.
        Assert.assertEquals(e.eval("var Open = Java.type('java.lang.constant.DynamicConstantDesc');" +
                "Java.extend(Open).class.superclass === Open.class"), true);
    }

    @Test
    public static void testSealedInvocableInterface() throws Exception {
        if (Double.parseDouble(System.getProperty("java.specification.version")) < 17) {
            throw new SkipException("Requires the sealed ConstantDesc interface");
        }
        final ScriptEngine e = createEngine();
        final Object impl = e.eval("({resolveConstantDesc: function(lookup){return null}, run: function(){}})");
        try {
            ((Invocable)e).getInterface(impl, Class.forName("java.lang.constant.ConstantDesc"));
            Assert.fail("Expected a sealed type error");
        } catch (final NashornException ex) {
            Assert.assertTrue(ex.getMessage().contains("sealed"), ex.getMessage());
            Assert.assertTrue(ex.getMessage().contains("java.lang.constant.ConstantDesc"), ex.getMessage());
        }
        Assert.assertNull(Context.getGlobal());
        ((Invocable)e).getInterface(impl, Runnable.class).run();
        Assert.assertNull(Context.getGlobal());
    }

    @Test
    public static void testCallbackExceptions() throws Exception {
        final ScriptEngine e = createEngine();
        final IOException failure = new IOException("callback");
        e.put("host", (Callable<Void>)() -> { throw failure; });
        e.eval("function fail(){ host.call() }");
        final Callable<?> checked = (Callable<?>)e.eval("new java.util.concurrent.Callable(fail)");
        final Runnable unchecked = (Runnable)e.eval("new java.lang.Runnable(fail)");
        try {
            checked.call();
            Assert.fail("Expected declared exception");
        } catch (final IOException ex) {
            Assert.assertSame(ex, failure);
        }
        Assert.assertNull(Context.getGlobal());
        try {
            unchecked.run();
            Assert.fail("Expected wrapped exception");
        } catch (final RuntimeException ex) {
            Assert.assertSame(ex.getCause(), failure);
        }
        Assert.assertNull(Context.getGlobal());
        final IllegalStateException runtime = new IllegalStateException("callback");
        e.put("host", (Callable<Void>)() -> { throw runtime; });
        try {
            unchecked.run();
            Assert.fail("Expected unchecked exception");
        } catch (final IllegalStateException ex) {
            Assert.assertSame(ex, runtime);
        }
        Assert.assertNull(Context.getGlobal());
    }

    @Test
    public static void testImplicitSamAfterEval() throws Exception {
        final ScriptEngine e = createEngine();
        final CompletableFuture<String> source = new CompletableFuture<>();
        e.put("source", source);
        final CompletableFuture<?> mapped = (CompletableFuture<?>)e.eval(
                "var prefix = 'result:'; source.thenApply(function(value){ return prefix + value })");
        Assert.assertFalse(mapped.isDone());
        Assert.assertTrue(source.complete("ready"));
        Assert.assertEquals(mapped.get(10, TimeUnit.SECONDS), "result:ready");
        Assert.assertNull(Context.getGlobal());
    }

    @Test
    public static void testWorkerCallbacksAcrossBindings() throws Exception {
        final ScriptEngine e = createEngine();
        final CompiledScript script = ((Compilable)e).compile(
                "var count = seed; new java.util.function.IntUnaryOperator(function(x) {" +
                "if (x < 0) throw new Error('failed ' + count); return count += x })");
        final Bindings a = e.createBindings();
        final Bindings b = e.createBindings();
        a.put("seed", 10);
        b.put("seed", 100);
        final IntUnaryOperator first = (IntUnaryOperator)script.eval(a);
        final IntUnaryOperator second = (IntUnaryOperator)script.eval(b);
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            worker.submit(() -> {
                Assert.assertNull(Context.getGlobal());
                Assert.assertEquals(first.applyAsInt(1), 11);
                Assert.assertNull(Context.getGlobal());
                try {
                    first.applyAsInt(-1);
                    Assert.fail("Expected script error");
                } catch (final NashornException ex) {
                    Assert.assertTrue(ex.getMessage().contains("failed 11"));
                }
                Assert.assertNull(Context.getGlobal());
                Assert.assertEquals(second.applyAsInt(2), 102);
                Assert.assertNull(Context.getGlobal());
                Assert.assertEquals(first.applyAsInt(3), 14);
                Assert.assertNull(Context.getGlobal());
            }).get(30, TimeUnit.SECONDS);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    public static void testNestedCallbackRestoresOuterEngine() throws ScriptException {
        final ScriptEngine outer = createEngine();
        final ScriptEngine inner = createEngine();
        final Object[] globals = new Object[2];
        outer.put("remember", (Runnable)() -> globals[0] = Context.getGlobal());
        inner.put("remember", (Runnable)() -> globals[1] = Context.getGlobal());
        outer.eval("remember()");
        inner.eval("remember()");
        Assert.assertNotSame(globals[0], globals[1]);
        outer.put("check", (Runnable)() -> Assert.assertSame(Context.getGlobal(), globals[0]));
        inner.put("check", (Runnable)() -> Assert.assertSame(Context.getGlobal(), globals[1]));
        outer.put("callback", inner.eval("new java.util.function.IntUnaryOperator(function(x) {" +
                "check.run(); if (x < 0) throw new Error('inner'); return x + 1 })"));
        final IntUnaryOperator call = (IntUnaryOperator)outer.eval(
                "new java.util.function.IntUnaryOperator(function(x) {" +
                "check.run(); try { return callback.applyAsInt(x) } finally { check.run() } })");
        Assert.assertEquals(call.applyAsInt(5), 6);
        try {
            call.applyAsInt(-1);
            Assert.fail("Expected inner exception");
        } catch (final NashornException ex) {
            Assert.assertTrue(ex.getMessage().contains("inner"));
        }
        Assert.assertNull(Context.getGlobal());
        Assert.assertEquals(call.applyAsInt(7), 8);
    }

    @Test
    public static void testUnimplemented() throws ScriptException {
        final ScriptEngine e = createEngine();
        final Runnable r = (Runnable) e.eval("new java.lang.Runnable({})");
        Assert.assertNull(Context.getGlobal());
        try {
            r.run();
            Assert.fail();
        } catch(final UnsupportedOperationException x) {
            // This is expected
        }
        // Check global has been restored
        Assert.assertNull(Context.getGlobal());
    }

    public interface ThrowingRunnable {
        public void run() throws Throwable;
    }

    public interface CheckedAction {
        void run() throws IOException, ReflectiveOperationException;
    }

    public interface NarrowAction {
        void run() throws FileNotFoundException, InterruptedException;
    }

    @Test
    public static void testConflictingThrows() throws Exception {
        final ScriptEngine e = createEngine();
        final IOException failure = new IOException("checked");
        e.put("Checked", CheckedAction.class);
        e.put("host", (Callable<Void>)() -> { throw failure; });
        e.eval("var impl = {run: function(){host.call()}}");
        for (final String types : new String[]{"Checked.static, java.lang.Runnable", "java.lang.Runnable, Checked.static"}) {
            for (final String expression : new String[]{"new (Java.extend(" + types + "))(impl)",
                    "new (Java.extend(" + types + ", impl))()"}) {
                final Runnable task = (Runnable)e.eval(expression);
                try {
                    task.run();
                    Assert.fail("Expected wrapped IOException");
                } catch (final RuntimeException ex) {
                    Assert.assertSame(ex.getCause(), failure);
                }
                Assert.assertEquals(task.getClass().getMethod("run").getExceptionTypes().length, 0);
                Assert.assertNull(Context.getGlobal());
            }
        }
    }

    @Test
    public static void testIntersectingThrows() throws Throwable {
        final ScriptEngine e = createEngine();
        e.put("Any", ThrowingRunnable.class);
        e.put("Checked", CheckedAction.class);
        e.put("Narrow", NarrowAction.class);
        for (final String types : new String[]{"Any.static, Checked.static, Narrow.static",
                "Narrow.static, Checked.static, Any.static"}) {
            final ThrowingRunnable task = (ThrowingRunnable)e.eval(
                    "new (Java.extend(" + types + "))(function(){host.call()})");
            Assert.assertEquals(task.getClass().getMethod("run").getExceptionTypes(),
                    new Class<?>[]{FileNotFoundException.class});
            final FileNotFoundException common = new FileNotFoundException("common");
            e.put("host", (Callable<Void>)() -> { throw common; });
            try {
                task.run();
                Assert.fail("Expected shared exception");
            } catch (final FileNotFoundException ex) {
                Assert.assertSame(ex, common);
            }
            final IOException other = new IOException("other");
            e.put("host", (Callable<Void>)() -> { throw other; });
            try {
                task.run();
                Assert.fail("Expected wrapped IOException");
            } catch (final RuntimeException ex) {
                Assert.assertSame(ex.getCause(), other);
            }
            final AssertionError error = new AssertionError("unchecked");
            e.put("host", (Callable<Void>)() -> { throw error; });
            try {
                task.run();
                Assert.fail("Expected unchecked error");
            } catch (final AssertionError ex) {
                Assert.assertSame(ex, error);
            }
            Assert.assertNull(Context.getGlobal());
        }
    }

    @Test
    public static void testUnimplementedWithThrowable() throws Throwable {
        final ScriptEngine e = createEngine();
        e.put("ThrowingRunnableClass", ThrowingRunnable.class);
        final ThrowingRunnable r = (ThrowingRunnable) e.eval("new ThrowingRunnableClass.static({})");
        Assert.assertNull(Context.getGlobal());
        try {
            r.run();
            Assert.fail();
        } catch(final UnsupportedOperationException x) {
            // This is expected
        }
        // Check global has been restored
        Assert.assertNull(Context.getGlobal());
    }

    public interface IntSupplierWithDefault {
        public default int get() { return 42; }
    }

    @Test
    public static void testUnimplementedWithDefault() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("IntSupplierWithDefault", IntSupplierWithDefault.class);
        final IntSupplierWithDefault s1 = (IntSupplierWithDefault) e.eval("new IntSupplierWithDefault.static({})");
        Assert.assertEquals(42, s1.get());
        final IntSupplierWithDefault s2 = (IntSupplierWithDefault) e.eval("new IntSupplierWithDefault.static({ get: function() { return 43 }})");
        Assert.assertEquals(43, s2.get());
    }

    public interface SupplierSupplier {
        public Supplier<Object> getSupplier();
    }

    @Test
    public static void testReturnAdapter() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("SupplierSupplier", SupplierSupplier.class);
        final SupplierSupplier s = (SupplierSupplier) e.eval("new SupplierSupplier.static(function(){ return function() { return 'foo' } })");
        Assert.assertEquals("foo", s.getSupplier().get());
    }

    public interface MaxParams {
        public Object method(boolean p1, byte p2, short p3, char p4, int p5, float p6, long p7, double p8,
                Object p9, Object p10, Object p11, Object p12, Object p13, Object p14, Object p15, Object p16,
                Object p17, Object p18, Object p19, Object p20, Object p21, Object p22, Object p23, Object p24,
                Object p25, Object p26, Object p27, Object p28, Object p29, Object p30, Object p31, Object p32,
                Object p33, Object p34, Object p35, Object p36, Object p37, Object p38, Object p39, Object p40,
                Object p41, Object p42, Object p43, Object p44, Object p45, Object p46, Object p47, Object p48,
                Object p49, Object p50, Object p51, Object p52, Object p53, Object p54, Object p55, Object p56,
                Object p57, Object p58, Object p59, Object p60, Object p61, Object p62, Object p63, Object p64,
                Object p65, Object p66, Object p67, Object p68, Object p69, Object p70, Object p71, Object p72,
                Object p73, Object p74, Object p75, Object p76, Object p77, Object p78, Object p79, Object p80,
                Object p81, Object p82, Object p83, Object p84, Object p85, Object p86, Object p87, Object p88,
                Object p89, Object p90, Object p91, Object p92, Object p93, Object p94, Object p95, Object p96,
                Object p97, Object p98, Object p99, Object p100, Object p101, Object p102, Object p103, Object p104,
                Object p105, Object p106, Object p107, Object p108, Object p109, Object p110, Object p111, Object p112,
                Object p113, Object p114, Object p115, Object p116, Object p117, Object p118, Object p119, Object p120,
                Object p121, Object p122, Object p123, Object p124, Object p125, Object p126, Object p127, Object p128,
                Object p129, Object p130, Object p131, Object p132, Object p133, Object p134, Object p135, Object p136,
                Object p137, Object p138, Object p139, Object p140, Object p141, Object p142, Object p143, Object p144,
                Object p145, Object p146, Object p147, Object p148, Object p149, Object p150, Object p151, Object p152,
                Object p153, Object p154, Object p155, Object p156, Object p157, Object p158, Object p159, Object p160,
                Object p161, Object p162, Object p163, Object p164, Object p165, Object p166, Object p167, Object p168,
                Object p169, Object p170, Object p171, Object p172, Object p173, Object p174, Object p175, Object p176,
                Object p177, Object p178, Object p179, Object p180, Object p181, Object p182, Object p183, Object p184,
                Object p185, Object p186, Object p187, Object p188, Object p189, Object p190, Object p191, Object p192,
                Object p193, Object p194, Object p195, Object p196, Object p197, Object p198, Object p199, Object p200,
                Object p201, Object p202, Object p203, Object p204, Object p205, Object p206, Object p207, Object p208,
                Object p209, Object p210, Object p211, Object p212, Object p213, Object p214, Object p215, Object p216,
                Object p217, Object p218, Object p219, Object p220, Object p221, Object p222, Object p223, Object p224,
                Object p225, Object p226, Object p227, Object p228, Object p229, Object p230, Object p231, Object p232,
                Object p233, Object p234, Object p235, Object p236, Object p237, Object p238, Object p239, Object p240,
                Object p241, Object p242, Object p243, Object p244, Object p245, Object p246, Object p247, Object p248,
                Object p249, Object p250, Object p251, Object p252);
    }

    @Test
    public static void testMaxLengthAdapter() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("MaxParams", MaxParams.class);
        final MaxParams s = (MaxParams) e.eval("new MaxParams.static(function(){ return arguments })");
        final ScriptObjectMirror m = (ScriptObjectMirror)s.method(true, Byte.MIN_VALUE, Short.MIN_VALUE, 'a', Integer.MAX_VALUE, Float.MAX_VALUE, Long.MAX_VALUE, Double.MAX_VALUE,
                "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26",
                "27", "28", "29", "30", "31", "32", "33", "34", "35", "36", "37", "38", "39", "40", "41", "42", "43", "44",
                "45", "46", "47", "48", "49", "50", "51", "52", "53", "54", "55", "56", "57", "58", "59", "60", "61", "62",
                "63", "64", "65", "66", "67", "68", "69", "70", "71", "72", "73", "74", "75", "76", "77", "78", "79", "80",
                "81", "82", "83", "84", "85", "86", "87", "88", "89", "90", "91", "92", "93", "94", "95", "96", "97", "98",
                "99", "100", "101", "102", "103", "104", "105", "106", "107", "108", "109", "110", "111", "112", "113", "114",
                "115", "116", "117", "118", "119", "120", "121", "122", "123", "124", "125", "126", "127", "128", "129", "130",
                "131", "132", "133", "134", "135", "136", "137", "138", "139", "140", "141", "142", "143", "144", "145", "146",
                "147", "148", "149", "150", "151", "152", "153", "154", "155", "156", "157", "158", "159", "160", "161", "162",
                "163", "164", "165", "166", "167", "168", "169", "170", "171", "172", "173", "174", "175", "176", "177", "178",
                "179", "180", "181", "182", "183", "184", "185", "186", "187", "188", "189", "190", "191", "192", "193", "194",
                "195", "196", "197", "198", "199", "200", "201", "202", "203", "204", "205", "206", "207", "208", "209", "210",
                "211", "212", "213", "214", "215", "216", "217", "218", "219", "220", "221", "222", "223", "224", "225", "226",
                "227", "228", "229", "230", "231", "232", "233", "234", "235", "236", "237", "238", "239", "240", "241", "242",
                "243", "244", "245", "246", "247", "248", "249", "250", "251");
        Assert.assertEquals(true, m.getSlot(0));
        Assert.assertEquals((int) Byte.MIN_VALUE, m.getSlot(1)); // Byte becomes Integer
        Assert.assertEquals((int) Short.MIN_VALUE, m.getSlot(2)); // Short becomes Integer
        Assert.assertEquals('a', m.getSlot(3));
        Assert.assertEquals(Integer.MAX_VALUE, m.getSlot(4));
        Assert.assertEquals((double) Float.MAX_VALUE, m.getSlot(5)); // Float becomes Double
        Assert.assertEquals(Long.MAX_VALUE, m.getSlot(6)); // Long was untouched
        Assert.assertEquals(Double.MAX_VALUE, m.getSlot(7));
        for (int i = 8; i < 252; ++i) {
            Assert.assertEquals(String.valueOf(i), m.getSlot(i));
        }
    }

    public interface TestScriptObjectMirror {
        public JSObject getJSObject();
        public ScriptObjectMirror getScriptObjectMirror();
        public Map<Object, Object> getMap();
        public Bindings getBindings();
    }

    @Test
    public static void testReturnsScriptObjectMirror() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("TestScriptObjectMirrorClass", TestScriptObjectMirror.class);
        final TestScriptObjectMirror tsom = (TestScriptObjectMirror)e.eval(
                "new TestScriptObjectMirrorClass.static({\n" +
                "  getJSObject: function() { return { 'kind': 'JSObject' } },\n" +
                "  getScriptObjectMirror: function() { return { 'kind': 'ScriptObjectMirror' } },\n" +
                "  getMap: function() { return { 'kind': 'Map' } },\n" +
                "  getBindings: function() { return { 'kind': 'Bindings' } } })\n");
        Assert.assertEquals(tsom.getJSObject().getMember("kind"), "JSObject");
        Assert.assertEquals(tsom.getScriptObjectMirror().getMember("kind"), "ScriptObjectMirror");
        Assert.assertEquals(tsom.getMap().get("kind"), "Map");
        Assert.assertEquals(tsom.getBindings().get("kind"), "Bindings");
    }

    public interface TestListAdapter {
        public List<Object> getList();
        public Collection<Object> getCollection();
        public Queue<Object> getQueue();
        public Deque<Object> getDequeue();
    }

    @Test
    public static void testReturnsListAdapter() throws ScriptException {
        final ScriptEngine e = createEngine();
        e.put("TestListAdapterClass", TestListAdapter.class);
        final TestListAdapter tla = (TestListAdapter)e.eval(
                "new TestListAdapterClass.static({\n" +
                "  getList: function() { return [ 'List' ] },\n" +
                "  getCollection: function() { return [ 'Collection' ] },\n" +
                "  getQueue: function() { return [ 'Queue' ] },\n" +
                "  getDequeue: function() { return [ 'Dequeue' ] } })\n");
        Assert.assertEquals(tla.getList().get(0), "List");
        Assert.assertEquals(tla.getCollection().iterator().next(), "Collection");
        Assert.assertEquals(tla.getQueue().peek(), "Queue");
        Assert.assertEquals(tla.getDequeue().peek(), "Dequeue");
    }

    @Test
    public static void testMirrorAdapter() throws ScriptException {
        final NashornScriptEngine e = (NashornScriptEngine) createEngine();
        e.setBindings(e.createBindings(), ScriptContext.GLOBAL_SCOPE); // Null by default

        // Referencing functions from across scopes causes them to be wrapped in ScriptObjectMirrors
        e.eval("function convertObjectFromEngineScope(){ return new java.util.concurrent.Callable(o).call(); }", e.getBindings(ScriptContext.ENGINE_SCOPE));
        e.eval("function convertObjectFromGlobalScope(){ return new java.util.concurrent.Callable(o).call(); }", e.getBindings(ScriptContext.GLOBAL_SCOPE));
        e.eval("function convertFuncFromEngineScope(){ return new java.util.concurrent.Callable(g).call(); }", e.getBindings(ScriptContext.ENGINE_SCOPE));
        e.eval("function convertFuncFromGlobalScope(){ return new java.util.concurrent.Callable(g).call(); }", e.getBindings(ScriptContext.GLOBAL_SCOPE));
        e.eval("function convertParamFromEngineScope(){ return Java.type('org.openjdk.nashorn.internal.runtime.linker.test.JavaAdapterTest').m(f);}", e.getBindings(ScriptContext.ENGINE_SCOPE));
        e.eval("function convertParamFromGlobalScope(){ return Java.type('org.openjdk.nashorn.internal.runtime.linker.test.JavaAdapterTest').m(f);}", e.getBindings(ScriptContext.GLOBAL_SCOPE));

        e.eval("var o = { call: function () { return 'ok from o'; } }", e.getBindings(ScriptContext.ENGINE_SCOPE));
        e.eval("function g() { return 'ok from g'; }", e.getBindings(ScriptContext.ENGINE_SCOPE));
        e.eval("function f(a) { return a.toUpperCase(); }", e.getBindings(ScriptContext.ENGINE_SCOPE));

        try {
            Assert.assertEquals(e.invokeFunction("convertObjectFromEngineScope"), "ok from o");
            Assert.assertEquals(e.invokeFunction("convertObjectFromGlobalScope"), "ok from o");
            Assert.assertEquals(e.invokeFunction("convertFuncFromEngineScope"), "ok from g");
            Assert.assertEquals(e.invokeFunction("convertFuncFromGlobalScope"), "ok from g");
            Assert.assertEquals(e.invokeFunction("convertParamFromEngineScope"), "OK");
            Assert.assertEquals(e.invokeFunction("convertParamFromGlobalScope"), "OK");
        } catch (final NoSuchMethodException x) {
            throw new RuntimeException(x);
        }
    }

    public static String m(final Function<String, String> f){
        return f.apply("ok");
    }
}
