import xyz.jpenilla.resourcefactory.bukkit.Permission
import xyz.jpenilla.runpaper.task.RunServer

plugins {
    java
    alias(libs.plugins.run.paper)
    alias(libs.plugins.resource.factory.bukkit)
}

group = "me.raph"
version = "1.0-SNAPSHOT"

// How many clients play at once (-Pline.clients=N, default 1): LineBot1 .. LineBotN, never more than passes. The
// passes are the distinct, trimmed, non-blank items of -Pline.passes (8 when it is absent or blank), as the server
// counts them.
val linePassCount: Int = providers.gradleProperty("line.passes").orNull?.takeIf { it.isNotBlank() }?.let { value ->
    value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty {
        throw GradleException("line.passes must name at least one pass, not '$value'")
    }.size
} ?: 8
val lineClients: Int = providers.gradleProperty("line.clients").orNull?.let { requested ->
    val clients = requested.toLongOrNull()?.takeIf { it >= 1 }
        ?: throw GradleException("line.clients must be a whole number of 1 or more, not '$requested'")
    minOf(clients, linePassCount.toLong()).toInt()
} ?: 1

// The AntiCheat plugin jar (its shadow jar, with PacketEvents), to run next to the stage.
val antiCheatPlugin: Configuration = configurations.create("antiCheatPlugin") {
    isCanBeConsumed = false
    isTransitive = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
    }
}

interface Archives {
    @get:Inject
    val operations: ArchiveOperations
}

// The Line's layout and verdict logic (e2e/line), packed into the stage jar.
val bundled: Configuration = configurations.create("bundled") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly("me.raph:AntiCheat")
    antiCheatPlugin("me.raph:AntiCheat")
    implementation(project(":line"))
    bundled(project(":line"))
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

bukkitPluginYaml {
    name = "AntiCheatStage"
    main = "me.raph.anticheat.stage.StagePlugin"
    apiVersion = "26.3"
    description = "Proving Ground: the test map and checklists for finding AntiCheat false positives"
    depend.add("AntiCheat")
    permissions {
        register("stage.use") {
            description = "Use /pg (summary, notes, tags, kits, zone resets)"
            default = Permission.Default.TRUE
        }
        register("stage.admin") {
            description = "Use /pg rebuild"
            default = Permission.Default.OP
        }
    }
}

