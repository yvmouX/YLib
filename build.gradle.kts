import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.temporal.ChronoUnit

plugins {
    `java-library`
    `maven-publish`
    id("com.gradleup.shadow") version "9.3.0"
}

fun gitOutput(vararg args: String): String {
    return try {
        val proc = ProcessBuilder(listOf("git") + args.toList())
            .directory(project.rootDir)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader(StandardCharsets.UTF_8).readText().trim()
        if (proc.waitFor() == 0 && out.isNotEmpty()) out else "unknown"
    } catch (_: Exception) {
        "unknown"
    }
}

val ylibGitCommit = gitOutput("rev-parse", "HEAD")
val ylibGitCommitShort = gitOutput("rev-parse", "--short=7", "HEAD")
val ylibGitBranch = gitOutput("rev-parse", "--abbrev-ref", "HEAD")

val generateYLibVersionProperties = tasks.register("generateYLibVersionProperties") {
    val outputDir = layout.buildDirectory.dir("generated/ylib-version")
    val versionStr = project.version.toString()
    val commitStr = ylibGitCommit
    val commitShortStr = ylibGitCommitShort
    val branchStr = ylibGitBranch

    inputs.property("ylib.version", versionStr)
    inputs.property("ylib.commit", commitStr)
    inputs.property("ylib.commit.short", commitShortStr)
    inputs.property("ylib.branch", branchStr)
    outputs.dir(outputDir)

    doLast {
        val metaInfDir = File(outputDir.get().asFile, "META-INF")
        metaInfDir.mkdirs()
        val buildTime = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()
        val content = buildString {
            appendLine("ylib.repository=https://github.com/yvmouX/YLib")
            appendLine("ylib.version=$versionStr")
            appendLine("ylib.branch=$branchStr")
            appendLine("ylib.commit=$commitStr")
            appendLine("ylib.commit.short=$commitShortStr")
            appendLine("ylib.build.time=$buildTime")
            appendLine("ylib.patches=none")
        }
        File(metaInfDir, "ylib-version.properties").writeText(content, StandardCharsets.UTF_8)
    }
}

tasks.shadowJar {
    // 设置输出目录
    //destinationDirectory.set(file("${project.rootDir}/example/run/plugins"))
    archiveClassifier.set("")
    dependsOn(generateYLibVersionProperties)
    from(generateYLibVersionProperties.map { it.outputs.files })
    // 合并各模块的 META-INF/services 文件，保证 ServiceLoader 在聚合 jar 中正常工作
    mergeServiceFiles()
    // Paper 服务端本身已经提供 Adventure；再 shade 一份会让插件的 Component
    // 与服务端的 Component 变成两个不同的类，发送消息/广播时直接 ClassCastException。
    // 文本能力依赖服务端提供的 Adventure（Spigot 端由使用方自行提供）。
    exclude("net/kyori/**")
    manifest {
        attributes(
            "Implementation-Title" to "YLib",
            "Implementation-Version" to project.version.toString(),
            "YLib-Version" to project.version.toString(),
            "YLib-Commit" to ylibGitCommitShort
        )
    }
    // 排除签名文件，避免冲突
    //exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}

tasks.named("build") {
    dependsOn(tasks.shadowJar)
}

// 根项目没有源码，其 jar 与 shadowJar 同名输出会引发发布任务的隐式依赖校验错误，直接禁用
tasks.jar {
    enabled = false
}

// 对外暴露的构件是 shadowJar（聚合 jar），必须把它挂到 api 配置上，
// 否则消费方从 Gradle 模块元数据解析到的是已禁用的 jar 任务，
// 在 includeBuild 复合构建 / 项目依赖场景下会报 "Cannot expand ZIP '.../YLib-<version>.jar' as it does not exist"。
// 发布场景（artifact(tasks.shadowJar)）本来就发送这个产物，此处只是让项目依赖保持一致。
configurations.named("api") {
    outgoing.artifact(tasks.shadowJar)
}

// 注册聚合源码的任务
val sourcesJar = tasks.register<Jar>("sourcesJar") {
    archiveClassifier.set("sources")
    val sources = subprojects.map { it.sourceSets.main.get().allSource }
    from(sources)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

allprojects {
    apply(plugin = "java-library")

    group = "com.github.yvmouX"

    repositories {
        mavenCentral()
        maven { url = uri("https://repo.papermc.io/repository/maven-public/") }
        maven { url = uri("https://hub.spigotmc.org/nexus/content/repositories/public/") }
        maven { url = uri("https://hub.spigotmc.org/nexus/content/repositories/snapshots/") }
    }

    java {
        when (project.path) {
            // Folia、Paper 和 Canvas 必须是 Java 17+
            ":platform:canvas", ":platform:folia", ":platform:paper" -> {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            // 原生 Dialog 后端基于 Paper 1.21.8+ API，必须为 Java 21
            ":platform:dialog" -> {
                sourceCompatibility = JavaVersion.VERSION_21
                targetCompatibility = JavaVersion.VERSION_21
            }
            // 根项目作为容器，必须能容纳所有子模块，所以设为 21
            ":" -> {
                sourceCompatibility = JavaVersion.VERSION_21
                targetCompatibility = JavaVersion.VERSION_21
            }
            // 其他所有模块默认为 Java 8，保证最大兼容性
            else -> {
                sourceCompatibility = JavaVersion.VERSION_1_8
                targetCompatibility = JavaVersion.VERSION_1_8
            }
        }
    }

    // 保留方法参数名，供反射注入（@Arg 未显式指定参数名时回退到参数名匹配）
    tasks.withType<JavaCompile>().configureEach {
        options.compilerArgs.add("-parameters")
    }

    dependencies {
        compileOnly("org.jetbrains:annotations:23.0.0")
    }
}

dependencies {
    api(project(":api"))
    // core 刻意用 implementation 而不是 api：
    // 它是内部实现（*Impl / Dispatcher / Loader / Parser），不该出现在消费方的编译类路径上——
    // 否则 IDE 补全里会混进 LoggerImpl、CommandDispatcher 这类东西。
    // 它仍然会被打进下面的 shadowJar，运行时一个类都不少。
    // 公开 API 一律住在 api 模块，依赖方向永远是从 core 指向 api。
    //
    // 只声明 bootstrap：它是 core 的装配入口（CoreServices），其余 core 子模块
    // 通过它自己的 implementation 依赖传递进来，因此这里不必逐个列举。
    implementation(project(":core:bootstrap"))
    api(project(":platform:canvas"))
    api(project(":platform:folia"))
    api(project(":platform:spigot"))
    api(project(":platform:paper"))
    implementation(project(":platform:dialog"))
    implementation(project(":plugin"))
}

publishing {
    publications {
        create<MavenPublication>("release") {
            groupId = project.group as String
            artifactId = "YLib"
            version = project.version as String

            artifact(tasks.shadowJar)

            artifact(sourcesJar)

            pom {
                name.set("YLib")
                description.set("A Minecraft library for Folia/Canvas servers (Spigot/Paper compatible)")
                url.set("https://github.com/yvmouX/YLib")

                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }

                developers {
                    developer {
                        id.set("yvmouX")
                        name.set("yvmouX")
                        email.set("yvmou@outlook.com")
                    }
                }

                scm {
                    connection.set("scm:git:https://github.com/yvmouX/YLib.git")
                    developerConnection.set("scm:git:git@github.com:yvmouX/YLib.git")
                    url.set("https://github.com/yvmouX/YLib")
                }
            }
        }
    }
}
