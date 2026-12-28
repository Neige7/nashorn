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

package org.openjdk.nashorn.internal.runtime;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * A ClassValue must not attach engine objects to longer-lived host classes.
 * Keep those entries in the engine instead. Child-loaded classes still own
 * their entries so the engine cannot keep a retired plugin alive.
 * @param <T> type of non-null values
 */
public abstract class ClassCache<T> {
    private static final ClassLoader OWNER = ClassCache.class.getClassLoader();

    // Many linker caches are unused or only see types from one side of the
    // loader boundary. Publish each store once, before computing any values.
    private volatile ConcurrentMap<Class<?>, T> host;
    private volatile ClassValue<T> local;

    private synchronized ClassValue<T> initLocal() {
        if (local == null) {
            local = new ClassValue<T>() {
                @Override
                protected T computeValue(final Class<?> type) {
                    // Walk the loader chain only on a miss. A null marker on a
                    // parent class cannot retain the engine or its cached value.
                    return isHostClass(type) ? null : ClassCache.this.computeValue(type);
                }
            };
        }
        return local;
    }

    private synchronized ConcurrentMap<Class<?>, T> initHost() {
        if (host == null) {
            host = new ConcurrentHashMap<>();
        }
        return host;
    }

    protected abstract T computeValue(Class<?> type);

    public final T get(final Class<?> type) {
        // Bootstrap classes can go straight to the host map for a non-bootstrap engine.
        if (OWNER == null || type.getClassLoader() != null) {
            final ClassValue<T> cache = local;
            final T value = (cache == null ? initLocal() : cache).get(type);
            if (value != null) {
                return value;
            }
        }
        final ConcurrentMap<Class<?>, T> cache = host;
        final ConcurrentMap<Class<?>, T> map = cache == null ? initHost() : cache;
        final T existing = map.get(type);
        if (existing != null) {
            return existing;
        }
        // Linking can recurse, so do not run user code inside computeIfAbsent.
        final T value = computeValue(type);
        final T prior = map.putIfAbsent(type, value);
        return prior == null ? value : prior;
    }

    public static boolean isHostClass(final Class<?> type) {
        final ClassLoader parent = type.getClassLoader();
        if (parent == OWNER) {
            return false;
        }
        if (parent == null) {
            return true;
        }
        for (ClassLoader cl = OWNER; cl != null; cl = cl.getParent()) {
            if (cl == parent) {
                return true;
            }
        }
        return false;
    }
}
