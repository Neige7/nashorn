package bench;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.Invocable;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.BenchmarkParams;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 4, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 400, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class ImportBenchmark {
    private CompiledScript script;
    private Invocable invocable;

    @Setup
    public void prepare(BenchmarkParams params) throws Exception {
        ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
            throw new IllegalStateException("Unexpected engine: " + engine.getFactory().getEngineVersion());
        }
        String name = params.getBenchmark().substring(params.getBenchmark().lastIndexOf('.') + 1);
        int count = name.endsWith("64") ? 64 : 1;
        boolean compat = !name.startsWith("importer");
        boolean classes = name.contains("Class");
        List<String> imports = new ArrayList<>();
        if (classes) {
            List.of(("AbstractCollection AbstractList AbstractMap AbstractQueue AbstractSet ArrayDeque ArrayList Arrays " +
                    "Base64 BitSet Calendar Collections Comparator Date Deque Dictionary DoubleSummaryStatistics EnumMap " +
                    "EnumSet Enumeration EventListener EventObject Formattable Formatter GregorianCalendar HashSet " +
                    "Hashtable IdentityHashMap IntSummaryStatistics Iterator LinkedHashMap LinkedHashSet LinkedList " +
                    "List ListIterator Locale LongSummaryStatistics Map NavigableMap NavigableSet Objects Optional " +
                    "OptionalDouble OptionalInt OptionalLong PrimitiveIterator PriorityQueue Properties Queue Random " +
                    "ResourceBundle Scanner Set SortedMap SortedSet Spliterator Spliterators Stack StringJoiner " +
                    "StringTokenizer Timer TimeZone TreeMap TreeSet").split(" ")).stream()
                    .limit(count - 1).forEach(c -> imports.add("java.util." + c));
        } else {
            ModuleLayer.boot().modules().stream().flatMap(m -> m.getPackages().stream())
                    .filter(p -> p.startsWith("java.") && !p.equals("java.util")).sorted()
                    .limit(count - 1).forEach(imports::add);
        }
        // Put the target at the end of the search order for both APIs.
        imports.add(compat ? imports.size() : 0, classes ? "java.util.HashMap" : "java.util");
        if (imports.size() != count) {
            throw new AssertionError(imports);
        }
        if (compat) {
            engine.eval("load('nashorn:mozilla_compat.js')");
        }
        String init = compat ? (classes ? "importClass" : "importPackage") : "var imports = new JavaImporter";
        engine.eval(init + "(" + String.join(",", imports) + ")");
        String expression = name.contains("Hit") ? "HashMap === java.util.HashMap" :
                name.contains("Context") ? "context === expected" : "typeof optionalValue === 'undefined'";
        String scope = compat ? "" : "with (imports) ";
        if (name.contains("Context")) {
            engine.put("expected", engine.getContext());
        }
        engine.eval("function read() { " + scope + "{ return " + expression + "; } }");
        invocable = (Invocable)engine;
        script = ((Compilable)engine).compile(scope + "{ " + expression + " }");
        if (!Boolean.TRUE.equals(script.eval()) || !Boolean.TRUE.equals(invocable.invokeFunction("read"))) {
            throw new AssertionError(name);
        }
    }

    @Benchmark public Object importerMiss1() throws Exception { return script.eval(); }
    @Benchmark public Object importerMiss64() throws Exception { return script.eval(); }
    @Benchmark public Object importerHit64() throws Exception { return script.eval(); }
    @Benchmark public Object importerCallback64() throws Exception { return invocable.invokeFunction("read"); }
    @Benchmark public Object importerClassMiss64() throws Exception { return script.eval(); }
    @Benchmark public Object importPackageMiss1() throws Exception { return script.eval(); }
    @Benchmark public Object importPackageMiss64() throws Exception { return script.eval(); }
    @Benchmark public Object importPackageHit64() throws Exception { return script.eval(); }
    @Benchmark public Object importPackageContext64() throws Exception { return script.eval(); }
    @Benchmark public Object importPackageCallback64() throws Exception { return invocable.invokeFunction("read"); }
    @Benchmark public Object importClassMiss1() throws Exception { return script.eval(); }
    @Benchmark public Object importClassMiss64() throws Exception { return script.eval(); }
    @Benchmark public Object importClassHit64() throws Exception { return script.eval(); }
}
