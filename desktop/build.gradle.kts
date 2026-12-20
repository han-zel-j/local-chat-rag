import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

group = "com.localchatrag"
version = "0.1.0"

repositories {
    mavenCentral()
    google()
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
}

compose.desktop {
    application {
        mainClass = "desktop.MainKt"
        jvmArgs += "--enable-native-access=ALL-UNNAMED"

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "local-chat-rag"
            packageVersion = "1.0.0"
        }
    }
}
// Stage runtime jars once so normal launches do not need a Gradle daemon.
tasks.register<Sync>("stageLocalRuntime") {
    from(tasks.named("jar"))
    // AndroidX and JetBrains can publish different jars with the same filename.
    from(configurations.runtimeClasspath) {
        eachFile { name = file.parentFile.name + "-" + name }
    }
    into(layout.buildDirectory.dir("local-runtime"))
    duplicatesStrategy = DuplicatesStrategy.FAIL
}
