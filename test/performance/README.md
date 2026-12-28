# Nashorn Java 宿主性能基准

[15.7.8 基本类型 getter 和 List 分配分析](results/getter.md) · [15.7.7 数组和对象创建](results/optimized.md) · [15.7.5 基线和退化归因](results/README.md)

[CompiledScript 重复执行专项对比](results/compiled.md)

[15.7.10 原型缓存、列表与稀疏数组兼容性修复](results/compat.md)

[JS 实现 Java 接口与扩展类的功能、回调性能和元空间分析](results/adapters.md)

[15.7.13 适配器异常契约与 Java.super 优化对比](results/super.md)

[15.7.15 父子接口默认方法分派与密封类型报错](results/dispatch.md)

[JavaImporter、importPackage 和 importClass 的重复执行与回调开销](results/imports.md)

[Java 8 兼容构建和插件回收修复的跨 JDK 对照](results/java8.md)

[关键字别名、Java 扩展方法和跨 JDK 回归对照](results/extensions.md)

[脚本内注册、按参数个数重载及跨 JDK 回归对照](results/script-extensions.md)

[JS 扩展方法的参数传递、对象身份和跨全局环境调用对照](results/script-extension-calls.md)

[JDK 17 扩展调用及频繁注册、替换和注销的跨版本对照](results/script-extension-updates.md)

[同一高版本 JDK 上的主线版与 Java 8 兼容版、Dynalink 和插件回收对照](results/dynalink.md)

[15.10.4 JavaImporter 未命中分配、首次动态链接和 JDK 25 重复执行复测](results/linking.md)

[15.10.5 默认软引用策略下的插件卸载、宿主接入和跨 JDK 对照](results/unloading.md)

[15.11.0 统一引擎与两份 15.10.5 产物的跨 JDK 对照](results/unified.md)

[15.11.1 缓存类型转换、Java.super 和 JDK 8 编译脚本预热](results/tuning.md)

[15.11.2 首次转换分配、JDK 8 扩展调用及 JDK 8 和 21 动态导入](results/firstcast.md)

[15.11.3 链接器创建、Serializable 转换、JS 重载与独立插件导入](results/coldpair.md)

[15.11.4 自定义工厂、低负载 JS 重载和高频重链接](results/factory.md)

[15.11.5 新建工厂、并发加载引擎和插件内存](results/fresh.md)

[15.11.6 插件转换缓存、首次转换的线程 CPU 与 JDK 25 重链接](results/hits.md)

[15.11.7 无自定义工厂的首次转换与链接器创建对照](results/plain.md)

[15.11.8 混合调用中的缓存命中与首次转换复测](results/lookup.md)

[15.11.9 单核首次插件转换与独立插件导入复测](results/plugin-cast.md)

[15.11.10 独立插件访问 Class.static 与加载器回收](results/class-static.md)

基准工具用 JDK 21 构建，输出 Java 8 字节码。脚本引擎由独立版工厂显式创建。导入基准使用所有测试 JDK 共有的固定包列表。与历史结果对照时请用同一套基准重新测量双方。

在 JDK 21 上执行 `bash test/performance/prepare.sh` 和 `ant -f make/nashorn/build.xml jar` 后，可切换至任一测试 JDK。所有版本都使用 `working`。复测 15.10.5 等旧快照的独立兼容包时，在快照目录额外执行 `jar-java8`，再给该提交哈希追加 `-java8`。

```sh
python test/performance/measure.py working working+cache-import-misses '^bench[.]ImportBenchmark[.].+'
python test/performance/summary.py build/perf/import.csv working working+cache-import-misses

# 仅复测独立插件加载 64 个包后的重复未命中。也可以将首个 working 换为历史快照。
python test/performance/measure.py working working+cache-import-misses --plugin-import
python test/performance/summary.py build/perf/plugin-import.csv working working+cache-import-misses
```

`--plugin-import` 让宿主只提供 ASM 和基准工具。每个工作线程在试验开始时用独立的 URLClassLoader 加载指定引擎，检查实际定义引擎类的加载器，设置线程上下文加载器并导入一次。计时阶段复用 CompiledScript。试验结束后恢复上下文并关闭加载器。

单独复测插件卸载时，在 JDK 21 下编译以下探针，再切换到目标 JDK 执行循环。示例使用 Windows Git Bash 的类路径分隔符。探针会校验实际的链接器类，使用旧主线包时将 `linker.class` 改为 `jdk.dynalink.DynamicLinker`。

```bash
javac --release 8 -proc:none -d build/perf/probes test/performance/dynalink/EngineFootprint.java
cp='build/perf/probes;build/nashorn/dist/nashorn.jar;build/nashorn/dependencies/9.11.1/*'
for mode in startup first shared bundled cycles; do
    java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$cp" \
        -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker bench.EngineFootprint "$mode"
done

# 每一行都在新 JVM 中测量，宿主引擎始终存活。
for count in 1 4 8 16; do
    java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$cp" \
        -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker bench.EngineFootprint bundled "$count"
done
for mode in shared parallel; do
    java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$cp" \
        -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker bench.EngineFootprint "$mode" 8
done
```

`bundled` 给每个插件独立的引擎类加载器，逐个启动并保留所有编译脚本。`parallel` 为每个插件创建一个线程，所有线程到齐后同时初始化。`shared` 在宿主的同一份引擎类上创建多个脚本引擎。可选的第二个参数指定数量，默认 4，`cycles` 按这个数量连续卸载四批。

单批输出依次为版本、模式、数量、存活时的堆字节数、元空间字节数和类数、释放后的同三项、回收的加载器数和请求 GC 的次数。内存和类数都减去宿主基线。`parallel` 另附加载期间每隔约 10 ms 采样的堆和元空间最大增量。峰值包括未回收的临时对象，可能遗漏短于采样间隔的尖峰。

从仓库根目录运行，使用 Git Bash、JDK 21、Ant、Maven 和 Python 3.10+。设置 JAVA_HOME，确保 java、ant、mvn 和 python 可用。基准使用本地提交的归档，不切换分支，也不包含未提交的源码。JMH 1.37 的每次运行只加载一份引擎及对应的 ASM 9.11.1。

