import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
}

val desktopOsName = System.getProperty("os.name").lowercase(Locale.getDefault())
val isMacDesktop = desktopOsName.contains("mac")
val isWindowsDesktop = desktopOsName.contains("win")
val desktopCurrentArch = System.getProperty("os.arch").lowercase(Locale.getDefault())
val desktopArchToken = if (desktopCurrentArch.contains("aarch64") || desktopCurrentArch.contains("arm64")) "arm64" else "x64"
val desktopTargetArch = providers.gradleProperty("target.arch").orNull
    ?: providers.environmentVariable("TARGET_ARCH").orNull
val targetPlatformDir = when {
    isMacDesktop -> when {
        desktopTargetArch in listOf("x64", "intel") -> "macos-x64"
        desktopTargetArch in listOf("aarch64", "arm64", "arm") -> "macos-aarch64"
        desktopCurrentArch.contains("aarch64") || desktopCurrentArch.contains("arm64") -> "macos-aarch64"
        else -> "macos-x64"
    }
    isWindowsDesktop -> "windows-64"
    else -> "linux-x64"
}
val sqliteNativeDir = when {
    isMacDesktop -> if (desktopArchToken == "arm64") "osx_arm64" else "osx_x64"
    isWindowsDesktop -> "windows_x64"
    else -> if (desktopArchToken == "arm64") "linux_arm64" else "linux_x64"
}
val jnaNativeDir = when {
    isMacDesktop -> if (desktopArchToken == "arm64") "darwin-aarch64" else "darwin-x86-64"
    isWindowsDesktop -> "win32-x86-64"
    else -> if (desktopArchToken == "arm64") "linux-aarch64" else "linux-x86-64"
}
val jnaFallbackDir = when {
    isMacDesktop -> "darwin"
    isWindowsDesktop -> "win32-x86"
    else -> "linux"
}

kotlin {
    androidTarget {
        @OptIn(ExperimentalKotlinGradlePluginApi::class)
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    jvm("desktop")

    sourceSets {
        val desktopMain by getting

        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.lifecycle.viewmodel.compose.android)
            implementation(libs.androidx.navigation.compose)
        }
        commonMain.dependencies {
            implementation(project(":lib"))

            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.jetbrains.lifecycle.viewmodel)
            implementation(libs.jetbrains.lifecycle.runtime.compose)

            implementation(libs.reorderable)

            api(libs.coil.kt)
            api(libs.coil.kt.compose)
            api(libs.coil.kt.okhttp)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.openai.client)
        }
        desktopMain.dependencies {
            implementation(libs.jetbrains.lifecycle.viewmodel.compose)
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.filePicker)
            implementation(libs.sonner)
        }
    }
}

configurations.configureEach {
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk7")
    exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-jdk8")
    if (name.startsWith("desktop")) {
        resolutionStrategy.dependencySubstitution {
            listOf(
                "lifecycle-common",
                "lifecycle-runtime",
                "lifecycle-runtime-compose",
                "lifecycle-viewmodel",
                "lifecycle-viewmodel-compose",
                "lifecycle-viewmodel-savedstate"
            ).forEach { module ->
                substitute(module("org.jetbrains.androidx.lifecycle:$module"))
                    .using(module("androidx.lifecycle:$module:${libs.versions.android.lifecycle.get()}"))
            }
        }
        exclude(group = "org.jetbrains.androidx.lifecycle", module = "lifecycle-runtime-compose-desktop")
        exclude(group = "org.jetbrains.androidx.lifecycle", module = "lifecycle-viewmodel-compose-desktop")
        exclude(group = "org.jetbrains.androidx.savedstate", module = "savedstate-compose-desktop")
    }
}

android {
    namespace = "com.archko.reader.viewer"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.archko.reader.viewer"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = libs.versions.versionCode.get().toInt()
        versionName = libs.versions.versionName.get().toString()
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }
    signingConfigs {
        named("debug") {
            storeFile = rootProject.file("composeApp/release_key.jks")
            storePassword = ""
            keyAlias = ""
            keyPassword = ""
        }
    }
    buildTypes {
        getByName("debug") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }

        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// 修改apk名称
