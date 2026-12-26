# Nashorn Java 宿主性能基准

[15.7.8 基本类型 getter 和 List 分配分析](results/getter.md) · [15.7.7 数组和对象创建](results/optimized.md) · [15.7.5 基线和退化归因](results/README.md)

从仓库根目录运行，使用 Git Bash、JDK 21、Ant、Maven 和 Python 3.10+。设置 JAVA_HOME，确保 java、ant、mvn 和 python 可用。基准使用本地提交的归档，不切换分支，也不包含未提交的源码。JMH 1.37 的运行类路径只包含一份引擎和对应 ASM 9.11.1。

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
| dense256 / dense4096 | JS 整数数组通过 Java.to 转为 int[] |
| oneHole256 | 从稠密整数数组删除下标 64，再测 Java.to |
| twoHoles256 / twoHoles4096 | 删除下标 64 和 192，再测 Java.to |
| fromJava256 | 通过 Java.from 复制 Java int[] 到 JS 数组 |
| listRemove | Java 对四元素 JS 列表视图删除尾元素后加回，计为一对操作 |

javaCall、objectLiteral 和 primitiveGetter 每次 eval 循环 128 次，JMH 已按单次循环折算，包含循环成本。数组转换计整次 eval，输入准备和删除操作不计时。两端都在测量前校验输出。含空位的输入使用整数底层存储，确保旧版也能返回相同结果，不把旧版抛异常的场景计入速度比较。
