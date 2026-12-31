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
    val hostRustDir = rootProject.file("rust/wjust-core/target/release")
    if (hostRustDir.isDirectory && hostRustDir.listFiles()?.any { it.name.startsWith("libwjust_core.") || it.name == "wjust_core.dll" } == true) {
        val existingPath = System.getProperty("java.library.path").orEmpty()
        val sep = System.getProperty("path.separator") ?: ":"
        val combinedPath = if (existingPath.isBlank()) hostRustDir.absolutePath
        else "${hostRustDir.absolutePath}$sep$existingPath"
        systemProperty("java.library.path", combinedPath)
        systemProperty("wjust.requireNative", "true")
    }
}
