// A NeoForge node (versions/<mc>-neoforge): the game side from src/, plus :core's classes in the same jar.
plugins {
    id("net.neoforged.moddev") version "2.0.149"
}

val modId = sc.properties["mod.id"]
version = "${sc.properties["mod.version"]}+neoforge-${sc.current.version}"
group = sc.properties["mod.group"]
base.archivesName = modId

val requiredJava = when {
    sc.current.parsed >= "26.1" -> 25
    sc.current.parsed >= "1.20.5" -> 21
    else -> 17
}
java.toolchain.languageVersion = JavaLanguageVersion.of(requiredJava)

// The dev server's port: 25587, or SURF_PORT (scripts/play.sh passes it on), so a test server can run beside another.
val devPort = System.getenv("SURF_PORT") ?: "25587"
val devServer = "localhost:$devPort"
// Other versions' self-tests and dev server keep apart from 26.1.2's folders: a newer game upgrades a world it opens.
val runSuffix = if (sc.current.version == "26.1.2") "" else "-${sc.current.version}"

neoForge {
    version = sc.properties["deps.neo_loader"]
    runs {
        // ./gradlew :26.1.2-neoforge:runClient: a dev client in run/client (offline name Dev).
        register("client") {
            client()
            gameDirectory = rootProject.file("run/client")
            // Straight into the test world (a creative flat world with cheats, run/client/saves/surf); SURF_WORLD picks
            // another save folder (scripts/play.sh fresh uses "fresh").
            programArguments.addAll("--username", "Surfer", "--quickPlaySingleplayer", System.getenv("SURF_WORLD") ?: "surf")
        }
        // The same client joining the dev server (scripts/play.sh mp).
        register("clientMp") {
            client()
            gameDirectory = rootProject.file("run/client")
            programArguments.addAll("--username", "Surfer", "--quickPlayMultiplayer", devServer)
        }
        // A second player for multiplayer tests, its own folder and name (scripts/play.sh mp2).
        register("client2") {
            client()
            gameDirectory = rootProject.file("run/client2")
            programArguments.addAll("--username", "Surfer2", "--quickPlayMultiplayer", devServer)
        }
        // The scripted check (SelfTest): joins the dev server, surfs, bhops, logs SELFTEST lines, quits.
        // A second player that only watches SurfDev, for the multiplayer check (scripts/play.sh mpcheck).
        register("watcher") {
            client()
            gameDirectory = rootProject.file("run/watcher")
            programArguments.addAll("--username", "SurfWatch", "--quickPlayMultiplayer", devServer)
            systemProperty("mcsurf.selftest", "true")
            systemProperty("mcsurf.watch", "SurfDev")
        }
        register("selftest") {
            client()
            gameDirectory = rootProject.file("run/selftest$runSuffix")
            programArguments.addAll("--username", "SurfDev", "--quickPlayMultiplayer", devServer)
            systemProperty("mcsurf.selftest", "true")
            systemProperty("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
            // scripts/play.sh selftest-persist: "build" before a server restart, "check" after it.
            systemProperty("mcsurf.selftest.persist", System.getenv("SURF_SELFTEST_PERSIST") ?: "")
            // scripts/play.sh selftest-boards: the same, for boards that can't be saved.
            systemProperty("mcsurf.selftest.boards", System.getenv("SURF_SELFTEST_BOARDS") ?: "")
        }
        // A recorded ghost race (SelfTest.ghostVideo): SURF_GHOST="<replay> <replay>" (saved runs in
        // run/server/mcsurf/replays), frames into run/ghostvideo/screenshots.
        register("ghostvideo") {
            client()
            gameDirectory = rootProject.file("run/ghostvideo")
            programArguments.addAll("--username", "SurfDev", "--quickPlayMultiplayer", devServer, "--width", "960", "--height", "540")
            systemProperty("mcsurf.selftest", "true")
            systemProperty("mcsurf.selftest.ghost", System.getenv("SURF_GHOST") ?: "")
            systemProperty("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
        }
        // The README's clip and screenshots (client/Media, scripts/media.sh): single player in its own folder, the mod's
        // own tutorial and a built course only, no CS:S textures read. With SURF_MEDIA_REPLAY (a replay in the run's
        // mcsurf/replays) and SURF_MEDIA_MAP: stills of that replay's ghost on that map instead, with its textures.
        register("media") {
            client()
            gameDirectory = rootProject.file("run/media")
            programArguments.addAll("--username", "SurfDev", "--quickPlaySingleplayer", "surf", "--width", "1920", "--height", "1080")
            val replay = System.getenv("SURF_MEDIA_REPLAY") ?: ""
            systemProperty("mcsurf.selftest", "true")
            systemProperty("mcsurf.media", "true")
            systemProperty("mcsurf.media.replay", replay)
            systemProperty("mcsurf.media.map", System.getenv("SURF_MEDIA_MAP") ?: "")
            systemProperty("mcsurf.textures.none", (replay.isEmpty()).toString())
        }
        // The self-test in single player (the integrated server, whose folder is "."): scripts/play.sh selftest-sp.
        register("selftestSp") {
            client()
            gameDirectory = rootProject.file("run/selftest-sp$runSuffix")
            programArguments.addAll("--username", "SurfDev", "--quickPlaySingleplayer", "surf")
            systemProperty("mcsurf.selftest", "true")
            systemProperty("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
        }
        // The single-player self-test in a compatibility instance (docs/compatibility.md): its own folder under
        // the gitignored test-instances/ (SURF_COMPAT, default neoforge-iris), whose mods/ holds Sodium, Iris etc.
        register("compat") {
            client()
            gameDirectory = rootProject.file("test-instances/" + (System.getenv("SURF_COMPAT") ?: "neoforge-iris"))
            programArguments.addAll("--username", "SurfDev", "--quickPlaySingleplayer", "surf")
            systemProperty("mcsurf.selftest", "true")
            systemProperty("mcsurf.selftest.map", System.getenv("SURF_SELFTEST_MAP") ?: "")
        }
        // The perf pass (scripts/play.sh perf): a big map and a big built course, timed, in its own instance under the
        // gitignored test-instances/ (SURF_PERF_INSTANCE, default perf), whose mods/ holds spark.
        register("perf") {
            client()
            gameDirectory = rootProject.file("test-instances/" + (System.getenv("SURF_PERF_INSTANCE") ?: "perf"))
            programArguments.addAll("--username", "SurfDev", "--quickPlaySingleplayer", "surf")
            systemProperty("mcsurf.perf", "true")
            systemProperty("mcsurf.perf.map", System.getenv("SURF_PERF_MAP") ?: "surf_utopia_v3")
            systemProperty("mcsurf.perf.points", System.getenv("SURF_PERF_POINTS") ?: "300")
        }
        // Z-fighting screenshots (scripts/play.sh shots): grazing views of the faces FaceCull leaves out, before and after.
        register("shots") {
            client()
            gameDirectory = rootProject.file("test-instances/" + (System.getenv("SURF_SHOTS_INSTANCE") ?: "perf"))
            programArguments.addAll("--username", "SurfDev", "--quickPlaySingleplayer", "surf")
            systemProperty("mcsurf.shots", System.getenv("SURF_SHOTS") ?: "surf_utopia_v3,surf_kitsune,surf_utopia,course")
        }
        register("server") {
            server()
            gameDirectory = rootProject.file("run/server$runSuffix")
            // --port wins over server.properties' server-port, so SURF_PORT moves a dev server without editing it.
            programArguments.addAll("--nogui", "--port", devPort)
            // SURF_SERVER_WORLD: another world folder under run/server (the self-tests' fresh copy), leaving the one
            // people play (server.properties' level-name) alone.
            System.getenv("SURF_SERVER_WORLD")?.let { programArguments.addAll("--world", it) }
            // scripts/play.sh's self-tests: the server's test-only commands (Platform.SELFTEST_RUN) and self-test hooks
            // (server/SelfTestHooks) are there.
            systemProperty("mcsurf.selftest", System.getenv("SURF_SELFTEST_SERVER") ?: "false")
        }
        configureEach {
            logLevel = org.slf4j.event.Level.INFO
            // A Gradle daemon started outside the desktop session has no display: default to the usual ones.
            environment("WAYLAND_DISPLAY", System.getenv("WAYLAND_DISPLAY") ?: "wayland-1")
            environment("DISPLAY", System.getenv("DISPLAY") ?: ":0")
        }
    }
    mods {
        register(modId) {
            sourceSet(sourceSets.main.get())
        }
    }
}

dependencies {
    implementation(project(":core"))
}

// The NeoForge entry points (plain Java, no Stonecutter comments): the loader-neutral game code in src/main
// reaches them only through Platform and the hooks they call.
sourceSets.main.get().java.srcDir(rootProject.file("src/neoforge/java"))

val generateModMetadata = tasks.register<ProcessResources>("generateModMetadata") {
    val props = mapOf(
        "minecraft_version_range" to sc.properties["mod.mc_compat"],
        "neo_version" to sc.properties["deps.neo_loader"],
        "mod_id" to modId,
        "mod_name" to sc.properties["mod.name"],
        "mod_license" to sc.properties["mod.license"],
        "mod_version" to sc.properties["mod.version"],
    )
    inputs.properties(props)
    expand(props)
    from(rootProject.file("src/main/templates"))
    into(layout.buildDirectory.dir("generated/sources/modMetadata"))
}
sourceSets.main.get().resources.srcDir(generateModMetadata)
neoForge.ideSyncTask(generateModMetadata)

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:unchecked")
}

// The CS:S maps in the repo's maps/ folder (gitignored) go in the jar at /mcsurf/maps/ with an index; the mod copies
// them into an empty maps folder on first start (server/MapSeed.java). Only when asked for (-Pmcsurf.bundleMaps=true
// or SURF_BUNDLE_MAPS=1), for one's own jars: they're third-party maps, never in a release or CI build.
val bundleMapsOn = (providers.gradleProperty("mcsurf.bundleMaps").orNull ?: providers.environmentVariable("SURF_BUNDLE_MAPS").orNull)
    .let { it == "true" || it == "1" }
val bundledMaps = rootProject.fileTree("maps") { include("*.bsp"); if (!bundleMapsOn) exclude("**") }
val mapIndex = tasks.register("mapIndex") {
    // Only serializable values in the action (configuration cache): the file names and the output file.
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

tasks.named<ProcessResources>("processResources") {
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
