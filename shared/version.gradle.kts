val buildNumber = providers.gradleProperty("ieyBuildNumber").orNull?.toInt()
val revision = providers.environmentVariable("GITHUB_SHA").orNull?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }.orEmpty()
val developmentVersion = providers.gradleProperty("ieyDevelopmentVersion").orNull
    ?: java.util.Properties().apply {
        rootProject.file("../version.properties").inputStream().use { load(it) }
    }.getProperty("ieyDevelopmentVersion")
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
extra["ieyProductVersion"] = appVersion
extra["ieyRevision"] = revision
extra["ieyInstallerBuild"] = installerBuild
extra["ieyNativeVersion"] = nativeVersion

tasks.register("writeInstallerVersions") {
    val metadata = layout.buildDirectory.file("installer-versions.txt")
    inputs.property("appVersion", appVersion)
    inputs.property("nativeVersion", nativeVersion)
    outputs.file(metadata)
    doLast { metadata.get().asFile.writeText("$appVersion\n$nativeVersion\n") }
}
