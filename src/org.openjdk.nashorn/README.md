# Java 8 及以上的统一引擎

从 15.11.0 起，在仓库根目录运行 `ant -f make/nashorn/build.xml jar` 即可生成 `build/nashorn/dist/nashorn.jar`。所有 JDK 共用一份源码、Java 8 目标字节码和私有 Dynalink。JAR 不含版本目录。应用需要同时提供 `build/nashorn/dependencies/9.11.1` 下的 ASM 依赖。升级时移除旧版引擎及重复的服务声明，重新构建重定位产物。

## 从 15.10.5 升级

- 使用类路径部署。JDK 8 至 14 自带 Nashorn，按名称查询可能选中内置实现。建议调用 `new org.openjdk.nashorn.api.scripting.NashornScriptEngineFactory().getScriptEngine(pluginLoader)`，传入能看到业务类的加载器。
- 不再提供命名模块、模块版 `jjs.jar` 或引擎参数 `--module-path` 和 `--add-modules`。依赖原模块描述符或自行创建模块层的应用需调整集成方式。可由宿主加载模块，再向引擎提供合适的类加载器。JDK 9 起链接器只直接暴露无条件导出的公开类型。未导出包中的实现类仍可经可访问的接口和父类调用。
- JDK 16 起，record 组件可通过 `item.value` 读取，`item.value()` 仍调用访问器。同名 JavaBean 属性以组件为先，显式 `item.getValue()` 仍可用。JDK 16 原版只提供方法访问。低版本无需 record API。
- 原生 `jdk.dynalink` 的服务和类型与私有包不互通。自定义链接器需重新编译，修改包引用及服务文件 `META-INF/services/org.openjdk.nashorn.internal.dynalink.linker.GuardingDynamicLinkerExporter`。重定位时同时改写文件名和提供者类名，保留 JSR-223 的工厂服务。向 `ScriptUtils.convert` 传入 Java 的 `Class` 或本引擎的 `Java.type` 返回值。脚本扩展方法注册不依赖这个 SPI。
- JavaImporter 复用包名前缀。默认使用 `with (imports)` 时，未命中仍会逐次检查类过滤器和应用加载器。已链接的直接属性读取 `imports.Missing` 可能复用未命中结果，这与 15.10.5 一致。需要运行时新增类的部署应使用作用域导入并保留默认配置。仅在类路径固定时考虑 `--cache-import-misses`。
- 宿主卸载插件时仍需停止任务、注销扩展、清除绑定和回调、恢复线程上下文加载器并释放插件引用。统一包无需旧版 `NashornPluginHost.afterPluginUnload()` 或软引用参数。垃圾收集没有固定时限。

## Dynalink 来源及差异

本目录的 Dynalink 源自 OpenJDK 21.0.11+10 的 `jdk.dynalink` 模块。Java 文件来自 `lib/src.zip` 中的 `jdk.dynalink/jdk/dynalink/`，消息资源和 [Dynalink 声明](dynalink.md) 来自同版本的 `jmods/jdk.dynalink.jmod`。源码保留原有版权头。统一包在 `META-INF` 下附带项目许可证、补充许可说明和 Dynalink 声明。

- 包名改为 `org.openjdk.nashorn.internal.dynalink`，随引擎一起重定位。旧 JRE 内置的 `jdk.internal.dynalink` 不参与链接。
- 双类型缓存保留按类加载器可见性决定缓存方向的规则，用并发映射和 `putIfAbsent` 替代 VarHandle。先计算再发布，允许链接过程重入。
- 使用异常栈定位链接点，按注解名识别新旧 JDK 的 caller-sensitive 方法。模块导出检查和 record 映射在链接时探测运行时 API，静态字段仅保存 JDK 的方法或方法句柄。
- 宿主类上的缓存值可能反向引用插件的类加载器。回移的链接器和引擎共用 `ClassCache`，将父加载器定义的类型缓存在引擎一侧，子加载器定义的类型仍通过 `ClassValue` 持有各自的缓存。
- 私有 Dynalink 用独立的方法句柄适配涉及自定义加载器的转换签名，避免 JVM 共享的恒等句柄缓存最后一个插件类型。独立加载引擎会各自占用私有链接器的类元数据。详见[性能及插件回收对照](../../test/performance/results/unified.md)。

## 测试范围

`ant -f make/nashorn/build.xml test` 执行非乐观、乐观两种模式。只在测试进程隔离 JDK 自带的引擎。已有产物可加 `-Dcompile.suppress.jar=true` 跨 JDK 复测。重定位步骤见[互操作测试](../../test/relocation/README.md)。

原来只检查 `jjs` 模块描述符的 `JDK-8190698.js` 和 `JDK-8191468.js` 保存在 `test/nashorn/script/jjs`，不属于统一引擎套件。模块、record 和 sealed 测试分别要求 JDK 9、16、17。独立的 test262、JavaFX 和外部脚本库不属于这两种内部测试模式。
