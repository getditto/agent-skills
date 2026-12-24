// Minimal Ditto Java Server SDK harness (com.ditto:ditto-java, JVM only): a Spring Boot
// service plus plain-Java behavior tests.
//
// Run a specific SDK version:
//   ./gradlew test     -PdittoVersion=5.4.0-preview.1   (default when -PdittoVersion is omitted)
//   ./gradlew test     -PdittoVersion=5.3.1
//   ./gradlew bootRun  -PdittoVersion=5.4.0-preview.1
//
// The Java Server SDK has no 4.14.x artifact on Maven Central: v4 Java code ran on
// Android through live.ditto:ditto, which the kotlin-sdk Android fixture covers.
//
// Requires DITTO_OFFLINE_LICENSE: read from the environment, else from the gitignored
// repo-root .env (copy .env-sample). Environment variables take precedence, matching
// tests/lib/load-env.mjs.

// snippet:start java-build
plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
}

// Pin one version for both Ditto artifacts; they must match exactly.
val dittoVersion: String = providers.gradleProperty("dittoVersion").getOrElse("5.4.0-preview.1")

// The Ditto Java SDK requires JDK 17 or later. Compile for 17 with whatever JDK runs
// Gradle (17, 21, 25, ...).
tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-web")

    // The Java API.
    implementation("com.ditto:ditto-java:$dittoVersion")
    // Native libraries. Without them DittoFactory.create() cannot load the Ditto core.
    // The plain coordinate bundles every platform (80-130 MB, growing by version). To ship one platform, use
    // e.g. runtimeOnly("com.ditto:ditto-binaries:$dittoVersion") {
    //   capabilities { requireCapability("com.ditto:ditto-binaries-linux-x64") } }
    // Capabilities: macos-arm64, linux-x64, linux-arm64, windows-x64 (+ linux-musl-x64 on 5.4).
    runtimeOnly("com.ditto:ditto-binaries:$dittoVersion")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
// snippet:end java-build

// ---- Harness only: license pass-through, version-gated sources, strict compiles. ----

// KEY=VALUE lines from the repo-root .env, used only for keys the environment lacks.
val dotEnv: Map<String, String> = rootDir.resolve("../../../.env").takeIf { it.isFile }
    ?.readLines()
    ?.mapNotNull { line ->
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#") || '=' !in trimmed) null
        else {
            val key = trimmed.substringBefore('=').trim()
            val value = trimmed.substringAfter('=').trim().trim('"', '\'')
            if (value.isBlank()) null else key to value
        }
    }?.toMap() ?: emptyMap()

fun env(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() } ?: dotEnv[key]?.takeIf { it.isNotBlank() }

val offlineLicense: String = env("DITTO_OFFLINE_LICENSE") ?: ""
// Offline licenses are bound to a database ID; pass the matching one through (optional).
val databaseId: String? = env("DITTO_DATABASE_ID")

// Version-gated test sources: an API added in 5.N only compiles on 5.N+.
val release = dittoVersion.substringBefore("-").split(".").map { it.toInt() }
fun atLeast(major: Int, minor: Int) = release[0] > major || (release[0] == major && release[1] >= minor)
if (atLeast(5, 2)) sourceSets.test { java.srcDir("src/test52/java") }
if (atLeast(5, 3)) sourceSets.test { java.srcDir("src/test53/java") }
if (atLeast(5, 4)) sourceSets.test { java.srcDir("src/test54/java") }

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing", "-Xlint:-serial", "-Werror"))
}

tasks.test {
    environment("DITTO_OFFLINE_LICENSE", offlineLicense)
    if (databaseId != null) environment("DITTO_DATABASE_ID", databaseId)
    else environment.remove("DITTO_DATABASE_ID")
    // Optional: enables the Ditto Server login sample (skipped when DITTO_URL is unset).
    for (key in listOf("DITTO_URL", "DITTO_TOKEN")) {
        val value = env(key)
        if (value != null) environment(key, value) else environment.remove(key)
    }
    systemProperty("ditto.expectedVersion", dittoVersion)
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    environment("DITTO_OFFLINE_LICENSE", offlineLicense)
    if (databaseId != null) environment("DITTO_DATABASE_ID", databaseId)
    else environment.remove("DITTO_DATABASE_ID")
}
