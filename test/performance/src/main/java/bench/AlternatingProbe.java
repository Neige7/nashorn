package bench;

import com.sun.management.ThreadMXBean;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.concurrent.Callable;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;

/** Compare independent plugin engines in rotating order on one JVM and one thread. */
public final class AlternatingProbe {
    public static void main(String[] args) throws Throwable {
        if (args.length < 5 || args.length % 2 == 0) throw new IllegalArgumentException("case version jar version jar ...");
        boolean extensions = args[0].equals("scriptExtensionOverloaded");
        boolean classStatic = args[0].equals("classStatic");
        if (!extensions && !classStatic && !args[0].equals("importerMiss64")) throw new IllegalArgumentException(args[0]);
        int count = (args.length - 1) / 2;
        Thread thread = Thread.currentThread();
        ClassLoader parent = thread.getContextClassLoader();
        ThreadMXBean bean = (ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        bean.setThreadCpuTimeEnabled(true);
        long id = thread.getId();
        URLClassLoader[] loaders = new URLClassLoader[count];
        Callable<?>[] calls = new Callable<?>[count];
        try {
            for (int i = 0; i < count; i++) {
                System.setProperty("engine.version", args[2 * i + 1]);
                URL jar = new File(args[2 * i + 2]).toURI().toURL();
                loaders[i] = new URLClassLoader(new URL[] {jar}, parent);
                thread.setContextClassLoader(loaders[i]);
                ScriptEngine engine = Engines.create(loaders[i]);
                if (engine.getClass().getClassLoader() != loaders[i]) throw new AssertionError("Host engine");
                if (extensions) {
                    ExtensionBenchmark benchmark = new ExtensionBenchmark();
                    benchmark.prepare(args[0], engine.getFactory());
                    calls[i] = benchmark::scriptExtensionOverloaded;
                } else if (classStatic) {
                    if (!engine.getFactory().getEngineVersion().equals(args[2 * i + 1])) throw new AssertionError("Wrong engine");
                    engine.put("klass", String.class);
                    engine.eval("var expected = Java.type('java.lang.String')");
                    CompiledScript script = ((Compilable)engine).compile("klass.static === expected");
                    calls[i] = script::eval;
                } else {
                    ImportBenchmark benchmark = new ImportBenchmark();
                    benchmark.prepare(args[0], engine);
                    calls[i] = benchmark::importerMiss64;
                }
            }
            int expected = 32 * ExtensionBenchmark.BATCH + ExtensionBenchmark.BATCH / 2;
            System.out.println("round,position,engine,operations,total_ns,total_B,cpu_ns");
            for (int round = -40; round < 30; round++) {
                for (int pos = 0; pos < count; pos++) {
                    int i = Math.floorMod(pos + round, count);
                    thread.setContextClassLoader(loaders[i]);
                    Callable<?> call = calls[i];
                    long cpu = bean.getCurrentThreadCpuTime();
                    long bytes = bean.getThreadAllocatedBytes(id);
                    long start = System.nanoTime();
                    long elapsed;
                    int operations = 0;
                    do {
                        Object value = call.call();
                        if (extensions ? ((Number)value).intValue() != expected : !Boolean.TRUE.equals(value)) {
                            throw new AssertionError(value);
                        }
                        operations += extensions ? ExtensionBenchmark.BATCH : 1;
                        elapsed = System.nanoTime() - start;
                    } while (elapsed < 100_000_000L);
                    bytes = bean.getThreadAllocatedBytes(id) - bytes;
                    cpu = bean.getCurrentThreadCpuTime() - cpu;
                    if (round >= 0) {
                        System.out.println(round + "," + pos + "," + i + "," + operations + "," + elapsed + "," + bytes + "," + cpu);
                    }
                }
            }
        } finally {
            thread.setContextClassLoader(parent);
            for (URLClassLoader loader : loaders) {
                if (loader != null) loader.close();
            }
        }
    }
}
