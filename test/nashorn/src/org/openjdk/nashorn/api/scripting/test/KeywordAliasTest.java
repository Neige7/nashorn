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
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.fail;
import javax.script.Compilable;
import javax.script.CompiledScript;
import javax.script.ScriptEngine;
import javax.script.ScriptException;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;
import org.openjdk.nashorn.api.tree.Parser;
import org.testng.annotations.Test;

@SuppressWarnings("javadoc")
public class KeywordAliasTest {
    private static final String ALIASES = "--keyword-aliases=定义:const,变量:let,函数:function,返回:return,如果:if,是:true";
    private static final NashornScriptEngineFactory FACTORY = new NashornScriptEngineFactory();

    @Test
    public void aliasSemantics() throws ScriptException {
        final ScriptEngine engine = FACTORY.getScriptEngine("--language=es6", ALIASES);
        assertEquals(engine.eval("定义 test = 123; test"), 123);
        try {
            engine.eval("test = 124");
            fail("Writable constant");
        } catch (final ScriptException expected) {
            assertTrue(expected.getMessage().contains("TypeError"));
        }
        invalid(engine, "定义 uninitialized;");
        invalid(engine, "var 定义 = 1");
        invalid(engine, "var \\u5b9a义 = 1");
        assertEquals(engine.eval("变量 sum = 0; for (定义 n of [1,2,3]) sum += n; sum === 6"), true);
        assertEquals(engine.eval("/* 定义 */ var 定义数量 = {定义:'定义', const:'other'};" +
                " /定义/.test(定义数量.定义) && 定义数量['定义'] === '定义'"), true);
        assertEquals(engine.eval("函数 outer(x){ 函数 inner(){ 定义 y=x; 如果(是){ 返回 y } } 返回 inner() } outer(7)"), 7);
        assertEquals(engine.eval("const ordinary = 42; ordinary"), 42);
        assertNotNull(Parser.create("--language=es6", ALIASES).parse("test.js", "定义 x = 1", null));
    }

    @Test
    public void aliasCompilationPaths() throws ScriptException {
        final ScriptEngine engine = FACTORY.getScriptEngine("--language=es6", ALIASES);
        assertEquals(engine.eval("eval('定义 x1 = 3; x1')"), 3);
        assertEquals(engine.eval("new Function('定义 x2 = 4; 返回 x2;')()"), 4);
        assertEquals(engine.eval("load({name:'alias.js',script:'定义 x3 = 5; x3'})"), 5);
        final CompiledScript compiled = ((Compilable)engine).compile("(函数(){定义 x=6; 返回 x})()");
        assertEquals(compiled.eval(), 6);
        assertEquals(compiled.eval(engine.createBindings()), 6);
        final ScriptEngine ordinary = FACTORY.getScriptEngine("--language=es6");
        assertEquals(ordinary.eval("var 定义 = 11; 定义"), 11);
        invalid(ordinary, "定义 x = 1");
        assertEquals(FACTORY.getScriptEngine("--keyword-aliases=定义:var").eval("定义 x = 1; x = 2; x"), 2);
        assertEquals(compiled.eval(), 6);
    }

    @Test
    public void invalidAliases() {
        for (final String pair : new String[] {"if:while", "bad", ":var", "x:", "x:?", "x:other", "1x:var",
                "x-y:var", "x:var,x:let", "x:var,", "x:var:y"}) {
            try {
                FACTORY.getScriptEngine("--keyword-aliases=" + pair);
                fail(pair);
            } catch (final IllegalArgumentException expected) {
                // Invalid configuration must fail before evaluating any script.
            }
        }
    }

    private static void invalid(final ScriptEngine engine, final String source) {
        try {
            engine.eval(source);
            fail(source);
        } catch (final ScriptException expected) {
            assertEquals(expected.getLineNumber(), 1);
        }
    }
}