tasks {
    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial"))
    }

    jar {
        val archives = objects.newInstance<Archives>().operations
        from(bundled.elements.map { jars -> jars.map { archives.zipTree(it) } })
    }

    // Server profile "provingGround" (section 4.1): a Paper server in e2e/stage/run/proving-ground with AntiCheat and
    // the stage. ./gradlew -p e2e provingGround [-PwithGrim]
    register<RunServer>("provingGround") {
        group = "proving ground"
        description = "Runs the Proving Ground test server"
        minecraftVersion(libs.versions.minecraft.get())
        val directory = layout.projectDirectory.dir("run/proving-ground").asFile
        runDirectory(directory)
        pluginJars(antiCheatPlugin)
        pluginJars(jar.flatMap { it.archiveFile })
        doFirst {
            // First run only: port 25566 (so a dev server on 25565 can run too), a flat main world nobody uses (the
            // stage spawns everyone in its own world), no spawn protection, no end. Edit the files freely afterwards.
            directory.mkdirs()
            val properties = directory.resolve("server.properties")
            if (!properties.exists()) {
                properties.writeText(
                    """
                    motd=AntiCheat Proving Ground
                    server-port=25566
                    level-type=minecraft\:flat
                    generator-settings={"layers"\:[{"block"\:"minecraft\:bedrock","height"\:1},{"block"\:"minecraft\:stone","height"\:3}],"biome"\:"minecraft\:plains"}
                    generate-structures=false
                    spawn-protection=0
                    difficulty=easy
                    """.trimIndent() + "\n"
                )
            }
            val bukkit = directory.resolve("bukkit.yml")
            if (!bukkit.exists()) {
                bukkit.writeText("settings:\n  allow-end: false\n")
            }
        }
        downloadPlugins {
            if (project.hasProperty("withGrim")) {
                modrinth("grimac", libs.versions.grimac.get())
            }
        }
        jvmArgs("-Xms4G", "-Xmx4G", "-Dcom.mojang.eula.agree=true")
    }

    // The Line's server (section 4.4): a Paper server in e2e/stage/run/line with AntiCheat and the stage in line
    // mode, on 127.0.0.1:25567, offline mode for the agent. The worlds and both plugin configs are reset at every
    // start; traces and results stay. ./gradlew -p e2e :stage:lineServer [-PwithGrim] [-Pline.passes=sprint-jump]
    // [-Pline.lag=spikes] [-Pline.jfr] [-Pline.clients=N] (N clients at once, LineBot1..N, at most one per pass)
    register<RunServer>("lineServer") {
        group = "line"
        description = "Runs the Line server until the run is over"
        minecraftVersion(libs.versions.minecraft.get())
        val directory = layout.projectDirectory.dir("run/line").asFile
        runDirectory(directory)
        pluginJars(antiCheatPlugin)
        pluginJars(jar.flatMap { it.archiveFile })
        doFirst {
            directory.mkdirs()
            for (name in listOf("world", "world_nether", "world_the_end", "line")) {
                directory.resolve(name).deleteRecursively()
            }
            directory.resolve("plugins/AntiCheat/config.yml").delete()
            directory.resolve("plugins/AntiCheatStage/config.yml").delete()
            // A recording of an earlier run must not pass for this one's.
            directory.resolve("line.jfr").delete()
            directory.resolve("server.properties").writeText(
                """
                motd=AntiCheat Line
                server-ip=127.0.0.1
                server-port=25567
                online-mode=false
                white-list=false
                enforce-whitelist=false
                level-type=minecraft\:flat
                generator-settings={"layers"\:[{"block"\:"minecraft\:bedrock","height"\:1},{"block"\:"minecraft\:stone","height"\:3}],"biome"\:"minecraft\:plains"}
                generate-structures=false
                spawn-protection=0
                difficulty=easy
                allow-flight=true
                view-distance=6
                simulation-distance=6
                max-players=20
                """.trimIndent() + "\n"
            )
            directory.resolve("bukkit.yml").writeText("settings:\n  allow-end: false\n")
        }
        downloadPlugins {
            if (project.hasProperty("withGrim")) {
                modrinth("grimac", libs.versions.grimac.get())
            }
        }
        // -Pline.passes=sprint,walk, -Pline.only=arrows,tnt, -Pline.lag=spikes|low-tps|freezes, -Pline.lag.seed=7
        val passes = providers.gradleProperty("line.passes").orElse("")
        val only = providers.gradleProperty("line.only").orElse("")
        val lag = providers.gradleProperty("line.lag").orElse("")
        val lagSeed = providers.gradleProperty("line.lag.seed").orElse("")
        // -Pline.jfr: a Java Flight Recording of the whole server (sampled hot methods, allocations, GC, locks) in
        // run/line/line.jfr, to look into what the AntiCheat performance section of report.txt points at. Open it
        // with JDK Mission Control or `jfr print --events jdk.ExecutionSample run/line/line.jfr`.
        val jfr = providers.gradleProperty("line.jfr").map { it != "false" }.orElse(false)
        // The server gets the client count the launcher computed, so both clamp the passes the same way.
        val clients = lineClients.toString()
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            val properties = mapOf(
                "line.passes" to passes.get(), "line.only" to only.get(),
                "line.lag" to lag.get(), "line.lag.seed" to lagSeed.get(),
                "line.clients" to clients
            )
            val recording = if (jfr.get()) {
                listOf("-XX:StartFlightRecording=filename=line.jfr,settings=profile,dumponexit=true")
            } else {
                emptyList()
            }
            listOf("-Dstage.mode=line") + recording +
                properties.filterValues { it.isNotBlank() }.map { (key, value) -> "-D$key=$value" }
        })
        jvmArgs("-Xms2G", "-Xmx2G", "-Dcom.mojang.eula.agree=true")
    }
}
