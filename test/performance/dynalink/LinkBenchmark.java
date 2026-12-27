package bench;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.TimeUnit;
import org.openjdk.nashorn.internal.dynalink.CallSiteDescriptor;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.DynamicLinkerFactory;
import org.openjdk.nashorn.internal.dynalink.StandardNamespace;
import org.openjdk.nashorn.internal.dynalink.StandardOperation;
import org.openjdk.nashorn.internal.dynalink.support.ChainedCallSite;
import org.openjdk.nashorn.internal.dynalink.support.SimpleRelinkableCallSite;
import org.openjdk.jmh.annotations.*;

/** Run the same JavaBeans operations with the platform or the backported linker. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Fork(value = 1, jvmArgsAppend = {"-Xms512m", "-Xmx512m", "-XX:+UseG1GC"})
public class LinkBenchmark {
    public static class First {
        public Object getValue() { return this; }
    }
    public static class Second {
        public Object getValue() { return this; }
    }
    public static class Third {
        public Object getValue() { return this; }
    }
    public static class Fourth {
        public Object getValue() { return this; }
    }

    private final Object[] beans = {new First(), new Second(), new Third(), new Fourth()};
    private final CallSiteDescriptor descriptor = new CallSiteDescriptor(MethodHandles.lookup(),
            StandardOperation.GET.withNamespace(StandardNamespace.PROPERTY).named("value"),
            MethodType.methodType(Object.class, Object.class));
    private DynamicLinkerFactory factory;
    private DynamicLinker linker;
    private MethodHandle simple;
    private MethodHandle chained;
    private MethodHandle cast;
    private int index;

    @Setup
    public void setup() throws Throwable {
        factory = new DynamicLinkerFactory();
        // Only the built-in JavaBeans linker participates, with no scripting engine exporters.
        factory.setClassLoader(null);
        linker = factory.createLinker();
        simple = linker.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker();
        chained = linker.link(new ChainedCallSite(descriptor)).dynamicInvoker();
        for (Object bean : beans) {
            if (simple.invokeExact(bean) != bean || chained.invokeExact(bean) != bean) throw new AssertionError();
        }
        if (readOne() != beans[0] || firstRead() != beans[0]) throw new AssertionError();
        if (createAndRead() != beans[0]) throw new AssertionError();
        if (cachedCast() != beans[0] || (First)firstCast().invokeExact(beans[0]) != beans[0]) throw new AssertionError();
        cast = lookupCast();
        if (invokeCast() != beans[0] || cachedUpcast() != beans[0]) throw new AssertionError();
        index = 0;
        if (!DynamicLinker.class.getName().equals(System.getProperty("linker.class"))) throw new AssertionError();
    }

    @Benchmark public Object readOne() throws Throwable {
        return simple.invokeExact(beans[0]);
    }

    @Benchmark public Object readFour() throws Throwable {
        return chained.invokeExact(beans[index++ & 3]);
    }

    @Benchmark public Object relink() throws Throwable {
        return simple.invokeExact(beans[index++ & 1]);
    }

    @Benchmark public DynamicLinker createLinker() {
        return factory.createLinker();
    }

    @Benchmark public Object createAndRead() throws Throwable {
        return factory.createLinker().link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker().invokeExact(beans[0]);
    }

    @Benchmark public MethodHandle linkOnly() {
        return linker.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker();
    }

    @Benchmark public Object firstRead() throws Throwable {
        return linker.link(new SimpleRelinkableCallSite(descriptor)).dynamicInvoker().invokeExact(beans[0]);
    }

    @Benchmark public MethodHandle firstCast() {
        // Rotate signatures so the VM-wide identity handle cannot reuse its last adaptation.
        return factory.createLinker().getLinkerServices().getTypeConverter(Object.class, beans[index++ & 3].getClass());
    }

    @Benchmark public First cachedCast() throws Throwable {
        return (First)linker.getLinkerServices().getTypeConverter(Object.class, First.class).invokeExact(beans[0]);
    }

    @Benchmark public MethodHandle lookupCast() {
        return linker.getLinkerServices().getTypeConverter(Object.class, First.class);
    }

    @Benchmark public First invokeCast() throws Throwable {
        return (First)cast.invokeExact(beans[0]);
    }

    @Benchmark public Object cachedUpcast() throws Throwable {
        return linker.getLinkerServices().getTypeConverter(First.class, Object.class).invokeExact((First)beans[0]);
    }
}