androidComponents {
    onVariants { variant ->
        val versionName = libs.versions.versionName.get()
        variant.outputs.forEach { output ->
            if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                output.outputFileName.set("KReader-${versionName}.apk")
            }
        }
    }
}

val extractNativeLibs by tasks.registering(Copy::class) {
    dependsOn(configurations.getByName("desktopRuntimeClasspath"))
    from({
        configurations.getByName("desktopRuntimeClasspath").map { zipTree(it) }
    }) {
        include("$targetPlatformDir/**")
    }
    into(layout.buildDirectory.dir("nativeLibs"))
    outputs.dir(layout.buildDirectory.dir("nativeLibs"))
}

compose.desktop {
    application {
        mainClass = "com.archko.reader.viewer.MainKt"

        if (isMacDesktop) {
            jvmArgs += listOf("-Djava.library.path=\$APPDIR/../Resources/$targetPlatformDir")
        } else if (isWindowsDesktop) {
            jvmArgs += listOf("-Djava.library.path=\$APPDIR/$targetPlatformDir")
        }

        nativeDistributions {
            modules("java.instrument", "java.sql", "jdk.unsupported")
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "KReader"
            packageVersion = "1.2.5"

            // 应用描述
            description = "A PDF and document reader application"
            copyright = "© 2025 KReader. All rights reserved."
            vendor = "KReader"

            // macOS 特定配置
            macOS {
                bundleID = "com.archko.reader.viewer"
                // 使用生成的 ICNS 图标文件
                iconFile.set(project.file("src/desktopMain/resources/app_icon.icns"))

                packageName = "KReader"

                // 使用完整的 Info.plist 文件配置文件关联
                infoPlist {
                    extraKeysRawXml = file("src/desktopMain/resources/Info.plist").readText()
                        .substringAfter("<dict>")
                        .substringBeforeLast("</dict>")
                }
            }

            // Windows 特定配置
            windows {
                packageName = "KReader"
                // 使用 PNG 图标文件，Compose Multiplatform 会自动转换为 ICO
                iconFile.set(project.file("src/desktopMain/resources/ic_launcher.png"))
                
                // Windows 安装程序配置
                menuGroup = "KReader"
                upgradeUuid = "61DAB35E-17CB-43B8-B24B-AB99F7A9B7A5"
                
                // 桌面快捷方式
                shortcut = true
                // 开始菜单快捷方式
                menu = true
            }
        }
    }
}

tasks.withType<JavaExec> {
    dependsOn("extractNativeLibs")
    doFirst {
        val osName = System.getProperty("os.name").lowercase(Locale.getDefault())
        val arch = System.getProperty("os.arch").lowercase(Locale.getDefault())

        val libDirs = mutableListOf<String>()
        if (osName.contains("mac")) {
            val archDir = if (arch.contains("aarch64") || arch.contains("arm64")) "macos-aarch64" else "macos-x64"
            libDirs.add("${projectDir}/src/commonMain/resources/$archDir")
            libDirs.add("${layout.buildDirectory.dir("nativeLibs/$archDir").get().asFile.absolutePath}")
        } else if (osName.contains("win")) {
            libDirs.add("${layout.buildDirectory.dir("nativeLibs/windows-64").get().asFile.absolutePath}")
        }

        if (libDirs.isNotEmpty()) {
            val existingPath = System.getProperty("java.library.path")
            val pathSeparator = if (osName.contains("win")) ";" else ":"
            val newPath = if (existingPath.isNullOrEmpty()) {
                libDirs.joinToString(pathSeparator)
            } else {
                "$existingPath$pathSeparator${libDirs.joinToString(pathSeparator)}"
            }
            systemProperty("java.library.path", newPath)
        }
    }
}

tasks.withType<Jar> {
    exclude("macos-aarch64/**")
    exclude("macos-x64/**")
    exclude("windows-x64/**")
    exclude("linux-x64/**")
}

