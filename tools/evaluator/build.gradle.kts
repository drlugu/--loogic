plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(17)
}

application {
    mainClass.set("cn.edu.csu.loogic.eval.MainKt")
    // 输出统一 UTF-8，避免中文在 Windows 控制台/CI 日志里变乱码
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging {
        events("passed", "skipped", "failed")
    }
}

// 让 --labels/--predictions 支持仓库根目录的相对路径（与 CI 中的命令一致）
tasks.named<JavaExec>("run") {
    workingDir = rootProject.projectDir
}

// 预测导出：把标注集文本交给规则抽取器，输出 evaluator 可直接对比的 predictions JSONL
tasks.register<JavaExec>("runPredictor") {
    group = "application"
    description = "从标注集生成预测 JSONL（规则抽取器）"
    mainClass.set("cn.edu.csu.loogic.eval.PredictorMainKt")
    classpath = sourceSets["main"].runtimeClasspath
    workingDir = rootProject.projectDir
    jvmArgs = listOf("-Dfile.encoding=UTF-8")
}
