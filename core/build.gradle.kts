plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    api(libs.luaj.jse)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test>().configureEach {
    val hostLibDir = rootProject.file("rust/wjust-core/target/release")
    if (hostLibDir.exists()) {
        val existingPath = System.getProperty("java.library.path").orEmpty()
        val sep = System.getProperty("path.separator") ?: ":"
        val combinedPath = if (existingPath.isBlank()) hostLibDir.absolutePath else "${hostLibDir.absolutePath}$sep$existingPath"
        systemProperty("java.library.path", combinedPath)
        systemProperty("wjust.requireNative", "true")
    }
}
