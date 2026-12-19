import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    alias(libs.plugins.kmp)
    alias(libs.plugins.compiler)
    alias(libs.plugins.serialization)
    alias(libs.plugins.cmp)
    alias(libs.plugins.android)
}

kotlin {
    jvmToolchain(21)
    androidTarget()
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            implementation(libs.foundation)
            implementation(libs.material)
            implementation(libs.adaptiveLayout)
            implementation(libs.materialColorUtilities)
            implementation(libs.datetime)
            implementation(libs.serialization.json)
            implementation(libs.events)
            implementation(libs.nav)
            implementation(libs.coil.compose)
            implementation(libs.coil.network)
        }
        val sharedJvm = file("src/jvmSharedMain/kotlin")
        val bindings = rootProject.file("../rust/bindings/kotlin")
        androidMain {
            kotlin.srcDirs(sharedJvm, bindings)
            dependencies {
                implementation(libs.androidFoundation)
                implementation(libs.androidAnimation)
                implementation(libs.androidUi)
                implementation(libs.androidRuntime)
                implementation(libs.androidMaterial)
                implementation(libs.activity)
                implementation("net.java.dev.jna:jna:5.18.1@aar")
                implementation(libs.zxing.core)
                implementation(libs.coroutines.core)
                implementation(libs.media3.exoplayer)
                implementation(libs.media3.session)
                implementation("com.netease.nimlib:basesdk:10.11.2")
                implementation("com.netease.nimlib:chatroom:10.11.2")
            }
        }
        val desktopMain by getting {
            kotlin.srcDirs(sharedJvm, bindings)
            dependencies {
                implementation(libs.jna)
                implementation("net.java.dev.jna:jna-platform:5.15.0")
                implementation(libs.coroutines.core)
                implementation(libs.zxing.core)
                implementation(compose.desktop.currentOs)
            }
        }
        val desktopTest by getting {
            dependencies { implementation(kotlin("test-junit")) }
        }
    }
}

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
// Android upgrades compare versionCode across both preview and tagged builds.
val buildNumber = providers.gradleProperty("ieyBuildNumber").orNull?.toInt()
val revision = providers.environmentVariable("GITHUB_SHA").orNull?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }.orEmpty()
val developmentVersion = providers.gradleProperty("ieyDevelopmentVersion").get()
val appVersion = providers.gradleProperty("ieyVersion").orNull
    ?: buildNumber?.let { developmentVersion.substringBeforeLast('.') + ".$it" }
    ?: developmentVersion
val number = "(?:0|[1-9][0-9]*)"
require(Regex("""$number\.$number\.$number(?:-(?:alpha|beta|rc)\.[1-9][0-9]*)?""").matches(appVersion)) {
    "Expected a version such as 0.0.19, 0.0.19-alpha.1, 0.0.19-beta.1 or 0.0.19-rc.1"
}
// Continue after preview.7. Native installers need numeric versions above the old 1.0.x series.
val installerBuild = buildNumber?.plus(1) ?: 8
val nativeVersion = "1.1.$installerBuild"
tasks.register("writeInstallerVersions") {
    val metadata = layout.buildDirectory.file("installer-versions.txt")
    inputs.property("appVersion", appVersion)
    inputs.property("nativeVersion", nativeVersion)
    outputs.file(metadata)
    doLast { metadata.get().asFile.writeText("$appVersion\n$nativeVersion\n") }
}
val rustJniDir = layout.buildDirectory.dir("generated/ieyRust/jniLibs")
android {
    buildFeatures { buildConfig = true }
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
            ?: (1_000_000 + installerBuild)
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
    sourceSets["main"].baselineProfiles.srcDir("src/androidMain/baselineProfiles")
    sourceSets["main"].resources.srcDir("src/commonMain/resources")
    sourceSets["main"].jniLibs.srcDir(rustJniDir.get().asFile)
}

// Trace state reads/writes only in diagnostics, never in the shipped player.
dependencies {
    add("debugImplementation", libs.composeTracing)
    add("profileImplementation", libs.composeTracing)
}

