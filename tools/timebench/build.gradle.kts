plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("cn.edu.csu.loogic.timebench.MainKt")
    // 输出统一 UTF-8，避免中文在 Windows 控制台/CI 日志里变乱码
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8")
}

dependencies {
    implementation(project(":core"))
    // 复用 M6 评测工具的时间判定口径（TimeMatch），避免两套时间比较规则
    implementation(project(":tools:evaluator"))
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach {
    useJUnit()
    // 语料放在仓库根目录，测试与 CLI 使用同一路径口径
    workingDir = rootProject.projectDir
    testLogging {
        events("passed", "skipped", "failed")
    }
}

// 让 --corpus 支持仓库根目录的相对路径（与 README/CI 中的命令一致）
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}
