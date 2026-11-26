plugins {
    id("java-library")
    alias(libs.plugins.run.paper)
    alias(libs.plugins.resource.factory.bukkit)
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly(libs.paper.api)
}

bukkitPluginYaml {
    main = "me.raph.antiCheat.AntiCheat"
    paperPluginLoader = "me.raph.antiCheat.AntiCheatLoader"
    apiVersion = "26.3"
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks {
    runServer {
        minecraftVersion(libs.versions.minecraft.get())
        jvmArgs("-Xms4G", "-Xmx4G", "-Dcom.mojang.eula.agree=true")
    }
}
