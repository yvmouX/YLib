// SQLite / MySQL 通用数据库模块：
// - SQLite：单连接串行化 + WAL + busy_timeout，零写锁冲突；
// - MySQL：轻量连接池（支持 isValid 探活与自动重连）；
// - 不将 JDBC 驱动打进 YLib.jar，由服务端或插件 plugin.yml libraries 提供，保持 YLib 轻量。
dependencies {
    api(project(":api"))
    implementation(project(":core:logger"))

    testImplementation("org.spigotmc:spigot-api:1.19.4-R0.1-SNAPSHOT")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.xerial:sqlite-jdbc:3.49.1.0")
}

tasks.test {
    useJUnitPlatform()
}
