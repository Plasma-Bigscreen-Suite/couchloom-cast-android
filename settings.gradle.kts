// Google's own Maven (AndroidX, AGP) first, then Google's mirror of Maven Central ahead of Maven
// Central itself, which has answered 429 Too Many Requests to CI. The mirror serves the same
// artifacts byte for byte; Maven Central stays as the fallback for anything the mirror lacks.
pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralMirror" }
        mavenCentral()
    }
}
rootProject.name = "couchloom-cast-android"
include(":app")
