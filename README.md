# YLib &nbsp; &nbsp; [![GitHub Release](https://img.shields.io/github/release/yvmouX/YLib.svg?style=flat)]() &nbsp; [![](https://jitpack.io/v/yvmouX/YLib.svg)](https://jitpack.io/#yvmouX/YLib)

面向 Minecraft 插件开发的轻量跨平台基础库：**一套代码同时运行于 Canvas / Folia / Paper / Spigot（支持 MC 1.16–26.x）**，内置统一区域调度器与测试调度器、跨平台重生事件桥接、注解/树命令系统、注解配置与版本迁移、多语言与原生 Adventure 富文本消息、SQLite/MySQL 数据库与双引擎迁移、轻量模块容器、跨服消息总线与代理桥、声明式箱子菜单、原生 Dialog 弹窗及聊天栏输入。

## Description

**Current Version**: `1.0.0-beta10`

**Java Version**: 8+（`api` 与 `core` 为 Java 8；`platform:folia` / `paper` / `canvas` 为 Java 17+；`platform:dialog` 为 Java 21，低版本 JVM 自动跳过）

**Supported Platforms**（探测顺序由具体到通用）：

- Canvas（Paper fork，区域多线程兼容 Folia）
- Folia
- Paper（兼容 1.16–1.18 与 1.19+ / 26.x 现代配置类）
- Spigot

---

## YLib as a dependency

将 YLib 通过 Shadow / Shade 打包进你的插件 jar，并重定位到你自己的包下。

### Gradle Kotlin DSL（`build.gradle.kts`，推荐）
<details open>
  <summary>[Click to show]</summary>

```kotlin
plugins {
    java
    id("com.gradleup.shadow") version "9.3.0"
}

repositories {
    mavenCentral()
    maven("https://jitpack.io")
}

dependencies {
    implementation("com.github.yvmouX:YLib:1.0.0-beta10")
}

tasks.shadowJar {
    archiveClassifier.set("")
    // 必须保留：合并各子模块的 META-INF/services 并在 relocate 时一并重写类名
    mergeServiceFiles()
    // 必须重定位：避免与同服其他使用 YLib 的插件产生单例冲突
    relocate("cn.yvmou.ylib", "YOUR_PACKAGE.lib.ylib")
    // 必须排除：Paper / Folia / Canvas 服务端自带 Adventure，再 shade 会导致 Component ClassCastException
    exclude("net/kyori/**")
}
```
</details>

### Gradle Groovy DSL（`build.gradle`）
<details>
  <summary>[Click to show]</summary>

```groovy
plugins {
    id 'java'
    id 'com.gradleup.shadow' version '9.3.0'
}

repositories {
    mavenCentral()
    maven { url 'https://jitpack.io' }
}

dependencies {
    implementation 'com.github.yvmouX:YLib:1.0.0-beta10'
}

shadowJar {
    archiveClassifier.set('')
    mergeServiceFiles()
    relocate 'cn.yvmou.ylib', 'YOUR_PACKAGE.lib.ylib'
    exclude 'net/kyori/**'
}
```
</details>

### Maven（`pom.xml`）
<details>
  <summary>[Click to show]</summary>

```xml
<repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
</repository>

<dependencies>
    <dependency>
        <groupId>com.github.yvmouX</groupId>
        <artifactId>YLib</artifactId>
        <version>1.0.0-beta10</version>
        <scope>compile</scope>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-shade-plugin</artifactId>
            <version>3.6.0</version>
            <executions>
                <execution>
                    <phase>package</phase>
                    <goals>
                        <goal>shade</goal>
                    </goals>
                </execution>
            </executions>
            <configuration>
                <relocations>
                    <relocation>
                        <pattern>cn.yvmou.ylib</pattern>
                        <!-- !! 替换为你的插件包名 -->
                        <shadedPattern>YOUR_PACKAGE.lib.ylib</shadedPattern>
                    </relocation>
                </relocations>
                <filters>
                    <filter>
                        <artifact>*:*</artifact>
                        <excludes>
                            <exclude>net/kyori/**</exclude>
                        </excludes>
                    </filter>
                </filters>
                <transformers>
                    <!-- 必须保留：合并并重定位 META-INF/services -->
                    <transformer implementation="org.apache.maven.plugins.shade.resource.ServicesResourceTransformer"/>
                </transformers>
            </configuration>
        </plugin>
    </plugins>
</build>
```
</details>

