package org.openjdk.nashorn.api.scripting.test;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Proxy;

/**
 * Optional host-side workaround for JDK Dynalink on HotSpot 21 and later.
 * Load this class in the long-lived application, never in a plugin.
 */
public final class NashornPluginHost {
    // Built-in types only replace the strong cache entry. Use one marker
    // defined by an empty host-owned loader for the separate soft cache.
    private static final MethodType HOST_TYPE = MethodType.methodType(Object.class,
            Proxy.newProxyInstance(new ClassLoader(null) {}, new Class<?>[] { Runnable.class },
                    (proxy, method, args) -> null).getClass());

    private NashornPluginHost() {}

    /** Call in the host after stopping the plugin and dropping its references. */
    public static void afterPluginUnload() {
        MethodHandles.identity(Object.class).asType(HOST_TYPE);
    }
}
