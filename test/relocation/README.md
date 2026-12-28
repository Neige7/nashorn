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

## 15.11.10 独立插件的 Class.static

`MultipleEngineTest.bundledClassStatic` 使用同一父加载器下的两个独立加载器分别加载待测 JAR。检查同一个 `String.class` 在各自引擎中的包装类型、动态下标、静态方法调用、同名插件类往返，以及切换线程上下文加载器后复用第一份编译脚本。`pluginUnload` 让宿主和插件都访问 `Class.static`，插件回收后再次执行宿主脚本。原包、Maven Shade 和 Gradle Shadow 共用这些断言。详见[复现与验证结果](../performance/results/class-static.md)。

## 15.11.9 插件类型转换

在原有的 `conversionsWithoutFactories` 中检查 `Object` 到基本类型、`void` 和独立加载器代理类的转换。验证对象身份、空值、错误类型抛出的 `ClassCastException`、失败后复用同一转换器，以及不同链接器之间的隔离。插件卸载测试将最后一次适配指向即将卸载的插件数组类。详见[单核转换与插件回收对照](../performance/results/plugin-cast.md)。

## 15.11.7 首次转换和混合来源

每组仍为 452 项。无自定义工厂时，用五种来源转换到同一目标类，再按相反顺序验证双向转换的签名、对象身份和原句柄复用。并发测试还会先占用首个反向位置，再让两个线程同时请求另一种来源的转换。插件卸载前会扩展两个方向的映射并复查 `Object` 句柄。详见[首次转换与创建对照](../performance/results/plain.md)。

## 15.11.6 插件类型转换缓存

每组仍为 452 项。扩展现有用例，验证自定义工厂拒绝转换后，先调用 `canConvert` 或先请求句柄都不会改变自动转换策略，两个线程同时请求同一插件的兜底转换时拿到同一句柄。卸载测试保留另一插件及其转换句柄，分别验证无工厂和 Nashorn 内置工厂的回收，还让独立引擎读取父加载器定义的宿主对象后再卸载。详见[插件转换和重链接对照](../performance/results/hits.md)。

## 15.11.5 新建工厂与多插件内存

每组 452 项。新增测试检查默认后备链接器停用、恢复和优先级变更后旧实例的行为，宿主类与本地类的缓存并发初始化，以及普通方法、重载方法和构造器的签名文本。两个线程还分别竞争初始化引擎加载器的首个和后续类型，核对转换句柄的类型和实例。服务发现测试也覆盖单个优先链接器搭配默认后备的配置。详见[工厂创建、并发加载和回收对照](../performance/results/fresh.md)。

## 15.11.4 自定义工厂和不稳定调用点

每组 449 项。新增测试检查更换优先和后备链接器后各实例的转换顺序、比较器选择、服务重新发现以及加载错误列表的隔离。已有测试增加并发首次查询 `canConvert`、调用点重置后独立复用回退句柄，以及宿主仍持有工厂和链接器时回收插件的检查。详见[创建和重链接对照](../performance/results/factory.md)。

## 15.11.3 链接器组合和类型对缓存

每组 447 项。新增测试检查链接器组合顺序、重设工厂后的旧链接器，以及自定义工厂拒绝转换后，双向缓存从一项增长到三项时的句柄复用、调用结果和工厂请求次数。插件卸载测试会在正反两个方向都放入第二个类型，验证缓存扩容后旧插件仍能回收。详见[链接器和插件对照](../performance/results/coldpair.md)。

## 15.11.2 首次转换与并发查找

每组 445 项。没有自定义转换器时，检查自动适配策略、强制转换与 `canConvert` 的区别，以及非法 `void` 参数的异常。两个线程同时创建同一对类型的转换器，检查回调能够并发进入、最终返回同一个句柄，且守卫命中和回退结果都正确。卸载测试增加了普通类型正反向转换和两个同名插件类之间的转换。详见[首次转换与插件回收对照](../performance/results/firstcast.md)。

## 15.11.1 转换器缓存、全局变量和数组字面量

每组 443 项。检查不同链接器和正反向转换器之间的隔离，依赖调用方查找权限的转换器不会缓存。缓存同名插件类的双向转换器后，卸载一个插件，另一个插件的转换器应仍可复用。全局变量测试分别在首次读取、链接写入和实际写入后切换全局环境，验证新旧失效点。重复执行同一份编译脚本时，还会检查数组修改不会影响下一次调用，保留对象身份、空位和负零。详见[性能与卸载对照](../performance/results/tuning.md)。

