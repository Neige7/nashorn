package bench;

import com.sun.management.ThreadMXBean;
import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.net.URLClassLoader;

/** Alternate isolated copies of the relink or conversion benchmarks on one thread. */
public final class RelinkProbe {
    public static void main(String[] args) throws Throwable {
        if (args.length < 3) throw new IllegalArgumentException("platformClasses privateClasses (main|jar) ...");
        String method = System.getProperty("probe", "relink");
        boolean relink = method.equals("relink");
        boolean cast = method.equals("firstCast");
        boolean canConvert = method.equals("createAndCanConvert") || method.equals("cachedCanConvert");
        if (!relink && !cast && !canConvert && !method.equals("createWithFactory")
                && !method.equals("createWithFreshFactory") && !method.equals("freshSerializablePluginCast")
                && !method.equals("firstSerializableCast") && !method.equals("firstSerializablePluginCast")
                && !method.equals("cachedSerializablePluginCast")) {
            throw new IllegalArgumentException(method);
        }
        int count = args.length - 2;
        ThreadMXBean bean = (ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        bean.setThreadCpuTimeEnabled(true);
        long id = Thread.currentThread().getId();
        URLClassLoader[] loaders = new URLClassLoader[count];
        MethodHandle[] calls = new MethodHandle[count];
        Object[] first = new Object[count];
        Object[] second = new Object[count];
        try {
            for (int i = 0; i < count; i++) {
                String engine = args[i + 2];
                boolean platform = engine.equals("main");
                URL classes = new File(args[platform ? 0 : 1]).toURI().toURL();
                URL[] urls = platform ? new URL[] {classes} : new URL[] {classes, new File(engine).toURI().toURL()};
                URLClassLoader loader = loaders[i] = new URLClassLoader(urls, RelinkProbe.class.getClassLoader());
                String linker = (platform ? "jdk" : "org.openjdk.nashorn.internal") + ".dynalink.DynamicLinker";
                System.setProperty("linker.class", linker);
                Class<?> type = loader.loadClass(relink || cast ? "bench.LinkBenchmark" : "bench.DecliningBenchmark");
                if (type.getClassLoader() != loader || !platform && loader.loadClass(linker).getClassLoader() != loader) {
                    throw new AssertionError("Keep benchmark classes and engines off the host class path");
                }
                Object target = type.getConstructor().newInstance();
                type.getMethod("setup").invoke(target);
                MethodHandle call = MethodHandles.publicLookup().unreflect(type.getMethod(method))
                        .bindTo(target).asType(MethodType.methodType(Object.class));
                calls[i] = call;
                first[i] = call.invokeExact();
                second[i] = call.invokeExact();
                if (canConvert ? first[i] != Boolean.FALSE || second[i] != Boolean.FALSE : first[i] == second[i]) {
                    throw new AssertionError();
                }
            }
            System.out.println("round,position,engine,operations,total_ns,cpu_ns,total_B");
            int rounds = Integer.getInteger("probe.rounds", 30);
            for (int round = -40; round < rounds; round++) {
                for (int pos = 0; pos < count; pos++) {
                    int i = Math.floorMod(pos + round, count);
                    MethodHandle call = calls[i];
                    long bytes = bean.getThreadAllocatedBytes(id);
                    long cpu = bean.getCurrentThreadCpuTime();
                    long start = System.nanoTime();
                    long elapsed;
                    int ops = 0;
                    do {
                        if (relink) {
                            for (int j = 0; j < 64; j++) {
                                if (call.invokeExact() != first[i] || call.invokeExact() != second[i]) throw new AssertionError();
                            }
                        } else if (canConvert) {
                            for (int j = 0; j < 128; j++) {
                                if (call.invokeExact() != Boolean.FALSE) throw new AssertionError();
                            }
                        } else {
                            // Consecutive calls create distinct linkers or target different classes.
                            for (int j = 0; j < 128; j++) {
                                Object result = call.invokeExact();
                                if (result == null || result == first[i]) throw new AssertionError();
                                first[i] = result;
                            }
                        }
                        ops += 128;
                        elapsed = System.nanoTime() - start;
                    } while (elapsed < 100_000_000L);
                    cpu = bean.getCurrentThreadCpuTime() - cpu;
                    bytes = bean.getThreadAllocatedBytes(id) - bytes;
                    if (round >= 0) {
                        System.out.println(round + "," + pos + "," + i + "," + ops + "," + elapsed + "," + cpu + "," + bytes);
                    }
                }
            }
        } finally {
            for (URLClassLoader loader : loaders) {
                if (loader != null) loader.close();
            }
        }
    }
}
