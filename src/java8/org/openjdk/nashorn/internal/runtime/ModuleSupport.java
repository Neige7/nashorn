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

/** Java 8 class loaders have no module graph. */
public abstract class ModuleSupport extends ClassLoader {
    ModuleSupport(final ClassLoader parent) {
        super(parent);
    }

    final void initStructures() {
    }

    final void initScripts(final ModuleSupport structures) {
    }

    final boolean hasModule() {
        return false;
    }

    final void exportStructuresTo(final ModuleSupport scripts) {
        throw new AssertionError();
    }

    public static void exportToAdapter(final ClassLoader loader) {
    }

    static ClassLoader createModuleLoader(final ClassLoader loader, final String path, final String modules) {
        throw new IllegalArgumentException("--module-path requires a modular JDK");
    }
}
