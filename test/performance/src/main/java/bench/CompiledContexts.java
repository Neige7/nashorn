package bench;

import java.util.concurrent.TimeUnit;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import javax.script.SimpleScriptContext;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.ThreadParams;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class CompiledContexts {
    private static final int COUNT = 4;
    private final ScriptContext[] contexts = new ScriptContext[COUNT];
    private CompiledScript script;
    private int next;

    @Setup
    public void prepare() throws Exception {
        final ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
            throw new IllegalStateException("Unexpected engine: " + engine.getFactory().getEngineVersion());
        }
        engine.put("seed", 10);
        script = ((Compilable)engine).compile(NashornBenchmark.SOURCE);
        for (int i = 0; i < COUNT; i++) {
            final ScriptContext context = new SimpleScriptContext();
            context.setBindings(engine.createBindings(), ScriptContext.ENGINE_SCOPE);
            context.setAttribute("seed", 10 + i, ScriptContext.ENGINE_SCOPE);
            contexts[i] = context;
            evaluate(i);
        }
    }

    private Object evaluate(int index) throws Exception {
        final Object value = script.eval(contexts[index]);
        if (((Number)value).doubleValue() != 33 + 3 * index) {
            throw new AssertionError("context " + index + " returned " + value);
        }
        return value;
    }

    @Benchmark
    @Threads(1)
    public Object rotateContexts() throws Exception {
        next = (next + 1) % COUNT;
        return evaluate(next);
    }

    @Benchmark
    @Threads(COUNT)
    public Object sharedScript(ThreadParams thread) throws Exception {
        return evaluate(thread.getThreadIndex());
    }
}
