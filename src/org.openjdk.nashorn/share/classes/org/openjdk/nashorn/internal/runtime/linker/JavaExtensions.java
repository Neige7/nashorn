/*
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
 */

package org.openjdk.nashorn.internal.runtime.linker;

import static org.openjdk.nashorn.internal.runtime.ECMAErrors.typeError;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.SwitchPoint;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import org.openjdk.nashorn.internal.dynalink.CallSiteDescriptor;
import org.openjdk.nashorn.internal.dynalink.StandardOperation;
import org.openjdk.nashorn.internal.dynalink.linker.GuardedInvocation;
import org.openjdk.nashorn.internal.dynalink.linker.LinkRequest;
import org.openjdk.nashorn.internal.dynalink.linker.LinkerServices;
import org.openjdk.nashorn.internal.dynalink.linker.support.Lookup;
import org.openjdk.nashorn.api.scripting.AbstractJSObject;
import org.openjdk.nashorn.api.scripting.JSObject;
import org.openjdk.nashorn.api.scripting.NashornException;
import org.openjdk.nashorn.api.scripting.ScriptObjectMirror;
import org.openjdk.nashorn.internal.objects.Global;
import org.openjdk.nashorn.internal.runtime.ConsString;
import org.openjdk.nashorn.internal.runtime.Context;
import org.openjdk.nashorn.internal.runtime.JSONListAdapter;
import org.openjdk.nashorn.internal.runtime.ScriptFunction;
import org.openjdk.nashorn.internal.runtime.ScriptObject;
import org.openjdk.nashorn.internal.runtime.ScriptRuntime;

/** Receiver types and callbacks are owned by one engine, never by a VM-wide class cache. */
public final class JavaExtensions {
    private static final Lookup LOOKUP = new Lookup(MethodHandles.lookup());
    private static final MethodHandle CHECK_KEY = LOOKUP.findOwnStatic(
            "checkKey", boolean.class, Set.class, String.class, Object.class, Object.class);
    private static final MethodHandle GET_EXTENSION = LOOKUP.findOwnStatic(
            "getExtension", Object.class, Getter.class, Object.class);
    private final Object owner = new Object();
    private final Map<String, Map<Class<?>, Method>> methods = new HashMap<>();
    private SwitchPoint switchPoint;
    private AtomicBoolean invalidated;
    private Set<String> indexedNames;

    /** @see org.openjdk.nashorn.api.scripting.NashornScriptEngine#registerExtension */
    public synchronized <T> void register(final Class<T> type, final String name,
            final BiFunction<? super T, Object[], ?> callback) {
        Objects.requireNonNull(callback);
        if (type.isPrimitive() || name.isEmpty()) {
            throw new IllegalArgumentException("Expected a reference type and a nonempty method name");
        }
        final Method method = methodForRegistration(type, name);
        method.target = (receiver, args) -> {
            if (!type.isInstance(receiver)) {
                throw typeError("not.a.function", name);
            }
            return callback.apply(type.cast(receiver), args);
        };
    }

    /** Register a script function with its defining global and declared parameter count. */
    public synchronized void registerScript(final Class<?> type, final String name, final ScriptFunction function) {
        final Method method = methodForRegistration(type, name);
        final int arity = ScriptFunction.G$length(function);
        final ScriptOverloads previous = scriptOverloads(method);
        final ScriptCallback current = previous == null ? null : previous.get(arity);
        if (current == null || !current.isLocal() || current.function != function) {
            method.target = new ScriptOverloads(type, name, previous, arity, new ScriptCallback(function));
        }
    }

    private Method methodForRegistration(final Class<?> type, final String name) {
        Map<Class<?>, Method> overloads = methods.get(name);
        if (overloads == null) {
            final Method method = new Method(owner, name);
            methods.put(name, Collections.singletonMap(type, method));
            invalidate();
            return method;
        }
        // Replacing the only receiver cannot affect resolution. Already linked
        // getters and saved references read the same Method's volatile target.
        if (overloads.size() == 1) {
            final Method previous = overloads.get(type);
            if (previous != null) {
                return previous;
            }
            overloads = new LinkedHashMap<>(overloads);
            methods.put(name, overloads);
        }
        // The most recently registered of unrelated interfaces wins.
        final Method previous = overloads.remove(type);
        final Method method = previous != null ? previous : new Method(owner, name);
        overloads.put(type, method);
        invalidate();
        return method;
    }

