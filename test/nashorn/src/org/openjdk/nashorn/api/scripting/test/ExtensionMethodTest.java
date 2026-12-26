/*
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 */

package org.openjdk.nashorn.api.scripting.test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.script.Bindings;
import javax.script.CompiledScript;
import javax.script.ScriptException;
import org.openjdk.nashorn.api.scripting.AbstractJSObject;
import org.openjdk.nashorn.api.scripting.NashornScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.api.scripting.ScriptObjectMirror;
import org.testng.annotations.Test;

@SuppressWarnings("javadoc")
public class ExtensionMethodTest {
    public interface Parent {}
    public interface Child extends Parent {}
    public interface Other {}
    public static class Base {}
    public static class Host extends Base implements Child, Other {
        public String field = "value";
        public String existing() {
            return "existing";
        }
    }

    private static NashornScriptEngine engine() {
        return (NashornScriptEngine)new NashornScriptEngineFactory().getScriptEngine();
    }

    @Test
    public void extensionLifecycle() throws ScriptException {
        final NashornScriptEngine e = engine();
        final CompiledScript script = e.compile("'1'.boom()");
        final CompiledScript probe = e.compile("typeof '1'.boom");
        assertEquals(probe.eval(), "undefined");
        missing(script);
        e.registerExtension(String.class, "boom", (s, args) -> String.join("", Collections.nCopies(10, s)));
        assertEquals(probe.eval(), "function");
        assertEquals(script.eval(), "1111111111");
        e.eval("var savedBoom = '1'.boom");
        e.registerExtension(String.class, "boom", (s, args) -> s + "!");
        assertEquals(script.eval(), "1!");
        assertTrue(e.unregisterExtension(String.class, "boom"));
        assertFalse(e.unregisterExtension(String.class, "boom"));
        assertEquals(probe.eval(), "undefined");
        missing(script);
        e.registerExtension(String.class, "boom", (s, args) -> "new");
        assertEquals(script.eval(), "new");
        missing(e.compile("Function.prototype.call.call(savedBoom, '1')"));
    }

    private static void missing(final CompiledScript script) {
        try {
            script.eval();
            fail("Expected a missing or revoked method");
        } catch (final ScriptException expected) {
            assertTrue(expected.getMessage().contains("TypeError"), expected.getMessage());
        }
    }

    @Test
    public void extensionIsolation() throws ScriptException {
        final NashornScriptEngine first = engine();
        final NashornScriptEngine second = engine();
        final Bindings other = first.createBindings();
        final CompiledScript script = first.compile("'v'.mark()");
        first.registerExtension(String.class, "mark", (s, args) -> s + "1");
        second.registerExtension(String.class, "mark", (s, args) -> s + "2");
        assertEquals(script.eval(), "v1");
        assertEquals(script.eval(other), "v1");
        assertEquals(second.eval("'v'.mark()"), "v2");
        second.put("foreign", first.eval("'v'.mark"));
        missing(second.compile("Function.prototype.call.call(foreign, 'v')"));
        first.eval("String.prototype.mark = function() {return 'local'}", other);
        for (int i = 0; i < 100; i++) {
            assertEquals(script.eval(other), "local");
            assertEquals(script.eval(), "v1");
        }
        first.eval("delete String.prototype.mark", other);
        assertEquals(script.eval(other), "v1");
        first.unregisterExtension(String.class, "mark");
        missing(script);
        assertEquals(second.eval("'v'.mark()"), "v2");
    }

    @Test
    public void extensionDispatch() throws ScriptException {
        final NashornScriptEngine e = engine();
        final CompiledScript script = e.compile("list.kind()");
        e.put("list", new ArrayList<String>());
        e.registerExtension(Object.class, "kind", (o, args) -> "object");
        assertEquals(script.eval(), "object");
        e.registerExtension(List.class, "kind", (o, args) -> "list");
        e.registerExtension(Collection.class, "kind", (o, args) -> "collection");
        assertEquals(script.eval(), "list");
        e.registerExtension(ArrayList.class, "kind", (o, args) -> "arrayList");
        assertEquals(script.eval(), "arrayList");
        e.unregisterExtension(ArrayList.class, "kind");
        assertEquals(script.eval(), "list");
        e.unregisterExtension(List.class, "kind");
        assertEquals(script.eval(), "collection");
        e.unregisterExtension(Collection.class, "kind");
        assertEquals(script.eval(), "object");
        e.registerExtension(List.class, "size", (list, args) -> 999);
        assertEquals(e.eval("list.size()"), 0);
        e.registerExtension(String.class, "toUpperCase", (s, args) -> "bad");
        assertEquals(e.eval("'hi'.toUpperCase()"), "HI");
        e.registerExtension(int[].class, "first", (a, args) -> a[0]);
        e.put("a", new int[] {7});
        assertEquals(e.eval("a.first()"), 7);
        e.registerExtension(Number.class, "plus", (n, args) -> n.intValue() + ((Number)args[0]).intValue());
        assertEquals(e.eval("(3).plus(4)"), 7);
        e.registerExtension(CharSequence.class, "text", (s, args) -> s.toString());
        assertEquals(e.eval("var x = 'y'; ('x' + x).text()"), "xy");
        assertEquals(e.eval("new java.lang.StringBuilder('host').text()"), "host");
    }

