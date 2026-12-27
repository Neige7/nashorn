# Java 8 兼容构建

`jar-java8` 使用同一份 Nashorn 源码。Ant 在构建目录生成源码副本，替换 Dynalink 包引用，并用本目录的 `ModuleSupport`、`JdkSupport` 实现替代模块和新版 JDK API。它单独执行 nasgen、生成版本文件及两份服务声明。主线构建继续使用 JDK 提供的 Dynalink。

## Dynalink 来源及差异

本目录的 Dynalink 源自 OpenJDK 21.0.11+10 的 `jdk.dynalink` 模块。Java 文件来自 `lib/src.zip` 中的 `jdk.dynalink/jdk/dynalink/`，消息资源和 [Dynalink 声明](dynalink.md) 来自同版本的 `jmods/jdk.dynalink.jmod`。源码保留原有版权头。兼容包在 `META-INF` 下附带项目许可证、补充许可说明和 Dynalink 声明。

- 包名改为 `org.openjdk.nashorn.internal.dynalink`，随引擎一起重定位。旧 JRE 内置的 `jdk.internal.dynalink` 不参与链接。
- 双类型缓存保留按类加载器可见性决定缓存方向的规则，用并发映射和 `putIfAbsent` 替代 VarHandle。先计算再发布，允许链接过程重入。
- 使用异常栈定位链接点，按注解名识别 Java 8 的 caller-sensitive 方法。保留非公开类型和包访问检查，去掉模块导出检查和 record 组件识别。
- 宿主类上的缓存值可能反向引用插件的类加载器。回移的链接器和引擎共用 `ClassCache`，将父加载器定义的类型缓存在引擎一侧，子加载器定义的类型仍通过 `ClassValue` 持有各自的缓存。
- 15.10.5 起，私有 Dynalink 用独立的方法句柄适配涉及自定义加载器的转换签名，避免 JVM 共享的恒等句柄缓存最后一个插件类型。兼容包在 JDK 21 及以上也无需宿主清理。详见[插件卸载对照](../../test/performance/results/unloading.md)。

## 测试范围

`test-java8` 在 Java 8 上执行非乐观、乐观两种模式。只在测试子进程隔离 JRE 自带的引擎。应用程序应显式创建本项目的工厂，无需更改扩展目录。测试副本中的 Dynalink 服务名和输出断言同步使用私有包名。

Java 8 排除两个只检查模块描述符的脚本 `JDK-8190698.js` 和 `JDK-8191468.js`。低于 Java 17 的测试 JVM 按已有条件跳过两个 sealed 类型用例。独立的 test262、JavaFX 和外部脚本库不属于这两种内部测试模式。
