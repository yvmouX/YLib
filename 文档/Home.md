# YLib 文档导航

YLib（当前版本 `1.0.0-beta10`）是一个面向 Minecraft 插件开发的轻量工具库，重点是**一套代码同时跑 Canvas / Folia / Paper / Spigot（支持 MC 1.16–26.x）**。

第一次用建议按这个顺序读：**生命周期 → 调度器 → 配置 → 命令系统 → 多语言 → 数据库**；需要多模块解耦、群组服通信或交互界面时继续阅读 **模块容器 → 跨服消息 → 菜单 → 弹窗**，其余按需查。

| 文档 | 讲什么 | 什么时候看 |
|---|---|---|
| [生命周期](生命周期.md) | `YLib.init` / `shutdown`、装配顺序、配置五步加载、热重载与逆序关停 | **接入时先看这篇**，尤其搞不清初始化与关停顺序时 |
| [调度器](调度器.md) | Canvas / Folia / Paper / Spigot 统一调度、退役实体保护、异步传送与 `TestScheduler` | **只要插件要兼容 Folia / Canvas 或写单测，先看这篇** |
| [重生事件桥接](重生事件桥接.md) | Canvas / Folia / Paper / Spigot 跨平台重生前/重生后统一监听与零重复触发 | **凡涉及玩家死亡重生改点或重生后恢复状态，必看这篇** |
| [配置](配置.md) | 注解配置、类型矩阵、注释（`refreshComment` / `@keep`）、验证回滚与版本迁移 | 要定义、热重载或迁移配置文件时 |
| [命令系统](命令系统.md) | 注解命令、Builder 树、贪婪参数、子命令别名、动态注销、`commands.yml` 热改 | 要写 `/xxx` 命令时 |
| [命令帮助](命令帮助.md) | 统一格式的 help 自动扫描与分页输出 | 不想手写帮助清单时 |
| [多语言](多语言.md) | 语言文件、占位符、原生 Adventure `Component` / ActionBar / Title、`TextRenderer` | 要做 i18n、交互聊天、ActionBar/Title 或富文本渲染时 |
| [数据库](数据库.md) | SQLite WAL / MySQL Semaphore 连接池、异步封装、`SchemaMigration` 双引擎迁移 | 要读写 SQLite / MySQL 数据或做表结构升级时 |
| [模块容器](模块容器.md) | 默认全关闭、按配置启停、`ModuleContext` 自动零泄漏回收监听器/命令/任务/资源 | 要做模块化可插拔插件时 |
| [跨服消息](跨服消息.md) | `CrossServerBus`（`NONE`/`REDIS`/`MYSQL_POLL`/`PLUGIN_MESSAGE`）与 `ProxyBridge` | 要做群组服跨服广播、数据同步或玩家切服时 |
| [菜单](菜单.md) | 声明式箱子界面（ASCII 布局、分页、Session、`@MenuConfig`、`componentTitle`） | 要做箱子 GUI 时 |
| [弹窗](弹窗.md) | 跨平台原生 Dialog（提示 / 确认 / 多按钮 / 分页 / 4 种表单控件 / `dialogs.yml` 配置引擎与自动回退） | 要在 1.21.6+ 做原生表单、设置或现代弹窗界面时 |
| [输入](输入.md) | 聊天栏取值：一问一答，取消/超时/退服都有去向，回调自动落玩家线程 | 要让玩家在聊天栏填内容时 |
| [日志](日志.md) | 日志级别、`{}` 占位符、异常、以及给命令发送者的提示（`Notices`） | 要打日志或给玩家命令回执时 |
| [工具与服务](工具与服务.md) | `ServerType`、`VersionUtils`、`Money`、`Placeholders`、`LegacyCodes`、`ServiceLocator` | 要做跨版本判定、高精度经济计算或公共工具调用时 |

完整接入方式（Gradle Kotlin DSL / Groovy / Maven、`relocate` 与 `exclude` 规范）见仓库根目录的 [README](../README.md)。

---

## 本地使用（自己构建 YLib 时）

先在 YLib 仓库执行一次发布到本地 Maven 仓库：

```bash
./gradlew publishToMavenLocal
```

然后在你的插件工程里（`build.gradle.kts`）：

```kotlin
plugins {
    java
    id("com.gradleup.shadow") version "9.3.0"
}

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    // 版本号要和 YLib 的 gradle.properties 一致（当前是 1.0.0-beta10）
    implementation("com.github.yvmouX:YLib:1.0.0-beta10")
}

tasks.shadowJar {
    archiveClassifier.set("")
    // 必须保留：合并并随 relocate 一起重写 META-INF/services
    mergeServiceFiles()
    // 必须重定位：隔离不同插件间的 YLib 单例
    relocate("cn.yvmou.ylib", "你的包名.lib.ylib")
    // 必须排除：Paper / Folia / Canvas 已内置 Adventure，避免 Component 类冲突
    exclude("net/kyori/**")
}
```

使用数据库模块时，请在插件的 `plugin.yml` 中通过 `libraries:` 声明 JDBC 驱动，无需打进插件 jar：

```yaml
libraries:
  - org.xerial:sqlite-jdbc:3.49.1.0
  - com.mysql:mysql-connector-j:9.2.0
```

使用远程发布版（不自己构建）时把 `mavenLocal()` 换成 JitPack、版本号换成 release tag，见 [README](../README.md)。

> **`relocate` 别省。** YLib 是进程级单例，服务、命令、配置、任务都绑定在第一个初始化它的插件上。
> 两个插件各打包一份没重定位的 YLib，第二个插件 `YLib.init(this)` 时会直接抛
> `YLibException: YLib has already been initialized by another plugin: ...`。
