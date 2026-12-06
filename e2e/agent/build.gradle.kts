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
        // -Pline.clients=N: lineClient2 .. lineClientN play as LineBot2 .. LineBotN, each in its own run folder.
        for (k in 2..lineClients) {
            register("lineClient$k") {
                client()
                configName = "Line client $k"
                runDir = "run/line-client-$k"
                programArgs("--quickPlayMultiplayer", lineAddress, "--username", "LineBot$k")
                vmArgs("-Dline.server=$lineAddress", "-Dline.join-timeout-seconds=600")
            }
        }
    }
}

tasks {
    // The run folder of each client task: runLineClient plays LineBot1 in run/line-client, runLineClient<k> plays
    // LineBot<k> in run/line-client-<k>. Looked up here, so doFirst only works with a File.
    val clientDirectories = (1..lineClients).associate { k ->
        val folder = if (k == 1) "run/line-client" else "run/line-client-$k"
        (if (k == 1) "runLineClient" else "runLineClient$k") to folder
    }
    matching { it.name in clientDirectories }.configureEach {
        group = "line"
        val directory = layout.projectDirectory.dir(clientDirectories.getValue(name)).asFile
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
