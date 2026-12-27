package bench;

import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;

/** JDK 8 and 11 can also register a built-in engine under the name "nashorn". */
final class Engines {
    private Engines() {}

    static ScriptEngine create() throws ReflectiveOperationException {
        return create(Engines.class.getClassLoader());
    }

    static ScriptEngine create(ClassLoader loader) throws ReflectiveOperationException {
        return Class.forName("org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory", true, loader)
                .asSubclass(ScriptEngineFactory.class).getDeclaredConstructor().newInstance().getScriptEngine();
    }
}
