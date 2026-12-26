# JS 实现 Java 接口与扩展类

常规接口回调、抽象类和具体类扩展可以用于宿主集成。需要关注构造阶段访问尚未就绪的 JS 实现、多个接口同签名方法的分派和异常契约。两处明显的性能开销来自重复生成类和反复查找父类方法，上游同样存在。19 个 JMH 场景和闭包交替测试未确认本版有稳定的大幅退化。测试限于 JDK 21 和下述负载，未测真实插件并发调用的尾延迟。

## 功能验证

[JavaAdapterTest](../../nashorn/src/org/openjdk/nashorn/internal/runtime/linker/test/JavaAdapterTest.java) 由 10 项增加到 20 项。上游原版通过全部 20 项。本版原包、Maven Shade 和 Gradle Shadow 各通过 393 项，均无失败和跳过。[覆盖范围及复现步骤](../../relocation/README.md#js-实现-java-接口与扩展类)

本版自带的完整测试在非乐观、乐观模式下各通过 1,738 项，均无失败和跳过，包含 javaextend、javaclassoverrides、JDK-8023630 和 JDK-8172006 等脚本。两套完整测试与互操作测试存在重叠。Windows 下在临时目录解出 Git 的 LF 版本，复制新增的 Java 测试，只将构建副本的两处测试模块路径分隔符改为分号。运行 Ant 的 test-pessimistic 与 test-optimistic，未引入外部测试集。JavaAdapterTest 沿用自身的 `-ot=false` 配置。

[AdapterDiagnostics](../../relocation/AdapterDiagnostics.java) 独立运行，保留实际返回值和异常类型。上游和本版三种打包方式的结果一致。以下问题不计入常规测试的通过数。

| 优先级 | 场景及复现结果 | 原因及影响 |
|---|---|---|
| P0 | 父类在初始化期间调用 toString，实例级适配器无论是否提供 toString 都抛出 NullPointerException | [生成器](../../../src/org.openjdk.nashorn/share/classes/org/openjdk/nashorn/internal/runtime/linker/JavaAdapterBytecodeGenerator.java#L703) 在检查委托是否为空前就调用 hasOwnToString。普通具体方法此时能回退父类。类级覆盖的对照返回 js |
| P0 | 同时实现 Checked.run() throws IOException 和 Runnable.run()。宿主抛出 IOException，经 JS 回调从 Runnable.run() 直接逸出。交换接口顺序得到 RuntimeException，cause 为 IOException | [方法收集](../../../src/org.openjdk.nashorn/share/classes/org/openjdk/nashorn/internal/runtime/linker/JavaAdapterBytecodeGenerator.java#L1077) 对相同签名保留先遇到的声明。[异常处理](../../../src/org.openjdk.nashorn/share/classes/org/openjdk/nashorn/internal/runtime/linker/JavaAdapterBytecodeGenerator.java#L626) 只使用该声明的异常列表。只捕获 RuntimeException 的宿主可能漏掉失败 |
| P1 | 子接口覆盖父接口的默认方法。原生 Java 两个对照都返回 child。传入 Parent、Child 或传入实现 Parent 的 Base 和 Child 时返回 parent，传入 Child、Parent 或只传 Child 返回 child | 相同签名的选择依赖遍历顺序，未选中更具体的默认实现。可省略冗余的父接口或显式覆盖方法 |
| P1 | JDK 21 中扩展 sealed 接口 ConstantDesc 抛出 IncompatibleClassChangeError。扩展 final 类 String 得到封装 TypeError 的 ScriptException | 两者都无法合法扩展。sealed 失败暴露 JVM 链接错误，只捕获 Exception 无法处理 |

**构造期限制**　父类初始化期间调用抽象方法时，实例级委托尚未安装，也没有父类实现可回退，实测抛出 UnsupportedOperationException。相同逻辑改为类级覆盖返回 9。类级委托会被多个实例共享，不能直接替代需要独立状态的实现。

## 热路径建议

- 将 `Java.extend(Base)` 提到循环外，按需 `new Ext(impl)`。需要独立状态时，每个实例传入各自的实现对象。需要共享类级实现时保留 `Java.extend(Base, impl)` 的返回值。按[接口约定](../../../src/org.openjdk.nashorn/share/classes/org/openjdk/nashorn/internal/objects/NativeJava.java#L637)，后者每次调用都生成新类。
- 从 Java 侧使用 `Invocable.getInterface` 时保留得到的适配器。动态替换同一个 JS 实现对象上的方法后，已有适配器会看到新实现。
- 频繁调用父类方法时，构造完成后按实例保存绑定的方法。例如以下写法只做一次查找。绑定对象会引用原实例，应与实例一起释放。

```js
function make() {
    var obj = new Ext({ applyAsInt: function (x) { return parentApply(x) } })
    var parentApply = Java.super(obj).applyAsInt
    return obj
}
```

仅缓存 `Java.super(obj)` 时，每次读取方法仍会[创建新的绑定](../../../src/org.openjdk.nashorn/share/classes/org/openjdk/nashorn/internal/runtime/linker/JavaSuperAdapterLinker.java#L169)。[BoundCallableLinker](../../../src/org.openjdk.nashorn/share/classes/org/openjdk/nashorn/internal/runtime/linker/BoundCallableLinker.java#L128) 按绑定对象身份检查调用点。单独对本版 callSuper 采集 JFR，工作线程有 413 个分配样本，记录中 406 个栈出现 DynamicLinker.relink，123 个栈出现 BoundCallableLinker.getGuardedInvocation。这些采样栈可能重叠，样本数不代表分配字节占比。

## 测量方式

比较上游 Nashorn 15.7（`386bda08`）和本项目 15.7.10（`2e79fdd9`，CSV 中为 working）。引擎源码未改动。Windows、Temurin 21.0.11+10、ASM 9.11.1、JMH 1.37、单线程、G1、固定 512 MiB 堆，测量进程限定在本机六个性能核上。每个场景各自启动 JVM，前两组按上游、本版、本版、上游顺序测量。两轮正式迭代均值取中位数。B/op 是每次操作的堆分配量，表中的 0 表示低于显示精度。

[基准代码](../src/main/java/bench/AdapterBenchmark.java) 使用 IntUnaryOperator，调用前校验运算结果。单对象回调由 Java 直接传入变化的 int 参数，输出为输入加一。原生 Java 对照允许 JIT 内联。轮换测试通过同一调用点依次访问 16 个对象，每个对象加上各自的常量。创建基准复用 JS 函数和实现对象，除 getInterface 外均含一次 CompiledScript.eval，evalExisting 只取现成实例。创建和调用分别计时，未计入启动引擎、编译脚本或首次调用的延迟。

### 单实例回调与创建

[第一组数据](adapters.csv) 每个进程预热 4 × 400 ms，测量 5 × 400 ms。调用方法在 Java 端都具有相同的 int 入参和返回类型。

| JMH 用例 | 操作 | 上游 ns/op | 本版 ns/op | 上游 / 本版 B/op |
|---|---|---:|---:|---:|
| callJava | 原生 Java 实现 | 0.49 | 0.51 | 0 / 0 |
| callSam | 单抽象方法接口，JS 函数 | 27.52 | 27.05 | 0 / 0 |
| callObject | 接口，JS 对象 | 27.27 | 25.58 | 0 / 0 |
| callInterface | 已有 getInterface 适配器 | 25.81 | 27.44 | 0 / 0 |
| callInstance | 子类，实例级覆盖 | 26.80 | 28.87 | 0 / 0 |
| callShared | 子类，类级覆盖 | 33.06 | 24.13 | 0 / 0 |
| callSuper | 每次执行 Java.super(obj).applyAsInt(x) | 5,388.02 | 3,880.60 | 7,988 / 8,028 |
| callCachedSuper | 缓存 Java.super(obj)，每次查找方法 | 4,445.31 | 4,838.72 | 8,072 / 7,992 |
| evalExisting | 取已有适配器，含 eval | 64.36 | 48.45 | 64 / 64 |
| createSam | 使用已有 JS 函数实现接口 | 77.47 | 70.36 | 144 / 144 |
| createObject | 使用已有 JS 对象实现接口 | 74.36 | 69.20 | 144 / 144 |
| createInterface | Java 侧 getInterface，传入已有镜像 | 522.00 | 502.27 | 1,848 / 1,836 |
| createInstance | 已有扩展类，传入已有 JS 对象 | 73.81 | 51.64 | 136 / 136 |
| createShared | 实例化已有类级覆盖的扩展类 | 65.78 | 79.41 | 80 / 80 |
| createFreshClass | 每次执行 Java.extend(Base.static, impl) 并实例化 | 270,748.97 | 179,654.73 | 19,148 / 19,121 |

本版每次重新生成扩展类约 180 µs，约为预先保存类后实例化的 2,260 倍。直接调用已创建适配器约 24–29 ns，重复 getInterface 则约 502 ns。各场景使用独立进程，不能用相减精确推导构造器自身的耗时。

### 父类调用与轮换回调

[第二组数据](adapters-focus.csv) 每个进程预热 5 × 500 ms，测量 6 × 400 ms。类名和函数签名保持不变，callClosures 的闭包来自同一个工厂，callScripts 分别编译 16 段不同源码。

| JMH 用例 | 操作 | 上游 ns/op | 本版 ns/op | 上游 / 本版 B/op |
|---|---|---:|---:|---:|
| callSam | 固定单一回调 | 30.62 | 39.51 | 0 / 0 |
| callClosures | 轮换 16 个闭包 | 36.32 | 41.00 | 32 / 32 |
| callScripts | 轮换 16 个不同脚本的回调 | 49.49 | 53.62 | 80 / 80 |
| callSuper | 重复查找父类方法 | 6,429.51 | 6,895.38 | 8,088 / 8,088 |
| callBoundSuper | 按实例保存 Java.super(obj).applyAsInt | 31.64 | 40.19 | 0 / 0 |
| callSuperPrefix | 直接调用 obj.super$applyAsInt(x) | 42.63 | 39.65 | 0 / 0 |
| createInstance | 实例级覆盖 | 66.98 | 83.05 | 136 / 136 |
| createShared | 复用类级覆盖 | 80.12 | 76.81 | 80 / 80 |
| evalExisting | 取已有适配器 | 61.70 | 67.50 | 64 / 64 |

同一组测量中，保存父类方法把本版调用时间从约 6.90 µs 降至 40 ns。直接使用 super$ 前缀也消除了高额分配。轮换回调额外分配的 32 或 80 B/op 在两版相同，这一结果只适用于此处的 int 回调负载。

### 版本差异复核

前两组的相对耗时存在明显波动。callSam 从本版快 1.7% 变为慢 29.0%，createShared 从慢 20.7% 变为快 4.1%。[第三组数据](adapters-reverse.csv) 每次只跑一项，按本版、上游、上游、本版的顺序缩短相邻版本之间的间隔。每个进程预热 5 × 400 ms，测量 6 × 400 ms。表中统一使用本版相对上游的变化率，正数表示本版较慢。直接运行 summary.py 时该组以本版为 A，变化率方向相反。

| 用例 | 上游 ns/op | 本版 ns/op | 本版相对上游 | 上游 / 本版 B/op |
|---|---:|---:|---:|---:|
| callSam | 44.53 | 42.23 | −5.2% | 0 / 0 |
| callBoundSuper | 50.74 | 48.05 | −5.3% | 0 / 0 |
| callClosures | 35.60 | 44.34 | +24.6% | 32 / 32 |
| callScripts | 46.37 | 46.43 | +0.1% | 80 / 80 |
| callSuper | 5,497.59 | 5,600.83 | +1.9% | 7,988 / 8,088 |
| createInstance | 58.63 | 58.98 | +0.6% | 136 / 136 |
| createShared | 54.16 | 45.59 | −15.8% | 80 / 80 |

### 交替复测闭包

轮换 16 个闭包在后两组 JMH 中分别慢 12.9% 和 24.6%，分配量相同。为减少各版本运行时段的差异，另用[短批次对照](adapters-closures.csv)复测。6 对独立 JVM，每对交替启动两个版本，每批交换先后顺序。每个进程用同一工厂生成 16 个分别加 1 至 16 的 IntUnaryOperator 闭包。从 1,024 起连续传入整数，按低四位选择回调。每批循环 1,048,576 次并累加到 long，计时结束后校验总和。丢弃前 48 批，保留后 32 批。此组含循环和求和开销，适合组内比较。

| JVM 对 | 上游 ns/op | 本版 ns/op | 本版相对上游 |
|---|---:|---:|---:|
| 1 | 27.83 | 32.98 | +18.5% |
| 2 | 23.26 | 24.52 | +5.4% |
| 3 | 24.02 | 24.10 | +0.4% |
| 4 | 31.89 | 26.77 | −16.0% |
| 5 | 30.66 | 25.79 | −15.9% |
| 6 | 25.65 | 27.53 | +7.4% |

先取每个进程的中位数，再按版本取六个进程的中位数，上游为 26.74 ns，本版为 26.28 ns。按 192 对相邻批次逐一计算耗时变化再取中位数，本版慢 3.1%。大幅差距未能稳定复现，小幅变化仍无法排除。

## 元空间

[AdapterFootprint](../src/main/java/bench/AdapterFootprint.java) 在每种写法预热 256 次后，保留 1,024 个实例，再释放引用。每个阶段请求两次 GC 后记录相对基线的 Metaspace 已用字节。每版两个独立进程，含 JVM 自身活动。

| 版本 | 表达式 | 不同适配器类 | 持有时增量 B | 释放后增量 B |
|---|---|---:|---:|---:|
| 上游 | new Shared() | 1 | 39,328 / 44,336 | 39,328 / 44,336 |
| 本版 | new Shared() | 1 | 46,360 / 42,064 | 46,360 / 42,064 |
| 上游 | new (Java.extend(Base.static, impl))() | 1,024 | 6,401,608 / 6,400,912 | 69,888 / 69,064 |
| 本版 | new (Java.extend(Base.static, impl))() | 1,024 | 6,377,872 / 6,383,896 | 46,032 / 52,056 |

本版逐次生成类约增加 6.1 MiB 元空间，释放后大部分已回收。这个实验没有发现这些类被永久保留，不能推断真实插件卸载时的回收时间。

## 复跑

功能用例通过[互操作验证](../../relocation/README.md)运行。性能测试在仓库根目录运行，按[说明](../README.md#15710-复跑)定义 run_benchmark_pcores。其他机器可将该函数替换为 `python test/performance/measure.py`。已构建上游快照时，去掉 prepare.sh 的哈希参数。每轮先导出 CSV，下一轮会覆盖同名 JSON。

```bash
ant -f make/nashorn/build.xml jar
bash test/performance/prepare.sh 386bda08
run_benchmark_pcores 386bda08 working '.*AdapterBenchmark\.(callCachedSuper|callInstance|callInterface|callJava|callObject|callSam|callShared|callSuper|create.*|evalExisting)$'
python test/performance/summary.py build/perf/adapters.csv 386bda08 working
run_benchmark_pcores 386bda08 working '.*AdapterBenchmark\.(callBoundSuper|callSuperPrefix|callSuper|callSam|callClosures|callScripts|createShared|evalExisting|createInstance)$' -wi 5 -w 500ms -i 6 -r 400ms
python test/performance/summary.py build/perf/adapters-focus.csv 386bda08 working

mkdir -p build/adapters/reverse
for scenario in callSam callBoundSuper callClosures callScripts createInstance createShared callSuper; do
    run_benchmark_pcores working 386bda08 ".*AdapterBenchmark\.$scenario$" -wi 5 -w 400ms -i 6 -r 400ms
    python test/performance/summary.py "build/adapters/reverse/$scenario.csv" working 386bda08
done
awk 'FNR==1 && NR!=1 {next} {print}' build/adapters/reverse/*.csv > build/perf/adapters-reverse.csv

for dir in build/perf/386bda08 . . build/perf/386bda08; do
    java -Xms512m -Xmx512m -XX:+UseG1GC \
        -cp "build/perf/harness/classes;build/perf/harness/dependency/*;$dir/build/nashorn/dist/nashorn.jar;build/nashorn/dependencies/9.11.1/*" \
        bench.AdapterFootprint
done

java -Dengine.version=15.7.10 \
    -cp 'build/perf/harness/classes;build/perf/harness/dependency/*;build/nashorn/dist/nashorn.jar;build/nashorn/dependencies/9.11.1/*' \
    org.openjdk.jmh.Main -foe true -prof gc -prof jfr:dir=build/adapters/jfr \
    -wi 5 -w 500ms -i 4 -r 400ms -f 1 '.*AdapterBenchmark.callSuper$'
jfr print --events jdk.ObjectAllocationSample --stack-depth 24 build/adapters/jfr/*/profile.jfr
```
