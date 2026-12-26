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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.module.Configuration;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReader;
import java.lang.module.ModuleReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** JPMS support for the script, structure and adapter class loaders. */
public abstract class ModuleSupport extends ClassLoader {
    protected static final String RUNTIME_PKG = "org.openjdk.nashorn.internal.runtime";
    protected static final String SCRIPTS_PKG = "org.openjdk.nashorn.internal.scripts";

    private static final Module NASHORN_MODULE = Context.class.getModule();
    private static final boolean JAVA_SQL = ModuleLayer.boot().findModule("java.sql").isPresent();
    private static final boolean JAVA_SQL_ROWSET = ModuleLayer.boot().findModule("java.sql.rowset").isPresent();

    private static final String MODULE_MANIPULATOR_NAME = SCRIPTS_PKG + ".ModuleGraphManipulator";
    private static final byte[] MODULE_MANIPULATOR_BYTES = readModuleManipulatorBytes();

    // addExport Method object on ModuleGraphManipulator
    // class loaded by this loader
    private Method addModuleExport;
    private static final String OBJECTS_PKG        = "org.openjdk.nashorn.internal.objects";
    private static final String RUNTIME_ARRAYS_PKG = "org.openjdk.nashorn.internal.runtime.arrays";
    private static final String RUNTIME_LINKER_PKG = "org.openjdk.nashorn.internal.runtime.linker";
    private Module module;

    ModuleSupport(final ClassLoader parent) {
        super(parent);
    }

    final void initStructures() {
        if (!NASHORN_MODULE.isNamed()) {
            return;
        }
        final ModuleDescriptor descriptor =
            ModuleDescriptor.newModule("org.openjdk.nashorn.structures", Set.of(ModuleDescriptor.Modifier.SYNTHETIC))
                            .requires(NASHORN_MODULE.getName())
                            .packages(Set.of(SCRIPTS_PKG))
                            .build();

        module = createModuleTrusted(NASHORN_MODULE.getLayer(), descriptor, this);
        loadModuleManipulator();
        NASHORN_MODULE.addExports(SCRIPTS_PKG, module);
        NASHORN_MODULE.addExports(RUNTIME_PKG, module);
        NASHORN_MODULE.addReads(module);
    }

    final void initScripts(final ModuleSupport structures) {
        if (!NASHORN_MODULE.isNamed()) {
            return;
        }
        final Module structMod = structures.module;
        final ModuleDescriptor.Builder builder =
            ModuleDescriptor.newModule("org.openjdk.nashorn.scripts", Set.of(ModuleDescriptor.Modifier.SYNTHETIC))
                    .requires("java.logging")
                    .requires(NASHORN_MODULE.getName())
                    .requires(structMod.getName())
                    .packages(Set.of(SCRIPTS_PKG));

        if (JAVA_SQL) {
            builder.requires("java.sql");
        }

        if (JAVA_SQL_ROWSET) {
            builder.requires("java.sql.rowset");
        }

        final ModuleDescriptor descriptor = builder.build();

        module = createModuleTrusted(structMod.getLayer(), descriptor, this);
        loadModuleManipulator();
        NASHORN_MODULE.addExports(OBJECTS_PKG, module);
        NASHORN_MODULE.addExports(RUNTIME_PKG, module);
        NASHORN_MODULE.addExports(RUNTIME_ARRAYS_PKG, module);
        NASHORN_MODULE.addExports(RUNTIME_LINKER_PKG, module);
        NASHORN_MODULE.addExports(SCRIPTS_PKG, module);

        // nashorn needs to read scripts module methods,fields
        NASHORN_MODULE.addReads(module);
    }

    final boolean hasModule() {
        return module != null;
    }

    final void exportStructuresTo(final ModuleSupport scripts) {
        addModuleExport(scripts.module);
    }

