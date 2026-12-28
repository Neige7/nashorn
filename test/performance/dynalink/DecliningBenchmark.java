package bench;

import java.io.Serializable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.TimeUnit;
import org.openjdk.nashorn.internal.dynalink.CallSiteDescriptor;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.DynamicLinkerFactory;
import org.openjdk.nashorn.internal.dynalink.StandardNamespace;
import org.openjdk.nashorn.internal.dynalink.StandardOperation;
import org.openjdk.nashorn.internal.dynalink.support.SimpleRelinkableCallSite;
import org.openjdk.jmh.annotations.*;

/** A language converter declines, leaving the linker to adapt an identity handle. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class DecliningBenchmark {
    private final DynamicLinkerFactory factory = new DynamicLinkerFactory();
    private final Object[] app = ConversionAllocation.applicationValues();
    private final Object[] plugins = ConversionAllocation.pluginValues();
    private final Object bean = new LinkBenchmark.First();
    private final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.lookup(),
            StandardOperation.GET.withNamespace(StandardNamespace.PROPERTY).named("value"),
            MethodType.methodType(Object.class, Object.class));
    private DynamicLinker linker;
    private int index;

    @Setup
    public void setup() throws Throwable {
        if (!DynamicLinker.class.getName().equals(System.getProperty("linker.class"))) throw new AssertionError();
        factory.setClassLoader(null);
        factory.setPrioritizedLinker(new ConversionAllocation.DecliningLinker());
        linker = createWithFactory();
        if (createWithFreshFactory() == linker || createWithFactoryAndRead() != bean
                || createAndCanConvert() || cachedCanConvert()) throw new AssertionError();
        if (createWithFreshFactoryAndRead() != bean) throw new AssertionError();
        for (Object value : plugins) {
            if (freshSerializablePluginCast().invoke(value) != value) throw new AssertionError();
        }
        for (Object value : app) {
            if (firstSerializableCast().invoke(value) != value) throw new AssertionError();
        }
        for (Object value : plugins) {
            if (firstSerializablePluginCast().invoke(value) != value) throw new AssertionError();
        }
        for (Object value : plugins) {
            if (cachedSerializablePluginCast() != value) throw new AssertionError();
        }
    }

    @Benchmark public DynamicLinker createWithFactory() {
        return factory.createLinker();
    }

    @Benchmark public DynamicLinker createWithFreshFactory() {
        DynamicLinkerFactory fresh = new DynamicLinkerFactory();
        fresh.setClassLoader(null);
        fresh.setPrioritizedLinker(new ConversionAllocation.DecliningLinker());
        return fresh.createLinker();
    }

    @Benchmark public Object createWithFactoryAndRead() throws Throwable {
        return createWithFactory().link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker().invokeExact(bean);
    }

    @Benchmark public Object createWithFreshFactoryAndRead() throws Throwable {
        return createWithFreshFactory().link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker().invokeExact(bean);
    }

    @Benchmark public MethodHandle freshSerializablePluginCast() {
        return createWithFreshFactory().getLinkerServices().getTypeConverter(Serializable.class, plugins[index++ & 3].getClass());
    }

    @Benchmark public boolean createAndCanConvert() {
        return createWithFactory().getLinkerServices().canConvert(Serializable.class, app[0].getClass());
    }

    @Benchmark public boolean cachedCanConvert() {
        return linker.getLinkerServices().canConvert(Serializable.class, app[0].getClass());
    }

    @Benchmark public MethodHandle firstSerializableCast() {
        return createWithFactory().getLinkerServices().getTypeConverter(Serializable.class, app[index++ & 3].getClass());
    }

    @Benchmark public MethodHandle firstSerializablePluginCast() {
        return createWithFactory().getLinkerServices().getTypeConverter(Serializable.class, plugins[index++ & 3].getClass());
    }

    @Benchmark public Object cachedSerializablePluginCast() throws Throwable {
        Object plugin = plugins[index++ & 3];
        return linker.getLinkerServices().getTypeConverter(Serializable.class, plugin.getClass()).invoke(plugin);
    }
}
