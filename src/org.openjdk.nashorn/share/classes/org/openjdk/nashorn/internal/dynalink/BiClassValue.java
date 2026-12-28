/*
 * Copyright (c) 2020, 2021, Oracle and/or its affiliates. All rights reserved.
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

package org.openjdk.nashorn.internal.dynalink;

import java.security.AccessControlContext;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiFunction;
import org.openjdk.nashorn.internal.runtime.ClassCache;
import org.openjdk.nashorn.internal.dynalink.internal.AccessControlContextFactory;

import static org.openjdk.nashorn.internal.dynalink.internal.InternalTypeUtilities.canReferenceDirectly;

/**
 * Similar to ClassValue, but lazily associates a computed value with
 * (potentially) every pair of types.
 * @param <T> the value to associate with pairs of types.
 */
final class BiClassValue<T> extends ClassCache<BiClassValue.BiClassValues<T>> {
    /**
     * Creates a new BiClassValue that uses the specified binary function to
     * lazily compute the values.
     * @param compute the binary function to compute the values. Ordinarily, it
     *                is invoked at most once for any pair of values. However,
     *                it is possible for it to be invoked concurrently. It can
     *                even be invoked concurrently multiple times for the same
     *                arguments under contention. In that case, it is undefined
     *                which of the computed values will be retained therefore
     *                returning semantically equivalent values is strongly
     *                recommended; the function should ideally be pure.
     *                Additionally, if the pair of types passed as parameters
     *                are from unrelated class loaders, the computed value is
     *                not cached at all and the function might be reinvoked
     *                with the same parameters in the future. Finally, a null
     *                return value is allowed, but not cached.
     * @param <T> the type of the values
     * @return a new BiClassValue that computes the values using the passed
     * function.
     */
    static <T> BiClassValue<T> computing(final BiFunction<Class<?>, Class<?>, T> compute) {
        return new BiClassValue<>(compute);
    }

    /**
     * A type-specific map that stores the values specific to pairs of types
     * which include its class in one of the positions of the pair. Conversions
     * to and from Object and the first reverse pair have dedicated slots. Other pairs use at most
     * two maps named "forward" and "reverse". A BiClassValues
     * for class C1 can store values for (C1, Cy) in its forward map as well
     * as values for (Cx, C1) in its reverse map. The reason for this scheme
     * is to avoid creating unwanted strong references from a parent class
     * loader to a child class loader. If for a pair of classes (C1, C2)
     * either C1 and C2 are in the same class loader, or C2 is in parent of C1,
     * or C2 is a system class, forward map of C1's BiClassValues is used for
     * storing the computed value. If C1 is in parent of C2, or C1 is a system
     * class, reverse map of C2's BiClassValues is used for storing. If the
     * class loaders are unrelated, the computed value is not cached and will
     * be recomputed on every evaluation.
     * Keep entries static so a class cannot retain the cache or its computation
     * through an enclosing instance.
     * @param <T> the type of the values
     */
    static final class BiClassValues<T> {
        private volatile OtherPairs<T> others;
        // Most plugin targets have a single parent-loaded source. Publish its
        // immutable key with the volatile value, keeping both on the target.
        private Class<?> firstSource;
        private volatile T fromFirst;
        private volatile T fromObject;
        private volatile T toObject;

        T getWithObject(final Class<?> source, final Class<?> target, final BiFunction<Class<?>, Class<?>, T> compute) {
            final boolean from = source == Object.class;
            final T cached = from ? fromObject : toObject;
            if (cached != null) {
                return cached;
            }
            // As with the maps, compute outside the lock. A converter can re-enter linkage.
            return cacheWithObject(from, compute.apply(source, target));
        }

        // Keep synchronization out of the frequently inlined lookup.
        private synchronized T cacheWithObject(final boolean from, final T value) {
            if (value == null) {
                return null;
            }
            if (from) {
                if (fromObject == null) {
                    fromObject = value;
                }
                return fromObject;
            }
            if (toObject == null) {
                toObject = value;
            }
            return toObject;
        }

        T getForwardValue(final Class<?> c) {
            final OtherPairs<T> pairs = others;
            return pairs == null ? null : pairs.get(c, RetentionDirection.FORWARD);
        }

        T getReverseValue(final Class<?> c) {
            final T value = fromFirst;
            if (value != null && firstSource == c) {
                return value;
            }
            final OtherPairs<T> pairs = others;
            return pairs == null ? null : pairs.get(c, RetentionDirection.REVERSE);
        }

        synchronized T cache(final Class<?> c, final T value, final RetentionDirection direction) {
            if (value == null) {
                return null;
            }
            if (direction == RetentionDirection.REVERSE) {
                if (fromFirst == null) {
                    firstSource = c;
                    fromFirst = value;
                    return value;
                }
                if (firstSource == c) {
                    return fromFirst;
                }
            }
            if (others == null) {
                others = new OtherPairs<>(c, value, direction);
                return value;
            }
            return others.cache(c, value, direction);
        }
    }

    // Keep the two maps off the common path. Store the first additional
    // pair here instead of allocating a map along with this holder.
    private static final class OtherPairs<T> {
        private final Class<?> key;
        private final T first;
        private final RetentionDirection firstDirection;
        private volatile Map<Class<?>, T> forward = Collections.emptyMap();
        private volatile Map<Class<?>, T> reverse = Collections.emptyMap();

