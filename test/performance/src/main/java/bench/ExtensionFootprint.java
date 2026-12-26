package bench;

import java.lang.management.ManagementFactory;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;

/** Heap retained before and after first use of distinct JS extension callbacks. */
public final class ExtensionFootprint {
    private static long sample() throws InterruptedException {
        for (int i = 0; i < 2; i++) {
            System.gc();
            Thread.sleep(100);
        }
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    public static void main(String[] args) throws Exception {
        final int count = 1024;
        ScriptEngine engine = Engines.create();
        engine.put("count", count);
        engine.eval("var S = Java.type('java.lang.String');" +
                "function make(n){return function(x){'use strict';return this.length + n + x}}");
        Compilable compiler = (Compilable)engine;
        CompiledScript register = compiler.compile("for(var i=0;i<count;i++) Java.registerExtension(S,'inc'+i,make(i))");
        CompiledScript invoke = compiler.compile("var sum=0;for(var i=0;i<count;i++) sum+='x'['inc'+i](i);sum");
        CompiledScript remove = compiler.compile("for(var i=0;i<count;i++)" +
                " if(!Java.unregisterExtension(S,'inc'+i)) throw Error(i)");
        for (int run = 0; run < 2; run++) {
            long before = sample();
            register.eval();
            long registered = sample();
            if (((Number)invoke.eval()).intValue() != count * count) {
                throw new AssertionError("Unexpected extension result");
            }
            long called = sample();
            remove.eval();
            long released = sample();
            if (run == 1) {
                System.out.printf("%s,%d,%d,%d,%d%n", engine.getFactory().getEngineVersion(), count,
                        registered - before, called - before, released - before);
            }
        }
    }
}