    /** Export runtime support to the generated adapter's loader.
     * @param loader adapter loader
     */
    public static void exportToAdapter(final ClassLoader loader) {
        final Module adapterModule = loader.getUnnamedModule();
        NASHORN_MODULE.addExports("org.openjdk.nashorn.internal.runtime", adapterModule);
        NASHORN_MODULE.addExports("org.openjdk.nashorn.internal.runtime.linker", adapterModule);

        // nashorn should be be able to read methods of classes loaded in adapter module
        NASHORN_MODULE.addReads(adapterModule);
    }

    private void loadModuleManipulator() {
        try {
            final Class<?> clazz = defineClass(MODULE_MANIPULATOR_NAME,
                MODULE_MANIPULATOR_BYTES, 0, MODULE_MANIPULATOR_BYTES.length);
            // force class initialization so that <clinit> runs!
            Class.forName(MODULE_MANIPULATOR_NAME, true, this);
            addModuleExport = clazz.getDeclaredMethod("addExport", Module.class);
            addModuleExport.setAccessible(true);
        } catch (final RuntimeException e) {
            throw e;
        } catch (final Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    private void addModuleExport(final Module to) {
        try {
            addModuleExport.invoke(null, to);
        } catch (final IllegalAccessException |
                IllegalArgumentException |
                InvocationTargetException ex) {
            throw new RuntimeException(ex);
        }
    }

    private static byte[] readModuleManipulatorBytes() {
        final String res = "/"+ MODULE_MANIPULATOR_NAME.replace('.', '/') + ".class";
        try (InputStream in = ModuleSupport.class.getResourceAsStream(res)) {
            return in.readAllBytes();
        } catch (final IOException exp) {
            throw new UncheckedIOException(exp);
        }
    }

    /**
     * Creates a module layer with one module that is defined to the given class
     * loader.
     *
     * @param parent the parent layer of the new module
     * @param descriptor the module descriptor for the newly created module
     * @param loader the class loader of the module
     * @return the new Module
     */
    private static Module createModuleTrusted(final ModuleLayer parent, final ModuleDescriptor descriptor, final ClassLoader loader) {
        final String mn = descriptor.name();

        final ModuleReference mref = new ModuleReference(descriptor, null) {
            @Override
            public ModuleReader open() {
                throw new UnsupportedOperationException();
            }
        };

        final ModuleFinder finder = new ModuleFinder() {
            @Override
            public Optional<ModuleReference> find(final String name) {
                if (name.equals(mn)) {
                    return Optional.of(mref);
                } else {
                    return Optional.empty();
                }
            }
            @Override
            public Set<ModuleReference> findAll() {
                return Set.of(mref);
            }
        };

        final Configuration cf = parent.configuration()
                .resolve(finder, ModuleFinder.of(), Set.of(mn));

        final ModuleLayer layer = parent.defineModules(cf, name -> loader);

        final Module m = layer.findModule(mn).get();
        assert m.getLayer() == layer;

        return m;
    }

    static ClassLoader createModuleLoader(final ClassLoader cl,
            final String modulePath, final String addModules) {
        if (addModules == null) {
            throw new IllegalArgumentException("--module-path specified with no --add-modules");
        }

        final Path[] paths = Stream.of(modulePath.split(File.pathSeparator))
            .map(Paths::get)
            .toArray(Path[]::new);
        final ModuleFinder mf = ModuleFinder.of(paths);
        final Set<ModuleReference> mrefs = mf.findAll();
        if (mrefs.isEmpty()) {
            throw new RuntimeException("No modules in script --module-path: " + modulePath);
        }

        final Set<String> rootMods;
        if (addModules.equals("ALL-MODULE-PATH")) {
            rootMods = mrefs.stream().
                map(mr->mr.descriptor().name()).
                collect(Collectors.toSet());
        } else {
            rootMods = Stream.of(addModules.split(",")).
                map(String::trim).
                collect(Collectors.toSet());
        }

        final ModuleLayer boot = ModuleLayer.boot();
        final Configuration conf = boot.configuration().
            resolve(mf, ModuleFinder.of(), rootMods);
        final String firstMod = rootMods.iterator().next();
        return boot.defineModulesWithOneLoader(conf, cl).findLoader(firstMod);
    }
}
