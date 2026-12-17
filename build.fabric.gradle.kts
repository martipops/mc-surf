// A Fabric node (versions/<mc>-fabric): the loader-neutral game side from src/main, the Fabric entry points from
// src/fabric (plain Java), plus :core's classes in the same jar.
plugins {
    // Picks the Loom variant for the version: remapping (Mojang names) before 26.1, plain from 26.1 on.
    id("dev.kikugie.loom-back-compat")
}

val modId = sc.properties["mod.id"]
version = "${sc.properties["mod.version"]}+fabric-${sc.current.version}"
base.archivesName = modId

val requiredJava = when {
    sc.current.parsed >= "26.1" -> 25
    sc.current.parsed >= "1.20.5" -> 21
    else -> 17
}
java.toolchain.languageVersion = JavaLanguageVersion.of(requiredJava)

// Run folders: 26.1.2's are run/fabric-*; each newer version's apart (it upgrades the world it opens): fabric263-*, fabric264-*.
val fabricRun = if (sc.current.version == "26.1.2") "fabric" else "fabric" + sc.current.version.replace(".", "")

dependencies {
    // Only the Fabric API modules used.
    fun fapi(vararg modules: String) {
        for (it in modules) modImplementation(fabricApi.module(it, sc.properties["deps.fabric_api"]))
    }
    minecraft("com.mojang:minecraft:${sc.current.version}")
    loomx.applyMojangMappings()
    modImplementation("net.fabricmc:fabric-loader:${sc.properties["deps.fabric_loader"]}")
    fapi("fabric-api-base", "fabric-lifecycle-events-v1", "fabric-networking-api-v1", "fabric-command-api-v2",
        "fabric-creative-tab-api-v1", "fabric-key-mapping-api-v1", "fabric-rendering-v1", "fabric-events-interaction-v0",
        "fabric-resource-loader-v1", "fabric-entity-events-v1",
        // Keeps the registries open while mods register (the Ramp Tool) and syncs them to clients.
        "fabric-registry-sync-v0")
    implementation(project(":core"))
    // Mod Menu (optional): its Configure button opens the settings screen. Compile only; never bundled.
    modCompileOnly("com.terraformersmc:modmenu:${sc.properties["deps.modmenu"]}") { isTransitive = false }
}

repositories {
    maven("https://maven.terraformersmc.com/releases/") {
        name = "TerraformersMC"
        content { includeGroup("com.terraformersmc") }
    }
}