### 打包与部署三条铁律

> 1. **`relocate("cn.yvmou.ylib", ...)` 与 `mergeServiceFiles()` 不要省。**
>    YLib 是进程级单例，服务、命令、配置、任务都绑定在**第一个**初始化它的插件上。两个插件各打包一份未重定位的 YLib，第二个插件调用 `YLib.init(this)` 时会直接抛 `YLibException: YLib has already been initialized by another plugin: ...`。
> 2. **在 Paper / Folia / Canvas 上必须 `exclude("net/kyori/**")`。**
>    文本能力依赖服务端提供的 Adventure；将 Adventure 再次 shade 进插件会让 `Component` 产生两个不同的类身份，发消息时直接 `ClassCastException`。纯 Spigot 端若需要 Adventure，请在 `plugin.yml` `libraries:` 或自行管理中提供，未提供时 `MessageService` 也会自动降级为传统 `§` 色码。
> 3. **使用 `Database` 模块时，JDBC 驱动走 `plugin.yml` 的 `libraries:`。**
>    YLib 不内置数据库驱动以保持轻量，在 `plugin.yml` 中声明即可由服务端自动拉取：
>    ```yaml
>    libraries:
>      - org.xerial:sqlite-jdbc:3.49.1.0
>      - com.mysql:mysql-connector-j:9.2.0
>    ```

---

### 公共 API 与内部实现

YLib 的源码分成两层，**这是构建系统强制的边界**：

| 模块 | 内容 | 你能依赖吗 |
| --- | --- | --- |
| `api` | 你 import 的一切：`YLib`、`ServerType`、`ServiceLocator`、`PluginInfo`、`UniversalScheduler` / `TestScheduler`、`RespawnService` / `RespawnContext` / `RespawnSubscription`、`CommandManager` / `CommandNode` / `Argument` / `CommandHelp`、`ConfigurationManager`、`MessageService` / `TextRenderer` / `Placeholders`、`Database` / `SchemaMigration`、`ModuleManager` / `PluginModule` / `ModuleContext`、`CrossServerBus` / `ProxyBridge`、`MenuTemplate` / `Menus` / `Items`、`DialogService` / `DialogSpec` / `DialogRegistry`、`ChatInput`、`Money`、`VersionUtils`、`Logger` / `Notices`、`LegacyCodes`… | **能** —— 这些在公开 API 承诺范围内 |
| `core` | `*Impl`、`CommandDispatcher`、`ConfigurationLoader`、`RedisCrossServerBus`、`ModuleContextImpl`、`RespawnServiceImpl`、`DialogServiceImpl`、`DialogRegistryImpl`… | **不能** —— 内部实现，随时会变 |

**`core` 不在你的编译类路径上**（根项目对 `core:bootstrap` 使用 `implementation` 依赖）。IDE 不会把 `*Impl` 混入补全列表，误 import 会直接编译失败，运行时则完整打入聚合 jar。

---

## How to use

### 1. 完整生命周期（`YLib.init` / `YLib.shutdown`）

