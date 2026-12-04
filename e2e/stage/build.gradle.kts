import xyz.jpenilla.resourcefactory.bukkit.Permission
import xyz.jpenilla.runpaper.task.RunServer

plugins {
    java
    alias(libs.plugins.run.paper)
    alias(libs.plugins.resource.factory.bukkit)
}

group = "me.raph"
version = "1.0-SNAPSHOT"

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

dependencies {
    compileOnly(libs.paper.api)
    compileOnly("me.raph:AntiCheat")
    antiCheatPlugin("me.raph:AntiCheat")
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
}
