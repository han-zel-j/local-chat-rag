plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "local-chat-rag"
include("core", "cli", "server", "desktop")