```java
import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.YLibException;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.input.ChatInput;
import cn.yvmou.ylib.menu.Menus;
import cn.yvmou.ylib.messaging.CrossServerBus;
import cn.yvmou.ylib.module.ModuleManager;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;

public class MyPlugin extends JavaPlugin {

    private YLib ylib;
    private Database database;
    private CrossServerBus bus;
    private ModuleManager modules;

    @Override
    public void onEnable() {
        try {
            ylib = YLib.init(this);
        } catch (YLibException e) {
            getLogger().severe("Failed to initialize YLib: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        // 初始化配置、消息、数据库、跨服总线、菜单与功能模块...
    }

    @Override
    public void onDisable() {
        if (modules != null) modules.disableAll();
        if (bus != null) bus.close();
        ChatInput.shutdown();
        Menus.shutdown();
        if (ylib != null) {
            ylib.getCommandManager().unregisterAll();
            ylib.getScheduler().cancelAllTasks(this);
        }
        HandlerList.unregisterAll(this);
        if (database != null) database.close();
        YLib.shutdown();
    }
}
```

### 2. Scheduler（统一调度器与单测支持）

一套 API 同时适配 Canvas / Folia / Paper / Spigot，内置全平台退役实体保护与异步传送 `CompletableFuture<Boolean>`：

```java
UniversalScheduler scheduler = ylib.getScheduler();

// 20 ticks 后在全局/主线程执行
scheduler.runLater(() -> getLogger().info("Hello!"), 20L);

// 实体作用域周期任务（全平台在实体死亡/下线时自动取消并回调 retired）
scheduler.runTimer(player, () -> { /* ... */ }, 0L, () -> getLogger().info("Player left"), 20L);

// 异步传送并处理结果
scheduler.teleportAsync(player, targetLoc).thenAccept(ok -> {
    if (ok) {
        scheduler.runTask(player, () -> player.sendMessage("传送完成！"));
    }
});
```

单测可直接通过 `YLib.init(mockPlugin, TestScheduler.immediate())` 注入零依赖虚拟时钟调度器，详见 [文档/调度器.md](文档/调度器.md)。

### 3. Commands（注解与命令树、贪婪参数与动态注销）

```java
import cn.yvmou.ylib.command.annotation.Arg;
import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.annotation.SubCommand;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

@Command(name = "mycmd", aliases = {"mc"}, description = "Example command")
public class MyCommand {

    @SubCommand("test")
    public void test(CommandSender sender) {
        sender.sendMessage("Hello!");
    }

    // 贪婪字符串参数：捕获末尾全部词并以空格拼接
    @SubCommand("say")
    public void say(CommandSender sender,
                    @Arg("target") Player target,
                    @Arg(value = "message", greedy = true) String message) {
        target.sendMessage(sender.getName() + ": " + message);
    }
}

// 注册与动态注销
ylib.getCommandManager().register(new MyCommand());
ylib.getCommandManager().unregisterCommand("mycmd");
```

Builder 模式同样支持 `Argument.greedyString(...)`、子命令字面量 `.aliases(...)` 与自定义验证，详见 [文档/命令系统.md](文档/命令系统.md)。

### 4. Configuration（注解配置与自动迁移）

```java
import cn.yvmou.ylib.config.AutoConfiguration;
import cn.yvmou.ylib.config.ConfigValue;

@AutoConfiguration(value = "settings", configFile = "settings.yml", version = "1.0.0")
public class SettingsConfig {

    @ConfigValue(value = "server.host", description = "主机地址")
    private String host = "localhost";

    @ConfigValue(value = "server.port", validation = "range:1-65535")
    private int port = 3306;
}

SettingsConfig cfg = ylib.getConfigurationManager().registerConfiguration(SettingsConfig.class);
```

详见 [文档/配置.md](文档/配置.md)。

### 5. Messages & Rich Text（多语言 + 原生 Adventure 富文本）

