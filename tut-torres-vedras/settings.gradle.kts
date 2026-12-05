pluginManagement {
    repositories {
        if (System.getenv("CORE_ONLY") == null) google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (System.getenv("CORE_ONLY") == null) google()
        // espelho do Maven Central mantido pela Google: o original limita os ficheiros grandes (Robolectric)
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { content { includeGroup("org.robolectric") } }
        mavenCentral()
    }
}
rootProject.name = "TUT Torres Vedras"
include(":core")
// O módulo Android só é incluído quando há Android SDK (permite testar o :core sem SDK).
if (System.getenv("CORE_ONLY") == null) {
    include(":app")
} else {
    rootProject.buildFileName = "build-core.gradle.kts"
}