## 15.11.0 统一包和插件卸载

打包一次后，在每套 JDK 下执行 `ant -k -f test/relocation/build.xml verify`。原包始终为 `nashorn.jar`，两种插件的输出名均为 `relocated.jar`。不再使用 `-Pjava8` 或独立的 Java 8 产物。测试进程会隔离 JDK 8 至 14 的内置 Nashorn，应用可显式选择工厂，无需复制这些启动参数。

每组 440 项。新增的 `EngineCompatibilityTest` 检查引擎和链接器的实际加载来源、两份服务声明、许可声明、全部 class 的版本上限和版本目录。它还验证导入根包及多包查找顺序、未导出包与公开接口、record 组件与 JavaBean getter 的优先级。模块测试需要 JDK 9，record 测试使用 JDK 16 及以上的编译器，两项 sealed 测试需要 JDK 17。

回收测试保持一个引擎存活，分别释放用过接口回调、重载调用、插件类型数组转换的加载器，还会创建并卸载一份插件私有的 Nashorn。私有引擎通过集合、接口代理、JS 扩展方法和编译脚本验证字符串属性和数组转换。最后再次调用存活插件。

三套测试均使用 JVM 默认软引用策略，不调用宿主缓存清理方法。参见[统一包验证](../performance/results/unified.md)和[旧版对照](../performance/results/unloading.md)。

## 15.9.0 关键字别名与扩展方法

三套互操作测试复用相同的 `KeywordAliasTest`、`ExtensionMethodTest` 和 `MultipleEngineTest`。请用 UTF-8 编译包含中文关键字的 Java 测试。

- 别名测试检查常量赋值、块作用域、嵌套函数、原关键字、属性名、Unicode 转义、正则和字符串。验证 `Parser.create`、`eval`、`load`、`Function`、跨绑定复用编译脚本和无效配置。完整测试还用同一段源码交替启用 `declare:var` 与 `declare:let`，核对磁盘缓存隔离。
- 扩展测试从缺失方法开始，依次注册、替换、注销和重新注册，检查点号及动态下标调用、方法保存、线程切换、宿主对象及参数转换、接口继承和同名成员优先级。一个引擎的不同全局环境共享注册项，各自的 JS 原型仍可覆盖它。
- 回收测试保留引擎、编译脚本、保存的扩展方法和另一个存活的同名插件类。注销退役类上的方法，替换捕获旧插件的字符串回调，再替换宿主绑定。回收完成前不重新执行该脚本，以发现尚未重新链接的调用点持有的强引用。

## 15.10.0 脚本内注册与按参数个数重载

三套互操作测试都直接调用 `Java.registerExtension` 和 `Java.unregisterExtension`。新增的六个测试覆盖常规函数的 `this`、零至多参数、显式 `undefined` 和 `null`、同参数个数替换、部分与整组注销、动态下标、参数校验、跨引擎隔离、跨绑定回调及异常后的上下文恢复。还检查了线程间的替换可见性和原有 Java 数组回调的互换行为。

回收测试保留注册脚本、调用脚本、已取出的方法以及同名存活插件。分别注销插件类型上的扩展与捕获插件的单个重载，替换另一个捕获插件的回调，清除插件实例、`Class` 和类型包装对象的绑定。验证旧加载器释放后再使用同一调用脚本，检查存活插件和剩余重载。

## 15.10.1 脚本扩展调用优化

原包及两个重定位包都检查普通调用、读取和修改 `arguments`、保留参数对象、`apply` 与 Java 调用方传入的数组。还验证非严格模式的基本类型装箱、绑定函数、内置函数、受检异常包装、跨全局环境传递对象、复用同一调用点切换 Java 与 JS 回调以及注销后旧引用失效。

插件回收测试还会保留直接调用旧闭包的编译脚本。注销一项重载并替换另一个回调后，在再次执行该脚本之前确认旧加载器已释放。随后为同一参数个数注册新回调，检查原调用点读取了新实现。

## 15.10.2 扩展更新与查找缓存

三种产物均复用已编译的点号和动态下标调用，循环注册、替换和注销，检查命中、缺失及旧引用失效。另检查无继承关系的接口重新注册时的优先级、零参与 125 参共存、移除不存在的参数个数，以及通过接口、数值类和布尔类调用时的接收者装箱。插件卸载测试让同一调用点反复链接 32 次，再保留脚本和最后一次取出的方法检查类加载器回收。

