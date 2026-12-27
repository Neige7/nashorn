package bench;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import javax.script.ScriptEngine;

/** Measure the part of each dynamic JavaImporter miss spent in the application loader. */
public final class ImportProfile extends ClassLoader {
    private long names;
    private long hooks;
    private long nanos;

    private ImportProfile(ClassLoader delegate) {
        super(delegate);
    }

    @Override
    public Class<?> loadClass(String name) throws ClassNotFoundException {
        if (name.endsWith(".optionalValue")) {
            names++;
        } else if (name.endsWith(".__noSuchProperty__")) {
            hooks++;
        } else {
            return getParent().loadClass(name);
        }
        long start = System.nanoTime();
        try {
            return getParent().loadClass(name);
        } finally {
            nanos += System.nanoTime() - start;
        }
    }

    private void measure() throws Exception {
        ScriptEngine engine = Engines.create(getParent());
        if (engine.getClass().getClassLoader() != getParent()) {
            throw new AssertionError("Unexpected engine loader");
        }
        ImportBenchmark benchmark = new ImportBenchmark();
        benchmark.prepare("importerMiss64", engine);
        System.out.println("round,operations,names,hooks,total_ns,loader_ns");
        for (int round = -10; round < 11; round++) {
            names = hooks = nanos = 0;
            long start = System.nanoTime();
            long elapsed;
            int operations = 0;
            do {
                if (!Boolean.TRUE.equals(benchmark.importerMiss64())) throw new AssertionError();
                operations++;
                elapsed = System.nanoTime() - start;
            } while (elapsed < 300_000_000L);
            if (names != 64L * operations || hooks != names) throw new AssertionError("Unexpected lookup count");
            if (round >= 0) {
                System.out.println(round + "," + operations + "," + names + "," + hooks + "," + elapsed + "," + nanos);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        ClassLoader host = Thread.currentThread().getContextClassLoader();
        String jar = System.getProperty("import.plugin.jar");
        try (URLClassLoader plugin = jar == null ? null : new URLClassLoader(new URL[] {new File(jar).toURI().toURL()}, host)) {
            ImportProfile profile = new ImportProfile(plugin == null ? host : plugin);
            Thread.currentThread().setContextClassLoader(profile);
            try {
                profile.measure();
            } finally {
                Thread.currentThread().setContextClassLoader(host);
            }
        }
    }
}
