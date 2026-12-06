pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
        // Only used when the ones above did not have a file or refused it (Maven Central answers "429 Too Many Requests"
        // to a runner that downloads a lot at once, and Gradle then stops asking it for the rest of the build).
        maven {
            name = "MavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // The same fallback as above for the libraries of the app.
        maven {
            name = "MavenCentralMirror"
            url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
        }
    }
}

rootProject.name = "RimpyDroid"
include(":app")
