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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import jdk.dynalink.CallSiteDescriptor;
import jdk.dynalink.StandardOperation;
import jdk.dynalink.linker.GuardedInvocation;
import jdk.dynalink.linker.LinkRequest;
import jdk.dynalink.linker.LinkerServices;
import jdk.dynalink.linker.support.Lookup;
import org.openjdk.nashorn.api.scripting.AbstractJSObject;
import org.openjdk.nashorn.api.scripting.JSObject;
import org.openjdk.nashorn.api.scripting.ScriptObjectMirror;
import org.openjdk.nashorn.internal.runtime.ConsString;
import org.openjdk.nashorn.internal.runtime.Context;
import org.openjdk.nashorn.internal.runtime.ScriptFunction;

/** Receiver types and callbacks are owned by one engine, never by a VM-wide class cache. */
public final class JavaExtensions {
    private static final MethodHandle CHECK_KEY = new Lookup(MethodHandles.lookup()).findOwnStatic(
            "checkKey", boolean.class, Set.class, String.class, Object.class, Object.class);
    private final Object owner = new Object();
    private final Map<String, Map<Class<?>, Method>> methods = new HashMap<>();
    private SwitchPoint switchPoint;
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
        invalidate();
    }

    /** Register a script function with its defining global and declared parameter count. */
    public synchronized void registerScript(final Class<?> type, final String name, final ScriptFunction function) {
        final Method method = methodForRegistration(type, name);
        final ScriptOverloads next = new ScriptOverloads(type, name, method.target);
        next.functions.put(ScriptFunction.G$length(function), (ScriptObjectMirror)ScriptObjectMirror.wrap(function, Context.getGlobal()));
        method.target = next;
        invalidate();
    }

    private Method methodForRegistration(final Class<?> type, final String name) {
        final Map<Class<?>, Method> overloads = methods.computeIfAbsent(name, n -> new LinkedHashMap<>());
        final Method previous = overloads.remove(type);
        final Method method = previous != null ? previous : new Method(owner, name);
        overloads.put(type, method);
        return method;
    }

    /** Remove just one script overload, revoking the method when the last overload is gone. */
    public synchronized boolean unregisterScript(final Class<?> type, final String name, final int arity) {
        final Map<Class<?>, Method> overloads = methods.get(name);
        final Method method = overloads == null ? null : overloads.get(type);
        if (method == null || !(method.target instanceof ScriptOverloads)) {
            return false;
        }
        final ScriptOverloads next = new ScriptOverloads(type, name, method.target);
        if (next.functions.remove(arity) == null) {
            return false;
        }
        if (next.functions.isEmpty()) {
            return unregister(type, name);
        }
        // The receiver type and method identity are unchanged. Saved references see the new snapshot too.
        method.target = next;
        return true;
    }

    /** @see org.openjdk.nashorn.api.scripting.NashornScriptEngine#unregisterExtension */
    public synchronized boolean unregister(final Class<?> type, final String name) {
        Objects.requireNonNull(type);
        final Map<Class<?>, Method> overloads = methods.get(Objects.requireNonNull(name));
        final Method method = overloads == null ? null : overloads.remove(type);
        if (method == null) {
            return false;
        }
        // A dormant call site or an explicit JS reference can outlive invalidation.
        method.target = null;
        if (overloads.isEmpty()) {
            methods.remove(name);
        }
        invalidate();
        return true;
    }

    private void invalidate() {
        indexedNames = null;
        if (switchPoint != null) {
            SwitchPoint.invalidateAll(new SwitchPoint[] { switchPoint });
            switchPoint = null;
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

    // Publish a private copy on changes. Calls neither lock the registry nor retain removed closures.
    private static final class ScriptOverloads implements BiFunction<Object, Object[], Object> {
        private final Class<?> type;
        private final String name;
        private final Map<Integer, ScriptObjectMirror> functions;

        ScriptOverloads(final Class<?> type, final String name, final BiFunction<Object, Object[], ?> previous) {
            this.type = type;
            this.name = name;
            functions = previous instanceof ScriptOverloads ?
                    new HashMap<>(((ScriptOverloads)previous).functions) : new HashMap<>();
        }

        @Override
        public Object apply(final Object receiver, final Object[] args) {
            if (!type.isInstance(receiver)) {
                throw typeError("not.a.function", name);
            }
            final ScriptObjectMirror function = functions.get(args.length);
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
