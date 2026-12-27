package bench;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
import javax.script.SimpleScriptContext;

/** Locate allocation steps in failed class lookups without assuming a particular JVM stack depth. */
public final class ImporterDepth {
    private static final int DEPTHS = 35;
    private static final int BATCH = 128;

    private static Object evaluate(CompiledScript script, ScriptContext context, int depth) throws Exception {
        if (depth != 0) {
            return evaluate(script, context, depth - 1);
        }
        return context == null ? script.eval() : script.eval(context);
    }

    public static void main(String[] args) throws Exception {
        ThreadMXBean bean = (ThreadMXBean)ManagementFactory.getThreadMXBean();
        if (!bean.isThreadAllocatedMemoryEnabled()) {
            bean.setThreadAllocatedMemoryEnabled(true);
        }
        long thread = Thread.currentThread().getId();
        ScriptEngine engine = Class.forName("org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory")
                .asSubclass(ScriptEngineFactory.class).getDeclaredConstructor().newInstance().getScriptEngine();
        ScriptContext other = new SimpleScriptContext();
        other.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
        String init = "var imports = new JavaImporter(java.util)";
        engine.eval(init);
        engine.eval(init, other);
        CompiledScript script = ((Compilable)engine).compile("with (imports) { typeof optionalValue === 'undefined' }");
        for (ScriptContext context : new ScriptContext[] {null, other}) {
            for (int i = 0; i < 10000; i++) {
                if (!Boolean.TRUE.equals(evaluate(script, context, i % DEPTHS))) throw new AssertionError();
            }
            for (int round = 1; round <= 3; round++) {
                for (int depth = 0; depth < DEPTHS; depth++) {
                    long before = bean.getThreadAllocatedBytes(thread);
                    for (int i = 0; i < BATCH; i++) {
                        if (!Boolean.TRUE.equals(evaluate(script, context, depth))) throw new AssertionError();
                    }
                    long bytes = bean.getThreadAllocatedBytes(thread) - before;
                    System.out.printf("%s,%s,%d,%d,%d%n", engine.getFactory().getEngineVersion(),
                            context == null ? "default" : "other", round, depth, bytes / BATCH);
                }
            }
        }
    }
}
