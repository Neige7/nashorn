# Java 互操作与包重定位验证

从仓库根目录运行。实测环境为 Windows、JDK 21、Ant 1.10.15、Maven 3.9.10、Gradle 8.14.3。请统一设置 JAVA_HOME。使用 JDK 21 可避免 JDK 11 内置的 Nashorn 参与引擎发现。

```sh
ant -f make/nashorn/build.xml jar
mvn -f test/relocation/maven/pom.xml package
gradle -p test/relocation/gradle shadowJar
ant -k -f test/relocation/build.xml verify
```

前两种打包工具都直接读取本仓库的 `build/nashorn/dist/nashorn.jar`。Maven Shade 和 Gradle Shadow 将 `org.openjdk.nashorn` 改为 `relocated.engine`，并改写服务提供者声明。ASM 保持外部依赖。每次引擎变化后都要重新打包。

最后一步分别启动独立的 TestNG JVM，类路径只包含一份引擎、测试类、ASM 和测试依赖。Ant 在构建目录中替换原测试副本里的包引用，包括内嵌 JS，复制脚本资源和测试专用 Dynalink 服务。原测试源码和断言保持不变。只重跑一组时，将 `verify` 换为 `baseline`、`maven` 或 `gradle`。使用 `-k` 可让其他组在某一组失败后继续执行。

每组的 HTML 和 XML 报告位于 `build/relocation/<组名>/reports/`。下表的数字为 TestNG 方法执行数，不代表断言数量或分支覆盖率。

## 首次验证结果

在提交 `0c3f1258` 上，原 JAR 的 TestNG 结果为 353 项、0 失败，Maven 和 Gradle 分别为 353 项、29 失败。三组均有下文记录的两条子线程异常。两组重定位失败的方法完全一致，根因均为找不到 `org.openjdk.nashorn.internal.objects.NativeArray`。

检查两个产物的 CodeGenerator.class 后确认，PR #29 使用的 Compiler.OBJECTS_PACKAGE 是编译期常量，旧路径仍嵌在字符串拼接模板中。两个插件都已正确改写引擎服务声明，但没有改写这个模板。15.7.2 起，globalAllocateArray 使用 `methodDescriptor(NativeArray.class, type.getTypeClass())` 按实际类生成描述符。

## ScopeTest 异常排查

15.7.3 起，[ScopeTest](../nashorn/src/org/openjdk/nashorn/api/scripting/test/ScopeTest.java) 等待两个工作线程结束后向 TestNG 报告首个未捕获异常。仅启用异常传递时，原始引擎能复现以下两项失败。

- `multiThreadedAccessorTest` 在两个上下文中读取 `({}).foo`。一个原型保留 getter，另一个改成数据属性。对象字面量共用编译时属性布局，缓存的读取逻辑会把字符串当成 Accessors，反向还可能读出内部访问器对象。单线程交替执行同一个 CompiledScript 也能复现。现按实际 Object 原型复用对应的属性布局。
- `multiThreadedPrimitiveAccessorTest` 的 String.prototype.foo 默认不可删除，测试却期望读取 Object.prototype 上的新值。设置 configurable 并断言删除成功后，又复现了访问器为空的异常。原来的基本类型检查允许不同上下文复用同一个访问器读取逻辑，现额外检查当前原型身份。

两个用例都在并发验证前用同一编译结果依次读取原上下文、新上下文和原上下文，检查切换后的值。

## 复用的 28 个测试类

源码位于 [Java 成员访问](../nashorn/src/org/openjdk/nashorn/api/javaaccess/test/)、[脚本 API](../nashorn/src/org/openjdk/nashorn/api/scripting/test/)、[运行时](../nashorn/src/org/openjdk/nashorn/internal/runtime/test/) 和 [适配器](../nashorn/src/org/openjdk/nashorn/internal/runtime/linker/test/)。