    /** Remove just one script overload, revoking the method when the last overload is gone. */
    public synchronized boolean unregisterScript(final Class<?> type, final String name, final int arity) {
        final Map<Class<?>, Method> overloads = methods.get(name);
        final Method method = overloads == null ? null : overloads.get(type);
        final ScriptOverloads previous = scriptOverloads(method);
        if (previous == null || previous.get(arity) == null) {
            return false;
        }
        if (previous.size == 1) {
            return unregister(type, name);
        }
        // The receiver type and method identity are unchanged. Saved references see the new snapshot too.
        method.target = new ScriptOverloads(type, name, previous, arity, null);
        return true;
    }

    /** @see org.openjdk.nashorn.api.scripting.NashornScriptEngine#unregisterExtension */
    public synchronized boolean unregister(final Class<?> type, final String name) {
        Objects.requireNonNull(type);
        final Map<Class<?>, Method> overloads = methods.get(Objects.requireNonNull(name));
        final Method method = overloads == null ? null : overloads.get(type);
        if (method == null) {
            return false;
        }
        // A dormant call site or an explicit JS reference can outlive invalidation.
        method.target = null;
        if (overloads.size() == 1) {
            methods.remove(name);
        } else {
            overloads.remove(type);
        }
        invalidate();
        return true;
    }

    private void invalidate() {
        indexedNames = null;
        if (invalidated != null) {
            invalidated.set(true);
            invalidated = null;
        }
        if (switchPoint != null) {
            SwitchPoint.invalidateAll(new SwitchPoint[] { switchPoint });
            switchPoint = null;
        }
    }

    // An unstable named getter still has the bean linker's exact class guard.
    // Keep only a revocable Method (or undefined) and an engine-local version,
    // never the receiver class, registry or callback itself.
    static MethodHandle dynamicGetter(final String name) {
        return GET_EXTENSION.bindTo(new Getter(name));
    }

    private static Object getExtension(final Getter getter, final Object receiver) {
        final Resolution cached = getter.cached;
        if (cached != null && !cached.invalidated.get()) {
            return cached.value;
        }
        return Context.getContext().getExtensions().resolve(getter, receiver.getClass());
    }

    private synchronized Object resolve(final Getter getter, final Class<?> receiver) {
        if (invalidated == null) {
            invalidated = new AtomicBoolean();
        }
        final Object method = lookup(receiver, getter.name);
        final Object value = method == null ? ScriptRuntime.UNDEFINED : method;
        getter.cached = new Resolution(invalidated, value);
        return value;
    }

    private static final class Getter {
        final String name;
        volatile Resolution cached;

        Getter(final String name) {
            this.name = name;
        }
    }

    private static final class Resolution {
        final AtomicBoolean invalidated;
        final Object value;

        Resolution(final AtomicBoolean invalidated, final Object value) {
            this.invalidated = invalidated;
            this.value = value;
        }
    }

    synchronized SwitchPoint switchPoint() {
        if (switchPoint == null) {
            switchPoint = new SwitchPoint();
        }
        return switchPoint;
    }

    private synchronized Set<String> indexedNames() {
        if (indexedNames == null && !methods.isEmpty()) {
            // Cached guards can safely retain the names but not the registrations.
            indexedNames = new HashSet<>(methods.keySet());
        }
        return indexedNames;
    }

    private static String stringKey(final Object key) {
        return key instanceof String || key instanceof ConsString ? key.toString() : null;
    }

    private static boolean checkKey(final Set<String> names, final String name, final Object receiver, final Object key) {
        return name == null ? !names.contains(stringKey(key)) : name.equals(stringKey(key));
    }

    // For computed names, let the ordinary named linker decide member precedence.
    // Keep the generic fast path for numeric indices and engines without extensions.
    static GuardedInvocation linkIndex(final GuardedInvocation link, final LinkRequest request,
            final LinkerServices services) throws Exception {
        final CallSiteDescriptor desc = request.getCallSiteDescriptor();
        final MethodType site = desc.getMethodType();
        if (link == null || site.parameterCount() != 2 || !(desc instanceof NashornCallSiteDescriptor) ||
                site.parameterType(1).isPrimitive() || NashornCallSiteDescriptor.getStandardOperation(desc) != StandardOperation.GET ||
                request.getReceiver() instanceof JSObject || Context.getGlobal() == null) {
            return link;
        }
        final JavaExtensions extensions = Context.getContext().getExtensions();
        final SwitchPoint version = extensions.switchPoint();
        final Set<String> names = extensions.indexedNames();
        if (names == null) {
            return link.addSwitchPoint(version);
        }
        final String key = stringKey(request.getArguments()[1]);
        final String name = names.contains(key) ? key : null;
        final GuardedInvocation selected;
        if (name == null) {
            selected = link;
        } else {
            final CallSiteDescriptor named = ((NashornCallSiteDescriptor)desc).withKey(name);
            selected = services.getGuardedInvocation(request.replaceArguments(named, request.getReceiver()))
                    .dropArguments(1, site.parameterType(1));
        }
        final MethodHandle guard = selected.getGuard();
        final MethodHandle keyGuard = CHECK_KEY.bindTo(names).bindTo(name).asType(site.changeReturnType(boolean.class));
        final MethodHandle combined = guard == null ? keyGuard : MethodHandles.guardWithTest(
                guard.asType(keyGuard.type().dropParameterTypes(guard.type().parameterCount(), 2)), keyGuard,
                MethodHandles.dropArguments(MethodHandles.constant(boolean.class, false), 0, site.parameterList()));
        return selected.replaceMethods(selected.getInvocation(), combined).addSwitchPoint(version);
    }