## 复跑

```bash
# 首次构建。已存在的快照目录不会被覆盖，重复测量可跳过此步骤。
bash test/performance/prepare.sh 386bda08 6c750c8a 17db2347 7a397c7d

# 上游与修改版全量对比
python test/performance/measure.py 386bda08 6c750c8a
python test/performance/summary.py build/perf/comparison.csv 386bda08 6c750c8a

# 中间版本，用于定位退化开始的提交
python test/performance/measure.py 17db2347 7a397c7d '.*(objectLiteral|primitiveGetter|oneHole256|twoHoles4096)$'
python test/performance/summary.py build/perf/history.csv 17db2347 7a397c7d

# 对波动较大的三项延长预热。先保存全量 CSV，这一步会覆盖 A、B 的 JMH 工作文件。
python test/performance/measure.py 386bda08 6c750c8a '.*(evalCompiled|dense4096|listRemove)$' -wi 6 -w 600ms -i 6 -r 500ms
python test/performance/summary.py build/perf/recheck.csv 386bda08 6c750c8a

# 在独立进程内测量保留编译脚本时的内存增量
python test/performance/measure.py 386bda08 6c750c8a --footprint > build/perf/footprint.csv
```

仅需更新 JMH 工具时，执行 `bash test/performance/prepare.sh`。比较新提交时，先用 prepare.sh 构建新哈希，再把命令中的对应哈希替换成新值。每轮的 JMH JSON 和日志位于 `build/perf/<轮次>-<提交>.json` 和同名 .log。相同轮次和哈希会覆盖旧结果，改变筛选条件前请先导出 CSV。

只查看已保存的采样数据时，可用 `python test/performance/summary.py test/performance/results/comparison.csv`。CSV 保存每次正式迭代的耗时及分配量，未做异常值剔除。

## 关键字别名和 Java 扩展方法

JMH 工具可用 `bash test/performance/prepare.sh` 单独更新。在 15.9.0 及以上的构建中，使用下面的筛选条件可以单独测量新增场景。

```bash
ant -f make/nashorn/build.xml jar
python test/performance/measure.py working working '^bench[.]ExtensionBenchmark[.].+'
python test/performance/summary.py build/perf/extensions.csv working working
```

同一产物在四轮中重复执行，用于观察运行间波动。若任一对照产物缺少扩展 API，`measure.py` 会在各轮排除整组 `ExtensionBenchmark`，保留共同的历史基准。

- `keywordCompilePlain` 编译原始语法，`keywordCompileConfigured` 在启用别名的引擎中编译同样的原始语法，`keywordCompileAliased` 编译对应的中文别名。每次追加不同常量来绕过已编译脚本缓存。两个 `keywordEval` 用例复用各自的编译结果。
- `extensionDirect` 和 `extensionExisting` 均调用原 Java 方法，后者启用额外的扩展注册。`extensionClass`、`extensionInterface` 和 `extensionComputed` 执行相同的加一逻辑。另两项分别经字符串扩展和 JS 原型返回长度。每轮循环 256 次，耗时和分配量按单次调用折算。
- `extensionInvalidate` 每次注册、执行、注销并再次执行，核对注销后的缺失分支。方法句柄在预热前解析，每个样本包含两次脚本执行和两次注册表变更。

## JS 注册扩展方法和重载

从 15.10.0 开始可直接测量脚本内注册。完成上面的构建后运行以下命令。

```bash
python test/performance/measure.py working working '^bench[.]ExtensionBenchmark[.](scriptExtension.*|extensionBridge|extensionClass|extensionDirect)$'
python test/performance/summary.py build/perf/script-extensions.csv working working
```

- `extensionBridge` 使用旧版也支持的 `engine.registerExtension`，JS 回调接收 `self, args`。`scriptExtensionClass`、`scriptExtensionInterface` 和 `scriptExtensionComputed` 通过 `Java.registerExtension` 注册，回调通过 `this` 和普通形参调用同一个 Java 方法。`scriptExtensionString` 用严格模式函数读取字符串长度。
- `scriptExtensionOverloaded` 同时注册零、一、二参实现，只调用一参版本。`scriptExtensionMixed` 在两个调用点交替调用一参和二参版本。初始化时验证所有重载。每批 256 次，结果按单次调用折算。
- `scriptExtensionArguments` 通过 `arguments[0]` 读取实参，`scriptExtensionCrossGlobal` 从另一个全局环境注册同样的加一函数。两项均可与 `scriptExtensionClass` 对照。
- `scriptExtensionObject` 和 `scriptExtensionCrossGlobalObject` 分别在当前及另一组绑定中注册原样返回实参的函数。调用循环用 `===` 检查返回的 JS 对象与原对象相同。
- `scriptExtensionInvalidate` 在一次脚本执行中注册、调用、按参数个数注销，并检查方法已不可见。它和 Java 侧的 `extensionInvalidate` 包含的脚本执行次数不同。
- `scriptExtensionRegister` 每轮注册后直接整组注销，不读取扩展属性。`scriptExtensionUnregisterMiss` 在单参实现仍存在时尝试移除零参实现。
- `scriptExtensionReplace` 在两个不同的单参函数之间切换，`scriptExtensionReregister` 重复注册原函数。两项均在一次脚本内更新两次，每次更新后调用一次，结果按一次更新加调用折算。
- `scriptExtensionOverloadChange` 保留单参实现，每轮添加并调用零参重载，移除零参重载后再调用单参实现。
- `scriptExtensionAfterChurn` 在预热前执行 32 次整组注销、重新注册和调用，复用同一份编译脚本测量稳定后的单参调用，每批 256 次。它与 `scriptExtensionClass` 的测量循环相同。
- 任一对照包缺少 JS 注册 API 时，`measure.py` 会跳过 `scriptExtension*`，仍能对比 15.9.0 已支持的场景。

要测量 1,024 个不同 JS 闭包注册后、首次调用后、全部注销后相对注册前的堆增量，在构建完成后用独立进程运行下列命令。示例使用 Windows Git Bash，其他平台可将类路径分隔符换成冒号。输出依次为引擎版本、注册数量和三次堆增量，单位为字节。

