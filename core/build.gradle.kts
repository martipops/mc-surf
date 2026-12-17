// The engine: no Minecraft, no loader. Java 17 bytecode, so one build serves every node.
plugins {
    `java-library`
}

java.toolchain.languageVersion = JavaLanguageVersion.of(25)
tasks.withType<JavaCompile>().configureEach {
    options.release = 17
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xlint:unchecked")
}

repositories { mavenCentral() }

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "512m"
    // The rampbug finder's settings (RampbugFuzzTest; pipe.trace: PipeRampbugTest's speed run; bore.stars, bore.seed:
    // SectionTest's random banked stars; pilot.trace: TutorialPilotTest's run), passed through from -D on the Gradle command line (through providers, so
    // the configuration cache sees them change).
    for (p in listOf("rampfuzz.runs", "rampfuzz.seed", "rampfuzz.replay", "rampfuzz.css", "pipe.trace", "bore.stars", "bore.seed", "pilot.trace")) {
        providers.systemProperty(p).orNull?.let { systemProperty(p, it) }
    }
}

// The compiled classes, for the nodes to pack into the mod jar.
val classesOut: Configuration by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}
artifacts {
    add("classesOut", tasks.named<JavaCompile>("compileJava").flatMap { it.destinationDirectory })
}

// `./gradlew :core:run --args="..."`: the BSP tool and replay checks without the game.
tasks.register<JavaExec>("run") {
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "net.martipops.surf.core.Cli"
    workingDir = rootProject.projectDir
}
