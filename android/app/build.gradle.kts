plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compiler)
    alias(libs.plugins.serialization)
}

kotlin {
    jvmToolchain(21)
}

apply(from = rootProject.file("gradle/version.gradle.kts"))
val appVersion = extra["ieyProductVersion"] as String
val revision = extra["ieyRevision"] as String
val developmentBuild = extra["ieyDevelopmentBuild"] as Int

val rustRoot = rootProject.file("../rust").canonicalFile
val nativeTargets = mapOf(
    "arm64-v8a" to "aarch64-linux-android",
    "armeabi-v7a" to "armv7-linux-androideabi",
    "x86_64" to "x86_64-linux-android",
    "x86" to "i686-linux-android",
)
val requestedAbis = providers.gradleProperty("ieyAndroidAbis").orNull?.split(',')?.map(String::trim)
    ?: nativeTargets.keys.toList()
require(requestedAbis.isNotEmpty() && requestedAbis.all(nativeTargets::containsKey)) { "Unsupported Android ABIs: $requestedAbis" }
val androidNdkVersion = "28.2.13676358"
val androidApiFloor = 29
val uniffiDir = layout.buildDirectory.dir("generated/uniffi")
val rustJniDir = layout.buildDirectory.dir("generated/ieyRust/jniLibs")
android {
    buildFeatures {
        buildConfig = true
        compose = true
    }
    namespace = "studio.iey"
    testBuildType = "profile"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = androidNdkVersion
    defaultConfig {
        applicationId = "studio.iey"
        testInstrumentationRunner = "studio.iey.HardwarePaletteTest"
        minSdk = androidApiFloor
        ndk.abiFilters.addAll(requestedAbis)
        targetSdk = 36
        buildConfigField("String", "REVISION", "\"$revision\"")
        // Signed local and CI packages share a UTC clock so either can upgrade the other.
        versionCode = providers.gradleProperty("ieyAndroidVersionCode").orNull?.toInt()
            ?: (1_000_000 + developmentBuild)
        versionName = appVersion
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Record ART rules using original method names, with the same release settings.
        create("profile") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
        }
        create("preview") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    sourceSets["main"].apply {
        kotlin.directories.add(uniffiDir.get().asFile.path)
        jniLibs.directories.add(rustJniDir.get().asFile.path)
    }
}

dependencies {
    implementation(libs.androidFoundation)
    implementation(libs.androidAnimation)
    implementation(libs.androidUi)
    implementation(libs.androidRuntime)
    implementation(libs.androidMaterial)
    implementation(libs.activity)
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    testImplementation(kotlin("test-junit"))
    testRuntimeOnly("net.java.dev.jna:jna:5.18.1@jar")
    implementation(libs.zxing.core)
    implementation(libs.coroutines.core)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation("com.netease.nimlib:basesdk:10.11.2")
    implementation("com.netease.nimlib:chatroom:10.11.2")
    implementation(libs.adaptiveLayout)
    implementation(libs.materialColorUtilities)
    implementation(libs.datetime)
    implementation(libs.serialization.json)
    implementation(libs.events)
    implementation(libs.nav)
    implementation(libs.coil.compose)
    implementation(libs.coil.network)

    // Trace state reads/writes only in diagnostics.
    add("debugImplementation", libs.composeTracing)
    add("profileImplementation", libs.composeTracing)
}

val ndkDirectory = androidComponents.sdkComponents.ndkDirectory
// Cache the linked library as well as Cargo dependencies. A fresh checkout
// changes source timestamps even when only the Compose UI changed.
fun Exec.nativeInputs() {
    inputs.files(fileTree(rustRoot) {
        include("Cargo.*", "crates/iey-core/**", "crates/iey-ffi/**", "crates/iey-audio/**")
        exclude("crates/*/tests/**", "crates/*/examples/**")
    }).withPathSensitivity(PathSensitivity.RELATIVE)
    val compiler = providers.environmentVariable("IEY_RUST_TOOLCHAIN")
    inputs.property("compiler", compiler.orElse("local"))
    outputs.cacheIf { compiler.isPresent }
}

val androidRust = requestedAbis.associateWith { abi ->
    val triple = nativeTargets.getValue(abi)
    val library = rustRoot.resolve("target/$triple/release/libiey_ffi.so")
    tasks.register<Exec>("buildIeyRust" + abi.replace("-", "").replace("_", "")) {
        nativeInputs()
        inputs.property("androidToolchain", "$androidNdkVersion/$androidApiFloor/$triple")
        outputs.file(library)
        workingDir(rustRoot)
        commandLine("cargo", "build", "--locked", "--release", "-p", "iey-ffi", "--target", triple)
        doFirst {
            val tools = ndkDirectory.get().asFile.resolve("toolchains/llvm/prebuilt").listFiles().orEmpty()
                .single { it.isDirectory }.resolve("bin")
            val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
            val clangTarget = if (abi == "armeabi-v7a") "armv7a-linux-androideabi" else triple
            val clang = tools.resolve("$clangTarget$androidApiFloor-clang" + if (windows) ".cmd" else "").absolutePath
            val ar = tools.resolve("llvm-ar" + if (windows) ".exe" else "").absolutePath
            val suffix = triple.replace('-', '_')
            environment("CARGO_TARGET_DIR", rustRoot.resolve("target"))
            environment("CC_$suffix", clang)
            environment("AR_$suffix", ar)
            environment("CARGO_TARGET_${suffix.uppercase()}_LINKER", clang)
        }
    }
}
val packageAndroidRust = tasks.register<Sync>("packageAndroidRust") {
    into(rustJniDir)
    androidRust.forEach { (abi, task) -> from(task) { into(abi) } }
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach {
    dependsOn(packageAndroidRust)
}

// UniFFI and JVM tests share one host build. APKs only package the NDK targets.
val hostLibrary = rustRoot.resolve("target/release").resolve(System.mapLibraryName("iey_ffi"))
val hostRust = tasks.register<Exec>("buildHostRust") {
    nativeInputs()
    workingDir(rustRoot)
    commandLine("cargo", "build", "--locked", "--release", "-p", "iey-ffi")
    environment("CARGO_TARGET_DIR", rustRoot.resolve("target"))
    outputs.file(hostLibrary)
}

val generateBindings = tasks.register<Exec>("generateKotlinBindings") {
    nativeInputs()
    inputs.files(hostRust).withPathSensitivity(PathSensitivity.NAME_ONLY)
    outputs.dir(uniffiDir)
    workingDir(rustRoot)
    environment("CARGO_TARGET_DIR", rustRoot.resolve("target"))
    commandLine(
        "cargo", "run", "--locked", "-p", "iey-ffi", "--features", "bindgen",
        "--bin", "uniffi-bindgen", "--", "generate", "--library", hostLibrary,
        "--language", "kotlin", "--out-dir", uniffiDir.get().asFile, "--no-format",
    )
}
tasks.named("preBuild") { dependsOn(generateBindings) }

tasks.withType<Test>().configureEach {
    inputs.files(hostRust)
    systemProperty("jna.library.path", rustRoot.resolve("target/release"))
}
