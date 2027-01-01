plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.sqldelight)
    `java-test-fixtures`
    `maven-publish`
}

sqldelight {
    databases {
        create("AskimoDatabase") {
            packageName.set("io.askimo.core.db.sqldelight.generated")
            srcDirs.setFrom("src/main/sqldelight")
            // AfterVersion callbacks (see SqlDelightSchemaMigrations) perform work that
            // isn't reflected in the static .sqm SQL, so skip strict post-migrate diffing.
            verifyMigrations.set(false)
        }
    }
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
    api(project(":shared"))

    api(libs.bundles.langchain4j)

    // Plain OkHttp — safe to load on every JVM target including Android (unlike java.net.http,
    // which doesn't exist there). Used only for small, standalone HTTP calls that aren't part
    // of the model-call HttpClientPlatform abstraction (e.g. TelemetryChatModelListener's
    // usage-sync POST).
    implementation(libs.okhttp)
    implementation(libs.java.diff.utils)

    // Compose Runtime (NOT `compose.desktop.currentOs`/Material/Foundation — those pull in AWT
    // and desktop-only rendering). `ChatViewModel`/`SessionManager` use `mutableStateOf` for
    // observable view-model state and nothing else from Compose. `org.jetbrains.compose.runtime:
    // runtime` is a thin multiplatform-metadata wrapper around the common Compose runtime
    // artifact shared across all Compose targets, so this is safe to depend on directly from a
    // plain `kotlin("jvm")` module without pulling in any platform-specific rendering stack.
    api("org.jetbrains.compose.runtime:runtime:${libs.versions.compose.asProvider().get()}")

    api(libs.kotlinx.serialization.json.jvm)
    api(libs.kotlinx.coroutines.core)
    api(kotlin("stdlib"))

    api(libs.bundles.lucene)

    api(libs.bundles.jackson)

    api(libs.sqldelight.runtime)
    api(libs.sqldelight.sqlite.driver)

    api(libs.bundles.koin)

    implementation(libs.cache4k)

    api(libs.bundles.logging)

    implementation(libs.bundles.tika) {
        exclude(group = "org.eclipse.angus", module = "angus-activation")
    }

    implementation(libs.jsoup)

    implementation(libs.jna)
    implementation(libs.jna.platform)

    // Testing
    testImplementation(libs.mockito.kotlin)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.bundles.testcontainers)
    testImplementation(libs.bundles.koin.test)

    // Test fixtures - shared test utilities
    testFixturesApi(platform(libs.junit.bom))
    testFixturesApi(libs.junit.jupiter)
}

tasks.test {
    useJUnitPlatform()

    // Enable Vector API for better JVector performance
    jvmArgs("--add-modules", "jdk.incubator.vector")

    // Find in Files tests that run ripgrep need a binary: -Paskimo.search.rg=<path> or ASKIMO_SEARCH_RG.
    val ripgrep = providers.gradleProperty("askimo.search.rg").orElse(providers.environmentVariable("ASKIMO_SEARCH_RG")).orNull
    if (ripgrep != null) systemProperty("askimo.search.rg", ripgrep)

    // Quick Run integration tests run real Gradle and Maven builds: -Paskimo.run.integration=true.
    val runIntegration = providers.gradleProperty("askimo.run.integration").orNull
    if (runIntegration != null) systemProperty("askimo.run.integration", runIntegration)
}
kotlin {
    jvmToolchain((property("jvmVersion") as String).toInt())
    compilerOptions {
        // Preserve parameter names in bytecode so LangChain4j @Tool/@P reflection works correctly.
        // Without this, tool method parameters appear as arg0, arg1 in the LLM's tool schema.
        javaParameters = true
        optIn.add("kotlin.time.ExperimentalTime")
    }
}