    synchronized Object lookup(final Class<?> receiver, final String name) {
        final Map<Class<?>, Method> overloads = methods.get(name);
        if (overloads == null) {
            return null;
        }
        final Method exact = overloads.get(receiver);
        if (exact != null) {
            return exact;
        }
        Class<?> bestClass = null;
        Class<?> bestInterface = null;
        for (final Class<?> candidate : overloads.keySet()) {
            if (candidate == Object.class || !candidate.isAssignableFrom(receiver)) {
                continue;
            }
            if (candidate.isInterface()) {
                if (!hasSubinterface(overloads, candidate, receiver)) {
                    bestInterface = candidate;
                }
            } else if (bestClass == null || bestClass.isAssignableFrom(candidate)) {
                bestClass = candidate;
            }
        }
        return overloads.get(bestClass != null ? bestClass : bestInterface != null ? bestInterface : Object.class);
    }

    private static boolean hasSubinterface(final Map<Class<?>, Method> overloads, final Class<?> candidate,
            final Class<?> receiver) {
        for (final Class<?> other : overloads.keySet()) {
            if (other != candidate && other.isInterface() && candidate.isAssignableFrom(other) && other.isAssignableFrom(receiver)) {
                return true;
            }
        }
        return false;
    }

    // The call site must never bind a function, its global or a plugin class. Resolve the
    // current callback from the volatile registration, then pass positional arguments directly.
    static MethodHandle linkScriptCall(final Object callee, final int arity, final MethodHandle fallback) {
        // Don't add a second dispatch to sites that start out crossing globals.
        final ScriptOverloads methods = scriptOverloads(callee);
        final ScriptCallback callback = methods == null ? null : methods.get(arity);
        if (callback == null || !callback.isLocal() || ScriptCallback.INIT_ERROR == null) {
            return fallback;
        }
        // Keep the argument and result conversions on the stable side of the
        // indirect call. They are identical for every callback of this arity.
        final MethodHandle[] filters = new MethodHandle[arity + 1];
        Arrays.fill(filters, UNWRAP);
        final MethodHandle target = MethodHandles.exactInvoker(MethodType.genericMethodType(arity + 1));
        final MethodHandle invoke = MethodHandles.catchException(MethodHandles.filterReturnValue(
                MethodHandles.filterArguments(target, 1, filters), WRAP), Throwable.class, RETHROW);
        final MethodHandle call = MethodHandles.guardWithTest(HAS_INVOKER,
                MethodHandles.dropArguments(invoke, 1, JSObject.class),
                MethodHandles.dropArguments(fallback, 0, MethodHandle.class));
        return MethodHandles.foldArguments(call, MethodHandles.insertArguments(FIND_INVOKER, 0, arity));
    }

    private static ScriptOverloads scriptOverloads(final Object callee) {
        final BiFunction<Object, Object[], ?> target = callee instanceof Method ? ((Method)callee).target : null;
        return target instanceof ScriptOverloads ? (ScriptOverloads)target : null;
    }

    private static MethodHandle findInvoker(final int arity, final JSObject callee, final Object receiver) {
        final ScriptOverloads methods = scriptOverloads(callee);
        final ScriptCallback callback = methods == null ? null : methods.get(arity);
        return callback != null && methods.type.isInstance(receiver) ? callback.invoker(arity, methods.type) : null;
    }

    private static Object unwrap(final Object value) {
        return value instanceof ScriptObjectMirror || value instanceof JSONListAdapter ?
                ScriptObjectMirror.unwrap(value, Context.getGlobal()) : value;
    }

    private static Object wrap(final Object value) {
        return NashornBeansLinker.exportArgument(value, true);
    }

    // Preserve ScriptRuntime.apply and ScriptObjectMirror.call exception semantics.
    private static Object rethrow(final Throwable failure) throws Throwable {
        if (failure instanceof NashornException) {
            throw (NashornException)ScriptCallback.INIT_ERROR.invoke((NashornException)failure, Context.getGlobal());
        }
        if (failure instanceof RuntimeException || failure instanceof Error) {
            throw failure;
        }
        throw new RuntimeException(failure);
    }

