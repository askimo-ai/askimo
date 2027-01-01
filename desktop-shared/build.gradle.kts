plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    `maven-publish`
}

group = rootProject.group
version = rootProject.version

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/askimo-ai/askimo")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
}

dependencies {
    api(compose.desktop.currentOs)
    api(libs.compose.material3)
    api(libs.compose.material.icons.extended)
    api(project(":shared-jvm"))
    implementation(libs.konform)
    implementation(libs.bundles.commonmark)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.svg)
    implementation(libs.jsoup)
    implementation(libs.jsvg)
    implementation(libs.material.kolor)
    // MP3 decoding for OpenAI TTS playback (javax.sound.sampled SPI) — see AudioPlayer.kt
    implementation(libs.mp3spi) {
        exclude(group = "junit", module = "junit")
    }
    // Terminal support
    implementation(libs.bundles.jediterm)
    // JVM-specific logging (Kermit backend + SLF4J bridge + Logback)
    implementation(libs.kermit.io)
    implementation(libs.kermit.jvm)
    // PDF export (OpenPDF / LibrePDF)
    implementation(libs.openpdf)
    // Word export
    implementation(libs.poi.ooxml)
    // FileKit — consistent native file/folder picker on all platforms
    implementation(libs.filekit.compose)
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
    testImplementation(testFixtures(project(":shared-jvm")))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.lincheck)
    testImplementation(libs.konsist)
    testImplementation(libs.mockito.kotlin)
}

kotlin {
    jvmToolchain((property("jvmVersion") as String).toInt())
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

tasks.test {
    useJUnitPlatform {
        excludeTags("lincheck")
    }
}

// Lincheck instruments/model-checks concurrent code and needs JVM internals opened up that
// regular tests don't — kept as its own task (not folded into `test`) so everyday test runs
// stay fast and don't need these extra JVM args. See OrderedEventQueueLincheckTest's KDoc and
// UnsafeLaunchCanaryLincheckTest for why this exists; the testing strategy itself now lives in
// askimo-app/agents/rules/testing.md.
val lincheckTest =
    tasks.register<Test>("lincheckTest") {
        description = "Runs Lincheck-based concurrency tests (see OrderedEventQueueLincheckTest)."
        group = "verification"
        testClassesDirs = tasks.test.get().testClassesDirs
        classpath = tasks.test.get().classpath
        useJUnitPlatform {
            includeTags("lincheck")
        }
        jvmArgs(
            "--add-opens",
            "java.base/java.lang=ALL-UNNAMED",
            "--add-opens",
            "java.base/jdk.internal.misc=ALL-UNNAMED",
            "--add-exports",
            "java.base/jdk.internal.util=ALL-UNNAMED",
            // JEP 519 compact object headers are off by default, but a known Lincheck issue
            // (JetBrains/lincheck#915) crashes its Unsafe-based instrumentation if they're ever
            // turned on for this JVM — disable explicitly as a defensive guard.
            "-XX:-UseCompactObjectHeaders",
        )
    }

tasks.check {
    dependsOn(lincheckTest)
}
