package bench;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;

/** Compare several engines sharing the host's classes with a JAR per plugin, keeping the host alive. */
public final class EngineFootprint {
    private static final String FACTORY = "org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory";
    private static volatile Object retained;
    private static final MemoryPoolMXBean META = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> "Metaspace".equals(pool.getName())).findFirst().get();

    private static CompiledScript exercise(ClassLoader loader) throws Exception {
        Class<?> type = loader.loadClass(FACTORY);
        if (type.getClassLoader() != loader) throw new AssertionError("Unexpected factory loader");
        ScriptEngine engine = ((ScriptEngineFactory)type.getDeclaredConstructor().newInstance()).getScriptEngine();
        Class<?> staticClass = engine.eval("Java.type('java.lang.Integer')").getClass();
        String linker = staticClass.getPackage().getName().replace(".beans", "") + ".DynamicLinker";
        if (!linker.equals(System.getProperty("linker.class"))) throw new AssertionError(staticClass);
        engine.eval("var A=Java.type('java.util.ArrayList'), a=new A(); a.add(41);" +
                "var f=new java.util.function.IntUnaryOperator(function(x){ return x+1 });" +
                "Java.registerExtension(A, 'answer', function(i){ return f.applyAsInt(this.get(i)) })");
        CompiledScript script = ((Compilable)engine).compile("a.answer(0) === 42 && Java.to([1,2], 'int[]')[1] === 2");
        if (!Boolean.TRUE.equals(script.eval())) throw new AssertionError();
        return script;
    }

    private static long[] sample() throws InterruptedException {
        for (int i = 0; i < 2; i++) {
            System.gc();
            Thread.sleep(100);
        }
        return new long[] {ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),
                META.getUsage().getUsed(), ManagementFactory.getClassLoadingMXBean().getLoadedClassCount()};
    }

    private static void loadTogether(List<URLClassLoader> children, List<CompiledScript> scripts, long[] peak)
            throws Exception {
        CyclicBarrier start = new CyclicBarrier(children.size() + 1);
        CountDownLatch done = new CountDownLatch(children.size());
        List<FutureTask<CompiledScript>> tasks = new ArrayList<>();
        for (URLClassLoader child : children) {
            FutureTask<CompiledScript> task = new FutureTask<>(() -> {
                try {
                    start.await();
                    return exercise(child);
                } finally {
                    done.countDown();
                }
            });
            tasks.add(task);
            Thread worker = new Thread(task);
            worker.setContextClassLoader(child);
            worker.start();
        }
        start.await();
        // Sample used memory during startup, before the explicit GCs for retained size.
        boolean finished;
        do {
            finished = done.await(10, TimeUnit.MILLISECONDS);
            peak[0] = Math.max(peak[0], ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
            peak[1] = Math.max(peak[1], META.getUsage().getUsed());
        } while (!finished);
        for (FutureTask<CompiledScript> task : tasks) scripts.add(task.get());
    }

    private static long[] hold(boolean bundled, int count, ClassLoader host, ReferenceQueue<ClassLoader> queue,
            List<WeakReference<ClassLoader>> refs, long[] peak) throws Exception {
        URL jar = host.loadClass(FACTORY).getProtectionDomain().getCodeSource().getLocation();
        ClassLoader parent = new ClassLoader(host) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("org.openjdk.nashorn.")) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        };
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        List<URLClassLoader> children = new ArrayList<>();
        List<CompiledScript> scripts = new ArrayList<>();
        try {
            for (int n = 0; n < count; n++) {
                ClassLoader loader = host;
                if (bundled) {
                    URLClassLoader child = new URLClassLoader(new URL[] {jar}, parent);
                    children.add(child);
                    refs.add(new WeakReference<>(child, queue));
                    loader = child;
                }
                if (peak == null) {
                    thread.setContextClassLoader(loader);
                    scripts.add(exercise(loader));
                }
            }
            if (peak != null) loadTogether(children, scripts, peak);
            // Keep scripts live through both GC requests, including on Java 8.
            retained = scripts;
            return sample();
        } finally {
            retained = null;
            thread.setContextClassLoader(previous);
            for (URLClassLoader child : children) child.close();
        }
    }

    private static int await(ReferenceQueue<ClassLoader> queue, List<WeakReference<ClassLoader>> refs,
            int limit) throws InterruptedException {
        int requests = 0;
        while (!refs.isEmpty() && requests < limit) {
            System.gc();
            requests++;
            refs.remove(queue.remove(100));
            for (Reference<?> ref; (ref = queue.poll()) != null;) refs.remove(ref);
        }
        return requests;
    }

    public static void main(String[] args) throws Exception {
        long[] peak = args[0].equals("parallel") ? new long[2] : null;
        boolean bundled = args[0].equals("bundled") || peak != null;
        int count = args.length > 1 ? Integer.parseInt(args[1]) : 4;
        if (count < 1) throw new IllegalArgumentException("Expected a positive number of engines");
        ClassLoader host = EngineFootprint.class.getClassLoader();
        if ("startup".equals(args[0])) {
            long start = System.nanoTime();
            CompiledScript script = exercise(host);
            long elapsed = System.nanoTime() - start;
            System.out.printf("%s,startup,%d%n", script.getEngine().getFactory().getEngineVersion(), elapsed);
            return;
        }
        if ("first".equals(args[0])) {
            sample();
            long[] before = sample();
            CompiledScript script = exercise(host);
            long[] held = sample();
            System.out.printf("%s,first,1,%d,%d,%d%n", script.getEngine().getFactory().getEngineVersion(),
                    held[0] - before[0], held[1] - before[1], held[2] - before[2]);
            return;
        }
        CompiledScript live = exercise(host);
        ReferenceQueue<ClassLoader> queue = new ReferenceQueue<>();
        List<WeakReference<ClassLoader>> refs = new ArrayList<>();
        sample();
        if ("cycles".equals(args[0])) {
            for (int batch = 1; batch <= 4; batch++) {
                hold(true, count, host, queue, refs, null);
                WeakReference<ClassLoader> last = refs.get(refs.size() - 1);
                int requests = await(queue, refs, 10);
                System.out.printf("%s,cycles,%d,%d,%d,%d,%d%n", live.getEngine().getFactory().getEngineVersion(),
                        batch, batch * count, refs.size(), refs.contains(last) ? 1 : 0, requests);
            }
            if (!Boolean.TRUE.equals(live.eval())) throw new AssertionError();
            return;
        }
        long[] before = sample();
        long[] held = hold(bundled, count, host, queue, refs, peak);
        int requests = await(queue, refs, 40);
        int collected = bundled ? count - refs.size() : 0;
        long[] released = sample();
        if (!Boolean.TRUE.equals(live.eval())) throw new AssertionError("Host no longer works");
        System.out.printf("%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d", live.getEngine().getFactory().getEngineVersion(),
                args[0], count, held[0] - before[0], held[1] - before[1], held[2] - before[2],
                released[0] - before[0], released[1] - before[1], released[2] - before[2], collected, requests);
        if (peak != null) System.out.printf(",%d,%d", peak[0] - before[0], peak[1] - before[1]);
        System.out.println();
    }
}
