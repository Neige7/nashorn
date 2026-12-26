# 大量 Java 导入后的脚本与回调性能

## 适用场景

脚本初始化时导入一次，之后同一引擎反复执行预编译脚本或回调。大量包会放大**没有找到 Java 类**时的开销。已经解析的类会写入导入器或全局对象，后续访问通常不再查类。显式 `importClass` 在导入时直接写入全局属性，单独增加类的数量没有复现逐包查找。

- `with (imports)` 下的 `typeof optionalValue` 会先查询该名称，再查询 `__noSuchProperty__`。两次都找不到时，`JavaImporter` 对 64 个包做 128 次失败查找，顺序从最后导入的包开始。
- `importPackage` 注册全局 `__noSuchProperty__`，先按导入顺序逐包调用 `Java.type`，失败后才交给原来的处理函数。即便 `context` 最终存在于宿主环境，类查找照样会执行。`Java.type` 还会把点逐个替换成美元符，尝试内部类名。用计数加载器观察本次基准的 64 个包，读取一次 `context` 共尝试 252 次。次数随包名层级变化。
- 即使只使用 `importClass`，加载兼容脚本时也会安装同一个全局处理函数。原来的 `for ... in` 会为枚举空包列表分配内存，按下标遍历可消除这部分分配。

## 如何选择

**固定类路径**的引擎可在创建时显式开启缓存。已有其他选项时，向原参数数组追加这一项即可。

```java
ScriptEngine engine = new NashornScriptEngineFactory().getScriptEngine(
        new String[] {"--cache-import-misses"}, pluginClassLoader);
```

**运行中会加载新类**的引擎保持默认设置，也可显式传入 `--cache-import-misses=false`。两类引擎可以在同一 JVM 中共存。如果传入了 `ClassFilter`，即使开启选项也不会复用查找失败的结果，以便重新检查过滤规则。

每个 `JavaImporter` 实例有 256 个槽，哈希碰撞时比较完整名称并允许覆盖。`importPackage` 在兼容脚本的闭包中保留至多 256 条记录，追加包会使旧记录失效。它只记录所有候选都抛出 `ClassNotFoundException` 的情况。替换 `Java.type` 后会重新调用替代函数。显式调用 `Java.type` 始终按原逻辑查找。

缓存不会替代 JS 属性查找，也不会保存宿主变量的值或原 `__noSuchProperty__` 的返回值。首次查找、新名字和缓存淘汰后的查找仍需扫描。固定模式下若类路径发生变化，重新创建 `JavaImporter` 或重新调用 `importPackage` 可以触发对先前缺失名称的重试。已成功导入的类仍按原有属性规则保留。

## JDK 21.0.11+10 实测

三个配置按 A、B、C、C、B、A 的顺序运行。A 为修复前的 `547ab0f6`，B 为修改后的默认设置，C 为同一份 JAR 开启 `--cache-import-misses`。[原始迭代数据](imports.csv)包含 78 个独立 JVM 的 390 条样本。

| 用例 | A ns/op | B ns/op | C ns/op | A B/op | B B/op | C B/op |
|---|---:|---:|---:|---:|---:|---:|
| importerMiss1 | 6,799 | 7,047 | 97.56 | 2,096 | 2,108 | 236 |
| importerMiss64 | 645,401 | 600,426 | 108.42 | 123,363 | 123,363 | 224 |
| importerCallback64 | 634,543 | 681,394 | 94.75 | 123,363 | 123,364 | 200 |
| importerHit64 | 41.87 | 40.29 | 41.56 | 64 | 64 | 64 |
| importerClassMiss64 | 420.61 | 469.40 | 101.30 | 224 | 224 | 248 |
| importPackageMiss1 | 20,228 | 19,055 | 99.80 | 8,696 | 6,624 | 136 |
| importPackageMiss64 | 2,016,827 | 2,183,818 | 96.35 | 536,514 | 525,429 | 136 |
| importPackageCallback64 | 1,987,533 | 1,981,197 | 104.06 | 536,513 | 525,405 | 112 |
| importPackageContext64 | 2,014,544 | 1,921,517 | 74.63 | 354,523 | 343,452 | 88 |
| importPackageHit64 | 51.82 | 53.91 | 52.77 | 64 | 64 | 64 |
| importClassMiss1 | 493.32 | 80.99 | 79.43 | 1,808 | 112 | 112 |
| importClassMiss64 | 488.03 | 84.81 | 82.43 | 1,808 | 112 | 112 |
| importClassHit64 | 49.95 | 49.06 | 51.66 | 64 | 64 | 64 |