    private static final MethodHandle RETHROW = LOOKUP.findOwnStatic("rethrow", Object.class, Throwable.class);
    private static final MethodHandle FIND_INVOKER = LOOKUP.findOwnStatic("findInvoker", MethodHandle.class,
            int.class, JSObject.class, Object.class);
    private static final MethodHandle HAS_INVOKER = LOOKUP.findStatic(Objects.class, "nonNull",
            MethodType.methodType(boolean.class, Object.class)).asType(MethodType.methodType(boolean.class, MethodHandle.class));
    private static final MethodHandle UNWRAP = LOOKUP.findOwnStatic("unwrap", Object.class, Object.class);
    private static final MethodHandle WRAP = LOOKUP.findOwnStatic("wrap", Object.class, Object.class);

    private static final class ScriptCallback {
        private static final MethodHandle INIT_ERROR = errorInitializer();
        private final Global global = Context.getGlobal();
        private final ScriptFunction function;
        private volatile ScriptObjectMirror mirror;
        private volatile MethodHandle invoker;

        // Reuse the package-private mirror boundary, including user-defined NashornException
        // subclasses. If access is restricted, retain the original mirror call.
        private static MethodHandle errorInitializer() {
            try {
                final java.lang.reflect.Method init = NashornException.class.getDeclaredMethod("initEcmaError", ScriptObject.class);
                init.setAccessible(true);
                return MethodHandles.lookup().unreflect(init);
            } catch (final ReflectiveOperationException | SecurityException e) {
                return null;
            }
        }

        ScriptCallback(final ScriptFunction function) {
            this.function = function;
        }

        boolean isLocal() {
            return global == Context.getGlobal();
        }

        Object call(final Object receiver, final Object[] args) {
            ScriptObjectMirror callback = mirror;
            if (callback == null) {
                callback = (ScriptObjectMirror)ScriptObjectMirror.wrap(function, global);
                mirror = callback;
            }
            return callback.call(receiver, args);
        }

        MethodHandle invoker(final int arity, final Class<?> receiverType) {
            if (!isLocal()) {
                return null;
            }
            MethodHandle handle = invoker;
            if (handle == null) {
                handle = function.getExtensionInvoker(arity, receiverType);
                invoker = handle;
            }
            return handle;
        }
    }

    // Publish a private copy on changes. Calls neither lock the registry nor retain removed closures.
    private static final class ScriptOverloads implements BiFunction<Object, Object[], Object> {
        private final Class<?> type;
        private final String name;
        private final ScriptCallback[] functions;
        private final int size;

        ScriptOverloads(final Class<?> type, final String name, final ScriptOverloads previous,
                final int arity, final ScriptCallback callback) {
            this.type = type;
            this.name = name;
            // Function arity is bounded by ScriptFunctionData.MAX_ARITY. Never
            // allocate from an unchecked argument count supplied to unregister.
            if (previous == null) {
                functions = new ScriptCallback[arity + 1];
                size = 1;
            } else if (callback == null && arity == previous.functions.length - 1) {
                // The last overload is removed by unregister, so at least one remains.
                int length = arity;
                while (previous.functions[length - 1] == null) {
                    length--;
                }
                functions = Arrays.copyOf(previous.functions, length);
                size = previous.size - 1;
                return;
            } else {
                functions = Arrays.copyOf(previous.functions, Math.max(arity + 1, previous.functions.length));
                size = callback == null ? previous.size - 1 : previous.size + (functions[arity] == null ? 1 : 0);
            }
            functions[arity] = callback;
        }

        ScriptCallback get(final int arity) {
            return arity >= 0 && arity < functions.length ? functions[arity] : null;
        }

        @Override
        public Object apply(final Object receiver, final Object[] args) {
            if (!type.isInstance(receiver)) {
                throw typeError("not.a.function", name);
            }
            final ScriptCallback function = get(args.length);
            if (function == null) {
                throw typeError("extension.no.overload", name, Integer.toString(args.length));
            }
            return function.call(receiver, args);
        }
    }

    // No enclosing registry, receiver, or Class reference survives unregister.
    private static final class Method extends AbstractJSObject {
        private final Object owner;
        private final String name;
        private volatile BiFunction<Object, Object[], ?> target;

        Method(final Object owner, final String name) {
            this.owner = owner;
            this.name = name;
        }

        @Override
        public boolean isFunction() {
            return true;
        }

        @Override
        public Object call(final Object self, final Object... args) {
            final BiFunction<Object, Object[], ?> callback = target;
            if (callback == null || Context.getGlobal() == null || Context.getContext().getExtensions().owner != owner) {
                throw typeError("not.a.function", name);
            }
            return callback.apply(self, args);
        }
    }
}
