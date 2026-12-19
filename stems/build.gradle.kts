plugins {
    alias(libs.plugins.kotlin.jvm)
}

// The separation core: plain Kotlin, so its maths can be tested on the JVM against the real model.
// ONNX Runtime's Java API is the same in the Android and desktop packages; the app brings the Android one.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    compileOnly(libs.onnxruntime.jvm)
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.junit)
}

tasks.test {
    // The model test runs when NUVIBE_STEMS_MODEL points at a downloaded model file.
    environment("NUVIBE_STEMS_MODEL", System.getenv("NUVIBE_STEMS_MODEL") ?: "")
    maxHeapSize = (findProperty("stemsTestHeap") as String?) ?: "2g"
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}
