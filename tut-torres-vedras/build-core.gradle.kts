// Usado só com CORE_ONLY=1 (sem Android SDK): ./gradlew :core:test
plugins {
    id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21" apply false
}
