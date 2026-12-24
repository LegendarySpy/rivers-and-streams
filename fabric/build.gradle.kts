plugins { id("net.fabricmc.fabric-loom") version "1.20.2" }

base.archivesName = "riversandstreams"

val mcVersion = providers.gradleProperty("minecraft_version").get()

dependencies {
    minecraft("com.mojang:minecraft:$mcVersion")
    implementation("net.fabricmc:fabric-loader:0.20.1")
    implementation("net.fabricmc.fabric-api:fabric-api:0.170.0+$mcVersion")
    implementation(project(":terrain-mc"))
    include(project(":terrain-mc"))
    include(project(":core"))
}

loom {
    runs {
        named("client") { vmArgs("-Xmx6g") }
        named("server") { vmArgs("-Xmx6g") }
    }
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") { expand("version" to project.version) }
}

// Client game tests: the in-game screenshot harness (src/gametest). Run: ./gradlew :fabric:runClientGameTest
fabricApi {
    configureTests {
        createSourceSet = true
        modId = "riversandstreams-gametest"
        enableGameTests = false
        enableClientGameTests = true
        eula = true
    }
}

// ./gradlew :fabric:runClient -Privers.autoplay=SEED opens a fresh creative world with that seed (DevAutoplay), -Privers.at="X Y Z YAW PITCH" starts there; -Privers.mods=JAR adds a mod.
tasks.matching { it.name == "runClient" }.configureEach {
    providers.gradleProperty("rivers.autoplay").orNull?.let { (this as JavaExec).systemProperty("rivers.autoplay", it) }
    providers.gradleProperty("rivers.at").orNull?.let { (this as JavaExec).systemProperty("rivers.at", it) }
    providers.gradleProperty("rivers.mods").orNull?.let { (this as JavaExec).systemProperty("fabric.addMods", it) }
}

tasks.matching { it.name == "runClientGameTest" }.configureEach {
    (this as JavaExec).apply {
        listOf("rivers.shots", "rivers.dedicated", "rivers.ice", "rivers.menu", "rivers.seed", "rivers.out").forEach { key ->
            providers.gradleProperty(key).orNull?.let { systemProperty(key, it) }
        }
        providers.gradleProperty("rivers.mods").orNull?.let { systemProperty("fabric.addMods", it) }
        maxHeapSize = "8g"
    }
}
