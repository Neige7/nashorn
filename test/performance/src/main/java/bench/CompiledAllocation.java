package bench;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.SimpleScriptContext;

/** Compare the same compiled script after warming a single global or rotating four globals first. */
public final class CompiledAllocation {
    private static final ThreadMXBean THREADS = (ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final int COUNT = 300000;
    private static volatile Object result;

    // Fixed work per sample makes a delayed transition to compiled code visible.
    private static void timeline(CompiledScript script) throws Exception {
        long thread = Thread.currentThread().getId();
        for (int round = 1; round <= 60; round++) {
            long before = THREADS.getThreadAllocatedBytes(thread);
            long start = System.nanoTime();
            for (int i = 0; i < COUNT; i++) {
                result = script.eval();
            }
            long elapsed = System.nanoTime() - start;
            long bytes = THREADS.getThreadAllocatedBytes(thread) - before;
            if (((Number)result).doubleValue() != 33) throw new AssertionError(result);
            System.out.printf(Locale.ROOT, "%d,%.3f,%.3f%n", round * COUNT,
                    (double)elapsed / COUNT, (double)bytes / COUNT);
        }
    }

    private static void measure(String stage, CompiledScript script, ScriptContext[] contexts) throws Exception {
        long thread = Thread.currentThread().getId();
        for (int round = -5; round < 7; round++) {
            long before = THREADS.getThreadAllocatedBytes(thread);
            if (contexts == null) {
                for (int i = 0; i < COUNT; i++) {
                    result = script.eval();
                }
            } else {
                for (int i = 0; i < COUNT; i++) {
                    result = script.eval(contexts[i % contexts.length]);
                }
            }
            long bytes = THREADS.getThreadAllocatedBytes(thread) - before;
            if (((Number)result).doubleValue() != (contexts == null ? 33 : 42)) throw new AssertionError(stage);
            if (round >= 0) {
                System.out.printf(Locale.ROOT, "%s,%d,%.3f%n", stage, round + 1, (double)bytes / COUNT);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (!THREADS.isThreadAllocatedMemoryEnabled()) {
            THREADS.setThreadAllocatedMemoryEnabled(true);
        }
        ScriptEngine engine = Engines.create();
        engine.put("seed", 10);
        CompiledScript script = ((Compilable)engine).compile(NashornBenchmark.SOURCE);
        if (args.length == 1 && "timeline".equals(args[0])) {
            timeline(script);
            return;
        } else if (args.length == 0) {
            measure("single", script, null);
        } else if (args.length != 1 || !"rotate-first".equals(args[0])) {
            throw new IllegalArgumentException("Expected no arguments, timeline or rotate-first");
        }
        ScriptContext[] contexts = new ScriptContext[4];
        for (int i = 0; i < contexts.length; i++) {
            contexts[i] = new SimpleScriptContext();
            contexts[i].setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
            contexts[i].setAttribute("seed", 10 + i, ScriptContext.ENGINE_SCOPE);
        }
        measure("rotate", script, contexts);
        measure("back", script, null);
    }
}
