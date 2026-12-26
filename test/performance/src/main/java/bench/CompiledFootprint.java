package bench;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.ref.Reference;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;

/** Approximate live-set growth while the host keeps a batch of compiled scripts. */
public final class CompiledFootprint {
    private static final MemoryMXBean HEAP = ManagementFactory.getMemoryMXBean();
    private static final MemoryPoolMXBean META = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getName().equals("Metaspace")).findFirst().orElseThrow();

    private record Usage(long heap, long meta) {}

    private static Usage sample() throws InterruptedException {
        for (int i = 0; i < 2; i++) {
            System.gc();
            Thread.sleep(100);
        }
        return new Usage(HEAP.getHeapMemoryUsage().getUsed(), META.getUsage().getUsed());
    }

    public static void main(String[] args) throws Exception {
        ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        Compilable compiler = (Compilable)engine;
        engine.put("seed", 10);
        for (int i = 0; i < 512; i++) {
            compiler.compile(NashornBenchmark.SOURCE + " - " + i);
        }
        sample();
        Usage before = sample();
        CompiledScript[] scripts = new CompiledScript[1024];
        for (int i = 0; i < scripts.length; i++) {
            scripts[i] = compiler.compile(NashornBenchmark.SOURCE + " + " + i);
        }
        Usage after = sample();
        Reference.reachabilityFence(scripts);
        System.out.printf("%s,%d,%d,%d%n", engine.getFactory().getEngineVersion(), scripts.length,
                after.heap - before.heap, after.meta - before.meta);
    }
}
