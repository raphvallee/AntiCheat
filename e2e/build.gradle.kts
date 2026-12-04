// The Line (docs/false-positive-testing.md, section 4.4), unattended:
//   ./gradlew -p e2e line [-Pline.passes=sprint-jump] [-PwithGrim]
// starts the Line server and the agent side by side (org.gradle.parallel), waits for both to stop (the server stops
// when the run is over, the agent when the server sends it away), then replays the agent's trace with the plugin
// build (lineFidelity in the root project). Fails when the run was aborted, a segment failed or the replay differs.

val windows = System.getProperty("os.name").lowercase().contains("windows")

val lineFidelity = tasks.register<Exec>("lineFidelity") {
    group = "line"
    description = "Replays the agent's trace of the last Line run (the root project's lineFidelity)"
    mustRunAfter(":stage:lineServer", ":agent:runLineClient")
    val root = layout.projectDirectory.dir("..").asFile
    workingDir = root
    commandLine(root.resolve(if (windows) "gradlew.bat" else "gradlew").absolutePath, "lineFidelity",
        "--console=plain")
}

tasks.register("line") {
    group = "line"
    description = "Runs The Line: server, agent, verdicts and self-replay"
    dependsOn(":stage:lineServer", ":agent:runLineClient", lineFidelity)
}
