pluginManagement {
    repositories {
        gradlePluginPortal()
        maven("https://maven.neoforged.net/releases")
        mavenCentral()
    }
}

rootProject.name = providers.gradleProperty("artifact").get()
if (rootProject.name != "SeedOfLight" && file("../SeedOfLight/settings.gradle.kts").isFile) {
    includeBuild("../SeedOfLight")
}
