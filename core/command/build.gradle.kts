// 注解命令的实现：Dispatcher / ManagerImpl / AnnotationParser / config / wrapped。
//
// 命令的配置走 commands.yml，因此依赖 core:config（它也顺带把 core:logger 传递进来）。
dependencies {
    api(project(":api"))
    implementation(project(":core:config"))

    compileOnly("org.spigotmc:spigot-api:1.19.4-R0.1-SNAPSHOT")

    testImplementation("org.spigotmc:spigot-api:1.19.4-R0.1-SNAPSHOT")
    testImplementation("org.junit.jupiter:junit-jupiter:5.10.2")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
