// The Line (docs/false-positive-testing.md, section 4.4), unattended:
//   ./gradlew -p e2e line [-Pline.passes=sprint-jump] [-PwithGrim] [-Pline.network=lan|average|poor]
//       [-Pline.network.seed=N] [-Pline.jfr]
// starts the Line server and the agent side by side (org.gradle.parallel), waits for both to stop (the server stops
// when the run is over, the agent when the server sends it away), then replays the agent's trace with the plugin
// build (lineFidelity in the root project). With line.network, the agent connects through the latency proxy
// (:proxy:lineProxy on 127.0.0.1:25568, e2e/proxy) with that network profile; the proxy exits on its own 30 s after
// the agent left. Fails when the run was aborted, a segment failed or the replay differs. Every run profiles AntiCheat
// (the performance section of report.txt and results.json); with line.jfr the server is also recorded with Java
// Flight Recorder.

val windows = System.getProperty("os.name").lowercase().contains("windows")

val lineFidelity = tasks.register<Exec>("lineFidelity") {
    group = "line"
    description = "Replays the agent's trace of the last Line run (the root project's lineFidelity)"
    mustRunAfter(":stage:lineServer", ":agent:runLineClient")
    val root = layout.projectDirectory.dir("..").asFile
    workingDir = root
    // Through sh elsewhere: a checkout does not always keep gradlew's executable bit.
    val wrapper = if (windows) listOf(root.resolve("gradlew.bat").absolutePath)
    else listOf("sh", root.resolve("gradlew").absolutePath)
    commandLine(wrapper + listOf("lineFidelity", "--console=plain"))
}

val lineNetwork = providers.gradleProperty("line.network")

tasks.register("line") {
    group = "line"
    description = "Runs The Line: server, agent (through the latency proxy with -Pline.network), verdicts and self-replay"
    dependsOn(":stage:lineServer", ":agent:runLineClient", lineFidelity)
    if (lineNetwork.isPresent) {
        dependsOn(":proxy:lineProxy")
    }
}