## 首次验证结果

在提交 `0c3f1258` 上，原 JAR 的 TestNG 结果为 353 项、0 失败，Maven 和 Gradle 分别为 353 项、29 失败。三组均有下文记录的两条子线程异常。两组重定位失败的方法完全一致，根因均为找不到 `org.openjdk.nashorn.internal.objects.NativeArray`。

检查两个产物的 CodeGenerator.class 后确认，PR #29 使用的 Compiler.OBJECTS_PACKAGE 是编译期常量，旧路径仍嵌在字符串拼接模板中。两个插件都已正确改写引擎服务声明，但没有改写这个模板。15.7.2 起，globalAllocateArray 使用 `methodDescriptor(NativeArray.class, type.getTypeClass())` 按实际类生成描述符。

## ScopeTest 异常排查

15.7.3 起，[ScopeTest](../nashorn/src/org/openjdk/nashorn/api/scripting/test/ScopeTest.java) 等待两个工作线程结束后向 TestNG 报告首个未捕获异常。仅启用异常传递时，原始引擎能复现以下两项失败。

- `multiThreadedAccessorTest` 在两个上下文中读取 `({}).foo`。一个原型保留 getter，另一个改成数据属性。对象字面量共用编译时属性布局，缓存的读取逻辑会把字符串当成 Accessors，反向还可能读出内部访问器对象。单线程交替执行同一个 CompiledScript 也能复现。现按实际 Object 原型复用对应的属性布局。
- `multiThreadedPrimitiveAccessorTest` 的 String.prototype.foo 默认不可删除，测试却期望读取 Object.prototype 上的新值。设置 configurable 并断言删除成功后，又复现了访问器为空的异常。原来的基本类型检查允许不同上下文复用同一个访问器读取逻辑，现额外检查当前原型身份。

两个用例都在并发验证前用同一编译结果依次读取原上下文、新上下文和原上下文，检查切换后的值。

## 15.7.4 宿主环境回归测试

- **引擎隔离。** 同一 ScriptEngineManager 创建两个引擎，分别写入同名变量和原型属性，双向检查可见性。
- **受检异常。** 宿主方法声明并抛出 IOException。JS 的 catch 收到同一个异常对象。未捕获时 ScriptRuntime.apply 将它包装为 RuntimeException，Java 调用方检查 cause 身份并再次调用宿主方法。原有 NumberFormatException 用例单独保留。
- **加载器隔离。** 两个加载器分别定义同名的 Person、SharedObject 和 WindowEventHandler，验证 Java.type、重载调用、静态字段隔离和接口代理归属。
- **卸载回收。** 一个模拟插件持续运行，另一个通过线程上下文加载器创建引擎、编译脚本并调用代理。恢复线程上下文加载器并释放局部引用后，通过 WeakReference 和 ReferenceQueue 检查退役加载器是否可回收，再调用存活插件的代理。
- **脚本复用。** 同一编译结果轮换两组 Bindings 和两类宿主对象，执行 2000 次正常调用及 20 次预期异常，核对对象身份与独立计数。嵌套调用分别复用和切换引擎绑定，检查抛错后恢复外层 context 和输出流。单线程池连续执行失败和成功任务，检查线程上的 Global 无残留。

15.7.4 的卸载检查使用独立 HotSpot JVM 和 `-XX:SoftRefLRUPolicyMSPerMB=0`，只验证软引用允许过期后能否回收。15.10.5 移除了该参数，保留每个场景最多请求 40 次 GC、每次等待引用队列 100 毫秒、子进程超时 30 秒的限制。测试不承诺回收时限，也不涵盖真实插件服务器对插件的外部引用。

## 15.7.5 类型转换、集合与泛型桥接

用新增测试回测 15.7.4 的两种重定位产物，均复现了三项失败，涉及两个引擎问题。

