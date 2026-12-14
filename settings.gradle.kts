// mc-surf: Source-style surf and bhop movement for Minecraft, one source tree for many versions and loaders.
//   :core                  pure Java 17, no Minecraft: movement engine, brushes, traces, BSP import (one build for all)
//   versions/<mc>-<loader> Stonecutter nodes over src/: the game side, one jar each
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.fabricmc.net/") { name = "FabricMC" }
        maven("https://maven.neoforged.net/releases/") { name = "NeoForged" }
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
    }
}

plugins {
    id("dev.kikugie.stonecutter") version "0.10.1"
    // Fabric Loom across the 26.1 split (remapping before, plain after): https://codeberg.org/KikuGie/loom-back-compat
    id("dev.kikugie.loom-back-compat") version "0.4.3" apply false
    id("net.fabricmc.fabric-loom") version "1.20.2" apply false
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

stonecutter {
    create(rootProject) {
        /** Nodes `versions/<mc>-<loader>`, each built by `build.<loader>.gradle.kts`. */
        fun match(mc: String, vararg loaders: String) {
            for (loader in loaders) version("$mc-$loader", mc).buildscript("build.$loader.gradle.kts")
        }
        // First node: 26.1.2 NeoForge. Next: 26.4 NeoForge, 1.21.1.
        match("26.1.2", "neoforge", "fabric")
        // 26.3: both loaders (NeoForge 26.3 is stable).
        match("26.3", "neoforge", "fabric")
        // 26.4: Fabric first; NeoForge once a stable 26.4 NeoForge exists (only betas so far).
        match("26.4", "fabric")
        vcsVersion = "26.1.2-neoforge"
    }
}

include(":core")
rootProject.name = "mcsurf"
