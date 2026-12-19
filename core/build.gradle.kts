plugins {
    kotlin("jvm")
    kotlin("plugin.serialization")
}

group = "com.localchatrag"
version = "0.1.0"

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation(kotlin("test"))
    implementation("org.xerial:sqlite-jdbc:3.55.0.0")
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}