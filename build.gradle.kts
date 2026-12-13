import java.time.Duration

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
val virtualLoad = providers.gradleProperty("virtualLoad").orNull.toBoolean()
require(!virtualLoad || headlessGame) { "virtualLoad requires headlessGame" }
val smokePhoton = providers.gradleProperty("smokePhoton").orNull.toBoolean()
val peerDirectory = providers.gradleProperty("serverSmokeBatch").orNull?.let { batch ->
    require(batch.matches(Regex("[a-zA-Z0-9_-]+")) && !headlessGame && !smokePhoton)
    layout.buildDirectory.dir("server-smoke/$batch").get().asFile
}
val smokeDirectory = providers.gradleProperty("clientSmokeBatch").orNull?.let { batch ->
    require(batch.matches(Regex("[a-zA-Z0-9_-]+")) && !headlessGame && peerDirectory == null)
    layout.buildDirectory.dir("client-smoke/$batch/game").get().asFile
}
val smokeSources = (smokeDirectory ?: peerDirectory)?.let {
    sourceSets.create("clientSmoke") {
        compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
        runtimeClasspath += sourceSets.main.get().runtimeClasspath
    }
}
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
    if (smokePhoton) {
        exclusiveContent {
            forRepository { maven("https://maven.firstdark.dev/snapshots") }
            filter {
                includeGroup("com.lowdragmc.photon")
                includeGroup("com.lowdragmc.ldlib2")
                includeGroup("com.lowdragmc.kilagraph")
            }
        }
    }
    if (headlessGame && testMods.any { it.startsWith("maven.modrinth:jade:") }) {
        exclusiveContent {
            forRepository { maven("https://api.modrinth.com/maven") }
            filter { includeModule("maven.modrinth", "jade") }
        }
    }
    exclusiveContent {
        forRepository { maven("https://dl.cloudsmith.io/public/geckolib3/geckolib/maven/") }
        filter { includeGroup("com.geckolib") }
    }
    if (testMods.isNotEmpty() || smokeSources != null) {
        exclusiveContent {
            forRepository { maven("https://maven.theillusivec4.top/") }
            filter { includeGroup("top.theillusivec4.curios") }
        }
    }
}

