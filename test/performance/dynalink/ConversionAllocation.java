package bench;

import com.sun.management.ThreadMXBean;
import java.io.Serializable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.util.function.Supplier;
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

    private static void measure(String name, Class<?> source, Object[] values, boolean custom) throws Throwable {
        DynamicLinkerFactory factory = new DynamicLinkerFactory();
        factory.setClassLoader(null);
        if (custom) factory.setPrioritizedLinker(new DecliningLinker());
        LinkerServices[] services = new LinkerServices[BATCH];
        MethodHandle[] handles = new MethodHandle[BATCH];
        for (int round = -240; round < 21; round++) {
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
        Object[] plugin = new Object[4];
        for (int i = 0; i < plugin.length; i++) {
            plugin[i] = Proxy.newProxyInstance(new ClassLoader(null) {}, new Class<?>[] {Runnable.class},
                    (proxy, method, argv) -> null);
        }
        return plugin;
    }

    public static void main(String[] args) throws Throwable {
        BEAN.setThreadAllocatedMemoryEnabled(true);
        Object[] app = applicationValues();
        Object[] plugin = pluginValues();
        System.out.println("target,custom,round,create_B,first_B,cached_B,batch");
        for (boolean custom : new boolean[] {false, true}) {
            measure("app", Object.class, app, custom);
            measure("plugin", Object.class, plugin, custom);
            measure("appPair", Serializable.class, app, custom);
            measure("pluginPair", Serializable.class, plugin, custom);
        }
    }
}