        OtherPairs(final Class<?> key, final T first, final RetentionDirection firstDirection) {
            this.key = key;
            this.first = first;
            this.firstDirection = firstDirection;
        }

        T get(final Class<?> c, final RetentionDirection direction) {
            if (c == key && direction == firstDirection) {
                return first;
            }
            return (direction == RetentionDirection.FORWARD ? forward : reverse).get(c);
        }

        // All writers hold the owning BiClassValues lock. Readers never lock.
        T cache(final Class<?> c, final T value, final RetentionDirection direction) {
            if (c == key && direction == firstDirection) {
                return first;
            }
            final boolean isForward = direction == RetentionDirection.FORWARD;
            final Map<Class<?>, T> map = isForward ? forward : reverse;
            if (map instanceof ConcurrentMap) {
                final T prior = map.putIfAbsent(c, value);
                return prior == null ? value : prior;
            }
            final T prior = map.get(c);
            if (prior != null) {
                return prior;
            }
            final Map<Class<?>, T> next;
            if (map.isEmpty()) {
                next = Collections.singletonMap(c, value);
            } else {
                next = new ConcurrentHashMap<>(map);
                next.put(c, value);
            }
            if (isForward) {
                forward = next;
            } else {
                reverse = next;
            }
            return value;
        }
    }

    // Only this cache needs the key for the first local entry. Publish both
    // together with the volatile write, just like the first reverse pair.
    private Class<?> firstType;
    private volatile BiClassValues<T> first;

    @Override protected BiClassValues<T> computeValue(final Class<?> type) {
        return new BiClassValues<>();
    }

    private BiClassValues<T> forType(final Class<?> type) {
        // A named class defined alongside the engine lives as long as its loader.
        // Avoid a ClassValue entry for the first such class in a short-lived linker.
        // Hidden classes (and their arrays) have a slash in their runtime name.
        BiClassValues<T> entry = first;
        if (entry == null && type.getClassLoader() == BiClassValue.class.getClassLoader()
                && type.getName().indexOf('/') < 0) {
            synchronized (this) {
                entry = first;
                if (entry == null) {
                    firstType = type;
                    first = entry = new BiClassValues<>();
                }
            }
        }
        return entry != null && firstType == type ? entry : get(type);
    }

    private enum RetentionDirection {
        FORWARD,
        REVERSE,
        NEITHER
    }

    private final BiFunction<Class<?>, Class<?>, T> compute;

    private BiClassValue(final BiFunction<Class<?>, Class<?>, T> compute) {
        this.compute = Objects.requireNonNull(compute);
    }

    final T get(final Class<?> c1, final Class<?> c2) {
        // Every class can reference Object. Let the other type own both directions
        // so that Object never has to retain a plugin class or its converter.
        if (c1 == Object.class || c2 == Object.class) {
            return forType(c1 == Object.class ? c2 : c1).getWithObject(c1, c2, compute);
        }

        // A bootstrap source cannot own a non-bootstrap target. Avoid creating
        // a permanently empty forward entry for the source in every linker.
        if (c1.getClassLoader() == null && c2.getClassLoader() != null) {
            final BiClassValues<T> owner = forType(c2);
            final T cached = owner.getReverseValue(c1);
            return cached != null ? cached : owner.cache(c1, compute.apply(c1, c2), RetentionDirection.REVERSE);
        }

        // Most likely case: it is in the forward map of c1's BiClassValues
        final BiClassValues<T> cv1 = forType(c1);
        final T v1 = cv1.getForwardValue(c2);
        if (v1 != null) {
            return v1;
        }

        // Next likely case: it is in the reverse map of c2's BiClassValues
        final BiClassValues<T> cv2 = forType(c2);
        final T v2 = cv2.getReverseValue(c1);
        if (v2 != null) {
            return v2;
        }

        // Linking can re-enter conversion. Always compute before taking any map lock.
        final RetentionDirection direction = getRetentionDirection(c1, c2);
        switch (direction) {
            case FORWARD:
                // loader of c1 can see loader of c2, store value for (c1, c2) in cv1's forward map
                return cv1.cache(c2, compute.apply(c1, c2), direction);
            case REVERSE:
                // loader of c2 can see loader of c1, store value for (c1, c2) in cv2's reverse map
                return cv2.cache(c1, compute.apply(c1, c2), direction);
            case NEITHER:
                // Class loaders are unrelated; compute and return uncached.
                return compute.apply(c1, c2);
            default:
                throw new AssertionError(); // enum values exhausted
        }
    }

    @SuppressWarnings("removal")
    private static final AccessControlContext GET_CLASS_LOADER_CONTEXT =
        AccessControlContextFactory.createAccessControlContext("getClassLoader");

    @SuppressWarnings("removal")
    private static RetentionDirection getRetentionDirection(Class<?> from, Class<?> to) {
        return AccessController.doPrivileged((PrivilegedAction<RetentionDirection>) () -> {
            final ClassLoader cl1 = from.getClassLoader();
            final ClassLoader cl2 = to.getClassLoader();
            if (canReferenceDirectly(cl1, cl2)) {
                return RetentionDirection.FORWARD;
            } else if (canReferenceDirectly(cl2, cl1)) {
                return RetentionDirection.REVERSE;
            }
            return RetentionDirection.NEITHER;
        }, GET_CLASS_LOADER_CONTEXT);
    }
}