```bash
d=build/nashorn
"$JAVA_HOME/bin/java" -Xms512m -Xmx512m -XX:+UseG1GC \
    -cp "build/perf/harness/classes;build/perf/harness/dependency/*;$d/dist/nashorn.jar;$d/dependencies/9.11.1/*" \
    bench.ExtensionFootprint
```

## 三版本复跑

以下命令复用上游和优化前快照，以当前工作区重新构建的 JAR 作为第三组。测量期间保持源码和产物不变。也可以用 prepare.sh 构建第三个提交，将三条 Python 命令里的 working 都换成该提交哈希。

```bash
ant -f make/nashorn/build.xml jar
python test/performance/measure.py 386bda08 6c750c8a --third working --footprint > build/perf/optimized-footprint.csv
python test/performance/measure.py 386bda08 6c750c8a --third working
python test/performance/summary.py build/perf/optimized.csv 386bda08 6c750c8a working

# 单独复测对象创建。保留前一步的 CSV，因为同目录日志和 JSON 会被覆盖。
python test/performance/measure.py 386bda08 6c750c8a --third working '.*objectLiteral$' -wi 6 -w 600ms -i 6 -r 500ms
python test/performance/summary.py build/perf/optimized-object.csv 386bda08 6c750c8a working

# 对照优化前后其他波动较大的项目
python test/performance/measure.py 6c750c8a working '.*(compileUnique|evalCompiled|javaCall|listRemove)$' -wi 6 -w 500ms -i 6 -r 400ms
python test/performance/summary.py build/perf/optimized-control.csv 6c750c8a working

# 单独复核新源码编译，调换版本顺序
python test/performance/measure.py working 6c750c8a '.*compileUnique$' -wi 8 -w 700ms -i 8 -r 600ms
python test/performance/summary.py build/perf/optimized-compile.csv working 6c750c8a
```

三组按 A、B、C、C、B、A 顺序测量，日志和 JSON 单独保存在 `build/perf/three-way/`。C/A 和 C/B 分别对比上游和优化前版本。

## 15.7.8 复跑

首次使用时按前述方法构建上游快照和 harness，再执行 `bash test/performance/prepare.sh caa0fef5` 构建 15.7.7。以下命令假设工作区为 15.7.8，其他版本可用对应快照哈希替换 working。每次改变测量参数前先导出 CSV。

```bash
ant -f make/nashorn/build.xml jar
python test/performance/measure.py 386bda08 caa0fef5 --third working --footprint > build/perf/getter-footprint.csv
python test/performance/measure.py 386bda08 caa0fef5 --third working
python test/performance/summary.py build/perf/getter.csv 386bda08 caa0fef5 working

# 增加独立进程并延长预热
python test/performance/measure.py 386bda08 caa0fef5 --third working '.*(primitiveGetter|listRemove)$' -f 2 -wi 6 -w 500ms -i 6 -r 400ms
python test/performance/summary.py build/perf/getter-focus.csv 386bda08 caa0fef5 working

# 关闭逃逸分析来验证参数数组分配。此组耗时不能代表默认 JVM。
python test/performance/measure.py 386bda08 caa0fef5 --third working '.*listRemove$' -jvmArgsAppend -XX:-DoEscapeAnalysis
python test/performance/summary.py build/perf/getter-no-ea.csv 386bda08 caa0fef5 working

# 复核全量测试中波动较大的两项
python test/performance/measure.py caa0fef5 working '.*(evalCompiled|fromJava256)$' -wi 6 -w 500ms -i 6 -r 400ms
python test/performance/summary.py build/perf/getter-control.csv caa0fef5 working
```

需要查看分配栈时可单独运行以下命令。每轮使用独立目录，防止 JFR 文件相互覆盖。

```bash
cd build/perf
d=caa0fef5/build/nashorn
for i in 1 2 3 4; do
    "$JAVA_HOME/bin/java" -Dengine.version=15.7.7 \
        -cp "harness/classes;harness/dependency/*;$d/dist/nashorn.jar;$d/dependencies/9.11.1/*" \
        org.openjdk.jmh.Main -foe true -prof gc -prof jfr:dir=jfr$i -wi 5 -i 4 -f 1 '.*listRemove$' >jfr$i.log 2>&1
    "$JAVA_HOME/bin/jfr" print --events jdk.ObjectAllocationSample --stack-depth 16 jfr$i/*/profile.jfr >jfr$i.txt
done
```

## 15.11.3 至 15.11.10 链接器和交替执行复跑

在 Windows Git Bash 中按上文准备引擎和基准。用 JDK 21 编译下面的四个文件。复测旧主线时，将四个文件副本中的 `org.openjdk.nashorn.internal.dynalink` 改成 `jdk.dynalink`，用 `--release 11` 编译到另一个目录，并替换引擎路径和 `linker.class`。JDK 11 的直接基准额外传 `--limit-modules java.se,jdk.dynalink,jdk.unsupported,jdk.management`。

```bash
mvn -B -ntp -f test/performance/pom.xml org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies -DincludeScope=compile
engine=build/nashorn/dist/nashorn.jar
cp="build/perf/harness/dependency/*;$engine;build/nashorn/dependencies/9.11.1/*"
javac --release 8 -cp "$cp" -d build/perf/pairs -processor org.openjdk.jmh.generators.BenchmarkProcessor \
    test/performance/dynalink/{LinkBenchmark,PluginCastBenchmark,ConversionAllocation,DecliningBenchmark}.java

# 切换至待测 JDK
java -cp "build/perf/pairs;$cp" -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker \
    org.openjdk.jmh.Main -foe true -prof gc -f 3 -wi 7 -w 400ms -i 7 -r 350ms \
    '^bench[.].+[.](createLinker|createWithFactory|createWithFreshFactory|createWithFactoryAndRead|createAndCanConvert|cachedCanConvert|createAndRead|firstSerializableCast|firstSerializablePluginCast|cachedSerializablePluginCast|firstPluginCast|firstCast|cachedCast|cachedUpcast|linkOnly|relink)$'
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/pairs;$cp" bench.ConversionAllocation
```

