plugins {
    application
}

group = "me.raph"
version = "1.0-SNAPSHOT"

// The latency proxy (docs/false-positive-testing.md, section 4.4): a plain Java TCP proxy that delays traffic by a
// network profile (lan, average, poor). For testers in front of the Proving Ground:
//   ./gradlew -p e2e :proxy:run --args="--profile poor"
// (listens on 127.0.0.1:25568, forwards to 127.0.0.1:25566, runs until stopped; --help lists the options). For the
// Line: ./gradlew -p e2e line -Pline.network=poor [-Pline.network.seed=42] runs lineProxy next to the server and agent.

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

application {
    mainClass = "me.raph.anticheat.proxy.LatencyProxy"
}

// Fail at configuration, before a server and a client start for nothing, when the profile does not exist. Keep in
// sync with NetworkProfile.ALL.
val network = providers.gradleProperty("line.network")
val profiles = listOf("lan", "average", "poor")
network.orNull?.let {
    if (it !in profiles) {
        throw GradleException("Unknown line.network '$it', expected one of $profiles")
    }
}

tasks {
    withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial"))
    }
    test {
        useJUnitPlatform()
    }

    // The Line's proxy: 127.0.0.1:25568 in front of the Line server (25567), with the line.network profile. Exits
    // 30 s after the agent's last connection closed, or with an error when nothing reached the server in 15 min (the
    // agent gives up joining after 10). Started by the line task when -Pline.network is set.
    register<JavaExec>("lineProxy") {
        group = "line"
        description = "Runs the latency proxy in front of the Line server until the run is over"
        mainClass = application.mainClass
        classpath = sourceSets.main.get().runtimeClasspath
        val profile = network.orElse("lan")
        val seed = providers.gradleProperty("line.network.seed")
        argumentProviders.add(CommandLineArgumentProvider {
            listOf("--profile", profile.get(), "--listen", "25568", "--upstream", "127.0.0.1:25567",
                "--idle-timeout", "30", "--startup-timeout", "900") +
                (seed.orNull?.let { listOf("--seed", it) } ?: emptyList())
        })
    }
}
