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
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)

    // The Paper API is needed at test runtime too, because tests build PlayerData around a proxied Player.
    testImplementation(libs.paper.api)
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

    // /ac is registered with Brigadier in AntiCheatPlugin#onEnable, not here.

    // Packet capture (listener/PacketCaptureListener). Installed as its own plugin, not shaded.
    depend.add("packetevents")

    permissions {
        register("anticheat.alerts") {
            description = "Receive anticheat alerts"
            default = Permission.Default.OP
        }
        register("anticheat.bypass") {
            description = "Never checked by the anticheat"
            default = Permission.Default.FALSE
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
        }
        jvmArgs("-Xms4G", "-Xmx4G", "-Dcom.mojang.eula.agree=true")
    }
}