`createAndRead` 包含新建链接器、链接新调用点及首次读属性。`DecliningBenchmark` 使用与分段分配探针相同的拒绝工厂、四个普通类和四个独立加载器的代理类。两项 `firstSerializable` 包含创建成本。分段探针分别报告创建、首次请求和再次查找。

`createWithFactory` 复用已经配置好的工厂。`createWithFreshFactory` 每次都新建工厂并注册转换器。`createWithFactoryAndRead` 还会链接一个调用点并读取 JavaBean 属性。`createAndCanConvert` 计入首次检查转换能力的成本，`cachedCanConvert` 在已经检查过相同类型对的链接器上重复查询。

15.11.5 的专项对照按三个版本的六种排列各执行一轮。新建工厂后，`createWithFreshFactoryAndRead` 继续链接并读取属性，`freshSerializablePluginCast` 继续为插件代理类请求第一个转换句柄。`firstSerializablePluginCast` 复用工厂，为每个新链接器执行同样的首次请求。分段探针的 `fresh` 模式分别报告工厂创建和类加载器设置、注册转换器、创建链接器、首次请求转换句柄四个阶段的字节数，每列除以同一行的 `batch` 得到每次分配量。

```bash
java -cp "build/perf/pairs;$cp" -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker \
    org.openjdk.jmh.Main -foe true -prof gc -f 1 -wi 7 -w 400ms -i 7 -r 350ms \
    '^bench[.](DecliningBenchmark|LinkBenchmark)[.](createWithFactory|createWithFreshFactory|createWithFreshFactoryAndRead|freshSerializablePluginCast|firstSerializablePluginCast|cachedSerializablePluginCast|relink)$'
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/pairs;$cp" bench.ConversionAllocation fresh
```

复测 15.11.4 时，在同一组逻辑处理器上按轮次交替运行旧版、15.11.2、15.11.3 和 15.11.4，每次只跑一个版本的一个独立 JVM。以下命令中的 `cp` 与版本信息随被测引擎切换。低负载和混合核心的参数、轮换次序以及每一轮的配对规则见[专项报告](results/factory.md)。

```bash
java -cp "build/perf/pairs;$cp" -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker \
    org.openjdk.jmh.Main -foe true -prof gc -f 1 -wi 8 -w 700ms -i 9 -r 400ms \
    '^bench[.]LinkBenchmark[.]relink$'
java -cp "build/perf/harness/classes;$cp" -Dengine.version=15.11.4 \
    org.openjdk.jmh.Main -foe true -prof gc -f 1 -wi 8 -w 700ms -i 9 -r 400ms \
    '^bench[.]ExtensionBenchmark[.]scriptExtensionOverloaded$'
```

独立 JVM 的导入和扩展基准沿用下一节的命令，替换版本、JAR 和用例名。另用 `AlternatingProbe` 在同一 JVM 中交替运行多个插件。宿主类路径不放引擎。下面的 JDK 8 示例将 `compat`、`prior`、`before` 分别指向 15.10.5 兼容包、15.11.2、15.11.3 的 JAR，独立加载两次 15.11.3 作重复对照。复测 15.11.3 报告时则用 15.11.2 作重复对照。

```bash
host='build/perf/harness/classes;build/perf/harness/dependency/*;build/nashorn/dependencies/9.11.1/*'
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$host" bench.AlternatingProbe scriptExtensionOverloaded \
    15.10.5 "$compat" 15.11.2 "$prior" 15.11.3 "$before" 15.11.4 "$engine" 15.11.3 "$before"
```

输出中的 `engine` 是从 0 开始的加载顺序，`position` 是当轮执行位置。将 `total_ns` 和 `total_B` 分别除以 `operations`。一次脚本执行包含 256 次扩展调用，换成 `importerMiss64` 时为一次导入查找。每轮轮换执行顺序，加载器切换和初始化在计时区间外。

在 21.0.11+10 上复核高频重链接时，另用 `RelinkProbe` 在同一线程交替运行五个独立加载的 `LinkBenchmark.relink`。把上文编译的原生版和私有版基准分别放在 `build/perf/main` 和 `build/perf/pairs`。宿主不加载这两个目录或任何引擎。参数 `main` 选择当前 JDK 的原生 Dynalink，其余参数为各私有版 JAR 路径。

```bash
javac --release 8 -d build/perf/probe test/performance/dynalink/RelinkProbe.java
java -Xms512m -Xmx512m -XX:+UseG1GC -cp 'build/perf/probe;build/perf/harness/dependency/*' \
    bench.RelinkProbe build/perf/main build/perf/pairs main "$prior" "$before" "$engine" "$before"
```

每个进程轮换后五个参数的次序。先按进程和加载器分别累计 `total_ns`、`cpu_ns`、`total_B` 和 `operations`，再用前三项分别除以操作数。线程 CPU 时间只覆盖当前调用线程，保留墙钟时间用于对照。

15.11.5 在同一线程上轮换三个引擎，另测每次重建工厂以及紧接着请求插件转换句柄。下面的 `before` 指向 15.11.4，`engine` 指向 15.11.5。在 JDK 8 上把 `main` 参数换成 15.10.5 兼容包的路径。每组运行三次，循环移动最后三个参数，使每个引擎各排在第一位一次。

```bash
for probe in createWithFreshFactory freshSerializablePluginCast firstSerializableCast \
             firstSerializablePluginCast createAndCanConvert cachedCanConvert cachedSerializablePluginCast relink; do
    java -Xms512m -Xmx512m -XX:+UseG1GC -Dprobe="$probe" \
        -cp 'build/perf/probe;build/perf/harness/dependency/*;build/nashorn/dependencies/9.11.1/*' \
        bench.RelinkProbe build/perf/main build/perf/pairs main "$before" "$engine"
done
```

15.11.6 用 `before` 指向 15.11.5，`engine` 指向 15.11.6。对 `cachedSerializablePluginCast`、`firstSerializablePluginCast`、`cachedCanConvert` 和 `relink`，同一进程各加载两个优化前和两个优化后副本，六种排列各启动一个 JVM。将同一版本的两个副本分别计时，可以直接估计同版本之间的波动。再按上面的三版本命令跑六种排列，核对旧主线。

