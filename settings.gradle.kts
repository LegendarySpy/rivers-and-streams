pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        gradlePluginPortal()
    }
}

rootProject.name = "riversandstreams"

include("core", "terrain-mc", "lab", "fabric")