```java
import cn.yvmou.ylib.message.MessageService;
import cn.yvmou.ylib.message.MessageSettings;
import cn.yvmou.ylib.text.TextRenderer;

MessageService messages = ylib.createMessageService(MessageSettings.builder()
        .defaultLanguage("en")
        .availableLanguages("en", "zh_CN")
        .filePattern("lang_%s.yml")
        .languageFolder("lang")
        .prefixKey("prefix")
        .useClientLocale(true)
        .build());

// Paper / Folia / Canvas 自动原生发送 Component（完整保留 <click>/<hover>/渐变）；Spigot 自动降级
messages.send(sender, "greeting", player.getName());
messages.sendActionBar(player, "actionbar-tip", 3);
messages.sendTitle(player, "title-main", "title-sub", 10, 40, 10, player.getName());

// 独立渲染任意 MiniMessage + &/§ + Hex 混排文本
String line = TextRenderer.render("<yellow>Mining</yellow> &8| &#ff880050%");
String plain = TextRenderer.strip("<yellow>Mining</yellow>");
```

详见 [文档/多语言.md](文档/多语言.md)。

### 6. Database & `SchemaMigration`（SQLite WAL / MySQL 连接池 + 双引擎迁移）

```java
DatabaseConfig dbCfg = DatabaseConfig.fromSection(
        getConfig().getConfigurationSection("storage"), getDataFolder(), "data.db", "my_");
Database db = ylib.createDatabase(dbCfg);
db.open();

SchemaMigration.create("core")
        .step(1, "Create players table",
                "CREATE TABLE IF NOT EXISTS {prefix}players (uuid TEXT PRIMARY KEY, coins INTEGER NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS {prefix}players (uuid VARCHAR(36) PRIMARY KEY, coins BIGINT NOT NULL DEFAULT 0) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")
        .migrate(db);

// 异步查库 + 回到玩家线程
db.supplyAsync(ylib.getScheduler(), conn -> queryCoins(conn, player.getUniqueId()))
        .thenAccept(coins -> ylib.getScheduler().runTask(player, () -> player.sendMessage("Coins: " + coins)));
```

详见 [文档/数据库.md](文档/数据库.md)。

### 7. Module Container（轻量模块容器，默认全关闭 + 零泄漏回收）

```java
ModuleManager modules = ylib.createModuleManager(false); // 默认全关闭，按配置按需开启
modules.register(new HomeModule());
modules.applyConfig(moduleSwitchesFromConfig);           // 自动按开关启停；停用自动回收监听器/命令/任务/Closeable
```

详见 [文档/模块容器.md](文档/模块容器.md)。

### 8. Cross-Server Messaging & `ProxyBridge`（四模式跨服总线与代理切服）

```java
CrossServerConfig busCfg = CrossServerConfig.fromSection(
        getConfig().getConfigurationSection("cross-server"), "survival-1", "myplugin:");
CrossServerBus bus = ylib.createCrossServerBus(busCfg);  // 支持 NONE / REDIS / MYSQL_POLL / PLUGIN_MESSAGE
bus.subscribe("broadcast", msg -> ylib.getScheduler().runTask(() -> Bukkit.broadcastMessage(msg.getPayload())));
bus.start();
bus.publish("broadcast", "跨服公告！");

// Velocity / BungeeCord 一行切服
ProxyBridge.connect(player, "lobby");
```

详见 [文档/跨服消息.md](文档/跨服消息.md)。

### 9. Cross-Platform Respawn Bridge（Canvas / Folia / Paper / Spigot 重生事件统一桥接）

一套代码屏蔽 Canvas（`PlayerRespawnAsyncEvent` / `PlayerPostRespawnAsyncEvent`）、Paper/Spigot（`PlayerRespawnEvent` / `PlayerPostRespawnEvent`）与原版 Folia 复活兜底差异，保证同一次死亡零重复触发、重生后回调始终落在玩家实体线程：

```java
// 配合模块容器（停用自动注销）或直接 ylib.getRespawnService()
context.onRespawn(EventPriority.HIGH, ctx -> {
    if (!ctx.isBedSpawn() && !ctx.isAnchorSpawn()) {
        ctx.setRespawnLocation(hubLocation); // Paper/Spigot/Canvas 原地零闪烁，Folia 兜底自动 teleportAsync
    }
});

context.onPostRespawn(ctx -> restoreEffects(ctx.getPlayer()));
```