单独测一个版本时，最后只传一个 JAR 或 `main`。默认预热 40 轮、记录 30 轮，每轮至少 100 ms。以下 JDK 25 长测记录 120 轮，按每 30 轮一个区间分别汇总。将探针名和 JDK 换成 JDK 8 的 `cachedSerializablePluginCast` 或 JDK 17 的 `firstSerializablePluginCast` 时，去掉编译日志参数。

```bash
java -Xms512m -Xmx512m -XX:+UseG1GC -Dprobe=relink -Dprobe.rounds=120 \
    -Xlog:jit+compilation=debug:file=build/perf/relink-%p.log \
    -cp 'build/perf/probe;build/perf/harness/dependency/*;build/nashorn/dependencies/9.11.1/*' \
    bench.RelinkProbe build/perf/main build/perf/pairs "$engine"
```

JDK 25 的对照组额外使用 `-XX:TieredStopAtLevel=1`。另对 `LinkBenchmark.readOne`、`readFour` 和 `relink` 各自运行 JMH，给 fork 传入 `-Xlog:dependencies=debug:file=build/perf/dependencies-%p.log`。在日志中统计 `Failed dependency of type call_site_target_value` 和指向 `SimpleRelinkableCallSite` 的 `witness`。这些参数只用于定位原因。

复核 JDK 8 的内联差异时，用下节的编译日志方式跑 `scriptExtensionOverloaded`。只在诊断用的 JMH fork 中传入以下两项，分别把 `inline` 换成 `dontinline` 可构造四个组合。由 `LogCompilation` 中的 `call` 方法编号和紧随的 `inline_success`、`inline_fail` 确认实际决策。正常基准不传这些选项。

```text
-XX:CompileCommand=inline,org/openjdk/nashorn/internal/runtime/ScriptRuntime.ADD
-XX:CompileCommand=inline,org/openjdk/nashorn/internal/runtime/linker/NashornPrimitiveLinker.isJavaScriptPrimitive
```

### 15.11.7 无自定义工厂的首次转换

用上面的方式编译基准。将 `before` 指向 15.11.6，`engine` 指向 15.11.7。JDK 8 测 `createWithFactory`，JDK 24 测 `firstCast`。独立测试每轮交换两个版本的先后顺序，重复十轮。同线程测试将两个版本各两份的六种排列分别放进独立 JVM。

```bash
method=firstCast
java -cp "build/perf/pairs;$cp" -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker \
    org.openjdk.jmh.Main -foe true -prof gc -f 1 -wi 8 -w 500ms -i 9 -r 400ms "^bench[.].+[.]${method}$"
java -Xms512m -Xmx512m -XX:+UseG1GC -Dprobe="$method" \
    -cp 'build/perf/probe;build/perf/harness/dependency/*;build/nashorn/dependencies/9.11.1/*' \
    bench.RelinkProbe build/perf/main build/perf/pairs "$before" "$engine" "$engine" "$before"
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/pairs;$cp" bench.ConversionAllocation mixed
```

`firstCast` 包含新建链接器和首次从 `Object` 转换，轮换四个目标类。JMH 将基准放在应用加载器上，同线程探针使用独立加载器，身份句柄的适配路径有差异，耗时只在各自组内比较。`mixed` 对每批 128 个新链接器依次引入五种来源，目标类固定。用 `first_B / batch` 观察每一步的分配，包括缓存扩容。此模式与默认轮换四类的探针分开比较。

### 15.11.8 混合转换

先按上文编译四个直接基准，再编译混合探针。对每版使用相同的探针和处理器分配，每轮更换版本顺序。探针在一个 JVM 中轮换七个操作，使缓存命中、插件查询和首次转换共用编译时的调用统计。

```bash
javac --release 8 -proc:none -cp "build/perf/pairs;$cp" -d build/perf/pairs \
    test/performance/dynalink/MixedConversionProbe.java
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/pairs;$cp" \
    -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker bench.MixedConversionProbe
```

每个操作预热 21 轮，测量 28 轮，每轮至少 50 ms。分别累加同一 JVM 同一操作的 `total_ns`、`cpu_ns`、`total_B`，再除以 `operations` 的总和。计时含每批 128 个结果的数组写入。按相同操作比较不同引擎版本，绝对耗时与单项 JMH 分开报告。

### 15.11.9 插件类首次转换与导入

按本节开头的命令编译直接基准。将每个测试 JVM 绑定到同一个逻辑处理器，轮换版本顺序。类路径 `cp` 只放一个版本的引擎和依赖。导入对照沿用上文不含引擎的 `host`，`before` 和 `engine` 分别指向两个原包。

```bash
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/pairs;$cp" bench.ConversionAllocation warm
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/pairs;$cp" bench.ConversionAllocation targets
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$host" bench.AlternatingProbe importerMiss64 \
    15.11.8 "$before" 15.11.9 "$engine"
```

`warm` 先测应用类再测插件类，各预热 2,400 批、记录 51 批，每批 128 个新链接器轮用四种类型。`targets` 每批在计数前用 16 个新加载器生成 16 个代理类。每个类先后由两个新链接器分别首次查找和再次命中，预热 8 批、记录 21 批。字节数除以 `batch` 得到每次操作的分配。`AlternatingProbe` 的末列 `cpu_ns` 记录当前线程消耗的 CPU 时间，和 `total_ns`、`total_B` 一样按引擎分别求和后除以操作总数。

### 15.11.10 多份引擎访问 Class.static

沿用上文的 `host`，宿主类路径中不要包含引擎。把 `before` 和 `engine` 分别设为 15.11.9 和 15.11.10 的原包路径。每对参数都创建独立的加载器，即使两次传入同一份 JAR。

```bash
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$host" bench.AlternatingProbe classStatic \
    15.11.10 "$engine" 15.11.10 "$engine"
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$host" bench.AlternatingProbe classStatic \
    15.11.9 "$before" 15.11.10 "$engine"
```

