import java.io.File
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "cn.edu.csu.loogic.app"
    compileSdk = 35
    buildToolsVersion = "35.0.1"

    defaultConfig {
        applicationId = "cn.edu.csu.loogic"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
    }

    testOptions {
        unitTests {
            // Robolectric 需要合并后的清单与资源才能模拟 Android 运行环境
            isIncludeAndroidResources = true
        }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ingest"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.google.material)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}

// Robolectric 运行时需要 android-all jar（约 200MB）。默认实现会下载到 user.home 并建文件锁，
// 在受限沙箱与 CI 上都不可靠；这里改由 Gradle 解析并复制到构建目录，再让 Robolectric 离线读取，
// 使单元测试的依赖获取与 Gradle 依赖缓存保持同一来源、可复现。
val robolectricDeps = configurations.create("robolectricDeps") {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    add("robolectricDeps", libs.android.all.instrumented)
}

val robolectricDependencyDir = layout.buildDirectory.dir("robolectric-deps")

tasks.withType<Test>().configureEach {
    doFirst {
        val target = robolectricDependencyDir.get().asFile
        target.mkdirs()
        robolectricDeps.files.forEach { jar ->
            jar.copyTo(File(target, jar.name), overwrite = true)
        }
    }
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricDependencyDir.get().asFile.absolutePath)
}