详见 [文档/重生事件桥接.md](文档/重生事件桥接.md)。

### 10. Menus（声明式箱子 GUI）

**布局即 ASCII 图，行为即声明。** 注册期就把布局、符号、分页容量、材质名、yml 版本全部校验完——**菜单写错在启动期炸，不是玩家点开时炸**。支持 `componentTitle(...)` 原生 Adventure 标题与 `Menus.entityScheduler(...)` 区域安全刷新。

```java
Menus.init(this);
Menus.entityScheduler((p, task) -> ylib.getScheduler().runLater(p, task, 1L)); // Folia / Canvas 强推荐
Menus.register(this, new AdminMenu(questService));
new AdminMenu(questService).open(player);
```

完整规则、分页、Session、`@MenuConfig` 与配置格式见 [文档/菜单.md](文档/菜单.md)。

### 11. Dialog（跨平台原生弹窗系统）

支持 Paper / Folia / Canvas 1.21.6–26.3 Java 版原生弹窗（提示、确认、多按钮网格、分页、4 种原生表单控件与可热重载 `dialogs.yml` 配置引擎），Spigot / 旧版服务端 / 基岩版玩家自动安全降级并回退到箱子菜单；所有按钮回调自动调度至玩家实体线程（Folia / Canvas 安全），默认 `pause = false` + `afterAction = NONE` 避免弹窗跳转时重置鼠标光标：

```java
DialogService dialogs = ylib.getDialogService();
DialogSpec spec = DialogSpec.confirm("<bold><#FFD166>确认传送</#FFD166></bold>")
        .bodyText("<#9CA3AF>确定要返回主城吗？</#9CA3AF>")
        .yesButton("<#52E585>确认", (p, res) -> {
            dialogs.close(p);
            p.performCommand("spawn");
        })
        .noButton(DialogButton.closeButton("<#9CA3AF>取消"))
        .build();

// 原生不支持或基岩版玩家自动回落到箱子菜单
dialogs.showOrFallback(player, spec, () -> fallbackMenu.open(player));
```

完整表单控件、分页构建、`dialogs.yml` 引擎与模块托管用法见 [文档/弹窗.md](文档/弹窗.md)。

---

## 文档导航

完整中文文档见 [文档/Home.md](文档/Home.md)：

| 文档 | 内容 |
|---|---|
| [生命周期](文档/生命周期.md) | `YLib.init` / `shutdown`、装配顺序、配置五步加载、热重载与逆序关停 |
| [调度器](文档/调度器.md) | Canvas / Folia / Paper / Spigot 统一调度、退役实体保护、异步传送与 `TestScheduler` |
| [重生事件桥接](文档/重生事件桥接.md) | Canvas / Folia / Paper / Spigot 跨平台重生前/重生后统一桥接、零重复触发与实体线程安全 |
| [命令系统](文档/命令系统.md) | 注解与 Builder 命令树、贪婪参数、子命令别名、动态注销、`commands.yml` 热重载 |
| [命令帮助](文档/命令帮助.md) | 统一格式的 help 自动扫描与分页输出 |
| [配置](文档/配置.md) | 注解配置、类型矩阵、注释（`refreshComment` / `@keep`）、验证回滚与版本迁移 |
| [多语言](文档/多语言.md) | 语言文件同步、原生 Adventure `Component` / ActionBar / Title、`TextRenderer` |
| [数据库](文档/数据库.md) | SQLite WAL / MySQL Semaphore 连接池、异步封装与 `SchemaMigration` 双引擎迁移 |
| [模块容器](文档/模块容器.md) | `PluginModule`、`ModuleContext` 资源零泄漏自动回收、`ModuleManager` 启停与异常隔离 |
| [跨服消息](文档/跨服消息.md) | `CrossServerBus`（`NONE` / `REDIS` / `MYSQL_POLL` / `PLUGIN_MESSAGE`）与 `ProxyBridge` |
| [菜单](文档/菜单.md) | 声明式箱子界面（ASCII 布局、分页、Session、`@MenuConfig`、`componentTitle`） |
| [弹窗](文档/弹窗.md) | 跨平台原生 Dialog（提示 / 确认 / 多按钮 / 分页 / 表单输入 / `dialogs.yml` 引擎与自动回退） |
| [输入](文档/输入.md) | 聊天栏取值（一问一答、取消 / 超时 / 退服、自动回落玩家线程） |
| [日志](文档/日志.md) | `Logger` 日志级别、`{}` 占位符、异常、以及给命令发送者的 `Notices` 提示 |
| [工具与服务](文档/工具与服务.md) | `ServerType`、`VersionUtils`（1.16–26.x）、`Money`、`Placeholders`、`LegacyCodes`、`ServiceLocator` |

