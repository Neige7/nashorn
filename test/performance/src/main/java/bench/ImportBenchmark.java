package bench;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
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
public class ImportBenchmark {
    private CompiledScript script;
    private Invocable invocable;
    private ClassLoader previous;
    private URLClassLoader plugin;

    @Setup
    public void prepare(BenchmarkParams params) throws Exception {
        String jar = System.getProperty("import.plugin.jar");
        if (jar != null) {
            previous = Thread.currentThread().getContextClassLoader();
            plugin = new URLClassLoader(new URL[] {new File(jar).toURI().toURL()}, previous);
            Thread.currentThread().setContextClassLoader(plugin);
        }
        ScriptEngine engine = plugin == null ? Engines.create() : Engines.create(plugin);
        if (plugin != null && engine.getClass().getClassLoader() != plugin) {
            throw new IllegalStateException("The host loaded the plugin engine");
        }
        prepare(params.getBenchmark().substring(params.getBenchmark().lastIndexOf('.') + 1), engine);
    }

    void prepare(String name, ScriptEngine engine) throws Exception {
        if (!engine.getFactory().getEngineVersion().equals(System.getProperty("engine.version"))) {
            throw new IllegalStateException("Unexpected engine: " + engine.getFactory().getEngineVersion());
        }
        int count = name.endsWith("64") ? 64 : 1;
        boolean compat = !name.startsWith("importer");
        boolean classes = name.contains("Class");
        List<String> imports = new ArrayList<>();
        if (classes) {
            Arrays.asList(("AbstractCollection AbstractList AbstractMap AbstractQueue AbstractSet ArrayDeque ArrayList Arrays " +
                    "Base64 BitSet Calendar Collections Comparator Date Deque Dictionary DoubleSummaryStatistics EnumMap " +
                    "EnumSet Enumeration EventListener EventObject Formattable Formatter GregorianCalendar HashSet " +
                    "Hashtable IdentityHashMap IntSummaryStatistics Iterator LinkedHashMap LinkedHashSet LinkedList " +
                    "List ListIterator Locale LongSummaryStatistics Map NavigableMap NavigableSet Objects Optional " +
                    "OptionalDouble OptionalInt OptionalLong PrimitiveIterator PriorityQueue Properties Queue Random " +
                    "ResourceBundle Scanner Set SortedMap SortedSet Spliterator Spliterators Stack StringJoiner " +
                    "StringTokenizer Timer TimeZone TreeMap TreeSet").split(" ")).stream()
                    .limit(count - 1).forEach(c -> imports.add("java.util." + c));
        } else {
            // Use the same public packages on every JDK, including pre-module runtimes.
            Arrays.stream(("java.awt java.awt.color java.awt.datatransfer java.awt.dnd java.awt.event java.awt.font " +
                    "java.awt.geom java.awt.im java.awt.im.spi java.awt.image java.awt.image.renderable java.awt.print " +
                    "java.beans java.beans.beancontext java.io java.lang java.lang.annotation java.lang.instrument " +
                    "java.lang.invoke java.lang.management java.lang.ref java.lang.reflect java.math java.net java.nio " +
                    "java.nio.channels java.nio.channels.spi java.nio.charset java.nio.charset.spi java.nio.file " +
                    "java.nio.file.attribute java.nio.file.spi java.rmi java.rmi.dgc java.rmi.registry java.rmi.server " +
                    "java.security java.security.cert java.security.interfaces java.security.spec java.sql java.text " +
                    "java.text.spi java.time java.time.chrono java.time.format java.time.temporal java.time.zone " +
                    "java.util.concurrent java.util.concurrent.atomic java.util.concurrent.locks java.util.function " +
                    "java.util.jar java.util.logging java.util.prefs java.util.regex java.util.spi java.util.stream " +
                    "java.util.zip javax.script javax.sql javax.xml javax.management").split(" "))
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

    @TearDown
    public void closePlugin() throws Exception {
        if (plugin != null) {
            Thread.currentThread().setContextClassLoader(previous);
            plugin.close();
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
