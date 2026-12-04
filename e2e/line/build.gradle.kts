plugins {
    `java-library`
}

group = "me.raph"
version = "1.0-SNAPSHOT"

// The Line as data (docs/false-positive-testing.md, section 4.4): the layout and the segment programs, shared by the
// stage (which builds and runs it) and the agent (which plays it). Plain Java, no Minecraft classes.

dependencies {
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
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
}