    @Test
    public void extensionKeys() throws ScriptException {
        final NashornScriptEngine e = engine();
        final Map<String, Object> map = new HashMap<>();
        e.put("m", map);
        final CompiledScript script = e.compile("m.custom()");
        missing(script);
        e.registerExtension(Map.class, "custom", (m, args) -> "extension");
        assertEquals(script.eval(), "extension");
        map.put("custom", e.eval("(function(){return 'key'})"));
        assertEquals(script.eval(), "key");
        map.remove("custom");
        assertEquals(script.eval(), "extension");
        e.unregisterExtension(Map.class, "custom");
        missing(script);
    }

    @Test
    public void extensionArguments() throws ScriptException {
        final NashornScriptEngine e = engine();
        final StringBuilder builder = new StringBuilder();
        e.put("b", builder);
        e.registerExtension(StringBuilder.class, "test", (b, args) -> {
            assertSame(b, builder);
            assertEquals(args.length, 3);
            assertTrue(args[0] instanceof ScriptObjectMirror);
            assertEquals(args[1], "xx");
            assertEquals(args[2], null);
            return args[0];
        });
        assertEquals(e.eval("var x='x', obj={}; b.test(obj, x+x, null) === obj"), true);
        e.registerExtension(StringBuilder.class, "test", (b, args) -> { throw new IllegalStateException("broken"); });
        assertEquals(e.eval("try {b.test()} catch(err) {err.message}"), "broken");
        e.registerExtension(StringBuilder.class, "test", (b, args) -> b);
        assertSame(e.eval("b.test()"), builder);
    }

    @Test
    public void extensionHierarchy() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.put("host", new Host());
        final CompiledScript call = e.compile("host.describe()");
        e.registerExtension(Child.class, "describe", (self, args) -> "child");
        e.registerExtension(Other.class, "describe", (self, args) -> "other");
        e.registerExtension(Parent.class, "describe", (self, args) -> "parent");
        assertEquals(call.eval(), "other");
        e.unregisterExtension(Other.class, "describe");
        assertEquals(call.eval(), "child");
        e.registerExtension(Base.class, "describe", (self, args) -> "base");
        assertEquals(call.eval(), "base");
        e.registerExtension(Base.class, "field", (self, args) -> "bad");
        e.registerExtension(Base.class, "existing", (self, args) -> "bad");
        assertEquals(e.eval("host.field + host.existing()"), "valueexisting");
        e.put("custom", new AbstractJSObject() {});
        e.registerExtension(AbstractJSObject.class, "describe", (self, args) -> "custom");
        assertEquals(e.eval("custom.describe()"), "custom");
        assertEquals(e.eval("typeof ({}).describe"), "undefined");
    }

    @Test
    public void extensionWorker() throws Exception {
        final NashornScriptEngine e = engine();
        final Bindings bindings = e.createBindings();
        final CompiledScript call = e.compile("typeof 'x'.label === 'function' ? 'x'.label() : 'missing'");
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            for (int i = 0; i < 20; i++) {
                final String value = "label" + i;
                e.registerExtension(String.class, "label", (self, args) -> value);
                final Future<Object> result = worker.submit(() -> call.eval(bindings));
                assertEquals(result.get(5, TimeUnit.SECONDS), value);
                e.unregisterExtension(String.class, "label");
                assertEquals(worker.submit(() -> call.eval(bindings)).get(5, TimeUnit.SECONDS), "missing");
            }
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    public void extensionComputedName() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.put("name", "boom");
        final CompiledScript script = e.compile("value[name]()");
        for (final Object value : new Object[] {"1", new StringBuilder("2"), new ArrayList<>()}) {
            e.put("value", value);
            missing(script);
            e.registerExtension(Object.class, "boom", (o, args) -> o.toString());
            assertEquals(script.eval(), value.toString());
            e.put("name", "missing");
            missing(script);
            e.put("name", "toString");
            assertEquals(script.eval(), value.toString());
            e.put("name", "boom");
            assertEquals(script.eval(), value.toString());
            e.unregisterExtension(Object.class, "boom");
            missing(script);
        }
        e.registerExtension(String.class, "boom", (s, args) -> s);
        assertEquals(e.eval("var i='1'; 'xyz'[i]"), "y");
        assertEquals(e.eval("var k='bo'; 'x'[k+'om']()"), "x");
    }
}
