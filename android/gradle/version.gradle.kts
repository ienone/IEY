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
extra["ieyProductVersion"] = appVersion
extra["ieyRevision"] = revision
extra["ieyDevelopmentBuild"] = buildNumber ?: developmentVersion.substringAfterLast('.').toInt()