tasks.register<Copy>("copyNativeLibs") {
    dependsOn("extractNativeLibs")

    if (isMacDesktop) {
        from(layout.buildDirectory.dir("nativeLibs/$targetPlatformDir")) {
            into(targetPlatformDir)
        }
        from("src/commonMain/resources/$targetPlatformDir") {
            include("libmupdf_java64.dylib")
            into(targetPlatformDir)
        }

        into(layout.buildDirectory.dir("compose/binaries/main/app/KReader.app/Contents/Resources"))

        doFirst {
            val targetDir = layout.buildDirectory.dir("compose/binaries/main/app/KReader.app/Contents/Resources").get().asFile
            targetDir.mkdirs()
        }
    } else if (isWindowsDesktop) {
        from(layout.buildDirectory.dir("nativeLibs/$targetPlatformDir")) {
            into(targetPlatformDir)
        }
        into(layout.buildDirectory.dir("compose/binaries/main/app"))

        doFirst {
            val targetDir = layout.buildDirectory.dir("compose/binaries/main/app").get().asFile
            targetDir.mkdirs()
        }
    }

    onlyIf { isMacDesktop || isWindowsDesktop }
    finalizedBy("trimBundledNativeLibs")
}

// 确保在创建应用包时复制 dylib 文件
tasks.matching { it.name == "createDistributable" || it.name == "prepareAppResources" }.configureEach {
    finalizedBy("copyNativeLibs", "trimBundledNativeLibs")
}

// 确保在打包 DMG 前复制了文件
tasks.matching { it.name == "packageDmg" || it.name == "packageDistributionForCurrentOS" }.configureEach {
    dependsOn("copyNativeLibs", "trimBundledNativeLibs")
}

// 为了确保文件被正确复制，也在相关任务后执行
tasks.matching { it.name.contains("packageUberJar") || it.name.contains("runDistributable") }.configureEach {
    finalizedBy("copyNativeLibs", "trimBundledNativeLibs")
}

// 创建特定架构的构建任务
tasks.register("createDistributableIntel") {
    group = "distribution"
    description = "Create distributable for Intel (x64) architecture"
    
    doFirst {
        project.extra["target.arch"] = "x64"
        System.setProperty("target.arch", "x64")
    }
    
    finalizedBy("createDistributable")
}

tasks.register("createDistributableArm") {
    group = "distribution"
    description = "Create distributable for ARM (aarch64) architecture"
    
    doFirst {
        project.extra["target.arch"] = "aarch64"
        System.setProperty("target.arch", "aarch64")
    }
    
    finalizedBy("createDistributable")
}

tasks.register("createDistributableWindows") {
    group = "distribution"
    description = "Create distributable for Windows"
    
    doFirst {
        project.extra["target.arch"] = "windows"
        System.setProperty("target.arch", "windows")
    }
    
    finalizedBy("createDistributable")
}

// 复制 Windows 文件关联相关文件
tasks.register<Copy>("copyWindowsFileAssociations") {
    from("src/desktopMain/resources") {
        include("file-associations.reg")
        include("install-file-associations.bat")
        include("Windows-File-Associations-README.txt")
    }
    into(layout.buildDirectory.dir("compose/binaries/main/app"))
    
    onlyIf {
        System.getProperty("os.name").lowercase(Locale.getDefault()).contains("win")
    }
}

// 确保在 Windows 构建时复制文件关联文件
tasks.matching { it.name == "createDistributable" || it.name == "packageMsi" }.configureEach {
    if (System.getProperty("os.name").lowercase(Locale.getDefault()).contains("win")) {
        finalizedBy("copyWindowsFileAssociations")
    }
}

