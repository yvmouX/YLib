// 跨平台原生 Dialog 核心实现模块（严格 Java 8，零 Paper 硬依赖）。
// 使用独立 group 避免与 :platform:dialog 产生同 artifactId("dialog") 依赖冲突。
group = "com.github.yvmouX.core"

dependencies {
    api(project(":api"))
    implementation(project(":core:logger"))

    compileOnly("org.spigotmc:spigot-api:1.19.4-R0.1-SNAPSHOT")

    testImplementation("org.spigotmc:spigot-api:1.19.4-R0.1-SNAPSHOT")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
