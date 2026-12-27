package bench;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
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
public class NashornBenchmark {
    private static final int BATCH = 128;
    static final String SOURCE = "(function(x) { var a = [x,x+1,x+2]; return a[0]+a[1]+a[2] })(seed)";
    private Compilable compiler;
    private CompiledScript script;
    private List<Object> list;
    private int sequence;

    public static class Host {
        public int add(int a, int b) {
            return a + b;
        }
    }

    @Setup
    @SuppressWarnings("unchecked")
    public void prepare(BenchmarkParams params) throws Exception {
        ScriptEngine engine = Engines.create();
        if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
            throw new IllegalStateException("Unexpected engine: " + engine.getFactory().getEngineVersion());
        }
        compiler = (Compilable)engine;
        engine.put("seed", 10);
        String name = params.getBenchmark().substring(params.getBenchmark().lastIndexOf('.') + 1);
        switch (name) {
            case "compileUnique":
            case "compileCached":
            case "evalCompiled":
                script = compiler.compile(SOURCE);
                check(33);
                break;
            case "evalScalar":
                script = compiler.compile("(function(x) { return x+(x+1)+(x+2) })(seed)");
                check(33);
                break;
            case "javaCall":
                engine.put("host", new Host());
                script = compiler.compile(loop("sum=host.add(sum,i);"));
                check(BATCH * (BATCH - 1) / 2);
                break;
            case "objectLiteral":
                // Keep each object reachable so that the JVM cannot eliminate the allocations.
                engine.eval("var out = new Array(" + BATCH + ")");
                script = compiler.compile(loop("out[i]={id:i,active:true}; sum+=out[i].id;"));
                check(BATCH * (BATCH - 1) / 2);
                break;
            case "primitiveGetter":
                engine.eval("Object.defineProperty(String.prototype,'score',{get:function(){return 3}})");
                script = compiler.compile(loop("sum+='x'.score;"));
                check(3 * BATCH);
                break;
            case "primitiveMissing":
                script = compiler.compile(loop("if ('x'.score === undefined) sum+=i;"));
                check(BATCH * (BATCH - 1) / 2);
                break;
            case "primitiveJavaMember":
                script = compiler.compile(loop("sum+='x'.hashCode();"));
                check(120 * BATCH);
                break;
            case "listRemove":
                list = (List<Object>)engine.eval("Java.to([1,2,3,4], 'java.util.List')");
                if (!listRemove().equals(4) || list.size() != 4) {
                    throw new AssertionError();
                }
                break;
            default:
                int length = name.endsWith("4096") ? 4096 : 256;
                int[] expected = IntStream.range(0, length).toArray();
                engine.put("source", expected.clone());
                engine.eval("var values = Java.from(source); var ints = Java.type('int[]')");
                if (name.startsWith("oneHole") || name.startsWith("twoHoles")) {
                    engine.eval("delete values[64]");
                    expected[64] = 0;
                }
                if (name.startsWith("twoHoles")) {
                    engine.eval("delete values[192]");
                    expected[192] = 0;
                }
                if (name.equals("fromJava256")) {
                    script = compiler.compile("Java.from(source)");
                    engine.put("copy", script.eval());
                    if (!Boolean.TRUE.equals(engine.eval("copy.length===256 && copy[255]===255"))) {
                        throw new AssertionError();
                    }
                } else {
                    script = compiler.compile("Java.to(values, ints)");
                    if (!Arrays.equals(expected, (int[])script.eval())) {
                        throw new AssertionError("Incorrect result: " + name);
                    }
                }
                break;
        }
    }

    private static String loop(String body) {
        return "(function(){var sum=0; for(var i=0;i<" + BATCH + ";i++){" + body + "} return sum})()";
    }

    private void check(int expected) throws Exception {
        if (((Number)script.eval()).doubleValue() != expected) {
            throw new AssertionError();
        }
    }

    @Benchmark public CompiledScript compileUnique() throws Exception {
        return compiler.compile(SOURCE + " + " + sequence++);
    }

    @Benchmark public CompiledScript compileCached() throws Exception { return compiler.compile(SOURCE); }
    @Benchmark public Object evalCompiled() throws Exception { return script.eval(); }
    @Benchmark public Object evalScalar() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object javaCall() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object objectLiteral() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object primitiveGetter() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object primitiveMissing() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object primitiveJavaMember() throws Exception { return script.eval(); }
    @Benchmark public Object dense256() throws Exception { return script.eval(); }
    @Benchmark public Object dense4096() throws Exception { return script.eval(); }
    @Benchmark public Object oneHole256() throws Exception { return script.eval(); }
    @Benchmark public Object twoHoles256() throws Exception { return script.eval(); }
    @Benchmark public Object twoHoles4096() throws Exception { return script.eval(); }
    @Benchmark public Object fromJava256() throws Exception { return script.eval(); }
    @Benchmark public Object listRemove() {
        Object last = list.remove(3);
        list.add(last);
        return last;
    }
}
