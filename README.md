Nashorn Engine
==============

Nashorn engine is an open source implementation of the
[ECMAScript Edition 5.1 Language Specification](https://es5.github.io).
It also implements many new features introduced in ECMAScript 6
including template strings; `let`, `const`, and block scope; iterators
and `for..of` loops; `Map`, `Set`, `WeakMap`, and `WeakSet` data types;
symbols; and binary and octal literals. It is written in Java and runs
on the Java Virtual Machine.

This fork ships one [classpath JAR for Java 8 and later](#getting-started).
It uses its own copy of Dynalink on every JVM, including JVMs with a built-in
Nashorn or a `jdk.dynalink` module.

Nashorn is free software, licensed under
[GPL v2 with the Classpath exception](https://github.com/openjdk/nashorn/blob/master/LICENSE),
just like the JDK.

Documentation
=============

[View the JavaDoc](https://www.javadoc.io/doc/org.openjdk.nashorn/nashorn-core).

Making Nashorn standalone is still a work in progress. There is no
standalone user's guides for it yet. The best current guides are
Nashorn-related documents last published by Oracle with Java 14:

  * [Nashorn User's Guide](https://docs.oracle.com/en/java/javase/14/nashorn/)
  * [Java Scripting Programmer's Guide](https://docs.oracle.com/en/java/javase/14/scripting/index.html)

Use the `org.openjdk.nashorn` packages in this fork. The Oracle guides describe
the former JDK distribution, including a modular launcher this build omits.


Getting Started
===============
Build from the repository root with Ant and a JDK. Set both `JAVA_HOME` and
`PATH` to the selected JDK. The version in `make/nashorn/project.properties`
identifies this fork. The upstream Maven Central artifact has different
runtime requirements and integration APIs.

```sh
ant -f make/nashorn/build.xml jar
```

Put `build/nashorn/dist/nashorn.jar` and the ASM JARs from
`build/nashorn/dependencies/9.11.1` on the application classpath.
Remove earlier engine copies when upgrading. The `jar-java8` and
`test-java8` targets have been retired. On JDKs with a built-in Nashorn,
name-based engine discovery can select the JDK version. Select the standalone
factory explicitly and pass the loader that can see your application classes.

```java
import javax.script.ScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;

// Inside the plugin's initialization method
ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(getClass().getClassLoader());
```

Compatibility and tests
-----------------------

* The JAR targets Java 8, contains the private Dynalink classes and uses
  classpath services. It has no versioned entries, JPMS descriptor or modular
  `jjs` launcher. Nashorn's own `--module-path` and `--add-modules` options
  have been removed. On Java 9+ the linker checks unqualified module exports.
  Public methods on exported interfaces remain available for hidden implementations.
* On Java 16+ a record component is readable as a property. Its accessor
  remains callable and the component takes precedence over a bean getter.
* Recompile custom Dynalink exporters against `org.openjdk.nashorn.internal.dynalink`
  and update the service file to
  `META-INF/services/org.openjdk.nashorn.internal.dynalink.linker.GuardingDynamicLinkerExporter`.
  When shading, relocate this service and its providers together with the engine.
  For `ScriptUtils.convert`, pass a Java `Class` or the result of this engine's
  `Java.type`. Native Dynalink wrappers have a different type identity.
* The private linker isolates plugin type conversions on every JDK. Release
  plugin references, callbacks and bindings as usual. The host-side identity
  cache workaround for the previous JDK 21+ build is no longer needed.

Run `ant -f make/nashorn/build.xml test` for both compilation modes.
Use `-Dcompile.suppress.jar=true` to test an existing JAR on other JDKs.
The external ES5 suite still requires `get-test262` and `test262-parallel`.
See the [compatibility notes](src/org.openjdk.nashorn/README.md),
[relocation tests](test/relocation/README.md) and [benchmarks](test/performance/README.md).

Keyword aliases and Java extension methods
-----------------------------------------

This fork supports per-engine keyword aliases and Java instance
extensions. The following Java 8 compatible example uses the standalone factory.

```java
import java.util.Collections;
import org.openjdk.nashorn.api.scripting.NashornScriptEngine;
import org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory;

// Inside a method that can throw ScriptException
NashornScriptEngine engine = (NashornScriptEngine) new NashornScriptEngineFactory()
        .getScriptEngine("--language=es6", "--keyword-aliases=定义:const,函数:function,返回:return");
engine.registerExtension(String.class, "boom",
        (s, args) -> String.join("", Collections.nCopies(10, s)));
try {
    Object result = engine.eval("定义 test = 123; '1'.boom()"); // "1111111111"
} finally {
    engine.unregisterExtension(String.class, "boom");
}
```

* Pass comma-separated `alias:keyword` pairs when creating the engine or calling
  `org.openjdk.nashorn.api.tree.Parser.create`. Aliases must be distinct identifiers.
  Each alias has the grammar and language requirements of its target. For example,
  use `定义:var` for mutable ES5 variables and `定义:const` with ES6 for constants.
  The original keywords remain valid. An alias for a reserved word becomes reserved
  too. Strings, comments, regular expressions and property names keep their spelling.
  Scripts loaded by `load`, `eval` and `Function` use the engine's aliases.
* Register a reference type or interface and a callback accepting the receiver
  and an `Object[]` of script arguments. For example,
  `engine.registerExtension(java.util.List.class, "first", (list, args) -> list.get(0))`
  works on Java lists. The same registration is visible to all globals of that
  engine. Use boxed types for primitive receivers. Extensions are instance methods
  and do not add static members to `Java.type(...)` or modify JS prototypes.
* Existing members take precedence. For matching extensions, an exact class wins,
  then a more specific base class, then a more specific interface, then
  `Object.class`. For unrelated matching interfaces, the latest registration wins.
  Call with `obj.boom()` or `obj[key]()` to pass the receiver.
* Registering the same type and name replaces its callback. Existing compiled
  scripts see changes. Unregister each plugin's methods and remove its objects from
  bindings before unloading it. Unregistering also revokes saved references to the
  method. An invocation that has already obtained its callback can finish.

### Registering extensions from JavaScript

Starting with 15.10.0, pass a type from `Java.type` or a Java `Class` directly
to `Java.registerExtension`. A regular function receives the calling object as
`this` and the arguments as positional parameters. The following works in ES5.

```js
var Text = Java.type("java.lang.String");
Java.registerExtension(Text, "boom", function () {
    return new Array(11).join(this);
});
Java.registerExtension(Text, "boom", function (count) {
    return new Array(count + 1).join(this);
});
Java.registerExtension(Text, "boom", function (prefix, suffix) {
    return prefix + this + suffix;
});

"1".boom();                // "1111111111"
"ab".boom(2);              // "abab"
var method = "boom";
"x"[method]("[", "]");     // "[x]"
Java.unregisterExtension(Text, "boom", 1); // true, removes only the one-argument overload
// "x".boom(2) now throws TypeError
Java.unregisterExtension(Text, "boom");    // true, removes the remaining overloads

var List = Java.type("java.util.List");
Java.registerExtension(List, "firstOr", function (fallback) {
    return this.isEmpty() ? fallback : this.get(0);
});
var list = new java.util.ArrayList();
list.firstOr("empty");      // "empty"
Java.unregisterExtension(List, "firstOr");
```

* Receiver dispatch follows the rules above. Only the overloads of the winning
  type are considered. The number of arguments must match the function's declared
  arity, even for a single overload. Explicit `undefined` and `null` count as one
  argument each. A mismatch throws `TypeError`. Register an explicit zero-argument
  function for a default behavior. Use an ordinary function for dynamic `this`.
  Nashorn caps the reported function arity at 125. For larger argument lists,
  pass an array as one argument.
* Registering the same type, name and arity replaces just that implementation.
  Unregistration returns false if nothing matched. Removing the last overload
  revokes the method, including saved references to it.
* The Java and JS APIs share the same engine registry. For the same type and
  name, registering a Java array callback replaces the JS overload group and
  vice versa. The Java callback still accepts any argument count. Either API
  can remove the entire registration with two arguments.
* A JS function keeps its defining global and closures alive even when called
  from another set of bindings. Unregister it before unloading its plugin.
* From 15.10.1, ordinary calls in the defining global can pass positional
  arguments directly to the callback. Calls from another global still use
  the mirror to switch globals and restore the caller, including on exceptions.

Contributing
============

Nashorn is a project under the charter of the OpenJDK. The
[OpenJDK Bylaws](https://openjdk.java.net/bylaws) govern our work. The
Nashorn project membership can be found on the
[OpenJDK Census](https://openjdk.java.net/census#nashorn). We welcome
patches and involvement from individual contributors or companies. If
this is your first time contributing to an OpenJDK project, you will
need to review the rules on
[becoming a Contributor](https://openjdk.java.net/bylaws#contributor),
and sign the [Oracle Contributor Agreement](https://www.oracle.com/technetwork/community/oca-486395.html)
(OCA).

## Issue tracking

If you think you have found a bug in Nashorn, first make sure that you
are testing against the latest version - your issue may already have
been fixed. If not, search our
[issues list](https://bugs.openjdk.java.net/browse/JDK-8255842?jql=project%3DJDK%20AND%20component%3Dcore-libs%20AND%20Subcomponent%3Djdk.nashorn)
in the Java Bug System (JBS) in case a similar issue has already been
opened. More information on where and how to report a bug can be found
at [bugreport.java.com](https://bugreport.java.com/). Use component
"Core Libraries" and Subcomponent "jdk.nashorn" when filing an issue.

## Discussion

Discussion of Nashorn development happens on the
[nashorn-dev](https://mail.openjdk.java.net/mailman/listinfo/nashorn-dev)
mailing list.
