pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google-hosted Maven Central mirror avoids transient 429 responses from repo.maven.apache.org in CI.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2") }
        mavenCentral()
        // Nabu is the candidate embedded Java/libp2p stack for Kademlia DHT.
        maven { url = uri("https://jitpack.io") }
    }
}

rootProject.name = "NexorMessenger"
include(":app")
