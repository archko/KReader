import org.gradle.kotlin.dsl.api
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val k2pdfoptClassifier: String = providers.gradleProperty("k2pdfopt.classifier").orNull
    ?.takeIf { it.isNotBlank() }
    ?: run {
        val os = System.getProperty("os.name").lowercase()
        val arch = System.getProperty("os.arch").lowercase()
        val targetArch = providers.gradleProperty("target.arch").orNull
            ?: providers.environmentVariable("TARGET_ARCH").orNull

        val osName = when {
            os.contains("mac") || os.contains("darwin") -> "macos"
            os.contains("win") -> "windows"
            else -> "linux"
        }
        val archName = when (targetArch) {
            "x64", "intel" -> "x86_64"
            "aarch64", "arm64", "arm" -> "arm64"
            else -> when (arch) {
                "aarch64", "arm64" -> "arm64"
                "x86_64", "amd64" -> "x86_64"
                else -> arch
            }
        }
        "$osName-$archName"
    }

kotlin {
    jvmToolchain(21)
    explicitApi()

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    jvm()
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    sourceSets {
        androidMain.dependencies {
            implementation(libs.androidx.core)
            api(libs.mupdf.fitz.aar)
            api(libs.tiff.loader)
            api(libs.djvu.loader)
            api(libs.mobi.loader)
            api(libs.mmkv)
            api(libs.crashreport)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.k2pdfopt)
        }
        commonMain {
            dependencies {
                implementation(compose.components.resources)
                implementation(compose.foundation)
                implementation(compose.runtime)
                implementation(compose.material3)
                implementation(libs.jetbrains.lifecycle.viewmodel)
                implementation(libs.jetbrains.lifecycle.runtime.compose)
                api(libs.coil.kt)
                api(libs.coil.kt.compose)
                api(libs.coil.kt.okhttp)
                api(libs.androidx.room.runtime)
                implementation(libs.ktor.serialization.kotlinx.json)

                api(libs.jsoup)

                api(project(":dav4kmp"))
                api(libs.ktor.client.core)
                api(libs.ktor.client.content.negotiation)
                api(libs.sonner)
            }
        }

        jvmMain {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.sqlite.bundled)
                api(libs.mupdf.fitz)
                api(libs.tiff.loader.jar)
                api(libs.djvu.loader.jar)
                api(libs.mobi.loader.jar)
                api(libs.heif.loader.jar)
                implementation(libs.ktor.client.okhttp)
                val k2pdfoptDesktop = libs.k2pdfopt.desktop.get()
                implementation(
                    "${k2pdfoptDesktop.module.group}:${k2pdfoptDesktop.module.name}:" +
                        "${k2pdfoptDesktop.versionConstraint.requiredVersion}:$k2pdfoptClassifier"
                )
            }
        }
    }
}

dependencies {
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspJvm", libs.androidx.room.compiler)
    //add("kspIosArm64", libs.androidx.room.compiler)
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

composeCompiler {
    reportsDestination = project.layout.buildDirectory.dir("compose_compiler")
    metricsDestination = project.layout.buildDirectory.dir("compose_compiler")
}

android {
    namespace = "com.archko.reader.pdf"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    experimentalProperties["android.experimental.kmp.enableAndroidResources"] = true
}