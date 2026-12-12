plugins {
    `java-library`
    `maven-publish`
    id("net.neoforged.moddev") version "2.0.149"
}

group = "org.unitego"
version = providers.gradleProperty("modVersion").get()
java.toolchain.languageVersion = JavaLanguageVersion.of(25)
java.withSourcesJar()

val modId = providers.gradleProperty("modId").get()
val seedVersion = providers.gradleProperty("seedVersion").orNull
val curiosVersion = providers.gradleProperty("curiosVersion").orNull

repositories {
    mavenLocal()
    mavenCentral()
    if (curiosVersion != null) {
        exclusiveContent {
            forRepository { maven("https://maven.theillusivec4.top/") }
            filter { includeGroup("top.theillusivec4.curios") }
        }
    }
}

dependencies {
    if (seedVersion != null) api("org.unitego:SeedOfLight:$seedVersion")
    if (curiosVersion != null) implementation("top.theillusivec4.curios:curios-neoforge:$curiosVersion")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

neoForge {
    version = "26.1.2.130"
    addModdingDependenciesTo(sourceSets.test.get())
    mods.register(modId) { sourceSet(sourceSets.main.get()) }
    unitTest {
        enable()
        testedMod.set(mods.named(modId))
        loadedMods.set(setOf(mods.named(modId).get()))
    }
    runs {
        register("client") {
            client()
            gameDirectory = file("run/client")
        }
        register("server") {
            server()
            gameDirectory = file("run/server")
            programArgument("--nogui")
        }
    }
}

tasks.processResources {
    val metadata = mapOf("version" to project.version.toString(), "modId" to modId,
        "displayName" to providers.gradleProperty("displayName").get(),
        "seedVersion" to seedVersion.orEmpty(), "curiosVersion" to curiosVersion.orEmpty())
    inputs.properties(metadata)
    filesMatching("META-INF/neoforge.mods.toml") { expand(metadata) }
}

tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }
tasks.test { useJUnitPlatform() }
publishing.publications.register<MavenPublication>("mod") { from(components["java"]) }
