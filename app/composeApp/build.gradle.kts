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
            implementation(libs.foundationBaseline)
            implementation(libs.materialBaseline)
            implementation(libs.datetime)
            implementation(libs.serialization.json)
            implementation(libs.events)
            implementation(libs.nav)
            implementation(libs.coil.compose)
            implementation(libs.coil.network)
        }
        androidMain.dependencies { implementation(libs.activity) }
        val desktopMain by getting {
            kotlin.srcDir(rootProject.file("../rust/bindings/kotlin"))
            dependencies {
                implementation(libs.jna)
                implementation(libs.coroutines.core)
                implementation(libs.zxing.core)
                implementation(compose.desktop.currentOs)
                implementation(libs.foundation)
                implementation(libs.material)
            }
        }
        val desktopTest by getting {
            dependencies { implementation(kotlin("test-junit")) }
        }
    }
}

android {
    namespace = "studio.iey"
    compileSdk = 36
    defaultConfig {
        applicationId = "studio.iey"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

val rustRelease = rootProject.file("../rust/target/release").canonicalFile
compose.desktop {
    application {
        mainClass = "studio.iey.MainKt"
        jvmArgs += "-Djna.library.path=$rustRelease"
    }
}

tasks.register("resolveFrontend") {
    doLast {
        listOf("desktopRuntimeClasspath", "debugCompileClasspath").forEach {
            println("$it: " + configurations.getByName(it).resolve().size + " artifacts")
        }
    }
}

val qaDirectory = rootProject.file("../qa_artifacts/frontend").canonicalFile
val desktopTests = tasks.named<Test>("desktopTest") {
    exclude("**/LiveNeteaseTest.class")
    outputs.files(fileTree(qaDirectory) {
        include("*.png")
        exclude("live_*.png", "expanded_dark_home_playlists.png")
    })
    systemProperty("iey.qa", qaDirectory)
    systemProperty("java.awt.headless", "true")
}

tasks.register<Test>("liveNeteaseTest") {
    group = "verification"
    description = "Verify live NetEase data, artwork and desktop playback"
    testClassesDirs = desktopTests.get().testClassesDirs
    classpath = desktopTests.get().classpath
    include("**/LiveNeteaseTest.class")
    systemProperty("jna.library.path", rustRelease)
    systemProperty("iey.qa", qaDirectory)
    systemProperty("java.awt.headless", "true")
    filter.excludeTestsMatching("*.account*Preview")
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

tasks.register<Test>("accountPreview") {
    group = "verification"
    description = "Render IEY with the signed-in macOS account and actual artwork"
    testClassesDirs = desktopTests.get().testClassesDirs
    classpath = desktopTests.get().classpath
    filter.includeTestsMatching("studio.iey.LiveNeteaseTest.account*Preview")
    systemProperty("jna.library.path", rustRelease)
    systemProperty("iey.qa", qaDirectory.resolve("account"))
    systemProperty("java.awt.headless", "true")
    outputs.upToDateWhen { false }
}