loom {
    fabricModJsonPath = rootProject.file("src/fabric/resources/fabric.mod.json")
    runs {
        named("client") {
            runDir = "../../run/fabric-client"
            programArgs("--username", "FabricSurfer")
            environmentVariable("WAYLAND_DISPLAY", System.getenv("WAYLAND_DISPLAY") ?: "wayland-1")
            environmentVariable("DISPLAY", System.getenv("DISPLAY") ?: ":0")
        }
        named("server") {
            // 26.4's apart: it upgrades the world it opens (scripts/play.sh selftest-mp-26.4 sets it up).
            runDir = "../../run/${fabricRun}-server"
            // scripts/play.sh loadtest-26.3: mc-surf's payloads counted (NetStats) for the load test's byte rates.
            property("mcsurf.perf", System.getenv("SURF_PERF") ?: "false")
            // scripts/play.sh loadtest-26.3: starts of these sizes fail at their last bot (after or inside its join).
            property("mcsurf.loadtest.fail", System.getenv("SURF_LOADTEST_FAIL") ?: "")
            // scripts/play.sh's self-tests: the server's test-only commands (Platform.SELFTEST_RUN) and self-test hooks
            // (server/SelfTestHooks) are there.
            property("mcsurf.selftest", System.getenv("SURF_SELFTEST_SERVER") ?: "false")
        }
        // The multiplayer self-test against that dev server (scripts/play.sh selftest-mp-26.4; SURF_PORT, default 25588,
        // so it never meets the 26.1.2 dev server on 25587).
        register("selftest") {
            client()
            runDir = "../../run/${fabricRun}-selftest"
            programArgs("--username", "SurfDev", "--quickPlayMultiplayer", "localhost:" + (System.getenv("SURF_PORT") ?: "25588"))
            property("mcsurf.selftest", "true")
            property("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
            // scripts/play.sh loadtest-26.3: the bot load test after the result.
            property("mcsurf.selftest.loadtest", System.getenv("SURF_SELFTEST_LOADTEST") ?: "false")
            environmentVariable("WAYLAND_DISPLAY", System.getenv("WAYLAND_DISPLAY") ?: "wayland-1")
            environmentVariable("DISPLAY", System.getenv("DISPLAY") ?: ":0")
        }
        // The single-player self-test (scripts/play.sh selftest-fabric, selftest-26.4), in its own folder like
        // NeoForge's selftestSp; 26.4's apart (it upgrades the world and options it opens).
        register("selftestSp") {
            client()
            runDir = "../../run/${fabricRun}-selftest-sp"
            programArgs("--username", "SurfDev", "--quickPlaySingleplayer", "surf")
            property("mcsurf.selftest", "true")
            property("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
            environmentVariable("WAYLAND_DISPLAY", System.getenv("WAYLAND_DISPLAY") ?: "wayland-1")
            environmentVariable("DISPLAY", System.getenv("DISPLAY") ?: ":0")
        }
        // The self-test in a compatibility instance under the gitignored test-instances/ (SURF_COMPAT, default
        // fabric-fo: Fabulously Optimized), as NeoForge's compat run (docs/compatibility.md).
        register("compat") {
            client()
            runDir = "../../test-instances/" + (System.getenv("SURF_COMPAT") ?: "fabric-fo")
            programArgs("--username", "SurfDev", "--quickPlaySingleplayer", "surf")
            property("mcsurf.selftest", "true")
            property("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
            environmentVariable("WAYLAND_DISPLAY", System.getenv("WAYLAND_DISPLAY") ?: "wayland-1")
            environmentVariable("DISPLAY", System.getenv("DISPLAY") ?: ":0")
        }
    }
}

sourceSets.main.get().java.srcDir(rootProject.file("src/fabric/java"))
// src/fabric isn't run through Stonecutter: the few Fabric calls that differ by game version are in src/fabric/compat/<mc>.
val fabricCompat = if (sc.current.parsed >= "26.4") "26.4" else "26.1"
sourceSets.main.get().java.srcDir(rootProject.file("src/fabric/compat/$fabricCompat/java"))
sourceSets.main.get().resources.srcDir(rootProject.file("src/fabric/resources"))

// The CS:S maps in the repo's maps/ folder (gitignored) go in the jar with an index, as on NeoForge (server/MapSeed).
// Only when asked for (-Pmcsurf.bundleMaps=true or SURF_BUNDLE_MAPS=1): third-party maps, never in a release.
val bundleMapsOn = (providers.gradleProperty("mcsurf.bundleMaps").orNull ?: providers.environmentVariable("SURF_BUNDLE_MAPS").orNull)
    .let { it == "true" || it == "1" }
val bundledMaps = rootProject.fileTree("maps") { include("*.bsp"); if (!bundleMapsOn) exclude("**") }
val mapIndex = tasks.register("mapIndex") {
    val names = bundledMaps.files.map { it.name }.sorted()
    val outFile = layout.buildDirectory.file("generated/mapIndex/mcsurf/maps/index.txt")
    inputs.property("maps", names)
    outputs.file(outFile)
    doLast {
        val f = outFile.get().asFile
        f.parentFile.mkdirs()
        f.writeText(names.joinToString("\n", postfix = "\n"))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    // Every error at once (a port sees hundreds).
    options.compilerArgs.addAll(listOf("-Xmaxerrs", "1000"))
}

tasks.named<ProcessResources>("processResources") {
    val props = mapOf(
        "id" to modId,
        "name" to sc.properties["mod.name"],
        "version" to sc.properties["mod.version"],
        "license" to sc.properties["mod.license"],
        "minecraft" to sc.properties["mod.mc_compat"],
        "loader" to sc.properties["deps.fabric_loader"],
        "java" to "JAVA_$requiredJava",
    )
    inputs.properties(props)
    filesMatching(listOf("fabric.mod.json")) { expand(props) }
    from(rootProject.file("LICENSE")) { into("META-INF"); rename { "LICENSE-mcsurf.txt" } }
    from(bundledMaps) { into("mcsurf/maps") }
    from(mapIndex) { into("mcsurf/maps") }
}

// One jar: :core's classes go in with the game side.
val coreClasses: Configuration by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies { coreClasses(project(":core", "classesOut")) }
tasks.named<Jar>("jar") {
    from(coreClasses)
}
