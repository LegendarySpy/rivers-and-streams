plugins { `java-library` }

val minecraftClasspath: FileCollection by rootProject.extra

dependencies {
    api(project(":core"))
    compileOnly(minecraftClasspath)
    testImplementation(minecraftClasspath)
}

// Runs a main from the test classpath (vanilla jars included): ./gradlew :terrain-mc:run -Pmain=... -Pargs="..."
tasks.register<JavaExec>("run") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set(providers.gradleProperty("main").orElse("dev.legendaryspy.riversandstreams.terrain.TerrainBench"))
    args = providers.gradleProperty("args").map { it.split(" ") }.getOrElse(emptyList())
    maxHeapSize = "8g"
}
