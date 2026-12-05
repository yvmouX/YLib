// 跨平台按玩家 + 键名管理的 BossBar 服务实现（Canvas / Folia / Paper 原生 Adventure，Spigot 自动降级 Bukkit BossBar）。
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
