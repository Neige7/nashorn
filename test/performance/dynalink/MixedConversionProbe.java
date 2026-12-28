package bench;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;

/** Exercise cache hits and misses under the same compilation profile. */
public final class MixedConversionProbe {
    private static final Object[] RESULTS = new Object[128];
    private static final LinkBenchmark LINK = new LinkBenchmark();
    private static final DecliningBenchmark CUSTOM = new DecliningBenchmark();
    private static final PluginCastBenchmark PLUGIN = new PluginCastBenchmark();
    private static final String[] CASES = {
        "createWithFactory", "firstCast", "cachedCast", "cachedUpcast",
        "firstSerializablePluginCast", "cachedSerializablePluginCast", "firstPluginCast"
    };

    // Separate loops in one compiled method. Moving each loop to its own
    // method can mask inlining differences when hits and misses alternate.
    private static void batch(int operation) throws Throwable {
        switch (operation) {
        case 0:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = CUSTOM.createWithFactory();
            break;
        case 1:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = LINK.firstCast();
            break;
        case 2:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = LINK.cachedCast();
            break;
        case 3:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = LINK.cachedUpcast();
            break;
        case 4:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = CUSTOM.firstSerializablePluginCast();
            break;
        case 5:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = CUSTOM.cachedSerializablePluginCast();
            break;
        case 6:
            for (int i = 0; i < RESULTS.length; i++) RESULTS[i] = PLUGIN.firstPluginCast();
            break;
        default:
            throw new AssertionError(operation);
        }
    }

    public static void main(String[] args) throws Throwable {
        LINK.setup();
        CUSTOM.setup();
        PLUGIN.setup();
        ThreadMXBean bean = (ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadCpuTimeEnabled(true);
        bean.setThreadAllocatedMemoryEnabled(true);
        long id = Thread.currentThread().getId();
        System.out.println("round,operation,operations,total_ns,cpu_ns,total_B");
        for (int round = -21; round < 28; round++) {
            for (int position = 0; position < CASES.length; position++) {
                int operation = Math.floorMod(round + position, CASES.length);
                long ops = 0;
                long bytes = bean.getThreadAllocatedBytes(id);
                long cpu = bean.getCurrentThreadCpuTime();
                long start = System.nanoTime();
                long elapsed;
                do {
                    batch(operation);
                    ops += RESULTS.length;
                    elapsed = System.nanoTime() - start;
                } while (elapsed < 50_000_000L);
                cpu = bean.getCurrentThreadCpuTime() - cpu;
                bytes = bean.getThreadAllocatedBytes(id) - bytes;
                int last = RESULTS.length - 1;
                boolean sameBean = operation == 2 || operation == 3;
                if (RESULTS[last] == null || (RESULTS[last - 1] == RESULTS[last]) != sameBean) {
                    throw new AssertionError(CASES[operation]);
                }
                if (round >= 0) {
                    System.out.println(round + "," + CASES[operation] + "," + ops + "," + elapsed + "," + cpu + "," + bytes);
                }
            }
        }
    }
}