版本变更见 [GitHub Releases](https://github.com/yvmouX/YLib/releases)。

---

## Project structure

```text
YLib/
├── api/                  # 公开 API 与独立框架（Java 8）
│                         #   YLib / ServerType / ServiceLocator / PluginInfo / Notices
│                         #   scheduler (UniversalScheduler / UniversalTask / UniversalRunnable / TestScheduler)
│                         #   config / command (+ help) / message / text (TextRenderer / Placeholders)
│                         #   database (Database / DatabaseConfig / SchemaMigration)
│                         #   module (PluginModule / ModuleContext / ModuleManager / ModuleState)
│                         #   messaging (CrossServerBus / CrossServerConfig / ProxyBridge)
│                         #   event (RespawnService / RespawnContext / RespawnSubscription)
│                         #   menu / dialog (DialogService / DialogSpec / DialogRegistry) / input (ChatInput) / math (Money) / logger / utils (VersionUtils / LegacyCodes)
│                         #   注意：本模块编译期看不见 core，边界由构建强制
├── core/                 # 内部实现（Java 8，对消费方编译期不可见）
│   ├── logger/           #   LoggerImpl / LoggerUtil —— core 的地基
│   ├── config/           #   ConfigurationLoader / ManagerImpl / Metadata / Parser / Validator
│   ├── command/          #   CommandDispatcher / CommandManagerImpl / AnnotationParser / config / wrapped
│   ├── message/          #   MessageFormatter / MessageServiceImpl（含原生 Adventure 与降级适配）
│   ├── database/         #   DatabaseImpl（SQLite WAL + MySQL Semaphore 连接池）
│   ├── module/           #   ModuleManagerImpl / ModuleContextImpl（资源自动追踪与回收）
│   ├── messaging/        #   CrossServerBusFactory / Noop / Redis(RESP2) / MysqlPoll / PluginMessage
│   ├── event/            #   RespawnServiceImpl / RespawnEventReflector（三平台重生桥接与兜底去重）
│   ├── dialog/           #   DialogServiceImpl / DialogRegistryImpl / YAML 解析、动作执行与基岩版探测
│   └── bootstrap/        #   CoreServices + META-INF/services/cn.yvmou.ylib.YLibServices
├── platform/             # 平台调度与特性适配层
│   ├── canvas/           #   Canvas 专用实现（Java 17，复用 Folia 区域调度）
│   ├── folia/            #   Folia 专用实现（Java 17）
│   ├── paper/            #   Paper 专用实现（Java 17，原生 teleportAsync）
│   ├── spigot/           #   Spigot 基础实现（Java 8，含退役实体保护与 retired 回调）
│   └── dialog/           #   Paper / Folia / Canvas 1.21.6+ 原生 Dialog 后端（Java 21，低版本按需跳过）
├── 文档/                 # 完整中文文档
└── build.gradle.kts      # 聚合 shadowJar、版本与 Maven 发布逻辑
```

`core` 的子模块边界由构建系统强制校验，防止跨子系统循环依赖；`api` 与 `core` 保持 Java 8 字节码（Adventure 4.x 同样为 Java 8 字节码），保证对各类 Minecraft 服务端与插件工程的广泛兼容。