- **稀疏数组。** 连续空位和非连续删除分别走 DeletedRangeArrayFilter 和 DeletedArrayFilter。旧逻辑先转换底层存储，再覆盖空位，导致数值转换器收到内部 EMPTY 标记。现在先按 JS 数组语义将空位还原为 undefined，再执行目标类型转换。测试分别检查 int、Integer 和 double 的结果，以及嵌套行、负零、无穷大、BigDecimal 对象身份和转换失败后的重试。
- **空列表删除。** 空 List 的 remove(0) 曾直接执行 JS shift()。现在先检查索引，越界时抛出 IndexOutOfBoundsException。Deque 的 pollFirst() 和 removeLast() 仍分别返回 null 和抛出 NoSuchElementException。

集合测试还区分了 Java.to 的 List 视图与 Java.from 的浅拷贝。原生 Java Set 可以传给脚本并通过 Java.from 复制，直接 Java.to 数组到 Set 仍按现有 API 抛出 TypeError。其他用例覆盖 Map 键与方法同名、只读视图、迭代器和子列表修改、重复值删除、共享节点与循环引用。

泛型测试通过反射确认 javac 为 StringMapper 生成了参数擦除和协变返回值的桥接方法。用例对比 Java 直接调用、JS 显式签名和动态重载，并从具体类与泛型接口两端调用 Java.extend 产生的适配器。

## 15.7.10 兼容性回归

用同一批测试回测 15.7.9，以下六项均失败。15.7.10 的原包、Maven Shade 和 Gradle Shadow 每组 383 项全部通过。

- `missingPrimitivePropertyAcrossGlobals` 让同一编译结果在 getter、缺失属性和继承数据属性三种上下文间轮换，检验字符串、数字和布尔值。随后在缺失属性的上下文中新增属性并再次读取。
- `missingPrimitivePropertyThenDefined` 在单上下文中先读缺失属性，再增删 String.prototype 上的 getter 和 Object.prototype 上的数据属性。
- `primitiveJavaMemberFallback` 用拼接字符串和普通字符串调用 Java 的 getBytes，在另一上下文添加同名 JS 方法后，再删除并恢复 Java 调用。
- `negativeIndexDoesNotReadLength` 用会抛错的 length getter 确认负索引删除直接抛出 IndexOutOfBoundsException。
- `deletedRangeAfterPop` 和 `shortenedDeletedRange` 覆盖删除尾部后 pop、修改 length、切片、再次删除、追加及清空，验证 Java 基本类型和引用类型数组的边界与空位。

## JS 实现 Java 接口与扩展类

[JavaAdapterTest](../nashorn/src/org/openjdk/nashorn/internal/runtime/linker/test/JavaAdapterTest.java) 新增 10 个 Java 宿主侧用例。三种打包方式都通过同一入口运行这些测试。

- 通过 `Invocable.getInterface` 调用同名重载，检查 null、变参、返回数组以及动态替换、删除和恢复方法。在脚本返回后完成 CompletableFuture，检查自动转换的函数仍能回调。
- 同时扩展一个类并实现两个接口，验证 protected 构造器与方法、final 方法、父类构造时的普通方法回退。检查抽象基类的重载构造器、类级与实例级覆盖的优先级、独立和共享状态。
- 覆盖继承的默认方法，用 `Java.super` 调回原实现。两个实例交替使用保存的父类方法，检查接收者身份和父类内部的虚方法分派。
- 核对回调中 Java 宿主抛出的受检异常、未声明异常的 cause 和非受检异常的身份。在同一工作线程交替调用两组 Bindings 创建的回调，并在跨引擎嵌套调用成功与失败后核对 Global。

[独立诊断](AdapterDiagnostics.java) 输出原生 Java 与适配器的实际行为，便于对比修复前后的边界表现，不纳入上面的通过数。先生成待测 JAR，在仓库根目录用 JDK 21 和 Git Bash 运行。上游快照准备方法及结果见[专项报告](../performance/results/adapters.md)。

```bash
javac -d build/adapters test/relocation/AdapterDiagnostics.java
for jar in build/perf/386bda08/build/nashorn/dist/nashorn.jar build/nashorn/dist/nashorn.jar \
           test/relocation/maven/target/relocated.jar test/relocation/gradle/build/libs/relocated.jar; do
    echo "$jar"
    java -ea -cp "build/adapters;$jar;build/nashorn/dependencies/9.11.1/*" AdapterDiagnostics
done
```

## 15.7.12 与 15.7.13 适配器回归

新增六项 [JavaAdapterTest](../nashorn/src/org/openjdk/nashorn/internal/runtime/linker/test/JavaAdapterTest.java) 用例。上游 15.7 和优化前 15.7.11 均在前四项失败。15.7.13 原包、Maven Shade 和 Gradle Shadow 每组 399 项全部通过。

