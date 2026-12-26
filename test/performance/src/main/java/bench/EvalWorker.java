package bench;

import com.sun.management.ThreadMXBean;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.SimpleScriptContext;

/** Short alternating batches for the two scenarios with the largest timing differences. */
public final class EvalWorker {
    public static void main(String[] args) throws Exception {
        final int threads = Integer.parseInt(args[0]);
        final int count = threads == 1 ? 2_500_000 : 1_250_000;
        final ScriptEngine engine = Engines.create();
        engine.put("seed", 10);
        final CompiledScript script = ((Compilable)engine).compile(NashornBenchmark.SOURCE);
        final ThreadMXBean mx = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        final List<Callable<Long>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int expected = 33 + 3 * i;
            final SimpleScriptContext context = new SimpleScriptContext();
            if (threads > 1) {
                context.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
                context.setAttribute("seed", 10 + i, ScriptContext.ENGINE_SCOPE);
            }
            tasks.add(() -> {
                final long threadId = Thread.currentThread().getId();
                final long before = mx.getThreadAllocatedBytes(threadId);
                for (int j = 0; j < count; j++) {
                    final Object result = threads == 1 ? script.eval() : script.eval(context);
                    if (((Number)result).doubleValue() != expected) {
                        throw new AssertionError(result);
                    }
                }
                return mx.getThreadAllocatedBytes(threadId) - before;
            });
        }
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in))) {
            if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
                throw new IllegalStateException("Unexpected engine");
            }
            System.out.println("ready");
            while (input.readLine() != null) {
                long bytes = 0;
                final long start = System.nanoTime();
                for (Future<Long> result : pool.invokeAll(tasks)) {
                    bytes += result.get();
                }
                final long elapsed = System.nanoTime() - start;
                System.out.println((double)elapsed / count + "," + (double)bytes / count / threads);
            }
        } finally {
            pool.shutdown();
        }
    }
}
