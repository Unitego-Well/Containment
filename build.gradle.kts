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
val testMods = providers.gradleProperty("testModCoordinates").orNull?.split(',')?.map(String::trim).orEmpty()
val headlessGame = providers.gradleProperty("headlessGame").orNull.toBoolean()
if (headlessGame) {
    val fixture = file("../Lobecorp/src/headless/java")
    require(fixture.isDirectory) { "Headless tests require the sibling Lobecorp test fixture" }
    sourceSets.test {
        java.srcDir(fixture)
        java.srcDir("src/headless/java")
    }
}

repositories {
    mavenLocal()
    mavenCentral()
    if (headlessGame && testMods.any { it.startsWith("maven.modrinth:jade:") }) {
        exclusiveContent {
            forRepository { maven("https://api.modrinth.com/maven") }
            filter { includeModule("maven.modrinth", "jade") }
        }
    }
    if (testMods.isNotEmpty()) {
        exclusiveContent {
            forRepository { maven("https://dl.cloudsmith.io/public/geckolib3/geckolib/maven/") }
            filter { includeGroup("com.geckolib") }
        }
        exclusiveContent {
            forRepository { maven("https://maven.theillusivec4.top/") }
            filter { includeGroup("top.theillusivec4.curios") }
        }
    }
}

dependencies {
    if (seedVersion != null) api("org.unitego:SeedOfLight:$seedVersion")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testMods.forEach { coordinate -> testRuntimeOnly(coordinate) }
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
        "seedVersion" to seedVersion.orEmpty())
    inputs.properties(metadata)
    filesMatching("META-INF/neoforge.mods.toml") { expand(metadata) }
}

tasks.withType<JavaCompile>().configureEach { options.encoding = "UTF-8" }
tasks.test {
    useJUnitPlatform()
    systemProperty("containment.testMods", testMods.joinToString(","))
    if (headlessGame) {
        useJUnitPlatform { includeTags("headless-game") }
        outputs.upToDateWhen { false }
        providers.gradleProperty("legacyWorldCopy").orNull?.let {
            systemProperty("containment.legacyWorldCopy", file(it).absolutePath)
        }
    }
}
publishing.publications.register<MavenPublication>("mod") { from(components["java"]) }
