import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Properties

plugins {
    alias(libs.plugins.kmp)
    alias(libs.plugins.compiler)
    alias(libs.plugins.serialization)
    alias(libs.plugins.cmp)
}

kotlin {
    jvmToolchain(21)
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
        val sharedJvm = rootProject.file("../shared/kotlin")
        val bindings = rootProject.file("../rust/bindings/kotlin")
        val desktopMain by getting {
            kotlin.srcDirs(sharedJvm, bindings)
            resources.srcDir(rootProject.file("../shared/resources"))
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
apply(from = rootProject.file("../shared/version.gradle.kts"))
val appVersion = extra["ieyProductVersion"] as String
val revision = extra["ieyRevision"] as String
val nativeVersion = extra["ieyNativeVersion"] as String

// Cache the linked library as well as Cargo dependencies. A fresh checkout
// changes source timestamps even when only the Compose UI changed.
fun Exec.nativeInputs() {
    inputs.files(fileTree(rustRoot) { include("Cargo.*", "crates/**") })
        .withPathSensitivity(PathSensitivity.RELATIVE)
    val compiler = providers.environmentVariable("IEY_RUST_TOOLCHAIN")
    inputs.property("compiler", compiler.orElse("local"))
    outputs.cacheIf { compiler.isPresent }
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
