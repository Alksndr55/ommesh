import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val rustOut = layout.buildDirectory.dir("rust").get().asFile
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
        versionCode = 1
        versionName = "0.1.0-native"

        ndk {
            abiFilters.addAll(rustAbis)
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

val rustWorkspace = rootProject.file("../../crates")
val rustCore = File(rustWorkspace, "meshcore-core")

val buildRustCore = tasks.register<Exec>("buildRustCore") {
    description = "Builds crates/meshcore-core for Android ABIs via cargo-ndk."
    workingDir = rustCore
    inputs.dir(File(rustCore, "src"))
    inputs.dir(File(rustWorkspace, "meshcore-protocol/src"))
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

tasks.named("preBuild") {
    dependsOn(bindRustCore)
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

    // JNA runtime required by UniFFI Kotlin bindings
    implementation("net.java.dev.jna:jna:5.17.0@aar")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
