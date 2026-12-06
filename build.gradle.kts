import xyz.jpenilla.resourcefactory.bukkit.Permission

plugins {
    id("java-library")
    alias(libs.plugins.run.paper)
    alias(libs.plugins.shadow)
    alias(libs.plugins.resource.factory.bukkit)
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
    // GrimAC itself, for the optional Grim bridge (integration/grim): its internals are not published elsewhere.
    exclusiveContent {
        forRepository { maven("https://api.modrinth.com/maven") }
        filter { includeGroup("maven.modrinth") }
    }
}

dependencies {
    compileOnly(libs.paper.api)
    // Bundled and relocated (shadowJar), so the plugin never depends on the PacketEvents version a server has
    // installed. Adventure comes from Paper, like for the PacketEvents plugin itself, except the parts Paper 26.3
    // does not ship (NBT, examination): those are bundled and relocated too.
    implementation(libs.packetevents.spigot) {
        exclude(group = "net.kyori")
    }
    implementation(libs.adventure.nbt) {
        isTransitive = false
    }
    implementation(libs.examination.api)
    implementation(libs.examination.string)
    // Optional: the exact GrimAC release the bridge reads (its API and internals). Only loaded when that release
    // is installed (integration/grim/GrimIntegration). Never bundled.
    compileOnly(libs.grimac)

    // The Paper API is needed at test runtime too, because tests build PlayerData around a proxied Player.
    testImplementation(libs.paper.api)
    // The server provides Netty; offline, PacketEvents still needs it to parse item components (replay/OfflinePacketEvents).
    testRuntimeOnly(libs.netty.transport)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

bukkitPluginYaml {
    name = "AntiCheat"
    main = "me.raph.anticheat.AntiCheatPlugin"
    paperPluginLoader = "me.raph.anticheat.AntiCheatLoader"
    apiVersion = "26.3"
    description = "Modular anticheat core framework"

    // Optional Grim bridge (integration/grim): load after GrimAC when it is installed, run fine without it.
    softDepend.add("GrimAC")

    permissions {
        register("anticheat.alerts") {
            description = "Receive anticheat alerts"
            default = Permission.Default.OP
        }
        register("anticheat.bypass") {
            description = "Use /ac bypass to stop being punished. Checks, alerts and logs still apply"
            default = Permission.Default.OP
        }
        register("anticheat.command") {
            description = "Use /ac"
            default = Permission.Default.OP
        }
        register("anticheat.debug") {
            description = "Use /ac debug. A player with an open debug session is never punished"
            default = Permission.Default.OP
        }
        register("anticheat.record") {
            description = "Use /ac sessions, /ac record and /ac traces (the flight recorder)"
            default = Permission.Default.OP
        }
        register("anticheat.vouch") {
            description = "Use /ac watch, /ac vouch, /ac fp and the [FP] button on alerts (rolling buffers)"
            default = Permission.Default.OP
        }
    }
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks {
    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial"))
    }

    test {
        useJUnitPlatform()
    }

    jar {
        // The plugin is the shadow jar. This one lacks PacketEvents and is not meant for servers.
        archiveClassifier = "plain"
    }

    shadowJar {
        archiveClassifier = ""
        // Its own copy, apart from any other plugin's (the PacketEvents plugin, Grim's relocated copy).
        relocate("com.github.retrooper.packetevents", "me.raph.anticheat.libs.packetevents.api")
        relocate("io.github.retrooper.packetevents", "me.raph.anticheat.libs.packetevents.impl")
        relocate("net.kyori.adventure.nbt", "me.raph.anticheat.libs.adventure.nbt") {
            // Part of adventure-api, which Paper provides.
            exclude("net.kyori.adventure.nbt.api.**")
        }
        relocate("net.kyori.examination", "me.raph.anticheat.libs.examination")
    }

    assemble {
        dependsOn(shadowJar)
    }

    // Flight recorder tools (src/test/java/me/raph/anticheat/replay). They decode traces offline with the test
    // classpath: ./gradlew traceDump --args="<file.actrace>", ./gradlew traceReport --args="<file.actrace>".
    register<JavaExec>("traceDump") {
        group = "anticheat"
        description = "Prints a trace as JSON lines"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.TraceDump"
    }
    register<JavaExec>("traceReport") {
        group = "anticheat"
        description = "Writes an HTML page of a trace: its triggers and the packets before each"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.TraceReport"
    }
    // Replay Lab: ./gradlew replay --args="<trace> [--check SpeedA]", replayCompare [--save|--against file],
    // corpusPromote --args="<trace> <label> [--quarantine <issue> --until <date>]".
    register<JavaExec>("replay") {
        group = "anticheat"
        description = "Replays a trace with this build and compares with the live outcome"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.Replay"
    }
    register<JavaExec>("replayCompare") {
        group = "anticheat"
        description = "Replays the corpus (or given traces) and compares triggers per check"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.ReplayCompare"
    }
    // The end of a Line run (e2e, section 4.4): self-replay of the agent's trace, clean ones deleted.
    // ./gradlew lineFidelity [--args="[results.json] [--keep] [--no-fail]"]
    register<JavaExec>("lineFidelity") {
        group = "anticheat"
        description = "Replays the trace of the last Line run, deletes it when clean, fails on false positives"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.LineFidelity"
    }
    // ./gradlew lineCompare [--args="[line.jfr] [compare.txt]"]: AntiCheat against Grim, from a Line run with both
    register<JavaExec>("lineCompare") {
        group = "anticheat"
        description = "Compares the CPU AntiCheat and Grim took in the last Line run (-PwithGrim -Pline.jfr)"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.LineCompare"
    }
    // ./gradlew replayBench --args="<trace> [--players 1,10,50] [--rounds 3] [--warmup 5]": what the pipeline costs
    // per player and tick, replaying one trace as many players. -Pbench.jfr records it into build/bench.jfr.
    register<JavaExec>("replayBench") {
        group = "anticheat"
        description = "Replays one trace as many players and reports the main thread cost per player and tick"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.ReplayBench"
        maxHeapSize = "6g"
        val jfr = providers.gradleProperty("bench.jfr").map { it != "false" }.orElse(false)
        val recording = layout.buildDirectory.file("bench.jfr")
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            if (jfr.get()) {
                listOf("-XX:StartFlightRecording=filename=${recording.get().asFile.absolutePath},"
                        + "settings=profile,dumponexit=true")
            } else {
                emptyList()
            }
        })
    }
    register<JavaExec>("corpusPromote") {
        group = "anticheat"
        description = "Copies a kept trace into the regression corpus, pseudonymised"
        classpath = sourceSets["test"].runtimeClasspath
        mainClass = "me.raph.anticheat.replay.CorpusPromote"
    }

    runServer {
        minecraftVersion(libs.versions.minecraft.get())
        downloadPlugins {
            // ./gradlew runServer -PwithGrim: test the Grim bridge with the supported release. ViaVersion and
            // ViaBackwards let test bots on an older protocol join. Modrinth version ids, not numbers: Grim shares
            // numbers across loaders.
            if (project.hasProperty("withGrim")) {
                modrinth("grimac", libs.versions.grimac.get()) // 2.3.74, bukkit
                modrinth("viaversion", "MBRBVfoZ") // 5.12.3
                modrinth("viabackwards", "Z5xofDU6") // 5.12.3
            }
        }
        jvmArgs("-Xms4G", "-Xmx4G", "-Dcom.mojang.eula.agree=true")
    }
}
