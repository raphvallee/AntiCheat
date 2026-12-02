import xyz.jpenilla.resourcefactory.bukkit.Permission

plugins {
    id("java-library")
    alias(libs.plugins.run.paper)
    alias(libs.plugins.resource.factory.bukkit)
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
    // GrimAPI for the optional Grim bridge (integration/grim). Grim publishes its releases to this repository.
    exclusiveContent {
        forRepository { maven("https://repo.grim.ac/snapshots") }
        filter { includeGroup("ac.grim.grimac") }
    }
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)
    // Optional: only loaded when the GrimAC plugin is installed (integration/grim/GrimIntegration).
    compileOnly(libs.grim.api)

    // The Paper API is needed at test runtime too, because tests build PlayerData around a proxied Player.
    testImplementation(libs.paper.api)
    // Packet records and the client view carry a few PacketEvents types (chunk sections, item stacks).
    testImplementation(libs.packetevents.spigot)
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

    // Packet capture (listener/PacketCaptureListener). Installed as its own plugin, not shaded.
    depend.add("packetevents")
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

    runServer {
        minecraftVersion(libs.versions.minecraft.get())
        downloadPlugins {
            modrinth("packetevents", "${libs.versions.packetevents.get()}+spigot")
            // ./gradlew runServer -PwithGrim: test the Grim bridge. ViaVersion and ViaBackwards let test bots on an
            // older protocol join. Modrinth version ids, not numbers: Grim shares numbers across loaders.
            if (project.hasProperty("withGrim")) {
                modrinth("grimac", "ffdTOsfX") // 2.3.75-f319e16, bukkit
                modrinth("viaversion", "MBRBVfoZ") // 5.12.3
                modrinth("viabackwards", "Z5xofDU6") // 5.12.3
            }
        }
        jvmArgs("-Xms4G", "-Xmx4G", "-Dcom.mojang.eula.agree=true")
    }
}
