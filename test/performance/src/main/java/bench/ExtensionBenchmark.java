package bench;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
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

    static final int BATCH = 256;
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
        prepare(name, Engines.create().getFactory());
    }

    void prepare(String name, ScriptEngineFactory factory) throws Throwable {
        boolean configured = name.contains("Configured") || name.contains("Aliased");
        String[] options = configured ? new String[] {"--language=es6",
                "--keyword-aliases=定义:const,函数:function,返回:return,变量:let"} : new String[] {"--language=es6"};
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
        if (name.equals("extensionBridge")) {
            engine.eval("engine.registerExtension(Java.type('bench.ExtensionBenchmark$Host').class, 'inc'," +
                    "function(self, args){return self.next(args[0])})");
        } else if (name.startsWith("scriptExtension")) {
            engine.eval("var H = Java.type('bench.ExtensionBenchmark$Host');" +
                    "var inc = function(value){return this.next(value)}");
            if (name.equals("scriptExtensionInvalidate")) {
                script = compiler.compile("Java.registerExtension(H, 'inc', inc); var result=host.inc(1);" +
                        "if(!Java.unregisterExtension(H, 'inc', 1) || typeof host.inc !== 'undefined') throw Error(); result");
                check(script.eval(), 2);
                return;
            }
            if (name.equals("scriptExtensionRegister")) {
                script = compiler.compile("Java.registerExtension(H, 'inc', inc); Java.unregisterExtension(H, 'inc')");
                if (!Boolean.TRUE.equals(script.eval())) throw new AssertionError();
                return;
            }
            if (name.equals("scriptExtensionReplace") || name.equals("scriptExtensionReregister")) {
                engine.eval("var alternate=function(value){return this.next(value)+1}; Java.registerExtension(H,'inc',inc)");
                boolean replace = name.equals("scriptExtensionReplace");
                script = compiler.compile("Java.registerExtension(H,'inc'," + (replace ? "alternate" : "inc") + ");" +
                        "var a=host.inc(1); Java.registerExtension(H,'inc',inc); a+host.inc(1)");
                check(script.eval(), replace ? 5 : 4);
                return;
            }
            if (name.equals("scriptExtensionOverloadChange") || name.equals("scriptExtensionUnregisterMiss")) {
                engine.eval("var zero=function(){return 3}; Java.registerExtension(H,'inc',inc)");
                if (name.equals("scriptExtensionUnregisterMiss")) {
                    script = compiler.compile("Java.unregisterExtension(H,'inc',0)");
                    if (!Boolean.FALSE.equals(script.eval())) throw new AssertionError();
                } else {
                    script = compiler.compile("Java.registerExtension(H,'inc',zero); var a=host.inc();" +
                            "if (!Java.unregisterExtension(H,'inc',0)) throw Error(); a+host.inc(1)");
                    check(script.eval(), 5);
                }
                return;
            }
            if (name.equals("scriptExtensionString")) {
                engine.eval("Java.registerExtension(Java.type('java.lang.String'), 'countChars'," +
                        "function(){'use strict'; return this.length})");
            } else if (name.equals("scriptExtensionInterface")) {
                engine.eval("Java.registerExtension(Java.type('bench.ExtensionBenchmark$Counter'), 'inc', inc)");
            } else if (name.equals("scriptExtensionArguments")) {
                engine.eval("Java.registerExtension(H, 'inc', function(value){return this.next(arguments[0])})");
            } else if (name.equals("scriptExtensionCrossGlobal")) {
                engine.eval("Java.registerExtension(Java.type('bench.ExtensionBenchmark$Host'), 'inc'," +
                        "function(value){return this.next(value)})", engine.createBindings());
            } else if (name.equals("scriptExtensionObject") || name.equals("scriptExtensionCrossGlobalObject")) {
                engine.eval("var item = {}");
                String echo = "Java.registerExtension(Java.type('bench.ExtensionBenchmark$Host'), 'echo', function(x){return x})";
                if (name.equals("scriptExtensionObject")) {
                    engine.eval(echo);
                } else {
                    engine.eval(echo, engine.createBindings());
                }
            } else {
                engine.eval("Java.registerExtension(H, 'inc', inc)");
                if (name.equals("scriptExtensionOverloaded") || name.equals("scriptExtensionMixed")) {
                    engine.eval("Java.registerExtension(H, 'inc', function(){return this.next(0)});" +
                            "Java.registerExtension(H, 'inc', function(x, y){return this.next(x) + y})");
                    check(engine.eval("host.inc() + host.inc(2,3)"), 7);
                }
            }
        } else if (!name.equals("extensionDirect")) {
            Class<?> type = name.equals("extensionInterface") ? Counter.class : Host.class;
            register.invokeExact(type, "inc", NEXT);
            register.invokeExact(String.class, "countChars", LENGTH);
        }
        String expression;
        int expected = 32 * BATCH + BATCH / 2;
        switch (name) {
            case "extensionDirect":
            case "extensionExisting": expression = "host.next(i&63)"; break;
            case "extensionComputed":
            case "scriptExtensionComputed": expression = "host[key](i&63)"; break;
            case "scriptExtensionMixed": expression = "((i&1) ? host.inc(i&63) : host.inc(i&63,0))"; break;
            case "scriptExtensionObject":
            case "scriptExtensionCrossGlobalObject":
                expression = "host.echo(item) === item ? 1 : 0";
                expected = BATCH;
                break;
            case "extensionPrototype":
                engine.eval("String.prototype.countChars = function(){return this.length}");
                // fall through
            case "extensionString":
            case "scriptExtensionString":
                expression = "text.countChars()";
                expected = 3 * BATCH;
                break;
            default: expression = "host.inc(i&63)";
        }
        script = compiler.compile("(function(){var n=0;for(var i=0;i<" + BATCH + ";i++){n+=" +
                expression + "}return n})()");
        check(script.eval(), expected);
        if (name.equals("scriptExtensionAfterChurn")) {
            CompiledScript reset = compiler.compile("Java.unregisterExtension(H,'inc'); Java.registerExtension(H,'inc',inc)");
            for (int i = 0; i < 32; i++) {
                reset.eval();
                check(script.eval(), expected);
            }
        }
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
    @Benchmark @OperationsPerInvocation(BATCH) public Object extensionBridge() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionClass() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionAfterChurn() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionInterface() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionComputed() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionString() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionOverloaded() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionMixed() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionArguments() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionObject() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionCrossGlobal() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(BATCH) public Object scriptExtensionCrossGlobalObject() throws Exception { return script.eval(); }
    @Benchmark public Object scriptExtensionInvalidate() throws Exception { return script.eval(); }
    @Benchmark public Object scriptExtensionRegister() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(2) public Object scriptExtensionReplace() throws Exception { return script.eval(); }
    @Benchmark @OperationsPerInvocation(2) public Object scriptExtensionReregister() throws Exception { return script.eval(); }
    @Benchmark public Object scriptExtensionOverloadChange() throws Exception { return script.eval(); }
    @Benchmark public Object scriptExtensionUnregisterMiss() throws Exception { return script.eval(); }

    @Benchmark public int extensionInvalidate() throws Throwable {
        register.invokeExact(Host.class, "inc", NEXT);
        int result = ((Number)script.eval()).intValue();
        boolean removed = (boolean)unregister.invokeExact(Host.class, "inc");
        if (!removed || ((Number)script.eval()).intValue() != 0) throw new AssertionError();
        return result;
    }
}