val ndkDirectory = androidComponents.sdkComponents.ndkDirectory
// Cache the linked library as well as Cargo dependencies. A fresh checkout
// changes source timestamps even when only the Compose UI changed.
fun Exec.nativeInputs() {
    inputs.files(fileTree(rustRoot) { include("Cargo.*", "crates/**") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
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

val rustRelease = rootProject.file("../rust/target/release").canonicalFile
val appResources = layout.buildDirectory.dir("trialResources")
val isMacHost = System.getProperty("os.name").startsWith("Mac")
val buildDesktopRust = tasks.register<Exec>("buildDesktopRust") {
    nativeInputs()
    outputs.file(rustRelease.resolve(System.mapLibraryName("iey_ffi")))
    workingDir(rustRoot)
    commandLine("cargo", "build", "--locked", "--release", "-p", "iey-ffi")
}
val copyDesktopRust = tasks.register<Sync>("copyDesktopRust") {
    from(buildDesktopRust)
    into(appResources.map { it.dir("common") })
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(copyDesktopRust) }

compose.desktop {
    application {
        mainClass = "studio.iey.MainKt"
        jvmArgs += listOf(
            "-Diey.revision=$revision",
            "-Diey.version=$appVersion",
            "-Dskiko.gpu.resourceCacheLimit=48M", "-Dskiko.buffering=DOUBLE",
            // Leave room for the first screens before a full collection. The code cache
            // reservation is virtual, and the Java heap retains its existing upper bound.
            "-Xms32m", "-Xmx384m", "-XX:+UseSerialGC",
            "-XX:ReservedCodeCacheSize=128m", "-XX:MetaspaceSize=48m",
            "-XX:MinHeapFreeRatio=15", "-XX:MaxHeapFreeRatio=30", "-XX:-ShrinkHeapInSteps",
            "-XX:TieredStopAtLevel=1", "-XX:CICompilerCount=2",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            linux { packageName = "iey" }
            windows {
                upgradeUuid = "f71a9107-2652-42ac-b4e3-85c43888aa35"
                menu = true
                shortcut = true
            }
            packageName = "IEY"
            packageVersion = nativeVersion
            modules("java.net.http", "java.naming", "java.management", "java.sql", "jdk.crypto.ec", "jdk.unsupported", "jdk.charsets")
            appResourcesRootDir.set(appResources)
            macOS {
                bundleID = "studio.iey.music"
                providers.gradleProperty("ieyMacSigningIdentity").orNull?.let { identity ->
                    signing {
                        sign.set(true)
                        this.identity.set(identity)
                    }
                }
                iconFile.set(project.file("src/desktopMain/resources/IEY.icns"))
            }
        }
    }
}

val macBundle = layout.buildDirectory.dir("compose/binaries/main/app/IEY.app")
val localSigningFile = rootProject.layout.projectDirectory.file("local.properties")
val localSigningFingerprint = providers.fileContents(localSigningFile).asText.orNull?.let { text ->
    Properties().apply { load(text.reader()) }.getProperty("ieyLocalSigningFingerprint")?.trim()
}
val macIdentity = providers.gradleProperty("ieyMacSigningIdentity").orNull
if (isMacHost) tasks.matching { it.name == "createDistributable" }.configureEach {
    val archive = project.file("packaging/macos/archive-classes.sh")
    val profile = project.file("packaging/macos/foreground-classes.txt")
    val jdk = System.getProperty("java.home")
    inputs.files(archive, profile)
    doLast {
        val bundle = macBundle.get().asFile.absolutePath
        check(ProcessBuilder("/bin/sh", archive.absolutePath, bundle, jdk, profile.absolutePath)
            .inheritIO().start().waitFor() == 0) { "IEY class archive generation or validation failed" }
        // The archive and launcher configuration must be covered by the final signature.
        if (localSigningFingerprint == null || macIdentity != null) {
            check(ProcessBuilder("codesign", "--force", "--sign", macIdentity ?: "-",
                "--preserve-metadata=identifier,entitlements,flags,runtime", bundle)
                .inheritIO().start().waitFor() == 0) { "Could not sign the archived application" }
        }
    }
}

// Local certificates are not Apple Developer ID identities. Sign the final launcher
// after jpackage has embedded its JVM entitlements and before it builds the DMG.
if (localSigningFingerprint != null && macIdentity == null) {
    val signer = project.file("packaging/macos/sign-local-mac.sh")
    tasks.matching { it.name == "createDistributable" }.configureEach {
        inputs.property("localSigningFingerprint", localSigningFingerprint)
        inputs.file(signer)
        doLast {
            val result = ProcessBuilder("/bin/sh", signer.absolutePath, localSigningFingerprint,
                macBundle.get().asFile.absolutePath).inheritIO().start().waitFor()
            check(result == 0) { "IEY local signing failed. Check the configured certificate in Keychain Access." }
        }
    }
    // jpackage signs its staging copy ad hoc even when the input app is signed.
    // Keep its Finder layout, but put the verified app back into the disk image.
    val repack = project.file("packaging/macos/package-local-mac.sh")
    val dmgDirectory = layout.buildDirectory.dir("compose/binaries/main/dmg")
    tasks.matching { it.name == "packageDmg" }.configureEach {
        inputs.property("localSigningFingerprint", localSigningFingerprint)
        inputs.file(repack)
        doLast {
            val result = ProcessBuilder("/bin/sh", repack.absolutePath,
                macBundle.get().asFile.absolutePath, dmgDirectory.get().asFile.absolutePath)
                .inheritIO().start().waitFor()
            check(result == 0) { "Failed to preserve IEY local signing in the DMG." }
        }
    }
}

val desktopTests = tasks.named<Test>("desktopTest") {
    dependsOn(buildDesktopRust)
    systemProperty("jna.library.path", rustRelease)
    inputs.files(buildDesktopRust)
    exclude("**/LiveNeteaseTest.class")
    systemProperty("java.awt.headless", "true")
}

tasks.register<Test>("liveNeteaseTest") {
    group = "verification"
    description = "Verify live NetEase data, login QR rendering and desktop playback"
    testClassesDirs = desktopTests.get().testClassesDirs
    classpath = desktopTests.get().classpath
    dependsOn(buildDesktopRust)
    include("**/LiveNeteaseTest.class")
    systemProperty("jna.library.path", rustRelease)
    systemProperty("java.awt.headless", "true")
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}
