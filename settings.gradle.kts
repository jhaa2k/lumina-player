pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Maven Central public Google mirror for groups hit by runner rate limits.
        // Restrict it to the known test and network dependency families.
        exclusiveContent {
            forRepository {
                maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
            }
            filter { includeGroup("junit"); includeGroup("org.hamcrest"); includeGroup("com.squareup.okhttp3"); includeGroup("com.squareup.okio") }
        }
        mavenCentral()
    }
}
rootProject.name = "lumina-player"
include(":app")