结果只代表这些短脚本的单次操作。实际回调还有业务逻辑，整体收益取决于每次回调重复查找了几个缺失名称。开启选项会给每个 `JavaImporter` 增加一个存放 256 个引用的数组。只传入显式类时，原路径没有逐包加载的异常开销，本组 `importerClassMiss64` 的分配量反而增加了 24 B/op。

### 默认模式复测

主测中 B 比 A 慢 7% 以上的三项另做了[独立复测](imports-focus.csv)。使用相同顺序，Windows 进程亲和掩码为 `0x5550`，预热 6 × 500 ms，测量 6 × 400 ms。每组每项取两个独立 JVM 共 12 次测量的中位数。

| 用例 | 主测 B/A 变化 | 复测 B/A 变化 | 复测 A ns/op | 复测 B ns/op | 复测 C ns/op |
|---|---:|---:|---:|---:|---:|
| importPackageMiss64 | +8.3% | −24.4% | 2,801,465 | 2,117,935 | 111.21 |
| importerCallback64 | +7.4% | +1.3% | 756,645 | 766,746 | 101.18 |
| importerClassMiss64 | +11.6% | −11.0% | 487.07 | 433.73 | 108.90 |

两项变化方向反转。第三项差距缩小至 1.3%。本次没有观察到默认模式下稳定的大幅退化，但不能排除小幅差异。复测的 `importerClassMiss64` 在 B、C 两组都为 224 B/op，主测中的额外分配也没有稳定复现。

## 正确性检查

[ScriptEngineTest](../../nashorn/src/org/openjdk/nashorn/api/scripting/test/ScriptEngineTest.java) 新增 5 项，使用计数加载器验证同名重复查询不再尝试加载，覆盖脚本和回调、新增绑定与导入器属性、包顺序和追加包、同名类、内部类、原有缺失属性钩子、运行时异常重试、替换解析函数、上下文切换、动态类加载和可变过滤规则。JDK 11、16、17、21、25 分别通过全部新增测试。

JDK 21 的完整测试在 Windows 使用 LF 源码副本，将副本中两处模块路径分隔符调整为分号。悲观和乐观模式各 1,754 项通过。原 JAR、Maven Shade、Gradle Shadow 各 409 项通过。兼容脚本增加代码后，原有类过滤测试的两处错误行号已同步，保留异常类型、消息与结果断言。

## 复跑

在仓库根目录使用 Git Bash 和 JDK 21。首次运行用 `bash test/performance/prepare.sh 547ab0f6` 建立基线快照。已有该快照时只执行不带参数的 `bash test/performance/prepare.sh` 更新基准工具。

```bash
ant -f make/nashorn/build.xml jar
python test/performance/measure.py 547ab0f6 working --third working+cache-import-misses '.*ImportBenchmark.*'
python test/performance/summary.py build/perf/imports.csv 547ab0f6 working working+cache-import-misses
```

复测时按 [15.7.13 的复跑说明](../README.md#15713-复跑) 使用 `run_benchmark_pcores`，筛选表达式改为 `'.*(importerClassMiss64|importerCallback64|importPackageMiss64)$'`，追加 `-wi 6 -w 500ms -i 6 -r 400ms`，先保存主测 CSV。

[ImportBenchmark](../src/main/java/bench/ImportBenchmark.java) 采用 JDK 21 已加载模块中按字典序排列的前 63 个非 `java.util` 的 `java.*` 包，加上 `java.util`。按类导入时使用 64 个 `java.util` 类。单个导入只使用 `java.util` 或 `HashMap`。目标类排在两种包查找顺序的末尾。初始化和首次解析在计时前完成，且校验执行结果。

每次操作执行一次 `CompiledScript.eval()`，回调用例执行一次 `Invocable.invokeFunction("read")`。Miss 和 Callback 都检查 `typeof optionalValue === 'undefined'`，Hit 比较 `HashMap === java.util.HashMap`，Context 核对当前脚本上下文身份。每组每项使用两个独立 JVM，单线程、G1、512 MiB 堆，预热 4 × 400 ms，测量 5 × 400 ms。取每组 10 次测量的中位数。B/op 是每次操作新分配的堆内存。