- `testConstructorToString` 检查父类初始化时的回退、实例覆盖及删除、类级覆盖。
- `testConflictingThrows` 将声明受检异常的接口与 Runnable 按两种顺序组合，分别使用实例和类级实现，核对方法声明和异常原因。
- `testIntersectingThrows` 检查三个接口共同允许的 FileNotFoundException 原样传递，更宽泛的 IOException 被包装，Error 保持原对象。
- `testSuperCallSiteReuse` 让不同的父类方法绑定依次通过同一个调用点，检查目标句柄不变，第二个实例仍使用自己的状态。该断言无需依赖机器速度。
- `testSuperMethodDispatch` 通过动态名称访问父类方法，交替调用不同对象、重载方法和预先绑定参数的方法，并检查缺失方法。
- `testBoundJavaMethodsAndArguments` 验证普通 Java 方法经过 Function.prototype.bind 后的接收者和参数。

## 15.7.14 与 15.7.15 适配器回归

新增五项 [JavaAdapterTest](../nashorn/src/org/openjdk/nashorn/internal/runtime/linker/test/JavaAdapterTest.java) 用例。上游 15.7 和修复前 15.7.13 在 JDK 21 上均未通过这五项。15.7.15 原包、Maven Shade 和 Gradle Shadow 各通过 404 项，无跳过。

- `testMostSpecificDefault` 对照 Java 实现，检查父子接口正反顺序、菱形继承、类级实现、动态增删覆盖和 Java.super。
- `testInheritedDefaultAndClassPriority` 区分父类继承的接口默认方法和父类显式声明的方法，验证普通调用与 Java.super 一致。
- `testReabstractedDefault` 检查子接口重新声明抽象方法后不能调用旧默认实现，以及后续子接口恢复默认方法时的单抽象方法识别。
- `testSealedTypes` 检查 Java.extend、多个接口组合和 new 请求密封类型时的 TypeError 与类型名，同时允许扩展非密封子类。
- `testSealedInvocableInterface` 检查 Invocable.getInterface 报错后恢复上下文，随后仍能适配 Runnable。

后两项使用 JDK 17 起提供的密封类型，在更早的 JDK 上跳过。[三版本测试与性能结果](../performance/results/dispatch.md)

## 15.11.4 复用的 31 个测试类

源码位于 [Java 成员访问](../nashorn/src/org/openjdk/nashorn/api/javaaccess/test/)、[脚本 API](../nashorn/src/org/openjdk/nashorn/api/scripting/test/)、[运行时](../nashorn/src/org/openjdk/nashorn/internal/runtime/test/) 和 [适配器](../nashorn/src/org/openjdk/nashorn/internal/runtime/linker/test/)。

