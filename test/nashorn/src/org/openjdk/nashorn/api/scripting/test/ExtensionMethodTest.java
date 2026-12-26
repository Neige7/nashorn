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
import java.io.IOException;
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
import org.openjdk.nashorn.api.scripting.JSObject;
import org.openjdk.nashorn.api.scripting.NashornException;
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
        public void failChecked() throws IOException {
            throw new IOException("checked");
        }
    }

    private static NashornScriptEngine engine() {
        return (NashornScriptEngine)new NashornScriptEngineFactory().getScriptEngine();
    }

    @Test
    public void scriptExtensionArity() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.eval("var S = Java.type('java.lang.String'), key = 'boom'");
        final CompiledScript empty = e.compile("'1'.boom()");
        final CompiledScript one = e.compile("'1'[key](3)");
        final CompiledScript two = e.compile("'1'.boom('a', 'b')");
        final CompiledScript probe = e.compile("typeof '1'[key]");
        assertEquals(probe.eval(), "undefined");
        missing(empty);
        missing(one);
        e.eval("Java.registerExtension(S, key, function(n) { return new Array(n + 1).join(this); })");
        assertEquals(one.eval(), "111");
        missing(empty);
        missing(two);
        e.eval("var saved = '1'.boom;" +
                "Java.registerExtension(S, key, function() { return new Array(11).join(this); });" +
                "Java.registerExtension(S.class, key, function(a, b) { return a + this + b; })");
        assertEquals(empty.eval(), "1111111111");
        assertEquals(two.eval(), "a1b");
        assertEquals(e.eval("Function.prototype.call.call(saved, 'x', 'a', 'b')"), "axb");
        e.eval("Java.registerExtension(S, key, function(a) { 'use strict'; return this === '1' ? String(a) : 'bad'; })");
        assertEquals(one.eval(), "3");
        assertEquals(e.eval("'1'.boom(undefined)"), "undefined");
        assertEquals(e.eval("'1'.boom(null)"), "null");
        assertEquals(e.eval("Java.unregisterExtension(S, key, 1)"), true);
        assertEquals(e.eval("Java.unregisterExtension(S, key, 1)"), false);
        missing(one);
        missing(e.compile("Function.prototype.call.call(saved, '1', 3)"));
        assertEquals(empty.eval(), "1111111111");
        assertEquals(two.eval(), "a1b");
        assertEquals(e.eval("Java.unregisterExtension(S, key, 0)"), true);
        assertEquals(e.eval("Java.unregisterExtension(S, key, 2)"), true);
        assertEquals(probe.eval(), "undefined");
        missing(two);
        e.eval("Java.registerExtension(S, key, function(){return 'new'})");
        assertEquals(empty.eval(), "new");
        missing(e.compile("Function.prototype.call.call(saved, '1')"));
        assertEquals(e.eval("Java.unregisterExtension(S, key)"), true);
        assertEquals(e.eval("Java.unregisterExtension(S, key)"), false);
        missing(empty);
    }

    @Test
    public void scriptExtensionArguments() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.eval("var L = Java.type('java.util.List'), list = new java.util.LinkedList();" +
                "Java.registerExtension(L, 'pick', function(a, b, c) {" +
                "  if (this !== list || arguments.length !== 3 || arguments[2] !== c) throw Error('arguments');" +
                "  this.add(a); return b(c);" +
                "});");
        assertEquals(e.eval("var obj = {}, key = 'pick'; list[key]('first', function(x){return x}, obj) === obj"), true);
        assertEquals(e.eval("list.get(0)"), "first");
        missing(e.compile("list.pick([1,2,3])"));
        e.eval("Java.registerExtension(L, 'pick', function(x){return x});" +
                "Java.registerExtension(L, 'size', function(){return 42})");
        assertEquals(e.eval("var arr = [1,2,3]; list.pick(arr) === arr"), true);
        assertEquals(e.eval("list.size()"), 1);
        assertEquals(e.eval("new java.util.ArrayList().pick('other')"), "other");
        assertEquals(e.eval("Java.unregisterExtension(L,'pick')"), true);
        assertEquals(e.eval("typeof list.pick"), "undefined");
        e.eval("Java.registerExtension(Java.type('int[]'), 'sum', function(x,y,z,u,v,w,q,r) {" +
                "  return this[0]+x+y+z+u+v+w+q+r; })");
        assertEquals(e.eval("Java.to([1], 'int[]').sum(1,1,1,1,1,1,1,1) === 9"), true);
    }

    @Test
    public void scriptExtensionArgumentOwnership() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.eval("var S = Java.type('java.lang.String'), obj = {}, array = [obj], fn = function(x){return x};" +
                "Java.registerExtension(S, 'keep', function(a,b,c) {" +
                "  if (a !== obj || b !== array || c !== fn || arguments.length !== 3) throw Error('identity');" +
                "  arguments[0] = 42; return c(b[0]);" +
                "}); var saved = 'x'.keep");
        assertEquals(e.eval("'x'.keep(obj,array,fn) === obj"), true);
        assertEquals(e.eval("var a = [obj,array,fn]; Function.prototype.apply.call(saved,'x',a) === obj && a[0] === obj"), true);

        final JSObject saved = (JSObject)e.get("saved");
        final Object[] arguments = {e.get("obj"), e.get("array"), e.get("fn")};
        final Object[] original = arguments.clone();
        e.registerExtension(String.class, "fromHost", (s, args) -> saved.call(s, arguments));
        assertEquals(e.eval("'x'.fromHost() === obj"), true);
        for (int i = 0; i < arguments.length; i++) {
            assertSame(arguments[i], original[i]);
        }
        e.eval("Java.registerExtension(S, 'capture', function(n) { return arguments; })");
        assertEquals(e.eval("var first = 'x'.capture(1); 'x'.capture(2); first[0] === 1"), true);
    }

    @Test
    public void scriptExtensionCallSemantics() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.put("host", new Host());
        e.eval("var S = Java.type('java.lang.String'), s = 'v';" +
                "Java.registerExtension(S, 'box', function(){return typeof this + '/' + this.valueOf()});" +
                "Java.registerExtension(S, 'bound', (function(x,y){return this.prefix + x + y}).bind({prefix:'!'},1));" +
                "Java.registerExtension(S, 'at', String.prototype.charAt);" +
                "Java.registerExtension(S, 'check', function(){host.failChecked()})");
        assertEquals(e.eval("(s+s).box() + 'v'.bound(2) + 'abc'.at(1)"), "object/vv!12b");
        assertEquals(e.eval("try {'x'.check()} catch(ex) {ex instanceof java.lang.RuntimeException && " +
                "ex.cause instanceof java.io.IOException && ex.cause.message === 'checked'}"), true);
        assertEquals(e.eval("Java.registerExtension(S,'check',function(){return 'ok'}); 'x'.check()"), "ok");

        final NashornException custom = new NashornException("custom", null) {
            private static final long serialVersionUID = 1L;
            @Override protected Object getThrown() { return "payload"; }
        };
        e.registerExtension(String.class, "raise", (s, args) -> { throw custom; });
        e.eval("Java.registerExtension(S,'check',function(){'x'.raise()}); try {'x'.check()} catch(ex) {}");
        assertEquals(custom.getEcmaError(), "payload");

        e.eval("function concat(x) { throw x+x } Java.registerExtension(S,'check',concat)");
        final Object original = thrownValue(e, "concat('abc')");
        final Object actual = thrownValue(e, "'x'.check('abc')");
        assertSame(actual.getClass(), original.getClass());
        assertEquals(actual.toString(), "abcabc");
    }

    private static Object thrownValue(final NashornScriptEngine e, final String source) {
        try {
            e.eval(source);
            throw new AssertionError("Expected exception from " + source);
        } catch (final ScriptException ex) {
            return ((NashornException)ex.getCause()).getEcmaError();
        }
    }

    @Test
    public void scriptExtensionGlobalSwitch() throws ScriptException {
        final NashornScriptEngine e = engine();
        final Bindings other = e.createBindings();
        final CompiledScript call = e.compile("var obj = {value:7}; var k = 'pass';" +
                "var result = 'x'[k](obj); result === obj && obj.from + '/' + marker");
        e.eval("var marker = 'first'");
        e.eval("var marker = 'second'", other);
        final CompiledScript register = e.compile("Java.registerExtension(Java.type('java.lang.String'), 'pass'," +
                "function(x) { if (!x) throw Error(marker); x.from = marker; return x; })");
        register.eval();
        assertEquals(call.eval(), "first/first");
        assertEquals(call.eval(other), "first/second");
        register.eval(other);
        assertEquals(call.eval(), "second/first");
        assertEquals(call.eval(other), "second/second");
        assertEquals(e.eval("try { 'x'.pass(null) } catch (e) { e.message + '/' + marker }"), "second/first");
        assertEquals(call.eval(), "second/first");
        register.eval();
        assertEquals(call.eval(), "first/first");
    }

    @Test
    public void scriptExtensionRelink() throws ScriptException {
        final NashornScriptEngine e = engine();
        final CompiledScript call = e.compile("host.transform(obj) === obj");
        e.put("host", new Host());
        e.eval("var H = Java.type('" + Host.class.getName() + "'), obj = {};" +
                "Java.registerExtension(H,'transform',function(x) {return x});" +
                "Java.registerExtension(H,'transform',function(){return 0})");
        assertEquals(call.eval(), true);
        e.eval("var held = host.transform; Java.unregisterExtension(H,'transform',1)");
        missing(call);
        e.eval("Java.registerExtension(H,'transform',function(x) {return null})");
        assertEquals(call.eval(), false);
        e.registerExtension(Host.class, "transform", (h, args) -> {
            assertTrue(args[0] instanceof ScriptObjectMirror);
            return args[0];
        });
        assertEquals(call.eval(), true);
        e.eval("Java.registerExtension(H,'transform',function(x){throw x})");
        assertEquals(e.eval("try { host.transform(obj) } catch (e) { e === obj }"), true);
        assertTrue(e.unregisterExtension(Host.class, "transform"));
        missing(call);
        e.eval("Java.registerExtension(H,'transform',function(x){return x})");
        assertEquals(call.eval(), true);
        missing(e.compile("Function.prototype.call.call(held,host,obj)"));
        final NashornScriptEngine foreign = engine();
        foreign.put("host", e.get("host"));
        foreign.put("other", e.eval("host.transform"));
        missing(foreign.compile("Function.prototype.call.call(other,host,{})"));
    }

    @Test
    public void scriptExtensionChurn() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.put("host", new Host());
        e.eval("var H=host.getClass(), key='flip', a=function(){return 'a'}, b=function(){return 'b'}");
        final CompiledScript call = e.compile("host.flip() + host[key]()");
        final CompiledScript probe = e.compile("typeof host.flip + '/' + typeof host[key]");
        final CompiledScript register = e.compile("Java.registerExtension(H,key,a); var saved=host.flip");
        final CompiledScript replace = e.compile("Java.registerExtension(H,key,b); Java.registerExtension(H,key,b);" +
                "host.flip === saved && Function.prototype.call.call(saved,host)");
        final CompiledScript remove = e.compile("Java.unregisterExtension(H,key,0)");
        for (int i = 0; i < 40; i++) {
            assertEquals(probe.eval(), "undefined/undefined");
            register.eval();
            assertEquals(call.eval(), "aa");
            assertEquals(probe.eval(), "function/function");
            assertEquals(replace.eval(), "b");
            assertEquals(call.eval(), "bb");
            assertEquals(remove.eval(), true);
        }
        assertEquals(probe.eval(), "undefined/undefined");
        e.registerExtension(Host.class, "flip", (h, args) -> "java");
        assertEquals(call.eval(), "javajava");
        missing(e.compile("Function.prototype.call.call(saved,host)"));
        register.eval();
        assertEquals(call.eval(), "aa");
        assertTrue(e.unregisterExtension(Host.class, "flip"));
        missing(call);
    }

    @Test
    public void scriptExtensionReceiverOrder() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.put("host", new Host());
        e.eval("var C=Java.type('" + Child.class.getName() + "'), O=Java.type('" + Other.class.getName() + "');" +
                "var child=function(){return 'child'}, other=function(){return 'other'}");
        final CompiledScript call = e.compile("host.label()");
        e.eval("Java.registerExtension(C,'label',child); Java.registerExtension(O,'label',other)");
        assertEquals(call.eval(), "other");
        // Registering even the same function again changes precedence between unrelated interfaces.
        e.eval("Java.registerExtension(C,'label',child)");
        assertEquals(call.eval(), "child");
        e.registerExtension(Other.class, "label", (o, args) -> "java");
        assertEquals(call.eval(), "java");
        assertTrue(e.unregisterExtension(Other.class, "label"));
        assertEquals(call.eval(), "child");
        e.eval("Java.registerExtension(O,'label',other)");
        assertEquals(call.eval(), "other");
    }

    @Test
    public void scriptExtensionSparseArity() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.eval("var S=Java.type('java.lang.String'), args=[]; for(var i=0;i<125;i++) args.push('v'+i);" +
                "Java.registerExtension(S,'pick',function(){return 0});" +
                "Java.registerExtension(S,'pick',Function(args.join(','),'return v124'))");
        final CompiledScript call = e.compile("'x'.pick(" + String.join(",", Collections.nCopies(125, "42")) + ")");
        assertEquals(((Number)call.eval()).intValue(), 42);
        assertEquals(e.eval("Java.unregisterExtension(S,'pick',2147483647)"), false);
        assertEquals(e.eval("Java.unregisterExtension(S,'pick',124)"), false);
        assertEquals(e.eval("Java.unregisterExtension(S,'pick',125)"), true);
        missing(call);
        assertEquals(e.eval("'x'.pick()"), 0);
        assertEquals(e.eval("Java.unregisterExtension(S,'pick',0) && typeof 'x'.pick"), "undefined");
    }

    @Test
    public void scriptExtensionReceiverBoxing() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.eval("var box=function(){return typeof this + '/' + this.valueOf()};" +
                "Java.registerExtension(Java.type('java.io.Serializable'),'box',box)");
        assertEquals(e.eval("'s'.box() + (7).box() + true.box()"), "object/sobject/7object/true");
        e.eval("Java.registerExtension(Java.type('java.lang.Number'),'box',box);" +
                "Java.registerExtension(Java.type('java.lang.Boolean'),'box',box)");
        assertEquals(e.eval("(1.5).box() + false.box()"), "object/1.5object/false");
    }

    @Test
    public void scriptExtensionIsolation() throws ScriptException {
        final NashornScriptEngine e = engine();
        final NashornScriptEngine other = engine();
        final Bindings home = e.createBindings();
        final CompiledScript call = e.compile("'x'.label(1) + '/' + marker");
        e.eval("var marker = 'caller'");
        e.eval("var marker = 'home'; Java.registerExtension(Java.type('java.lang.String'), 'label'," +
                "function(n){ if (n < 0) throw Error(marker); return marker + this + n })", home);
        assertEquals(call.eval(), "homex1/caller");
        assertEquals(call.eval(home), "homex1/home");
        assertEquals(e.eval("try { 'x'.label(-1) } catch (ex) { ex.message + '/' + marker }"), "home/caller");
        assertEquals(e.eval("var x = {}; Java.registerExtension(Java.type('java.lang.String'), 'pass'," +
                "function(a){ return a }); 'x'.pass(x) === x"), true);
        assertEquals(other.eval("typeof 'x'.label"), "undefined");
        other.put("foreign", e.eval("'x'.label"));
        missing(other.compile("Function.prototype.call.call(foreign, 'x', 1)"));
        other.eval("Java.registerExtension(Java.type('java.lang.String'), 'label', function(n){return 'other'})");
        e.eval("Java.unregisterExtension(Java.type('java.lang.String'), 'label')");
        missing(call);
        assertEquals(other.eval("'x'.label(1)"), "other");
    }

    @Test
    public void scriptExtensionValidation() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.eval("var S = Java.type('java.lang.String'), f = function(a,b){return a+b};" +
                "Java.registerExtension(S, 'sample', f)");
        for (final String args : new String[] {"'java.lang.String','sample',f", "null,'sample',f",
                "Java.type('int'),'sample',f", "S,'',f", "S,1,f", "S,'sample',{}", "S,'sample'"}) {
            missing(e.compile("Java.registerExtension(" + args + ")"));
        }
        for (final String arity : new String[] {"-1", "1.5", "'2'", "NaN", "Infinity", "null", "undefined", "2,3"}) {
            missing(e.compile("Java.unregisterExtension(S, 'sample', " + arity + ")"));
        }
        assertEquals(e.eval("'x'.sample('a','b')"), "ab");
        assertEquals(e.eval("try { 'x'.sample(1) } catch (ex) { ex instanceof TypeError && " +
                "ex.message.indexOf('sample') >= 0 && ex.message.indexOf('1') >= 0 }"), true);
    }

    @Test
    public void scriptExtensionWorker() throws Exception {
        final NashornScriptEngine e = engine();
        final Bindings workerBindings = e.createBindings();
        e.eval("var S = Java.type('java.lang.String'); Java.registerExtension(S, 'mark', function(){return this + '!'})");
        final CompiledScript script = e.compile("var k = 'mark'; 'v'.mark() + 'v'[k](1)");
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            for (int i = 0; i < 10; i++) {
                e.eval("Java.registerExtension(S, 'mark', function(n){return this + n + " + i + "})");
                assertEquals(worker.submit(() -> script.eval(workerBindings)).get(5, TimeUnit.SECONDS), "v!v1" + i);
            }
            e.eval("Java.unregisterExtension(S, 'mark', 1)");
            assertEquals(worker.submit(() -> e.eval("'v'.mark()", workerBindings)).get(5, TimeUnit.SECONDS), "v!");
            missing(script);
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    public void scriptExtensionJavaInterop() throws ScriptException {
        final NashornScriptEngine e = engine();
        e.put("host", new Host());
        final CompiledScript call = e.compile("host.describe()");
        e.registerExtension(Child.class, "describe", (self, args) -> "java" + args.length);
        assertEquals(call.eval(), "java0");
        e.eval("var H = Java.type('" + Host.class.getName() + "');" +
                "Java.registerExtension(H, 'describe', function(){return this.field});" +
                "Java.registerExtension(H, 'describe', function(x){return this.field + x})");
        assertEquals(call.eval(), "value");
        assertEquals(e.eval("host.describe('!')"), "value!");
        missing(e.compile("host.describe(1,2)"));
        e.registerExtension(Host.class, "describe", (self, args) -> "array" + args.length);
        assertEquals(call.eval(), "array0");
        assertEquals(e.eval("host.describe(1,2)"), "array2");
        assertEquals(e.eval("Java.unregisterExtension(H, 'describe', 0)"), false);
        e.eval("Java.registerExtension(H, 'describe', function(a){return a})");
        missing(call);
        assertTrue(e.unregisterExtension(Host.class, "describe"));
        assertEquals(call.eval(), "java0");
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
            fail("Expected TypeError");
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
