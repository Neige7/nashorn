/*
 * Copyright (c) 2015, Oracle and/or its affiliates. All rights reserved.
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
package org.openjdk.dynalink.test;

import static org.openjdk.nashorn.internal.dynalink.StandardNamespace.PROPERTY;
import static org.openjdk.nashorn.internal.dynalink.StandardOperation.GET;

import java.io.Serializable;
import java.lang.invoke.CallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import org.openjdk.nashorn.internal.dynalink.CallSiteDescriptor;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.DynamicLinkerFactory;
import org.openjdk.nashorn.internal.dynalink.Operation;
import org.openjdk.nashorn.internal.dynalink.SecureLookupSupplier;
import org.openjdk.nashorn.internal.dynalink.StandardNamespace;
import org.openjdk.nashorn.internal.dynalink.beans.BeansLinker;
import org.openjdk.nashorn.internal.dynalink.linker.ConversionComparator;
import org.openjdk.nashorn.internal.dynalink.linker.ConversionComparator.Comparison;
import org.openjdk.nashorn.internal.dynalink.linker.GuardedInvocation;
import org.openjdk.nashorn.internal.dynalink.linker.GuardingDynamicLinker;
import org.openjdk.nashorn.internal.dynalink.linker.GuardingTypeConverterFactory;
import org.openjdk.nashorn.internal.dynalink.linker.LinkRequest;
import org.openjdk.nashorn.internal.dynalink.linker.LinkerServices;
import org.openjdk.nashorn.internal.dynalink.linker.TypeBasedGuardingDynamicLinker;
import org.openjdk.nashorn.internal.dynalink.linker.support.SimpleLinkRequest;
import org.openjdk.nashorn.internal.dynalink.support.SimpleRelinkableCallSite;
import org.openjdk.nashorn.internal.runtime.ClassCache;
import org.openjdk.nashorn.api.scripting.AbstractJSObject;
import org.testng.Assert;
import org.testng.annotations.Test;

@SuppressWarnings("javadoc")
public class DynamicLinkerFactoryTest {

    private static final Operation GET_PROPERTY = GET.withNamespace(PROPERTY);

    private static DynamicLinkerFactory newDynamicLinkerFactory(final boolean resetClassLoader) {
        final DynamicLinkerFactory factory = new DynamicLinkerFactory();
        if (resetClassLoader) {
            factory.setClassLoader(null);
        }
        return factory;
    }

    @Test
    public void objectConverterIsolation() throws Throwable {
        class Conversions implements GuardingDynamicLinker, GuardingTypeConverterFactory {
            int requests;

            @Override
            public GuardedInvocation getGuardedInvocation(final LinkRequest request, final LinkerServices services) {
                return null;
            }

            @Override
            public GuardedInvocation convertToType(final Class<?> source, final Class<?> target,
                    final Supplier<MethodHandles.Lookup> lookup) {
                if (source != Object.class || (target != String.class && target != Integer.class)) {
                    return null;
                }
                final Object value = target == String.class ? lookup.get().lookupClass().getName() : ++requests;
                return new GuardedInvocation(MethodHandles.dropArguments(MethodHandles.constant(target, value), 0, source));
            }
        }

        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        final Conversions conversions = new Conversions();
        factory.setPrioritizedLinker(conversions);
        for (int i = 1; i <= 2; i++) {
            final LinkerServices services = factory.createLinker().getLinkerServices();
            final MethodHandle cached = services.getTypeConverter(Object.class, Integer.class);
            Assert.assertSame(services.getTypeConverter(Object.class, Integer.class), cached);
            Assert.assertEquals((int)cached.invoke(new Object()), i);
            Assert.assertEquals(conversions.requests, i);
            final MethodHandle reverse = services.getTypeConverter(Integer.class, Object.class);
            Assert.assertSame(services.getTypeConverter(Integer.class, Object.class), reverse);
            Assert.assertEquals(reverse.invoke(42), Integer.valueOf(42));
            Assert.assertSame(services.getTypeConverter(Object.class, Integer.class), cached);
            Assert.assertSame(services.getTypeConverter(Object.class, Object.class).invoke(this), this);

            // A converter that consulted the caller's lookup must never enter either cache.
            final Supplier<MethodHandle> scoped = () -> services.getTypeConverter(Object.class, String.class);
            final MethodHandle local = services.getWithLookup(scoped, new SecureLookupSupplier(MethodHandles.lookup()));
            Assert.assertEquals(local.invoke(new Object()), getClass().getName());
            Assert.assertEquals(scoped.get().invoke(new Object()), MethodHandles.publicLookup().lookupClass().getName());
        }
    }

    @Test
    public void conversionsWithoutFactories() throws Throwable {
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        factory.setAutoConversionStrategy((handle, type) -> MethodHandles.dropArguments(
                MethodHandles.constant(String.class, "adapted"), 0, type.parameterArray()));
        final LinkerServices services = factory.createLinker().getLinkerServices();
        Assert.assertTrue(services.canConvert(Integer.class, Number.class));
        Assert.assertFalse(services.canConvert(Number.class, Integer.class));
        final MethodHandle cast = services.getTypeConverter(Number.class, Integer.class);
        Assert.assertSame(services.getTypeConverter(Number.class, Integer.class), cast);
        Assert.assertEquals((int)cast.invoke(42), 42);
        Assert.assertFalse(services.canConvert(Number.class, Integer.class));
        Assert.assertEquals((int)services.getTypeConverter(Object.class, int.class).invoke((Object)42), 42);
        services.getTypeConverter(Object.class, void.class).invokeExact((Object)42);
        final Object plugin = java.lang.reflect.Proxy.newProxyInstance(new ClassLoader(null) {},
                new Class<?>[] {Runnable.class}, (proxy, method, args) -> null);
        final Class<?> pluginType = plugin.getClass();
        final MethodHandle pluginCast = services.getTypeConverter(Object.class, pluginType);
        Assert.assertSame(pluginCast.invoke(plugin), plugin);
        Assert.assertNull(pluginCast.invoke((Object)null));
        try {
            pluginCast.invoke(new Object());
            Assert.fail("A plugin cast must check its result type");
        } catch (final ClassCastException expected) {
            // A failed cast must not replace the linker-local converter.
        }
        Assert.assertSame(services.getTypeConverter(Object.class, pluginType), pluginCast);
        Assert.assertNotSame(factory.createLinker().getLinkerServices().getTypeConverter(Object.class, pluginType), pluginCast);
        // Mix Object with several parent-loaded sources and their inverses on one local class.
        final Object value = new ArrayList<Object>() { private static final long serialVersionUID = 1L; };
        final Class<?> type = value.getClass();
        final Class<?>[] sources = {Object.class, Serializable.class, List.class, Cloneable.class, java.util.RandomAccess.class};
        final MethodHandle[] casts = new MethodHandle[sources.length];
        for (int i = 0; i < sources.length; i++) {
            casts[i] = services.getTypeConverter(sources[i], type);
        }
        for (int i = sources.length - 1; i >= 0; i--) {
            final Class<?> source = sources[i];
            final MethodHandle reverse = services.getTypeConverter(type, source);
            Assert.assertEquals(reverse.type(), MethodType.methodType(source, type));
            Assert.assertSame(reverse.invoke(value), value);
            Assert.assertSame(services.getTypeConverter(source, type), casts[i]);
            Assert.assertEquals(casts[i].type(), MethodType.methodType(type, source));
            Assert.assertSame(casts[i].invoke(value), value);
        }
        final MethodHandle adapted = services.asType(MethodHandles.identity(String.class),
                MethodType.methodType(String.class, Object.class));
        Assert.assertEquals(adapted.invoke(new Object()), "adapted");
        try {
            services.canConvert(void.class, int.class);
            Assert.fail("void is not a valid converter parameter");
        } catch (final IllegalArgumentException expected) {
            // MethodType rejects void parameters even when no converter factory is installed.
        }
    }

    @Test
    public void decliningConverterCache() throws Throwable {
        class DecliningLinker implements GuardingDynamicLinker, GuardingTypeConverterFactory {
            int requests;

            @Override
            public GuardedInvocation getGuardedInvocation(final LinkRequest request, final LinkerServices services) {
                return null;
            }

            @Override
            public GuardedInvocation convertToType(final Class<?> source, final Class<?> target,
                    final Supplier<MethodHandles.Lookup> lookup) {
                requests++;
                return null;
            }
        }
        final DecliningLinker linker = new DecliningLinker();
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        factory.setPrioritizedLinker(linker);
        factory.setFallbackLinkers();
        final Object value = new ArrayList<Object>() { private static final long serialVersionUID = 1L; };
        final Class<?> type = value.getClass();
        final MethodHandle identity = MethodHandles.identity(type);
        factory.setAutoConversionStrategy((handle, requested) -> {
            // An adapted fallback must not be installed as a custom filter.
            Assert.assertSame(handle, identity);
            return handle;
        });
        final Class<?>[] parents = {Serializable.class, List.class, Cloneable.class};
        for (int round = 1; round <= 2; round++) {
            final LinkerServices services = factory.createLinker().getLinkerServices();
            final MethodHandle[] down = new MethodHandle[parents.length];
            final MethodHandle[] up = new MethodHandle[parents.length];
            for (int i = 0; i < parents.length; i++) {
                if (round == 2) {
                    Assert.assertFalse(services.canConvert(parents[i], type));
                }
                down[i] = services.getTypeConverter(parents[i], type);
                up[i] = services.getTypeConverter(type, parents[i]);
            }
            // Revisit the inline and mapped pairs in both lookup orders.
            for (int i = 0; i < parents.length; i++) {
                Assert.assertFalse(services.canConvert(parents[i], type));
                Assert.assertTrue(services.canConvert(type, parents[i]));
                Assert.assertSame(services.getTypeConverter(parents[i], type), down[i]);
                Assert.assertSame(services.getTypeConverter(type, parents[i]), up[i]);
                Assert.assertSame(down[i].invoke(value), value);
                Assert.assertSame(up[i].invoke(value), value);
                Assert.assertSame(services.asType(identity, down[i].type()).invoke(value), value);
            }
            Assert.assertEquals(linker.requests, round * parents.length);
        }
    }

    @Test
    public void linkerComposition() throws Throwable {
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        final List<String> calls = new ArrayList<>();
        final TypeBasedGuardingDynamicLinker strings = new TypeBasedGuardingDynamicLinker() {
            @Override public boolean canLinkType(final Class<?> type) {
                return type == String.class;
            }
            @Override public GuardedInvocation getGuardedInvocation(final LinkRequest request, final LinkerServices services) {
                calls.add("strings");
                return null;
            }
        };
        final GuardingDynamicLinker fallback = (request, services) -> {
            calls.add("fallback");
            return new GuardedInvocation(MethodHandles.identity(Object.class));
        };
        factory.setPrioritizedLinkers(strings, strings);
        factory.setFallbackLinkers(fallback);
        final DynamicLinker grouped = factory.createLinker();
        factory.setPrioritizedLinkers(strings, fallback);
        factory.setFallbackLinkers();
        final DynamicLinker separate = factory.createLinker();
        final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.publicLookup(),
                GET_PROPERTY.named("value"), MethodType.methodType(Object.class, Object.class));
        final Object receiver = new Object();
        final MethodHandle first = grouped.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker();
        Assert.assertSame(first.invokeExact(receiver), receiver);
        Assert.assertEquals(calls, Arrays.asList("fallback"));
        calls.clear();
        final MethodHandle second = separate.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker();
        Assert.assertSame(second.invokeExact(receiver), receiver);
        Assert.assertEquals(calls, Arrays.asList("strings", "fallback"));
    }

    @Test
    public void defaultFallbackSnapshots() throws Throwable {
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        factory.setPrioritizedLinker((request, services) -> null);
        final LinkerServices original = factory.createLinker().getLinkerServices();
        factory.setFallbackLinkers();
        final LinkerServices disabled = factory.createLinker().getLinkerServices();
        factory.setFallbackLinkers((GuardingDynamicLinker[])null);
        final LinkerServices restored = factory.createLinker().getLinkerServices();
        factory.setPrioritizedLinker((request, services) -> new GuardedInvocation(MethodHandles.identity(Object.class)));
        final LinkerServices overridden = factory.createLinker().getLinkerServices();
        final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.publicLookup(),
                GET_PROPERTY.named("empty"), MethodType.methodType(Object.class, Object.class));
        final Object receiver = new ArrayList<>();
        final LinkRequest request = new SimpleLinkRequest(descriptor, false, receiver);
        Assert.assertNull(disabled.getGuardedInvocation(request));
        Assert.assertSame(overridden.getGuardedInvocation(request).getInvocation().invoke(receiver), receiver);
        for (final LinkerServices services : Arrays.asList(original, restored)) {
            Assert.assertEquals(services.getGuardedInvocation(request).getInvocation().invoke(receiver), Boolean.TRUE);
        }
    }

    @Test
    public void dynamicMethodSignatures() throws Throwable {
        final DynamicLinker linker = newDynamicLinkerFactory(true).createLinker();
        final Operation getMethod = GET.withNamespace(StandardNamespace.METHOD);
        final Object receiver = "sample";
        for (final String name : Arrays.asList("charAt", "substring")) {
            final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.publicLookup(),
                    getMethod.named(name), MethodType.methodType(Object.class, Object.class));
            final Object method = linker.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker().invokeExact(receiver);
            final String text = method.toString();
            Assert.assertEquals(method.toString(), text);
            if (name.equals("charAt")) {
                Assert.assertEquals(text, "[" + method.getClass().getName() + " char java.lang.String.charAt(int)]");
            } else {
                Assert.assertTrue(text.contains("String java.lang.String.substring(int)"), text);
                Assert.assertTrue(text.contains("String java.lang.String.substring(int,int)"), text);
            }
        }
        final Object constructor = BeansLinker.getConstructorMethod(ArrayList.class, "int");
        Assert.assertTrue(BeansLinker.isDynamicConstructor(constructor));
        Assert.assertEquals(constructor.toString(), "[" + constructor.getClass().getName() + " java.util.ArrayList(int)]");
    }

    @Test
    public void concurrentClassCacheInitialization() throws Exception {
        final ClassCache<Object> cache = new ClassCache<Object>() {
            @Override protected Object computeValue(final Class<?> type) {
                Assert.assertFalse(Thread.holdsLock(this));
                return new Object();
            }
        };
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (final Class<?> type : new Class<?>[] {String.class, getClass()}) {
                final CyclicBarrier start = new CyclicBarrier(2);
                final Callable<Object> read = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return cache.get(type);
                };
                final Future<Object> first = pool.submit(read);
                final Future<Object> second = pool.submit(read);
                final Object value = first.get(20, TimeUnit.SECONDS);
                Assert.assertSame(second.get(20, TimeUnit.SECONDS), value);
                Assert.assertSame(cache.get(type), value);
            }
            Assert.assertNotSame(cache.get(String.class), cache.get(getClass()));
            final LinkerServices services = newDynamicLinkerFactory(true).createLinker().getLinkerServices();
            for (final Class<?> type : new Class<?>[] {DynamicLinker.class, DynamicLinkerFactory.class}) {
                final CyclicBarrier start = new CyclicBarrier(2);
                final Callable<MethodHandle> read = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    return services.getTypeConverter(Object.class, type);
                };
                final Future<MethodHandle> first = pool.submit(read);
                final Future<MethodHandle> second = pool.submit(read);
                final MethodHandle cast = first.get(20, TimeUnit.SECONDS);
                Assert.assertEquals(cast.type(), MethodType.methodType(type, Object.class));
                Assert.assertSame(second.get(20, TimeUnit.SECONDS), cast);
                Assert.assertSame(services.getTypeConverter(Object.class, type), cast);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void converterRegistrationOrder() throws Throwable {
        class Converter implements GuardingDynamicLinker, GuardingTypeConverterFactory, ConversionComparator {
            final int value;
            final Comparison choice;

            Converter(final int value, final Comparison choice) {
                this.value = value;
                this.choice = choice;
            }

            @Override public GuardedInvocation getGuardedInvocation(final LinkRequest request, final LinkerServices services) {
                return null;
            }
            @Override public Comparison compareConversion(final Class<?> source, final Class<?> a, final Class<?> b) {
                return choice;
            }
            @Override public GuardedInvocation convertToType(final Class<?> source, final Class<?> target,
                    final Supplier<MethodHandles.Lookup> lookup) {
                return new GuardedInvocation(MethodHandles.dropArguments(MethodHandles.constant(target, value), 0, source));
            }
        }
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        final Converter first = new Converter(1, Comparison.TYPE_1_BETTER);
        final Converter last = new Converter(2, Comparison.TYPE_2_BETTER);
        factory.setPrioritizedLinker(first);
        factory.setFallbackLinkers(last);
        final LinkerServices[] services = new LinkerServices[5];
        services[0] = factory.createLinker().getLinkerServices();
        services[1] = factory.createLinker().getLinkerServices();
        factory.setPrioritizedLinkers();
        services[2] = factory.createLinker().getLinkerServices();
        factory.setFallbackLinkers(first);
        services[3] = factory.createLinker().getLinkerServices();
        factory.setPrioritizedLinker(last);
        services[4] = factory.createLinker().getLinkerServices();
        // Use each snapshot for the first time after the final reconfiguration.
        final Converter[] expected = {first, first, last, first, last};
        for (int i = 0; i < services.length; i++) {
            Assert.assertSame(services[i].compareConversion(Object.class, Integer.class, String.class), expected[i].choice);
            Assert.assertEquals((int)services[i].getTypeConverter(Object.class, Integer.class).invoke(this), expected[i].value);
        }
    }

    @Test
    public void rediscoverLinkers() throws Exception {
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        factory.setPrioritizedLinker((request, services) -> null);
        final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.publicLookup(),
                GET.withNamespace(StandardNamespace.METHOD).named("to_string"), MethodType.methodType(Object.class, Object.class));
        final LinkRequest request = new SimpleLinkRequest(descriptor, false, "receiver");
        Assert.assertNull(factory.createLinker().getLinkerServices().getGuardedInvocation(request));
        final ClassLoader loader = getClass().getClassLoader();
        factory.setClassLoader(new ClassLoader(loader) {
            @Override public Class<?> loadClass(final String name) throws ClassNotFoundException {
                if (name.equals(TrustedUnderscoreNameLinkerExporter.class.getName())) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name);
            }
        });
        factory.createLinker();
        final List<ServiceConfigurationError> errors = factory.getAutoLoadingErrors();
        Assert.assertFalse(errors.isEmpty());
        factory.setClassLoader(loader);
        final LinkerServices discovered = factory.createLinker().getLinkerServices();
        Assert.assertTrue(factory.getAutoLoadingErrors().isEmpty());
        Assert.assertFalse(errors.isEmpty());
        factory.setClassLoader(null);
        Assert.assertNull(factory.createLinker().getLinkerServices().getGuardedInvocation(request));
        Assert.assertNotNull(discovered.getGuardedInvocation(request));
    }

    @Test
    public void concurrentConverterPublication() throws Throwable {
        final CyclicBarrier entered = new CyclicBarrier(2);
        final Object plugin = java.lang.reflect.Proxy.newProxyInstance(new ClassLoader(null) {},
                new Class<?>[] {Runnable.class}, (proxy, method, args) -> null);
        final Class<?> pluginType = plugin.getClass();
        class Conversions implements GuardingDynamicLinker, GuardingTypeConverterFactory {
            @Override
            public GuardedInvocation getGuardedInvocation(final LinkRequest request, final LinkerServices services) {
                return null;
            }

            @Override
            public GuardedInvocation convertToType(final Class<?> source, final Class<?> target,
                    final Supplier<MethodHandles.Lookup> lookup) throws Exception {
                if (source == Serializable.class && target == pluginType) {
                    entered.await(10, TimeUnit.SECONDS);
                    return null;
                }
                if (source != Number.class || target != Integer.class) {
                    return null;
                }
                // A lock held across converter creation would prevent the second thread entering.
                entered.await(10, TimeUnit.SECONDS);
                final MethodHandle guard = MethodHandles.publicLookup().findVirtual(Class.class, "isInstance",
                        MethodType.methodType(boolean.class, Object.class)).bindTo(Long.class)
                        .asType(MethodType.methodType(boolean.class, source));
                return new GuardedInvocation(MethodHandles.dropArguments(MethodHandles.constant(target, 17), 0, source), guard);
            }
        }
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
        factory.setPrioritizedLinker(new Conversions());
        final LinkerServices services = factory.createLinker().getLinkerServices();
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            final Future<MethodHandle> a = pool.submit(() -> services.getTypeConverter(Number.class, Integer.class));
            final Future<MethodHandle> b = pool.submit(() -> services.getTypeConverter(Number.class, Integer.class));
            final MethodHandle cast = a.get(20, TimeUnit.SECONDS);
            Assert.assertSame(b.get(20, TimeUnit.SECONDS), cast);
            Assert.assertSame(services.getTypeConverter(Number.class, Integer.class), cast);
            Assert.assertTrue(services.canConvert(Number.class, Integer.class));
            Assert.assertEquals((int)cast.invoke(42L), 17);
            Assert.assertEquals((int)cast.invoke(42), 42);
            final LinkerServices fresh = factory.createLinker().getLinkerServices();
            final Future<Boolean> first = pool.submit(() -> fresh.canConvert(Number.class, Integer.class));
            final Future<Boolean> second = pool.submit(() -> fresh.canConvert(Number.class, Integer.class));
            Assert.assertTrue(first.get(20, TimeUnit.SECONDS));
            Assert.assertTrue(second.get(20, TimeUnit.SECONDS));
            Assert.assertEquals((int)fresh.getTypeConverter(Number.class, Integer.class).invoke(42L), 17);
            final Callable<MethodHandle> read = () -> services.getTypeConverter(Serializable.class, pluginType);
            final Future<MethodHandle> left = pool.submit(read);
            final Future<MethodHandle> right = pool.submit(read);
            final MethodHandle fallback = left.get(20, TimeUnit.SECONDS);
            Assert.assertSame(right.get(20, TimeUnit.SECONDS), fallback);
            Assert.assertSame(read.call(), fallback);
            Assert.assertSame(fallback.invoke(plugin), plugin);
            Assert.assertFalse(services.canConvert(Serializable.class, pluginType));
            // Occupy the first reverse slot before racing to publish an additional pair.
            final MethodHandle initial = fresh.getTypeConverter(Runnable.class, pluginType);
            final Callable<MethodHandle> additional = () -> fresh.getTypeConverter(Serializable.class, pluginType);
            final Future<MethodHandle> x = pool.submit(additional);
            final Future<MethodHandle> y = pool.submit(additional);
            final MethodHandle published = x.get(20, TimeUnit.SECONDS);
            Assert.assertSame(y.get(20, TimeUnit.SECONDS), published);
            Assert.assertSame(additional.call(), published);
            Assert.assertSame(fresh.getTypeConverter(Runnable.class, pluginType), initial);
            Assert.assertSame(published.invoke(plugin), plugin);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void independentRelinkCounts() throws Throwable {
        final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.publicLookup(),
                GET_PROPERTY.named("value"), MethodType.methodType(Object.class, Object.class));
        class Site extends SimpleRelinkableCallSite {
            MethodHandle afterReset;
            Site() { super(descriptor); }

            @Override public void resetAndRelink(final GuardedInvocation invocation, final MethodHandle fallback) {
                Assert.assertNull(afterReset);
                afterReset = fallback;
                super.resetAndRelink(invocation, fallback);
            }
            @Override public void relink(final GuardedInvocation invocation, final MethodHandle fallback) {
                if (afterReset != null) {
                    Assert.assertSame(fallback, afterReset);
                }
                super.relink(invocation, fallback);
            }
        }
        // Force every invocation back through the installed fallback.
        final MethodHandle guard = MethodHandles.dropArguments(MethodHandles.constant(boolean.class, false), 0, Object.class);
        for (final int threshold : new int[] {0, 1, 3}) {
            final DynamicLinkerFactory factory = newDynamicLinkerFactory(true);
            factory.setUnstableRelinkThreshold(threshold);
            final List<Boolean> unstable = new ArrayList<>();
            factory.setPrioritizedLinker((request, services) -> {
                unstable.add(request.isCallSiteUnstable());
                final StackTraceElement location = DynamicLinker.getLinkedCallSiteLocation();
                if (location != null) {
                    Assert.assertNotEquals(location.getClassName(), DynamicLinker.class.getName());
                }
                return new GuardedInvocation(MethodHandles.identity(Object.class), guard);
            });
            final DynamicLinker linker = factory.createLinker();
            final Site a = linker.link(new Site());
            final Site b = linker.link(new Site());
            final MethodHandle first = a.dynamicInvoker();
            final MethodHandle second = b.dynamicInvoker();
            final Object receiver = new Object();
            for (int i = 0; i < 6; i++) {
                Assert.assertSame(first.invokeExact(receiver), receiver);
                Assert.assertEquals(unstable.get(i).booleanValue(), threshold > 0 && i >= threshold);
            }
            Assert.assertSame(second.invokeExact(receiver), receiver);
            Assert.assertFalse(unstable.get(6));
            Assert.assertSame(first.invokeExact(receiver), receiver);
            Assert.assertEquals(unstable.get(7).booleanValue(), threshold > 0);
            Assert.assertEquals(a.afterReset != null, threshold > 0);
            Assert.assertNull(b.afterReset);
            for (int i = 0; i < 5; i++) {
                Assert.assertSame(second.invokeExact(receiver), receiver);
            }
            if (threshold > 0) {
                Assert.assertNotNull(b.afterReset);
                Assert.assertNotSame(a.afterReset, b.afterReset);
            }
        }
    }

    @Test
    public void nashornExportedLinkerJSObjectTest() {
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(false);
        final DynamicLinker linker = factory.createLinker();

        final MethodType mt = MethodType.methodType(Object.class, Object.class);
        final Operation op = GET_PROPERTY.named("foo");
        final CallSite cs = linker.link(new SimpleRelinkableCallSite(new CallSiteDescriptor(
                MethodHandles.publicLookup(), op, mt)));
        final boolean[] reachedGetMember = new boolean[1];
        // check that the nashorn exported linker can be used for user defined JSObject
        final Object obj = new AbstractJSObject() {
                @Override
                public Object getMember(final String name) {
                    reachedGetMember[0] = true;
                    return name.equals("foo")? "bar" : "<unknown>";
                }
            };

        Object value = null;
        try {
            value = cs.getTarget().invoke(obj);
        } catch (final Throwable th) {
            throw new RuntimeException(th);
        }

        Assert.assertTrue(reachedGetMember[0]);
        Assert.assertEquals(value, "bar");
    }

    @Test
    public void nashornExportedLinkerScriptObjectMirrorTest() {
        final DynamicLinkerFactory factory = newDynamicLinkerFactory(false);
        final DynamicLinker linker = factory.createLinker();

        // check that the nashorn exported linker can be used for ScriptObjectMirror
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        final MethodType mt = MethodType.methodType(Object.class, Object.class);
        final Operation op = GET_PROPERTY.named("foo");
        final CallSite cs = linker.link(new SimpleRelinkableCallSite(new CallSiteDescriptor(
                MethodHandles.publicLookup(), op, mt)));
        Object value = null;
        try {
            final Object obj = engine.eval("({ foo: 'hello' })");
            value = cs.getTarget().invoke(obj);
        } catch (final Throwable th) {
            throw new RuntimeException(th);
        }
        Assert.assertEquals(value, "hello");
    }
}
