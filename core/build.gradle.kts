// Pure Kotlin/JVM module: no Android or Compose dependencies.
// Everything here (file access abstractions, metadata, later: detection engine)
// is unit-testable on the host JVM with `./gradlew :core:test`.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // `api`: CoroutineDispatcher appears in the public signatures of SafeByteReader.
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")

    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    useJUnit()
    // Large-file tests stream synthetic data; keep the heap small on purpose so that
    // any accidental "read the whole file into memory" regression fails loudly.
    maxHeapSize = "256m"
}

// Print failures (with stack traces) and a summary directly in the CI log.
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStackTraces = true
    }
    afterSuite(KotlinClosure2<TestDescriptor, TestResult, Unit>({ desc, result ->
        if (desc.parent == null) {
            println("TEST SUMMARY: ${result.testCount} tests, ${result.successfulTestCount} passed, " +
                "${result.failedTestCount} failed, ${result.skippedTestCount} skipped")
        }
    }))
}