每份引擎将 `String.class` 绑定到 `klass`，缓存 `Java.type('java.lang.String')` 的结果。每次执行编译好的 `klass.static === expected` 并验证结果。预热 40 轮、测量 30 轮，每份引擎每轮至少 100 ms。交换参数顺序并启动新 JVM 可以复核加载顺序的影响。在 JDK 8 或 11 上同时传两份 15.11.9 可复现原故障。

## 15.11.2 首次转换与动态导入复跑

先按下一节编译链接器基准。以下命令从项目根目录运行。分段分配探针使用 JDK 21 编译，运行时切换到目标 JDK。测旧主线时也要像下一节那样替换链接器命名空间、编译目标和运行类路径。

```bash
javac --release 8 -proc:none -cp "$cp" -d build/perf/converters test/performance/dynalink/ConversionAllocation.java
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "build/perf/converters;$cp" bench.ConversionAllocation
java -cp "build/perf/converters;$cp" -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker \
    org.openjdk.jmh.Main -prof gc -f 3 -wi 7 -w 400ms -i 7 -r 350ms \
    '^bench[.].+[.](firstCast|firstPluginCast|createLinker|cachedCast|cachedPluginCast|cachedUpcast|linkOnly|relink)$'

# 普通类路径下分解 64 包动态未命中的耗时
host='build/perf/harness/classes;build/perf/harness/dependency/*;build/nashorn/dependencies/9.11.1/*'
engine='build/nashorn/dist/nashorn.jar'
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$host;$engine" -Dengine.version=15.11.2 bench.ImportProfile

# 独立插件模式由子加载器加载引擎
java -Xms512m -Xmx512m -XX:+UseG1GC -cp "$host" -Dengine.version=15.11.2 \
    -Dimport.plugin.jar="$engine" bench.ImportProfile
java -cp "$host" -Dengine.version=15.11.2 -Dimport.plugin.jar="$engine" \
    org.openjdk.jmh.Main -foe true -prof gc -f 4 -wi 10 -w 800ms -i 9 -r 500ms '.*[.]importerMiss64$'

# JDK 8 常规类路径，扩展类、重载、Java 回调和导入
java -cp "$host;$engine" -Dengine.version=15.11.2 org.openjdk.jmh.Main -foe true -prof gc \
    -f 4 -wi 10 -w 800ms -i 9 -r 500ms '.*[.](scriptExtensionClass|scriptExtensionOverloaded|extensionClass|importerMiss64|importerCallback64)$'

# 单独记录 JDK 8 单参脚本回调的编译事件，每个进程使用不同的日志文件
java -cp "$host;$engine" -Dengine.version=15.11.2 org.openjdk.jmh.Main -foe true -prof gc \
    -f 1 -wi 8 -w 600ms -i 7 -r 400ms -jvmArgsPrepend -XX:+UnlockDiagnosticVMOptions \
    -jvmArgsPrepend -XX:+LogCompilation -jvmArgsPrepend -XX:LogFile=extension-%p.xml '.*[.]scriptExtensionClass$'
```

`ConversionAllocation` 默认每行是 128 次操作的字节总数，已扣除分配计数器自身开销。应用类和插件类分别从 `Object` 及 `Serializable` 转换。`custom=true` 表示安装了返回空结果的转换器工厂。导入探针检查两种名称的查询次数，以纳秒报告整批脚本和委托给实际加载器的耗时。用 JMH 测固定导入集合时，在 Java 命令中加入 `-Dnashorn.args=--cache-import-misses`，不要对检查动态查询次数的探针启用该选项。

报告中的多进程对照每次使用 `-f 1`，按轮次切换版本的执行顺序。上面的多 fork 命令便于复测单个版本。

编译日志中筛选 `compiler='C2'` 且 `compile_kind` 非 `osr` 的 `nmethod`，按 `compile_id` 关联 `task`。脚本循环取生成脚本的 `L:1` 方法，回调取任务内包含 `inc` 的方法。分别统计 `inline_success` 和 `inline_fail`，运行时退优化只统计有 `thread` 属性且属于这些编译 ID 的 `uncommon_trap`。编译日志与逃逸分析开关仅用于单独诊断。

## 15.11.1 复跑

先按上文用 JDK 21 构建引擎和基准。下面用 Windows Git Bash 编译私有 Dynalink 基准。复测旧主线时，在基准副本中将两个源文件的 `org.openjdk.nashorn.internal.dynalink` 换成 `jdk.dynalink`，用 `--release 11` 编译到另一个目录，运行时也要改用对应的 JAR 和 `linker.class`。JDK 11 的直接链接器基准额外传入 `--limit-modules java.se,jdk.dynalink,jdk.unsupported,jdk.management`。

```bash
mvn -B -ntp -f test/performance/pom.xml org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies -DincludeScope=compile
cp='build/perf/harness/dependency/*;build/nashorn/dist/nashorn.jar;build/nashorn/dependencies/9.11.1/*'
javac --release 8 -cp "$cp" -d build/perf/converters -processor org.openjdk.jmh.generators.BenchmarkProcessor \
    test/performance/dynalink/{LinkBenchmark,PluginCastBenchmark}.java

# 切换到待测 JDK 后运行
java -cp "build/perf/converters;$cp" -Dlinker.class=org.openjdk.nashorn.internal.dynalink.DynamicLinker \
    org.openjdk.jmh.Main -prof gc -f 3 -wi 7 -w 400ms -i 7 -r 350ms '^bench[.].+[.].*(Cast|Upcast).*'
python test/performance/measure.py 4f46e7ad working --third d91db3c1 \
    '^bench[.].+[.](callSuper|callSuperManyGlobals|evalCompiled|evalScalar)$' -f 3 -wi 7 -w 400ms -i 7 -r 350ms

# 在 JDK 8 记录固定工作量的时间线，输出累计执行次数、ns/次和 B/次
java -cp "build/perf/harness/classes;$cp" -Xms512m -Xmx512m -XX:+UseG1GC \
    -XX:+UnlockDiagnosticVMOptions -XX:+LogCompilation -XX:LogFile=build/perf/compiled8.xml \
    bench.CompiledAllocation timeline
```

