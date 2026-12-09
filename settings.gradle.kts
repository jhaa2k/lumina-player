pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Maven Central's public Google mirror for the test-only JUnit graph.
        // Restrict it to these groups so no app dependency resolution changes.
        exclusiveContent {
            forRepository {
                maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
            }
            filter { includeGroup("junit"); includeGroup("org.hamcrest") }
        }
        mavenCentral()
    }
}
rootProject.name = "lumina-player"
include(":app")
