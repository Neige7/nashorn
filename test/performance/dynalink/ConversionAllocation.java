package bench;

import com.sun.management.ThreadMXBean;
import java.io.Serializable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.openjdk.nashorn.internal.dynalink.DynamicLinker;
import org.openjdk.nashorn.internal.dynalink.DynamicLinkerFactory;
import org.openjdk.nashorn.internal.dynalink.linker.GuardedInvocation;
import org.openjdk.nashorn.internal.dynalink.linker.GuardingDynamicLinker;
import org.openjdk.nashorn.internal.dynalink.linker.GuardingTypeConverterFactory;
import org.openjdk.nashorn.internal.dynalink.linker.LinkRequest;
import org.openjdk.nashorn.internal.dynalink.linker.LinkerServices;

/** Separate first lookup from linker construction without charging either for class loading. */
public final class ConversionAllocation {
    private static final int BATCH = 128;
    private static final ThreadMXBean BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final long THREAD = Thread.currentThread().getId();

    // Exercise the path where language converters are present but none handles the requested cast.
    static final class DecliningLinker implements GuardingDynamicLinker, GuardingTypeConverterFactory {
        @Override public GuardedInvocation getGuardedInvocation(LinkRequest request, LinkerServices services) {
            return null;
        }

        @Override public GuardedInvocation convertToType(Class<?> source, Class<?> target,
                Supplier<MethodHandles.Lookup> lookup) {
            return null;
        }
    }

    private static long allocated() {
        return BEAN.getThreadAllocatedBytes(THREAD);
    }

    // Keep each target signature constant across a batch so we can see when
    // the per-linker cache allocates storage for another source.
    private static void mixedSources() throws Throwable {
        DynamicLinkerFactory factory = new DynamicLinkerFactory();
        factory.setClassLoader(null);
        Object value = new ArrayList<Object>() { private static final long serialVersionUID = 1L; };
        Class<?> target = value.getClass();
        Class<?>[] sources = {Object.class, Serializable.class, List.class, Cloneable.class, java.util.RandomAccess.class};
        LinkerServices[] services = new LinkerServices[BATCH];
        MethodHandle[] handles = new MethodHandle[BATCH];
        System.out.println("round,source,first_B,batch");
        for (int round = -240; round < 21; round++) {
            for (int i = 0; i < BATCH; i++) {
                services[i] = factory.createLinker().getLinkerServices();
            }
            for (Class<?> source : sources) {
                long sample = allocated();
                long start = allocated();
                for (int i = 0; i < BATCH; i++) {
                    handles[i] = services[i].getTypeConverter(source, target);
                }
                long cost = allocated() - start - (start - sample);
                for (int i = 0; i < BATCH; i++) {
                    if (handles[i].invoke(value) != value || services[i].getTypeConverter(source, target) != handles[i]) {
                        throw new AssertionError("Incorrect mixed-source conversion");
                    }
                }
                if (round >= 0) {
                    System.out.println(round + "," + source.getName() + "," + cost + "," + BATCH);
                }
            }
        }
    }

    // Retain every factory and linker across the counters to include their full allocation.
    private static void freshFactory() throws Throwable {
        Object[] plugins = pluginValues();
        DynamicLinkerFactory[] factories = new DynamicLinkerFactory[BATCH];
        DynamicLinker[] linkers = new DynamicLinker[BATCH];
        MethodHandle[] handles = new MethodHandle[BATCH];
        System.out.println("round,factory_B,register_B,link_B,first_B,batch");
        for (int round = -240; round < 21; round++) {
            long sample = allocated();
            long start = allocated();
            long overhead = start - sample;
            for (int i = 0; i < BATCH; i++) {
                factories[i] = new DynamicLinkerFactory();
                factories[i].setClassLoader(null);
            }
            long created = allocated();
            for (DynamicLinkerFactory factory : factories) {
                factory.setPrioritizedLinker(new DecliningLinker());
            }
            long registered = allocated();
            for (int i = 0; i < BATCH; i++) {
                linkers[i] = factories[i].createLinker();
            }
            long linked = allocated();
            for (int i = 0; i < BATCH; i++) {
                handles[i] = linkers[i].getLinkerServices().getTypeConverter(Serializable.class, plugins[i & 3].getClass());
            }
            long end = allocated();
            for (int i = 0; i < BATCH; i++) {
                Object value = plugins[i & 3];
                if (handles[i].invoke(value) != value || linkers[i].getLinkerServices()
                        .getTypeConverter(Serializable.class, value.getClass()) != handles[i]) throw new AssertionError();
            }
            if (round >= 0) {
                System.out.println(round + "," + (created - start - overhead) + "," + (registered - created - overhead)
                        + "," + (linked - registered - overhead) + "," + (end - linked - overhead) + "," + BATCH);
            }
        }
    }