dependencies {
    compileOnly("com.geckolib:geckolib-neoforge-26.1.2:5.5.3")
    if (seedVersion != null) api("org.unitego:SeedOfLight:$seedVersion")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testMods.forEach { coordinate -> testRuntimeOnly(coordinate) }
    if (smokeSources != null) {
        if (smokePhoton) {
            add(smokeSources.runtimeOnlyConfigurationName, "com.lowdragmc.ldlib2:ldlib2-neoforge-26.1:26.1.2.49")
            add(smokeSources.runtimeOnlyConfigurationName, "com.lowdragmc.kilagraph:kilagraph-neoforge-26.1:26.1.0.18")
            add(smokeSources.runtimeOnlyConfigurationName, "com.lowdragmc.photon:photon-neoforge-26.1:26.1.2.12") { isTransitive = false }
        }
        add(smokeSources.compileOnlyConfigurationName, "top.theillusivec4.curios:curios-neoforge:15.0.0+26.1.2")
        testMods.forEach { add(smokeSources.runtimeOnlyConfigurationName, it) }
    }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

neoForge {
    version = "26.1.2.130"
    addModdingDependenciesTo(sourceSets.test.get())
    mods.register(modId) { sourceSet(sourceSets.main.get()) }
    if (smokeSources != null) mods.register("containment_smoke") { sourceSet(smokeSources) }
    unitTest {
        enable()
        testedMod.set(mods.named(modId))
        loadedMods.set(setOf(mods.named(modId).get()))
    }
    runs {
        if (peerDirectory != null && smokeSources != null) {
            val port = providers.gradleProperty("serverSmokePort").get().toInt()
            require(port in 1024..65535)
            for (role in listOf("Host", "PeerOne", "PeerTwo")) register("smoke$role") {
                val directory = peerDirectory.resolve(role)
                if (role == "Host") {
                    server()
                    programArgument("--nogui")
                } else {
                    client()
                    programArguments.addAll("--width", "640", "--height", "480", "--username", role,
                        "--quickPlayMultiplayer", "127.0.0.1:$port")
                }
                gameDirectory = directory
                sourceSet.set(smokeSources)
                loadedMods.set(listOf(neoForge.mods[modId], neoForge.mods["containment_smoke"]))
                systemProperty("containment.smokeDir", directory.absolutePath)
                systemProperty("containment.peerRole", role)
                systemProperty("containment.peerPort", port.toString())
                systemProperty("containment.peerFull", testMods.isNotEmpty().toString())
            }
        }
        if (smokeSources != null && smokeDirectory != null) register("smokeClient") {
            client()
            sourceSet.set(smokeSources)
            loadedMods.set(listOf(neoForge.mods[modId], neoForge.mods["containment_smoke"]))
            gameDirectory = smokeDirectory
            systemProperty("containment.smokeDir", smokeDirectory.absolutePath)
            systemProperty("containment.smokePhoton", smokePhoton.toString())
            systemProperty("containment.smokeContent", (testMods.any { it.contains(":EGO-Equipment:") } &&
                testMods.any { it.contains(":EGO-Abnormalities:") }).toString())
            programArguments.addAll("--width", "960", "--height", "540")
        }
        register("client") {
            client()
            loadedMods.set(listOf(neoForge.mods[modId]))
            gameDirectory = file("run/client")
        }
        register("server") {
            server()
            loadedMods.set(listOf(neoForge.mods[modId]))
            gameDirectory = file("run/server")
            programArgument("--nogui")
        }
    }
}

if (peerDirectory != null) {
    tasks.register("preparePeerSmoke") {
        val roles = listOf("Host", "PeerOne", "PeerTwo")
        roles.forEach { dependsOn("createSmoke${it}LaunchScript") }
        doLast {
            for (role in roles) {
                val run = tasks.named<JavaExec>("runSmoke$role").get()
                val arguments = run.jvmArgumentProviders.flatMap { it.asArguments() }
                val directory = peerDirectory.resolve(role)
                check(directory.listFiles().orEmpty().isEmpty()) { "Use a fresh serverSmokeBatch" }
                directory.mkdirs()
                directory.resolve("modules.txt").writeText(arguments.single())
                for (file in listOf("RunVmArgs", "RunClasspath", "RunProgramArgs")) {
                    layout.buildDirectory.file("moddev/smoke$role$file.txt").get().asFile.copyTo(directory.resolve("$file.txt"))
                }
            }
        }
    }
}

if (smokePhoton) {
    val fixture = file("../Lobecorp/resources/ldlib2/assets/photon/fx/first_effect.fx")
    require(smokeSources != null && fixture.isFile) { "Photon smoke requires a client batch and the sibling test effect" }
    configurations[smokeSources.runtimeClasspathConfigurationName].shouldResolveConsistentlyWith(configurations.runtimeClasspath.get())
    tasks.named<ProcessResources>(smokeSources.processResourcesTaskName) {
        from(fixture) { into("assets/containment_smoke/fx") }
    }
}

if (smokeDirectory != null) {
    tasks.matching { it.name == "runSmokeClient" }.configureEach {
        timeout.set(Duration.ofMinutes(5))
        doFirst {
            require(smokeDirectory.listFiles().orEmpty().isEmpty()) { "Use a fresh clientSmokeBatch" }
            val config = smokeDirectory.resolve("config")
            check(config.mkdirs())
            config.resolve("fml.toml").writeText("earlyWindowControl = false\nversionCheck = false\n")
            smokeDirectory.resolve("options.txt").writeText(
                "fullscreen:false\nonboardAccessibility:false\npauseOnLostFocus:false\nsoundCategory_master:0.0\nrenderDistance:4\n"
            )
        }
        doLast {
            val log = smokeDirectory.resolve("logs/latest.log").readText()
            check(log.contains("SMOKE saved and disconnected hidden=true grabbed=false")) { "Client did not finish smoke test" }
            check(!Regex("/(ERROR|FATAL)]|Missing block model:|Missing texture references in model|Unknown geo model format").containsMatchIn(log)) {
                "Client log contains errors or unresolved models"
            }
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
        useJUnitPlatform { includeTags(if (virtualLoad) "virtual-load" else "headless-game") }
        if (virtualLoad) testLogging.showStandardStreams = true
        outputs.upToDateWhen { false }
        providers.gradleProperty("legacyWorldCopy").orNull?.let {
            systemProperty("containment.legacyWorldCopy", file(it).absolutePath)
        }
    }
}
publishing.publications.register<MavenPublication>("mod") { from(components["java"]) }
