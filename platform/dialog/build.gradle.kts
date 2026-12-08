// Paper / Folia / Canvas 1.21.6–26.3 原生 Dialog 平台后端（Java 21 字节码）。
// 使用独立 group 避免与 :core:dialog 产生同 artifactId("dialog") 依赖冲突。
group = "com.github.yvmouX.platform"

dependencies {
    api(project(":api"))

    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")

    testImplementation("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
