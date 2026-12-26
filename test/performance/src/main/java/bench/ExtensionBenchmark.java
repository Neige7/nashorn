package bench;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.BenchmarkParams;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class ExtensionBenchmark {
    public interface Counter {
        int next(int i);
    }
    public static class Host implements Counter {
        @Override public int next(int i) { return i + 1; }
    }

    private static final int BATCH = 256;
    private static final BiFunction<Counter, Object[], Object> NEXT =
            (receiver, args) -> receiver.next(((Number)args[0]).intValue());
    private static final BiFunction<String, Object[], Object> LENGTH = (receiver, args) -> receiver.length();
    private Compilable compiler;
    private CompiledScript script;
    private String source;
    private int sequence;
    private MethodHandle register;
    private MethodHandle unregister;

    @Setup
    public void setup(BenchmarkParams params) throws Throwable {
        String name = params.getBenchmark().substring(params.getBenchmark().lastIndexOf('.') + 1);
        boolean configured = name.contains("Configured") || name.contains("Aliased");
        String[] options = configured ? new String[] {"--language=es6",
                "--keyword-aliases=定义:const,函数:function,返回:return,变量:let"} : new String[] {"--language=es6"};
        Object factory = Engines.create().getFactory();
        ScriptEngine engine = (ScriptEngine)factory.getClass().getMethod("getScriptEngine", String[].class)
                .invoke(factory, (Object)options);
        if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
            throw new IllegalStateException("Unexpected engine: " + engine.getFactory().getEngineVersion());
        }
        compiler = (Compilable)engine;
        if (name.startsWith("keyword")) {
            source = name.contains("Aliased") ? "(函数(input){定义 value=input+1; 返回 value*2})(20)" :
                    "(function(input){const value=input+1; return value*2})(20)";
            script = compiler.compile(source);
            check(script.eval(), 42);
            return;
        }
        // Resolve the Java API once. No reflective invocation in the measured script loop.
        register = MethodHandles.publicLookup().unreflect(engine.getClass().getMethod(
                "registerExtension", Class.class, String.class, BiFunction.class)).bindTo(engine);
        unregister = MethodHandles.publicLookup().unreflect(engine.getClass().getMethod(
                "unregisterExtension", Class.class, String.class)).bindTo(engine);
        engine.put("host", new Host());
        engine.put("key", "inc");
        engine.put("text", "abc");
        if (name.equals("extensionInvalidate")) {
            script = compiler.compile("typeof host.inc === 'function' ? host.inc(1) : 0");
            check(script.eval(), 0);
            check(extensionInvalidate(), 2);
            return;
        }
        if (!name.equals("extensionDirect")) {
            Class<?> type = name.equals("extensionInterface") ? Counter.class : Host.class;
            register.invokeExact(type, "inc", NEXT);
            register.invokeExact(String.class, "countChars", LENGTH);
        }
        String expression;
        int expected = 32 * BATCH + BATCH / 2;
        switch (name) {
            case "extensionDirect":
            case "extensionExisting": expression = "host.next(i&63)"; break;
            case "extensionComputed": expression = "host[key](i&63)"; break;
            case "extensionPrototype":
                engine.eval("String.prototype.countChars = function(){return this.length}");
                // fall through
            case "extensionString":
                expression = "text.countChars()";
                expected = 3 * BATCH;
                break;
            default: expression = "host.inc(i&63)";
        }
        script = compiler.compile("(function(){var n=0;for(var i=0;i<" + BATCH + ";i++){n+=" +
                expression + "}return n})()");
        check(script.eval(), expected);
    }

    private static void check(Object value, int expected) {
        if (((Number)value).intValue() != expected) throw new AssertionError(value);
    }

    @Benchmark public CompiledScript keywordCompilePlain() throws Exception { return compiler.compile(source + "+" + sequence++); }
    @Benchmark public CompiledScript keywordCompileConfigured() throws Exception { return compiler.compile(source + "+" + sequence++); }
    @Benchmark public CompiledScript keywordCompileAliased() throws Exception { return compiler.compile(source + "+" + sequence++); }
    @Benchmark public Object keywordEvalPlain() throws Exception { return script.eval(); }
    @Benchmark public Object keywordEvalAliased() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionDirect() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionExisting() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionClass() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionInterface() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionComputed() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionString() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionPrototype() throws Exception { return script.eval(); }

    @Benchmark public int extensionInvalidate() throws Throwable {
        register.invokeExact(Host.class, "inc", NEXT);
        int result = ((Number)script.eval()).intValue();
        boolean removed = (boolean)unregister.invokeExact(Host.class, "inc");
        if (!removed || ((Number)script.eval()).intValue() != 0) throw new AssertionError();
        return result;
    }
}
