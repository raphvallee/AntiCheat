// The Line (docs/false-positive-testing.md, section 4.4), unattended:
//   ./gradlew -p e2e line [-Pline.passes=sprint-jump] [-Pline.clients=N] [-Pline.keep] [-PwithGrim]
//       [-Pline.network=lan|average|poor] [-Pline.network.seed=N] [-Pline.jfr]
// starts the Line server and the agent side by side (org.gradle.parallel), waits for both to stop (the server stops
// when the run is over, the agent when the server sends it away), then replays the agent's trace with the plugin
// build (lineFidelity in the root project). With line.network, the agent connects through the latency proxy
// (:proxy:lineProxy on 127.0.0.1:25568, e2e/proxy) with that network profile; the proxy exits on its own 30 s after
// the agent left. Fails when the run was aborted, a segment failed or the replay differs. Every run profiles AntiCheat
// (the performance section of report.txt and results.json); with line.jfr the server is also recorded with Java
// Flight Recorder, and with -PwithGrim too, lineCompare then compares the CPU AntiCheat and Grim took.
// -Pline.clients=N runs N clients at once, LineBot1 .. LineBotN, the passes shared round robin (never more clients than
// passes). -Pline.keep keeps the clean traces (for benchmarks) instead of deleting them.

val windows = System.getProperty("os.name").lowercase().contains("windows")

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
// The client tasks of those clients: runLineClient (LineBot1), then runLineClient<k>.
val lineClientTasks = (1..lineClients).map { k -> if (k == 1) ":agent:runLineClient" else ":agent:runLineClient$k" }
// -Pline.keep: lineFidelity keeps the clean traces (for benchmarks) instead of deleting them.
val keepTraces = providers.gradleProperty("line.keep").map { it != "false" }.orElse(false).get()

val lineFidelity = tasks.register<Exec>("lineFidelity") {
    group = "line"
    description = "Replays the agent's trace of the last Line run (the root project's lineFidelity)"
    mustRunAfter(*(listOf(":stage:lineServer") + lineClientTasks).toTypedArray())
    val root = layout.projectDirectory.dir("..").asFile
    workingDir = root
    // Through sh elsewhere: a checkout does not always keep gradlew's executable bit.
    val wrapper = if (windows) listOf(root.resolve("gradlew.bat").absolutePath)
    else listOf("sh", root.resolve("gradlew").absolutePath)
    val arguments = listOf("lineFidelity", "--console=plain") +
        (if (keepTraces) listOf("--args=--keep") else emptyList())
    commandLine(wrapper + arguments)
}

// With Grim and a flight recording, the CPU AntiCheat and Grim took, side by side (the root project's lineCompare).
val lineCompare = tasks.register<Exec>("lineCompare") {
    group = "line"
    description = "Compares the CPU AntiCheat and Grim took in the last Line run (the root project's lineCompare)"
    mustRunAfter(lineFidelity)
    val root = layout.projectDirectory.dir("..").asFile
    workingDir = root
    val wrapper = if (windows) listOf(root.resolve("gradlew.bat").absolutePath)
    else listOf("sh", root.resolve("gradlew").absolutePath)
    commandLine(wrapper + listOf("lineCompare", "--console=plain"))
}

val lineNetwork = providers.gradleProperty("line.network")
val compare = providers.gradleProperty("withGrim").isPresent && providers.gradleProperty("line.jfr").isPresent

tasks.register("line") {
    group = "line"
    description = "Runs The Line: server, agent (through the latency proxy with -Pline.network), verdicts and self-replay"
    dependsOn(":stage:lineServer", *lineClientTasks.toTypedArray(), lineFidelity)
    if (lineNetwork.isPresent) {
        dependsOn(":proxy:lineProxy")
    }
    if (compare) {
        dependsOn(lineCompare)
    }
}
