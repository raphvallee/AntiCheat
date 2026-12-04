plugins {
    id("net.fabricmc.fabric-loom") version "1.19.7"
}

group = "me.raph"
version = "1.0-SNAPSHOT"

// The Line's client agent (docs/false-positive-testing.md, section 4.4): a Fabric client mod that plays the Line on a
// real, vanilla client. It only presses keys, like a player would: every movement packet the AntiCheat sees comes
// from the game's own code.

dependencies {
    minecraft("com.mojang:minecraft:${libs.versions.minecraft.get()}")
    implementation("net.fabricmc:fabric-loader:0.20.1")
    implementation("net.fabricmc.fabric-api:fabric-api:0.168.0+26.3")
    implementation(project(":line"))
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

// Where the agent connects: the Line server (127.0.0.1:25567), or the latency proxy in front of it (127.0.0.1:25568)
// when -Pline.network=lan|average|poor is set (see e2e/proxy).
val lineAddress = if (providers.gradleProperty("line.network").isPresent) "127.0.0.1:25568" else "127.0.0.1:25567"

loom {
    runs {
        // ./gradlew -p e2e :agent:runLineClient: a client that joins the Line server and plays it to the end.
        register("lineClient") {
            client()
            configName = "Line client"
            runDir = "run/line-client"
            programArgs("--quickPlayMultiplayer", lineAddress, "--username", "LineBot1")
            vmArgs("-Dline.server=$lineAddress", "-Dline.join-timeout-seconds=600")
        }
    }
}

tasks {
    matching { it.name == "runLineClient" }.configureEach {
        group = "line"
        val directory = layout.projectDirectory.dir("run/line-client").asFile
        doFirst {
            // First run only: no screen between the launch and the server (onboarding, multiplayer warning,
            // tutorial), no pause when the window loses focus, a small world view and no sound. 5023 is the data
            // version of 26.3, so the game does not migrate the file.
            directory.mkdirs()
            val options = directory.resolve("options.txt")
            if (!options.exists()) {
                options.writeText(
                    """
                    version:5023
                    pauseOnLostFocus:false
                    onboardAccessibility:false
                    skipMultiplayerWarning:true
                    joinedFirstServer:true
                    tutorialStep:none
                    narrator:0
                    renderDistance:4
                    simulationDistance:5
                    maxFps:60
                    autoJump:false
                    toggleSprint:false
                    soundCategory_master:0.0
                    """.trimIndent() + "\n"
                )
            }
        }
    }

    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial"))
    }
}
