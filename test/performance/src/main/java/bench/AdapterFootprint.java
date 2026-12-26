package bench;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;

/** Metaspace used while a host holds adapters, and after releasing them. */
public final class AdapterFootprint {
    private static final MemoryPoolMXBean META = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getName().equals("Metaspace")).findFirst().orElseThrow();

    private static long sample() throws InterruptedException {
        for (int i = 0; i < 2; i++) {
            System.gc();
            Thread.sleep(100);
        }
        return META.getUsage().getUsed();
    }

    public static void main(String[] args) throws Exception {
        ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        engine.put("Base", AdapterBenchmark.Base.class);
        engine.eval("var impl = {applyAsInt: function(x){return x+1}};" +
                "var Shared = Java.extend(Base.static, impl)");
        for (String expression : new String[] {"new Shared()", "new (Java.extend(Base.static, impl))()"}) {
            CompiledScript factory = ((Compilable)engine).compile(expression);
            for (int i = 0; i < 256; i++) {
                factory.eval();
            }
            Set<Class<?>> types = new HashSet<>();
            long before = sample();
            Object[] adapters = new Object[1024];
            for (int i = 0; i < adapters.length; i++) {
                adapters[i] = factory.eval();
                types.add(adapters[i].getClass());
            }
            long held = sample();
            int classes = types.size();
            types.clear();
            Arrays.fill(adapters, null);
            long released = sample();
            System.out.printf("%s %s instances=%d classes=%d held=%d released=%d%n",
                    engine.getFactory().getEngineVersion(), expression, adapters.length, classes,
                    held - before, released - before);
        }
    }
}
