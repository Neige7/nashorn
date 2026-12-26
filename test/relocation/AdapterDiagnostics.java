import java.io.IOException;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;

/** Run against one engine JAR at a time. See the adapter report for the Java controls. */
public class AdapterDiagnostics {
    public interface Parent {
        default String text() { return "parent"; }
    }

    public interface Child extends Parent {
        @Override default String text() { return "child"; }
    }

    public static class Base implements Parent {}
    public static class Both implements Parent, Child {}
    public static class Derived extends Base implements Child {}

    public static class DuringConstruction {
        public final String initial = toString();
        @Override public String toString() { return "base"; }
    }

    public abstract static class AbstractHook {
        public final int initial = value();
        protected abstract int value();
    }

    public interface Checked {
        void run() throws IOException;
    }

    public static void main(String[] args) throws Exception {
        ScriptEngine engine = new ScriptEngineManager().getEngineByName("nashorn");
        System.out.println("Nashorn " + engine.getFactory().getEngineVersion());
        System.out.println("Java implements Parent, Child -> " + new Both().text());
        System.out.println("Java extends Base implements Child -> " + new Derived().text());
        for (Class<?> type : AdapterDiagnostics.class.getClasses()) {
            engine.put("type", type);
            engine.eval("var " + type.getSimpleName() + " = type.static");
        }
        for (String expression : new String[] {
                "new (Java.extend(Parent, Child))({}).text()",
                "new (Java.extend(Child, Parent))({}).text()",
                "new (Java.extend(Base, Child))({}).text()",
                "new (Java.extend(Child))({}).text()",
                "new (Java.extend(DuringConstruction))({}).initial",
                "new (Java.extend(DuringConstruction))({toString:function(){return 'js'}}).initial",
                "new (Java.extend(DuringConstruction, {toString:function(){return 'js'}}))().initial",
                "new (Java.extend(AbstractHook))({value:function(){return 9}}).initial",
                "new (Java.extend(AbstractHook, {value:function(){return 9}}))().initial",
                "Java.extend(java.lang.String)",
                "Java.extend(java.lang.constant.ConstantDesc)"
        }) {
            System.out.print(expression + " -> ");
            try {
                System.out.println(engine.eval(expression));
            } catch (ScriptException | RuntimeException | LinkageError failure) {
                System.out.println(failure);
            }
        }
        engine.put("host", (Checked)() -> { throw new IOException("host failure"); });
        engine.eval("var impl = {run: function(){ host.run() }}");
        for (String types : new String[] {"Checked, java.lang.Runnable", "java.lang.Runnable, Checked"}) {
            Runnable callback = (Runnable)engine.eval("new (Java.extend(" + types + "))(impl)");
            System.out.print("Runnable.run via " + types + " -> ");
            try {
                callback.run();
                System.out.println("returned");
            } catch (Exception failure) {
                System.out.println(failure);
            }
        }
    }
}
