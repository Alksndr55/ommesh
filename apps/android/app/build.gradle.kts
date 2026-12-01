import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

@Suppress("UNCHECKED_CAST")
val repoVersion = (JsonSlurper().parse(rootProject.file("../../package.json")) as Map<String, Any>)["version"] as String
val appVersion = System.getenv("MESHNET_VERSION") ?: "$repoVersion-native"
val buildNumberStr = System.getenv("ANDROID_VERSION_CODE") ?: "1"
val buildNumber = buildNumberStr.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }
    ?: throw GradleException("ANDROID_VERSION_CODE must be an integer from 1 to 2100000000.")
val debugStore = System.getenv("ANDROID_DEBUG_KEYSTORE_PATH")

val rustOut = layout.buildDirectory.dir("rust").get().asFile
val cliI18nOut = layout.buildDirectory.dir("generated/cli-i18n").get().asFile
val rustAbis = (findProperty("rustAbis") as String?)
    ?.split(",")
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?: listOf("arm64-v8a", "armeabi-v7a", "x86_64")

android {
    namespace = "dev.cm4ker.meshnet.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.cm4ker.meshnet.native"
        minSdk = 24
        targetSdk = 36
        versionCode = buildNumber
        versionName = appVersion

        ndk {
            abiFilters.addAll(rustAbis)
        }
    }

    signingConfigs {
        if (!debugStore.isNullOrBlank()) {
            getByName("debug") {
                storeFile = file(debugStore)
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(File(rustOut, "jniLibs"))
            java.srcDir(File(rustOut, "kotlin"))
            resources.srcDir(cliI18nOut)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

val rustWorkspace = rootProject.file("../../crates")
val rustCore = File(rustWorkspace, "meshcore-core")
val hostOs = System.getProperty("os.name").lowercase()
val hostArch = System.getProperty("os.arch").lowercase()
val jvmRustTarget: String? = when {
    hostOs.contains("win") && (hostArch == "amd64" || hostArch == "x86_64") -> "x86_64-pc-windows-msvc"
    hostOs.contains("win") && (hostArch == "aarch64" || hostArch == "arm64") -> "aarch64-pc-windows-msvc"
    hostOs.contains("mac") && (hostArch == "aarch64" || hostArch == "arm64") -> "aarch64-apple-darwin"
    hostOs.contains("mac") && (hostArch == "amd64" || hostArch == "x86_64") -> "x86_64-apple-darwin"
    hostOs.contains("linux") && (hostArch == "amd64" || hostArch == "x86_64") -> "x86_64-unknown-linux-gnu"
    hostOs.contains("linux") && (hostArch == "aarch64" || hostArch == "arm64") -> "aarch64-unknown-linux-gnu"
    else -> null
}
val rustHostLibDir = if (jvmRustTarget != null) {
    File(rustWorkspace, "target/$jvmRustTarget/debug")
} else {
    File(rustWorkspace, "target/debug")
}

val buildHostRustCore = tasks.register<Exec>("buildHostRustCore") {
    description = "Builds host cdylib of crates/meshcore-core matching the JVM architecture so unit tests run real Rust UniFFI."
    workingDir = rustCore
    inputs.dir(File(rustCore, "src"))
    inputs.dir(File(rustWorkspace, "meshcore-protocol/src"))
    inputs.dir(File(rustWorkspace, "meshcore-domain/src"))
    inputs.dir(File(rustWorkspace, "meshcore-session/src"))
    inputs.files(
        File(rustCore, "Cargo.toml"),
        File(rustWorkspace, "Cargo.toml"),
        File(rustWorkspace, "Cargo.lock")
    )
    val hostLibName = when {
        hostOs.contains("win") -> "meshcore_core.dll"
        hostOs.contains("mac") -> "libmeshcore_core.dylib"
        else -> "libmeshcore_core.so"
    }
    outputs.file(File(rustHostLibDir, hostLibName))
    val args = mutableListOf("cargo", "build", "--locked", "--lib")
    if (jvmRustTarget != null) {
        args.addAll(listOf("--target", jvmRustTarget))
    }
    commandLine(args)
}

val buildRustCore = tasks.register<Exec>("buildRustCore") {
    description = "Builds crates/meshcore-core for Android ABIs via cargo-ndk."
    workingDir = rustCore
    inputs.dir(File(rustCore, "src"))
    inputs.dir(File(rustWorkspace, "meshcore-protocol/src"))
    inputs.dir(File(rustWorkspace, "meshcore-domain/src"))
    inputs.dir(File(rustWorkspace, "meshcore-session/src"))
    inputs.files(
        File(rustCore, "Cargo.toml"),
        File(rustWorkspace, "Cargo.toml"),
        File(rustWorkspace, "Cargo.lock")
    )
    outputs.dir(File(rustOut, "jniLibs"))

    val args = mutableListOf("cargo", "ndk")
    for (abi in rustAbis) {
        args.add("-t")
        args.add(abi)
    }
    args.addAll(
        listOf(
            "--platform", "24",
            "-o", File(rustOut, "jniLibs").path,
            "build", "--release", "--locked"
        )
    )
    commandLine(args)
}

val bindRustCore = tasks.register<Exec>("bindRustCore") {
    description = "Generates UniFFI Kotlin bindings from libmeshcore_core.so."
    dependsOn(buildRustCore)
    workingDir = rustCore
    inputs.dir(File(rustOut, "jniLibs"))
    inputs.file(File(rustCore, "uniffi.toml"))
    outputs.dir(File(rustOut, "kotlin"))

    val primaryAbi = if (rustAbis.contains("arm64-v8a")) "arm64-v8a" else rustAbis.first()
    commandLine(
        "cargo", "run", "-q", "--locked", "--features", "bindgen", "--bin", "uniffi-bindgen", "--",
        "generate", "--library", File(rustOut, "jniLibs/$primaryAbi/libmeshcore_core.so").path,
        "--language", "kotlin", "--no-format", "--out-dir", File(rustOut, "kotlin").path
    )
}

val syncCliI18n = tasks.register("syncCliI18n") {
    description = "Syncs canonical Russian CLI i18n strings from apps/web/src/i18n/ru/{cli,node}.json."
    val cliFile = rootProject.file("../../apps/web/src/i18n/ru/cli.json")
    val nodeFile = rootProject.file("../../apps/web/src/i18n/ru/node.json")
    val outFile = File(cliI18nOut, "i18n/cli_ru.json")
    inputs.files(cliFile, nodeFile)
    outputs.file(outFile)
    doLast {
        @Suppress("UNCHECKED_CAST")
        val cliMap = JsonSlurper().parse(cliFile) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val nodeMap = JsonSlurper().parse(nodeFile) as Map<String, Any?>
        val merged = linkedMapOf<String, String>()
        for ((k, v) in cliMap) {
            if (v is String) merged["cli.$k"] = v
        }
        for ((k, v) in nodeMap) {
            if (k.startsWith("cli.") && v is String) merged["node.$k"] = v
        }
        outFile.parentFile.mkdirs()
        outFile.writeText(JsonOutput.toJson(merged), Charsets.UTF_8)
    }
}

tasks.named("preBuild") {
    dependsOn(bindRustCore, syncCliI18n)
}

tasks.withType<Test>().configureEach {
    dependsOn(buildHostRustCore, bindRustCore, syncCliI18n)
    systemProperty("jna.library.path", rustHostLibDir.absolutePath)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // JNA runtime required by UniFFI Kotlin bindings (AAR for Android, JAR for host JVM tests)
    implementation("net.java.dev.jna:jna:5.17.0@aar")

    testImplementation("net.java.dev.jna:jna:5.17.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
