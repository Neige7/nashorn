package bench;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;
import java.util.function.IntUnaryOperator;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.Invocable;
import javax.script.ScriptEngine;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.BenchmarkParams;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class AdapterBenchmark {
    public static class Base implements IntUnaryOperator {
        @Override public int applyAsInt(int x) { return x + 1; }
    }

    public interface ParentDefault extends IntUnaryOperator {
        @Override default int applyAsInt(int x) { return x - 1; }
    }

    public interface ChildDefault extends ParentDefault {
        @Override default int applyAsInt(int x) { return x + 1; }
    }

    private IntUnaryOperator target;
    private IntUnaryOperator[] callbacks;
    private int input = 1024;
    private Invocable invocable;
    private Object delegate;
    private CompiledScript factory;
    private byte[] childBytes;

    @Setup
    public void prepare(BenchmarkParams params) throws Exception {
        ScriptEngine engine = Engines.create();
        if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
            throw new IllegalStateException("Unexpected engine: " + engine.getFactory().getEngineVersion());
        }
        engine.put("Base", Base.class);
        engine.eval("var Op = Java.type('java.util.function.IntUnaryOperator');" +
                "function inc(x) { return x + 1; } var impl = {applyAsInt: inc};" +
                "var Ext = Java.extend(Base.static), Shared = Java.extend(Base.static, impl);" +
                "var existing = new Ext(impl);");
        invocable = (Invocable)engine;
        delegate = engine.get("impl");
        String name = params.getBenchmark().substring(params.getBenchmark().lastIndexOf('.') + 1);
        switch (name) {
            case "callJava":
                target = new Base();
                break;
            case "callSam":
                target = (IntUnaryOperator)engine.eval("new Op(inc)");
                break;
            case "callObject":
                target = (IntUnaryOperator)engine.eval("new Op(impl)");
                break;
            case "callInterface":
            case "createInterface":
                target = createInterface();
                break;
            case "callInstance":
                target = (IntUnaryOperator)engine.get("existing");
                break;
            case "callShared":
                target = (IntUnaryOperator)engine.eval("new Shared()");
                break;
            case "callDefault":
            case "callDefaultSuper":
                engine.put("Parent", ParentDefault.class);
                engine.put("Child", ChildDefault.class);
                // Child first yields the same result even on engines that use the first declaration.
                engine.eval("var Defaults = Java.extend(Child.static, Parent.static)");
                target = (IntUnaryOperator)engine.eval(name.equals("callDefault") ? "new Defaults({})" :
                        "var obj = new Defaults({applyAsInt:function(x){return Java.super(obj).applyAsInt(x)}}); obj");
                break;
            case "createFreshType":
                try (InputStream in = ChildDefault.class.getResourceAsStream("AdapterBenchmark$ChildDefault.class")) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buffer = new byte[1024];
                    for (int n; (n = in.read(buffer)) != -1;) {
                        out.write(buffer, 0, n);
                    }
                    childBytes = out.toByteArray();
                }
                engine.put("Parent", ParentDefault.class);
                factory = ((Compilable)engine).compile("new (Java.extend(Child.static, Parent.static))({})");
                target = createFreshType();
                break;
            case "callSuper":
            case "callSuperManyGlobals":
                if (name.equals("callSuperManyGlobals")) {
                    StringBuilder globals = new StringBuilder();
                    for (int i = 0; i < 128; i++) {
                        globals.append("var field").append(i).append(" = ").append(i).append(";");
                    }
                    engine.eval(globals.toString());
                }
                target = (IntUnaryOperator)engine.eval(
                        "var obj = new Ext({applyAsInt:function(x){return Java.super(obj).applyAsInt(x)}}); obj");
                break;
            case "callCachedSuper":
                target = (IntUnaryOperator)engine.eval(
                        "var obj = new Ext({applyAsInt:function(x){return parent.applyAsInt(x)}});" +
                        "var parent = Java.super(obj); obj");
                break;
            case "callBoundSuper":
                target = (IntUnaryOperator)engine.eval(
                        "var obj = new Ext({applyAsInt:function(x){return parentApply(x)}});" +
                        "var parentApply = Java.super(obj).applyAsInt; obj");
                break;
            case "callSuperPrefix":
                target = (IntUnaryOperator)engine.eval(
                        "var obj = new Ext({applyAsInt:function(x){return obj.super$applyAsInt(x)}}); obj");
                break;
            case "callClosures":
            case "callScripts":
                callbacks = new IntUnaryOperator[16];
                engine.eval("function make(n){return new Op(function(x){return x+n})}");
                for (int i = 0; i < callbacks.length; i++) {
                    int n = i + 1;
                    callbacks[i] = (IntUnaryOperator)engine.eval(name.equals("callClosures")
                            ? "make(" + n + ")" : "new Op(function(x){return x+" + n + "})");
                    if (callbacks[i].applyAsInt(1024) != 1024 + n) {
                        throw new AssertionError(name);
                    }
                }
                target = callbacks[0];
                break;
            default:
                String expression;
                switch (name) {
                    case "evalExisting": expression = "existing"; break;
                    case "createSam": expression = "new Op(inc)"; break;
                    case "createObject": expression = "new Op(impl)"; break;
                    case "createInstance": expression = "new Ext(impl)"; break;
                    case "createShared": expression = "new Shared()"; break;
                    case "createFreshClass": expression = "new (Java.extend(Base.static, impl))()"; break;
                    default: throw new IllegalArgumentException(name);
                }
                factory = ((Compilable)engine).compile(expression);
                target = (IntUnaryOperator)factory.eval();
                break;
        }
        if (target.applyAsInt(1024) != 1025 || target.applyAsInt(-2) != -1) {
            throw new AssertionError(name);
        }
    }

    @Benchmark public int callJava() { return target.applyAsInt(input++); }
    @Benchmark public int callSam() { return target.applyAsInt(input++); }
    @Benchmark public int callObject() { return target.applyAsInt(input++); }
    @Benchmark public int callInterface() { return target.applyAsInt(input++); }
    @Benchmark public int callInstance() { return target.applyAsInt(input++); }
    @Benchmark public int callShared() { return target.applyAsInt(input++); }
    @Benchmark public int callDefault() { return target.applyAsInt(input++); }
    @Benchmark public int callDefaultSuper() { return target.applyAsInt(input++); }
    @Benchmark public int callSuper() { return target.applyAsInt(input++); }
    @Benchmark public int callSuperManyGlobals() { return target.applyAsInt(input++); }
    @Benchmark public int callCachedSuper() { return target.applyAsInt(input++); }
    @Benchmark public int callBoundSuper() { return target.applyAsInt(input++); }
    @Benchmark public int callSuperPrefix() { return target.applyAsInt(input++); }
    @Benchmark public int callClosures() { return callbacks[input & 15].applyAsInt(input++); }
    @Benchmark public int callScripts() { return callbacks[input & 15].applyAsInt(input++); }
    @Benchmark public IntUnaryOperator createInterface() {
        return invocable.getInterface(delegate, IntUnaryOperator.class);
    }
    @Benchmark public Object evalExisting() throws Exception { return factory.eval(); }
    @Benchmark public Object createSam() throws Exception { return factory.eval(); }
    @Benchmark public Object createObject() throws Exception { return factory.eval(); }
    @Benchmark public Object createInstance() throws Exception { return factory.eval(); }
    @Benchmark public Object createShared() throws Exception { return factory.eval(); }
    @Benchmark public Object createFreshClass() throws Exception { return factory.eval(); }
    @Benchmark public IntUnaryOperator createFreshType() throws Exception {
        // Give each invocation a new interface identity so it cannot reuse cached adapter metadata.
        Class<?> child = new ClassLoader() {
            Class<?> define() { return defineClass(null, childBytes, 0, childBytes.length); }
        }.define();
        factory.getEngine().put("Child", child);
        return (IntUnaryOperator)factory.eval();
    }
}
