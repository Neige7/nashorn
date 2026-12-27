package bench;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Proxy;
import java.util.concurrent.TimeUnit;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.DynamicLinkerFactory;
import org.openjdk.jmh.annotations.*;

/** Keep plugin classes alive while measuring conversion separately from class loading. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class PluginCastBenchmark {
    private final Object[] plugins = new Object[4];
    private final DynamicLinkerFactory factory = new DynamicLinkerFactory();
    private DynamicLinker linker;
    private int index;

    @Setup
    public void setup() throws Throwable {
        if (!DynamicLinker.class.getName().equals(System.getProperty("linker.class"))) throw new AssertionError();
        factory.setClassLoader(null);
        linker = factory.createLinker();
        for (int i = 0; i < plugins.length; i++) {
            plugins[i] = Proxy.newProxyInstance(new ClassLoader(null) {}, new Class<?>[] { Runnable.class },
                    (proxy, method, args) -> null);
        }
        for (Object plugin : plugins) {
            if (firstPluginCast().invoke(plugin) != plugin) throw new AssertionError();
        }
        if (cachedPluginCast() != plugins[0]) throw new AssertionError();
        for (Object plugin : plugins) {
            if (rotatePluginCasts() != plugin) throw new AssertionError();
        }
    }

    @Benchmark public MethodHandle firstPluginCast() {
        return factory.createLinker().getLinkerServices().getTypeConverter(Object.class, plugins[index++ & 3].getClass());
    }

    @Benchmark public Object cachedPluginCast() throws Throwable {
        final Object plugin = plugins[0];
        return linker.getLinkerServices().getTypeConverter(Object.class, plugin.getClass()).invoke(plugin);
    }

    @Benchmark public Object rotatePluginCasts() throws Throwable {
        final Object plugin = plugins[index++ & 3];
        return linker.getLinkerServices().getTypeConverter(Object.class, plugin.getClass()).invoke(plugin);
    }
}