三方复测需要事先准备 `4f46e7ad` 和 `d91db3c1` 快照。在 JDK 8 上将旧主线换成 `d91db3c1-java8`。上面的命令方便独立复测，报告中的三轮先轮换版本顺序，每轮每项用一个新 JVM。比较匿名类开关时增加 `-Dnashorn.args=--anonymous-classes=false` 并更换日志名。只统计运行时带有 `thread` 属性、原因是 `unloaded` 且首个 `jvms` 帧为 `:getObject$array` 的 `uncommon_trap`，避免把编译计划也算成实际退优化。

## CompiledScript 重复执行专项

使用 JDK 21，从仓库根目录在 Git Bash 中执行。已有快照的哈希从 prepare.sh 参数中去掉，全部已有时仍需无参运行一次以编译新增的 JMH 类。

```bash
bash test/performance/prepare.sh 386bda08 0c3f1258 17db2347 7a397c7d 6c750c8a caa0fef5 3ed9bc64
python test/performance/compiled.py build/perf/compiled.csv 386bda08 3ed9bc64 caa0fef5 6c750c8a 7a397c7d 17db2347 0c3f1258
# 从仓库内的原始迭代数据重新汇总
python test/performance/compiled.py test/performance/results/compiled.csv
```

按参数顺序、逆序各跑一轮，之后分别轮转队列约三分之一和三分之二，再分别正反各跑一轮。每版每场景 6 个独立 JVM，每个 JVM 预热 8 × 600 ms、测量 6 × 400 ms。先取每个 JVM 内各指标的中位数，再取 6 个 JVM 的中位数。日志和 JSON 在 `build/perf/compiled/`，重跑时会覆盖同名文件。

单上下文沿用 evalCompiled。rotateContexts 在单线程内循环切换 4 个预先创建的 ScriptContext。sharedScript 用 4 个线程共享同一个引擎和 CompiledScript，每个线程固定一个独立的 ScriptContext。两个新增场景都使用 4 个不同于编译时全局对象的绑定，每次执行校验各自的 seed 运算结果。跨场景的绝对差异也包含返回值校验、上下文选择及引擎路径差异，适合按场景分别比较版本。

本机 Windows 补测只将测量进程及子进程限制在逻辑处理器 4、6、8、10、12、14，分别对应六个不同的性能核。其他机器需根据实际拓扑调整掩码。该限制不独占核心，也可能改变 JVM 选择的 GC 工作线程数。

```bash
python -c 'import ctypes as c, runpy, sys
if not c.windll.kernel32.SetProcessAffinityMask(c.c_void_p(-1), c.c_size_t(0x5550)):
    raise c.WinError()
sys.argv = sys.argv[1:]
runpy.run_path(sys.argv[0], run_name="__main__")' test/performance/compiled.py build/perf/compiled-pcores.csv 386bda08 3ed9bc64 caa0fef5

# 更短间隔的交替对照，同样使用本机六个性能核
python -B -c 'import ctypes as c, runpy, sys
if not c.windll.kernel32.SetProcessAffinityMask(c.c_void_p(-1), c.c_size_t(0x5550)):
    raise c.WinError()
sys.argv = sys.argv[1:]
sys.path.insert(0, "test/performance")
runpy.run_path(sys.argv[0], run_name="__main__")' test/performance/alternate.py build/perf/compiled-alternate.csv
python -B test/performance/alternate.py --summary test/performance/results/compiled-alternate.csv

# 单独采样 15.7.8 的分配栈
cd build/perf
d=3ed9bc64/build/nashorn
"$JAVA_HOME/bin/java" -Dengine.version=15.7.8 \
    -cp "harness/classes;harness/dependency/*;$d/dist/nashorn.jar;$d/dependencies/9.11.1/*" \
    org.openjdk.jmh.Main -foe true -prof gc -prof jfr:dir=eval-jfr -wi 7 -w 600ms -i 5 -r 400ms -f 1 '.*(evalCompiled|rotateContexts|sharedScript)$'
for f in eval-jfr/*/profile.jfr; do
    "$JAVA_HOME/bin/jfr" print --events jdk.ObjectAllocationSample --stack-depth 16 "$f" >"$f.txt"
done
cd ../..
```

## 15.7.10 复跑

上游与修复前快照分别为 `386bda08` 和 `f7fa053c`。用 prepare.sh 构建缺少的快照，若两者已有则无参运行一次更新 JMH。以下命令针对本机 Windows 的性能核布局，其他机器需按实际拓扑修改掩码或直接运行 measure.py。指定迭代时长，使 4 线程共享脚本和单线程切换上下文也采用相同测量窗口。

```bash
ant -f make/nashorn/build.xml jar
export PYTHONUTF8=1
run_benchmark_pcores() {
    python -B -c 'import ctypes as c, runpy, sys
if not c.windll.kernel32.SetProcessAffinityMask(c.c_void_p(-1), c.c_size_t(0x5550)):
    raise c.WinError()
sys.argv = sys.argv[1:]
runpy.run_path(sys.argv[0], run_name="__main__")' test/performance/measure.py "$@"
}
run_benchmark_pcores 386bda08 f7fa053c --third working --footprint >build/perf/compat-footprint.csv
run_benchmark_pcores 386bda08 f7fa053c --third working -wi 4 -w 400ms -i 5 -r 400ms
python test/performance/summary.py build/perf/compat.csv 386bda08 f7fa053c working

# 修复前后专项，增加独立 JVM 数量和预热时间
run_benchmark_pcores f7fa053c working '.*(compileCached|compileUnique|sharedScript|dense256|objectLiteral|primitiveJavaMember|evalCompiled|primitiveGetter|primitiveMissing|listRemove)$' -f 2 -wi 6 -w 500ms -i 6 -r 400ms
python test/performance/summary.py build/perf/compat-control.csv f7fa053c working
```

## 15.7.13 复跑

使用 JDK 21 和 Git Bash。首次准备上游 15.7 与优化前 15.7.11 的快照，已有快照的哈希从命令中去掉。按上节定义 `run_benchmark_pcores`，其他机器可直接替换为 `python test/performance/measure.py`。以下命令以当前工作区的 15.7.13 为优化后版本。