| 原测试类 | 项数 | 已有验证 | 建议补充 |
| --- | ---: | --- | --- |
| BooleanAccessTest | 14 | 布尔值、包装类型、数组、静态及 final 字段、volatile 和 transient | 区分缺失属性、null 和 false |
| NumberAccessTest | 56 | 数值和字符字段、数组、静态和 final 组合 | 越界写入后的原值、NaN 和无穷大转换 |
| NumberBoxingTest | 28 | 七种包装类型的实例和静态字段 | 同一调用点交替写入 null 和不同数字类型 |
| StringAccessTest | 8 | 字符串字段和数组 | 代理对、空串与 null 往返 |
| ObjectAccessTest | 8 | Java 对象字段、对象数组 | 同名异加载器类型赋值、对象身份 |
| MethodAccessTest | 56 | 构造、静态与实例方法、重载、混合可变参数、嵌套回调、异常 | 真正的受检异常、泛型桥接方法、回调异常后的再次调用 |
| ArrayConversionTest | 7 | 一维与多维数组、布尔值、List、歧义及可变参数 | 稀疏数组、多维空行、错误元素的索引和异常 |
| ConsStringTest（javaaccess） | 3 | 拼接字符串传入 Java、镜像和对象数组 | 同一调用点交替使用 String 与拼接结果 |
| InvocableTest | 21 | 函数和方法调用、跨引擎拒绝、上下文切换、接口、默认方法、变参、异常 | 代理生命周期、跨线程回调时上下文恢复 |
| ScriptEngineTest | 38 | 工厂、eval、编译、跨上下文执行、参数、事件、输出和函数式接口 | 同一 CompiledScript 反复切换 Bindings、异常后重用 |
| ScopeTest | 29 | 多全局对象、Bindings、访问器、原型、递归 eval、并发读写和子线程异常传递 | 验证线程池复用后无残留 |
| MultipleEngineTest | 1 | 创建两个引擎并打印变量读取结果 | 断言第二个引擎不可见第一个的变量，双向测试 |
| ScriptObjectMirrorTest | 13 | 反射、构造、成员、缓冲区、转换、this 和解包 | 跨引擎传递嵌套镜像及身份一致性 |
| PluggableJSObjectTest | 7 | 命名与索引访问、调用、构造、迭代、内部对象隐藏 | 成员访问器抛错后的恢复 |
| JSONCompatibleTest | 4 | 对象、数组、深层包装与非包装路径 | 循环引用、共享子对象及修改可见性 |
| JDK_8068741_Test | 1 | 工厂生成调用表达式时的 null 参数 | 多参数及特殊字符 |
| JDK_8148140_Test | 2 | AbstractJSObject 直接调用和 apply 传参 | 无参数及显式 undefined |
| JDK_8169050_Test | 1 | Dynalink 自定义链接器将 for_each 映射到 forEach | 多链接器顺序及隔离 |
| JDK_8182996_Test | 2 | Long 的 typeof、原值和 Bindings 回读 | 将大整数边界脚本纳入重定位验证 |
| JavaAdapterTest | 10 | 接口适配、缺失实现、默认方法、返回值和集合适配 | 同名接口的加载器隔离、适配类卸载 |
| TrustedScriptEngineTest | 16 | 自定义加载器被调用、工厂选项、同名脚本、全局对象、ClassFilter | 双加载器同名类、缓存隔离与回收 |
| JDK_8078414_Test | 5 | 镜像可转换和不可转换的类型 | 多层容器中的转换边界 |
| JDK_8081015_Test | 4 | JS 数组转换到 Collection、Deque、List、Queue | Set 的显式转换契约、只读集合 |
| AddAndRemoveOnListAdapterOutsideOfJavaScriptContextTest | 6 | 离开 JS 上下文后增删、首尾操作和 splice | 迭代器修改及并发访问边界 |
| JDK_8186807_Test | 1 | JS 函数传给 JSObject 时包装为镜像 | 异常回调中的镜像和上下文恢复 |
| [DynamicLinkerFactoryTest](../nashorn/src/org/openjdk/dynalink/test/DynamicLinkerFactoryTest.java) | 2 | 通过 Dynalink 导出的链接器读取 JSObject 和镜像属性 | 在隔离加载器下发现服务 |
| JSTypeTest | 7 | 原始值识别、布尔、数值、字符串及有符号和无符号转换 | Java 自定义 Number 子类边界 |
| ContextTest | 3 | 内部上下文求值、编译错误和对象反射 | 嵌套调用抛错后恢复旧 Global |

## 原脚本和其他测试提供的补充覆盖

以下为源码审查，未计入上述 353 项。文件名相对 [script](../nashorn/script/)，省略 `.js` 扩展名。

| 场景 | 代表用例及验证内容 |
| --- | --- |
| 类解析 | basic/javaimporter、javainnerclasses、JDK-8017768 覆盖导入、内部类及点号和美元符号写法 |
| 重载选择 | basic/javasigcall、JDK-8049242、JDK-8011362、JDK-8026161、JDK-8058615、JDK-8171849 涉及显式签名、构造器、null、整数与浮点、拼接字符串、数组转换优先级 |
| JavaBean | basic/JDK-8068573、JDK-8134939 验证方括号调用 setter 和重载方法签名 |
| 数组与精度 | basic/javaarrayconversion、JDK-8144020 验证 Java.to/from、Long 极值及 long[] 无损往返，JDK-8059443 涉及空返回值拆箱 |
| 接口及继承 | sandbox/javaextend、basic/javaclassoverrides、JDK-8023630、JDK-8172006 涉及 final 限制、重载 SAM、类级覆盖、Java.super 和 List 参数 |
| 同步与加载器 | basic/JDK-8049086 包含 Java.synchronized，JDK-8158467 涉及空应用加载器 |
| 可变参数 | basic/JDK-8150218 使用 ArrayRunnableTest 验证 setter 和重载方法接收显式数组或单个函数 |
| 缓存 | CodeStoreAndPathTest 涉及路径、乐观模式、嵌套和拆分函数缓存，NoPersistenceCachingTest 涉及多上下文。仍需覆盖插件换代后对旧类型的引用 |
| 访问限制 | 另有 ClassFilterTest 覆盖 --no-java 和缓存路径。ScriptEngineSecurityTest 的 11 项在无 SecurityManager 时直接返回，本套件排除该类 |

## 优先补测与判读

1. **跟踪原型隔离。** 更换 Number 和 Boolean 原型的 getter，验证同一编译结果在多个全局对象间切换时的读取结果。
2. **补齐宿主边界。** [MethodAccessTest](../nashorn/src/org/openjdk/nashorn/api/javaaccess/test/MethodAccessTest.java) 的 accessMethodthrowsCheckedException 实际捕获 NumberFormatException，属于运行时异常。应使用声明抛出 IOException 的 Java 方法，同时断言 JS 捕获、Java 侧 cause 链和下一次执行。MultipleEngineTest 只有打印，不能证明隔离。
3. **验证插件生命周期。** 两个独立加载器加载同名类，分别验证 Java.type、方法重载及接口代理。释放引擎、脚本、代理、线程上下文加载器后，用引用队列和有限等待验证卸载。当前只确认了加载器被访问，未找到覆盖这条完整链路的断言。
4. **补充长期复用。** 对同一编译结果轮换不同宿主对象与 Bindings，混入异常、递归调用及线程池任务，断言返回类型、对象身份和全局状态。并发测试应区分独立引擎与共享引擎的支持范围。