| 原测试类 | 项数 | 已有验证 | 建议补充 |
| --- | ---: | --- | --- |
| BooleanAccessTest | 14 | 布尔值、包装类型、数组、静态及 final 字段、volatile 和 transient | 区分缺失属性、null 和 false |
| NumberAccessTest | 56 | 数值和字符字段、数组、静态和 final 组合 | 越界写入后的原值、NaN 和无穷大转换 |
| NumberBoxingTest | 28 | 七种包装类型的实例和静态字段 | 同一调用点交替写入 null 和不同数字类型 |
| StringAccessTest | 8 | 字符串字段和数组 | 代理对、空串与 null 往返 |
| ObjectAccessTest | 8 | Java 对象字段、对象数组 | 同名异加载器类型赋值、对象身份 |
| MethodAccessTest | 59 | 构造、静态与实例方法、重载、混合可变参数、嵌套回调、受检异常与恢复、泛型桥接 | 多层泛型继承 |
| ArrayConversionTest | 14 | 一维与多维数组、稀疏数组缩短与切片、跨位图边界的空位与副本独立性、布尔值、List、精确小数、转换异常与重试、歧义及可变参数 | 大型稀疏数组的内存开销 |
| ConsStringTest（javaaccess） | 3 | 拼接字符串传入 Java、镜像和对象数组 | 同一调用点交替使用 String 与拼接结果 |
| InvocableTest | 21 | 函数和方法调用、跨引擎拒绝、上下文切换、接口、默认方法、变参、异常 | 代理生命周期、跨线程回调时上下文恢复 |
| ScriptEngineTest | 50 | 工厂、eval、编译、数组字面量副本、跨上下文复用、动态导入、查找顺序和缓存、参数、事件、输出、函数式接口、嵌套异常恢复、Map、List 和 Set | 多层异步回调 |
| EngineCompatibilityTest | 4 | 单 JAR 及服务、字节码版本、模块导出、record 组件、根包及多包导入 | 自定义模块层中的导出规则 |
| KeywordAliasTest | 3 | 关键字别名语义、编译入口、配置校验 | 多语言标识符组合 |
| ExtensionMethodTest | 22 | Java 和 JS 扩展的注册与撤销、重载、动态名称、跨线程及跨引擎隔离 | 高频并发更新 |
| ScopeTest | 34 | 多全局对象、Bindings、访问器、跨上下文字面量原型隔离、基本类型 getter 与缺失属性切换、Java 方法回退、递归 eval、并发读写和子线程异常传递 | 动态属性名访问 |
| MultipleEngineTest | 3 | 双向变量及原型隔离、同名类与接口隔离、保留转换器时的插件卸载 | 真实插件热重载 |
| ScriptObjectMirrorTest | 14 | 反射、构造、成员、缓冲区、转换、this、跨全局对象参数解包和调用方数组独立性 | 跨引擎传递嵌套镜像及身份一致性 |
| PluggableJSObjectTest | 7 | 命名与索引访问、调用、构造、迭代、内部对象隐藏 | 成员访问器抛错后的恢复 |
| JSONCompatibleTest | 5 | 对象、数组、深层包装、共享引用和循环引用的双向修改 | 嵌套只读对象 |
| JDK_8068741_Test | 1 | 工厂生成调用表达式时的 null 参数 | 多参数及特殊字符 |
| JDK_8148140_Test | 2 | AbstractJSObject 直接调用和 apply 传参 | 无参数及显式 undefined |
| JDK_8169050_Test | 1 | Dynalink 自定义链接器将 for_each 映射到 forEach | 多链接器顺序及隔离 |
| JDK_8182996_Test | 2 | Long 的 typeof、原值和 Bindings 回读 | 将大整数边界脚本纳入重定位验证 |
| JavaAdapterTest | 31 | 接口适配、动态替换、重载、多接口、构造期回退、继承、父类调用点复用、返回值和集合适配、受检异常交集、跨线程和跨引擎回调、父子接口默认方法和密封类型报错 | 无继承关系的多个默认方法冲突 |
| TrustedScriptEngineTest | 17 | 自定义加载器、工厂选项、同名脚本、全局对象、ClassFilter、工作线程 Global 恢复 | 跨线程回调 |
| JDK_8078414_Test | 5 | 镜像可转换和不可转换的类型 | 多层容器中的转换边界 |
| JDK_8081015_Test | 4 | JS 数组转换到 Collection、Deque、List、Queue | Set 的显式转换契约、只读集合 |
| AddAndRemoveOnListAdapterOutsideOfJavaScriptContextTest | 11 | 离开 JS 上下文后增删、首尾操作、空集合与负索引边界、迭代器、子列表和重复值删除 | 并发访问边界 |
| JDK_8186807_Test | 1 | JS 函数传给 JSObject 时包装为镜像 | 异常回调中的镜像和上下文恢复 |
| [DynamicLinkerFactoryTest](../nashorn/src/org/openjdk/dynalink/test/DynamicLinkerFactoryTest.java) | 8 | 通过私有 Dynalink 导出的链接器读取 JSObject 和镜像属性、链接器组合及重链接计数、转换器缓存扩容及查找权限隔离、无工厂、工厂拒绝和并发创建 | 在隔离加载器下发现服务 |
| JSTypeTest | 7 | 原始值识别、布尔、数值、字符串及有符号和无符号转换 | Java 自定义 Number 子类边界 |
| ContextTest | 4 | 内部上下文求值、编译错误、对象反射及全局常量失效点更新 | 嵌套调用抛错后恢复旧 Global |

## 原脚本和其他测试提供的补充覆盖

以下为源码审查，未计入三套互操作测试。文件名相对 [script](../nashorn/script/)，省略 `.js` 扩展名。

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

**跟踪原型隔离。** 现有测试已覆盖基本类型固定属性名的跨上下文切换。后续可检查动态属性名与固定属性名在原型反复变化时是否返回相同的值。