    private static void measure(String name, Class<?> source, Object[] values, boolean custom) throws Throwable {
        measure(name, source, values, custom, 240, 21);
    }

    private static void measure(String name, Class<?> source, Object[] values, boolean custom, int warmup, int rounds) throws Throwable {
        DynamicLinkerFactory factory = new DynamicLinkerFactory();
        factory.setClassLoader(null);
        if (custom) factory.setPrioritizedLinker(new DecliningLinker());
        LinkerServices[] services = new LinkerServices[BATCH];
        MethodHandle[] handles = new MethodHandle[BATCH];
        for (int round = -warmup; round < rounds; round++) {
            long sample = allocated();
            long start = allocated();
            long overhead = start - sample;
            for (int i = 0; i < BATCH; i++) {
                services[i] = factory.createLinker().getLinkerServices();
            }
            long created = allocated();
            for (int i = 0; i < BATCH; i++) {
                handles[i] = services[i].getTypeConverter(source, values[i & 3].getClass());
            }
            long first = allocated();
            for (int i = 0; i < BATCH; i++) {
                if (services[i].getTypeConverter(source, values[i & 3].getClass()) != handles[i]) {
                    throw new AssertionError("Uncached converter");
                }
            }
            long cached = allocated();
            for (int i = 0; i < BATCH; i++) {
                Object value = values[i & 3];
                if (handles[i].type().parameterType(0) != source || handles[i].type().returnType() != value.getClass()
                        || handles[i].invoke(value) != value) {
                    throw new AssertionError("Incorrect converter");
                }
            }
            if (round >= 0) {
                System.out.println(name + "," + custom + "," + round + "," + (created - start - overhead) + ","
                        + (first - created - overhead) + "," + (cached - first - overhead) + "," + BATCH);
            }
        }
    }

    static Object[] applicationValues() {
        return new Object[] {new Serializable() {}, new Serializable() {}, new Serializable() {}, new Serializable() {}};
    }

    static Object[] pluginValues() {
        return pluginValues(4);
    }

    private static Object[] pluginValues(int count) {
        Object[] plugin = new Object[count];
        for (int i = 0; i < plugin.length; i++) {
            plugin[i] = Proxy.newProxyInstance(new ClassLoader(null) {}, new Class<?>[] {Runnable.class},
                    (proxy, method, argv) -> null);
        }
        return plugin;
    }

    // Separate the very first use of a plugin class from the first use in another linker.
    private static void freshTargets() throws Throwable {
        DynamicLinkerFactory factory = new DynamicLinkerFactory();
        factory.setClassLoader(null);
        LinkerServices[] services = new LinkerServices[16];
        MethodHandle[] handles = new MethodHandle[services.length];
        System.out.println("round,linker,first_B,cached_B,batch");
        for (int round = -8; round < 21; round++) {
            Object[] values = pluginValues(services.length);
            for (int linker = 1; linker <= 2; linker++) {
                for (int i = 0; i < values.length; i++) {
                    services[i] = factory.createLinker().getLinkerServices();
                }
                long sample = allocated();
                long start = allocated();
                long overhead = start - sample;
                for (int i = 0; i < values.length; i++) {
                    handles[i] = services[i].getTypeConverter(Object.class, values[i].getClass());
                }
                long first = allocated();
                for (int i = 0; i < values.length; i++) {
                    if (services[i].getTypeConverter(Object.class, values[i].getClass()) != handles[i]) {
                        throw new AssertionError("Uncached plugin converter");
                    }
                }
                long end = allocated();
                for (int i = 0; i < values.length; i++) {
                    if (handles[i].invoke(values[i]) != values[i]) throw new AssertionError();
                }
                if (round >= 0) {
                    System.out.println(round + "," + linker + "," + (first - start - overhead) + ","
                            + (end - first - overhead) + "," + values.length);
                }
            }
        }
    }

    public static void main(String[] args) throws Throwable {
        BEAN.setThreadAllocatedMemoryEnabled(true);
        if (args.length == 1 && args[0].equals("targets")) {
            freshTargets();
            return;
        }
        if (args.length == 1 && args[0].equals("mixed")) {
            mixedSources();
            return;
        }
        if (args.length == 1 && args[0].equals("fresh")) {
            freshFactory();
            return;
        }
        Object[] app = applicationValues();
        Object[] plugin = pluginValues();
        System.out.println("target,custom,round,create_B,first_B,cached_B,batch");
        if (args.length == 1 && args[0].equals("warm")) {
            measure("app", Object.class, app, false, 2400, 51);
            measure("plugin", Object.class, plugin, false, 2400, 51);
            return;
        }
        for (boolean custom : new boolean[] {false, true}) {
            measure("app", Object.class, app, custom);
            measure("plugin", Object.class, plugin, custom);
            measure("appPair", Serializable.class, app, custom);
            measure("pluginPair", Serializable.class, plugin, custom);
        }
    }
}