// 打包后只保留当前平台的原生库，避免同一份 dylib 同时出现在 JAR 和 Resources 中
val bundledAppImageDir = layout.buildDirectory.dir("compose/binaries/main/app").get().asFile
tasks.register("trimBundledNativeLibs") {
    group = "distribution"
    description = "Remove non-target and duplicated native libraries from the packaged app image"
    mustRunAfter("copyNativeLibs")

    doLast {
        val appImageRoot = bundledAppImageDir
        if (!appImageRoot.exists()) return@doLast

        val libDir = appImageRoot.walkTopDown().firstOrNull { dir ->
            dir.isDirectory && dir.listFiles()?.any { it.name.startsWith("composeApp-desktop-") } == true
        } ?: return@doLast
        val jars = libDir.listFiles { file -> file.isFile && file.name.endsWith(".jar") } ?: return@doLast

        val platformDirPrefixes = listOf(
            "linux-x64/", "linux-arm64/",
            "macos-aarch64/", "macos-x64/",
            "windows-64/", "windows-x64/"
        )
        val keptPlatformDirs = if (isMacDesktop || isWindowsDesktop) {
            emptyList()
        } else {
            listOf("$targetPlatformDir/")
        }

        jars.forEach { jar ->
            if (jarContainsAnyPrefix(jar, platformDirPrefixes)) {
                trimJar(jar) { path ->
                    platformDirPrefixes.any { path.startsWith(it) } &&
                        keptPlatformDirs.none { path.startsWith(it) }
                }
            }
        }

        jars.filter { it.name.startsWith("sqlite-bundled-jvm-") }.forEach { jar ->
            val keep = "natives/$sqliteNativeDir/"
            if (jarContainsPrefix(jar, keep)) {
                trimJar(jar) { path -> path.startsWith("natives/") && !path.startsWith(keep) }
            }
        }

        val jnaKeeps = listOf("com/sun/jna/$jnaNativeDir/", "com/sun/jna/$jnaFallbackDir/")
        jars.filter { it.name.startsWith("jna-") && !it.name.startsWith("jna-platform-") }.forEach { jar ->
            if (jnaKeeps.any { jarContainsPrefix(jar, it) }) {
                trimJar(jar) { path ->
                    path.startsWith("com/sun/jna/") &&
                        (path.endsWith(".dll") || path.endsWith(".so") ||
                            path.endsWith(".jnilib") || path.endsWith(".dylib")) &&
                        jnaKeeps.none { path.startsWith(it) }
                }
            }
        }

        val skikoNativeName = when {
            isMacDesktop -> "libskiko-macos-$desktopArchToken.dylib"
            isWindowsDesktop -> "skiko-windows-$desktopArchToken.dll"
            else -> "libskiko-linux-$desktopArchToken.so"
        }
        if (libDir.resolve(skikoNativeName).exists()) {
            jars.filter { it.name.startsWith("skiko-awt-runtime-") && it.name.endsWith(".jar") }
                .forEach { jar -> jar.delete() }
        }
    }
}

fun jarContainsPrefix(jar: File, prefix: String): Boolean {
    ZipFile(jar).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            if (entries.nextElement().name.startsWith(prefix)) return true
        }
    }
    return false
}

fun jarContainsAnyPrefix(jar: File, prefixes: List<String>): Boolean {
    ZipFile(jar).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (prefixes.any { name.startsWith(it) }) return true
        }
    }
    return false
}

fun jarContainsSignature(jar: File): Boolean {
    ZipFile(jar).use { zip ->
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (name.startsWith("META-INF/") &&
                (name.endsWith(".SF") || name.endsWith(".RSA") ||
                    name.endsWith(".DSA") || name.endsWith(".EC"))
            ) {
                return true
            }
        }
    }
    return false
}

fun trimJar(jar: File, dropEntry: (String) -> Boolean) {
    if (jarContainsSignature(jar)) return

    val tmp = File(jar.parentFile, "${jar.name}.tmp")
    val seen = HashSet<String>()
    ZipFile(jar).use { zip ->
        ZipOutputStream(tmp.outputStream().buffered()).use { out ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!seen.add(entry.name) || dropEntry(entry.name)) continue

                val target = ZipEntry(entry.name)
                if (entry.time >= 0) target.time = entry.time
                out.putNextEntry(target)
                if (!entry.isDirectory) {
                    zip.getInputStream(entry).use { it.copyTo(out) }
                }
                out.closeEntry()
            }
        }
    }
    Files.move(tmp.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
}