```bash
ant -f make/nashorn/build.xml jar
bash test/performance/prepare.sh 386bda08 07a61d03
d=build/adapter-fix
mkdir -p "$d/samples"
cp='build/perf/harness/classes;build/perf/harness/dependency/*;build/nashorn/dist/nashorn.jar;build/nashorn/dependencies/9.11.1/*'
java -cp "$cp" org.openjdk.jmh.Main -l | awk -F. '/^bench\./ {print $NF}' >"$d/cases.txt"
for name in callSuper callCachedSuper callBoundSuper callSuperPrefix $(grep -vE '^call(Super|CachedSuper|BoundSuper|SuperPrefix)$' "$d/cases.txt"); do
    run_benchmark_pcores 386bda08 07a61d03 --third working ".*\\.$name$" -wi 4 -w 400ms -i 5 -r 400ms
    python test/performance/summary.py "$d/samples/$name.csv" 386bda08 07a61d03 working
done
awk 'FNR==1 && NR!=1 {next} {print}' "$d"/samples/*.csv >"$d/super.csv"
python test/performance/summary.py "$d/super.csv"
run_benchmark_pcores 386bda08 07a61d03 --third working --footprint >"$d/super-footprint.csv"
```

每项单独按 A、B、C、C、B、A 测量，再切换下一项。36 项的名称互不重复。每项先导出 CSV，下一项会覆盖 three-way 目录的 JSON 和日志。仅汇总已保存的数据可用 `python test/performance/summary.py test/performance/results/super.csv`。适配器元空间和 JFR 按[此前的命令](results/adapters.md#复跑)运行。元空间对照加入 07a61d03，JFR 分别使用 07a61d03 与 working 对应的类路径、版本号和独立输出目录。

以下复测调换版本顺序并延长预热。summary.py 此时以优化后版本为 A，报告统一以优化前为基准。

```bash
mkdir -p "$d/focus"
for name in callSam createSam createInterface rotateContexts compileCached listRemove objectLiteral; do
    run_benchmark_pcores working 07a61d03 ".*\\.$name$" -wi 6 -w 500ms -i 6 -r 400ms
    python test/performance/summary.py "$d/focus/$name.csv" working 07a61d03
done
awk 'FNR==1 && NR!=1 {next} {print}' "$d"/focus/*.csv >"$d/super-focus.csv"
```

## 15.7.15 复跑

沿用 [15.7.13 的三版本命令](#15713-复跑)，工作区构建 15.7.15。把修复前快照 `07a61d03` 换成 `7b03fec2`，输出目录改为 `build/adapter-p1`，结果文件名前缀由 `super` 换成 `dispatch`。JMH 会列出 39 项，全部运行即可。复测时把上一节的用例列表换为 [复测数据](results/dispatch-focus.csv) 第一列中的不同用例名。

新增的 `callDefault` 直接调用适配器继承的子接口默认方法，`callDefaultSuper` 经 JS 覆盖方法调用 `Java.super(obj).applyAsInt(x)`。父接口返回 x − 1，子接口返回 x + 1。三个版本都传入子接口再传父接口，计时前验证结果。反向传参的正确性由 [JavaAdapterTest](../relocation/README.md#15714-与-15715-适配器回归) 检查。

`createFreshType` 在每次操作中用独立类加载器重新定义子接口，写入脚本引擎后执行已编译脚本，生成适配器并实例化。它覆盖首次收集方法、选择默认实现和检查密封类型的路径。原有 `createFreshClass` 为同一类型反复生成类，可以复用类型组合对应的适配器元数据。

## 如何解读

- 双版本顺序为 A、B、B、A。每轮每项单独启动 JVM，单线程、G1、固定 512 MiB 堆，预热 4 × 400 ms，测量 5 × 400 ms。JMH 使用 AverageTime 和 gc profiler。不要同时运行其他压测或构建。
- 表中每项取两轮共 10 个迭代均值的中位数。时间变化为 B/A − 1，正值代表更慢。B2/A1 与 B3/A4 列分别使用相邻两轮各自的中位数计算变化。两组方向相反时，优先增加独立 JVM 数量。10 个迭代并非 10 个独立进程。
- B/op 是单位操作新分配的堆字节数，不能据此推断泄漏或最大驻留内存。CompiledFootprint 先编译 512 个不同脚本预热，在强引用保留额外 1,024 个编译结果前后各请求 GC 并读取堆及 Metaspace 用量。脚本不执行，包含引擎缓存和 JVM 自身变化，适合比较量级。

| 用例 | 单次操作 |
|---|---|
| compileUnique | 同一引擎编译带新数字后缀的 ES5 小脚本，包含源码拼接、数组字面量和函数，不执行 |
| compileCached | 重复编译完全相同的源码，允许引擎命中默认缓存 |
| evalCompiled | 重复执行已编译的数组构造及加法脚本，含一次 JSR-223 eval |
| javaCall | JS 循环调用同一 Java 实例的 add(int,int)，允许 JIT 内联 |
| objectLiteral | 新建有两个字段的对象并写入已有数组，确保对象逃逸 |
| primitiveGetter | 读取 String.prototype 上的自定义 getter |
| primitiveMissing | 读取字符串上不存在的固定名称属性并检查结果为 undefined |
| primitiveJavaMember | 通过字符串调用 Java 的 hashCode() |
| dense256 / dense4096 | JS 整数数组通过 Java.to 转为 int[] |
| oneHole256 | 从稠密整数数组删除下标 64，再测 Java.to |
| twoHoles256 / twoHoles4096 | 删除下标 64 和 192，再测 Java.to |
| fromJava256 | 通过 Java.from 复制 Java int[] 到 JS 数组 |
| listRemove | Java 对四元素 JS 列表视图删除尾元素后加回，计为一对操作 |

javaCall、objectLiteral 和三项 primitive 基准每次 eval 循环 128 次，JMH 已按单次循环折算，包含循环成本。数组转换计整次 eval，输入准备和删除操作不计时。两端都在测量前校验输出。含空位的输入使用整数底层存储，确保旧版也能返回相同结果，不把旧版抛异常的场景计入速度比较。
