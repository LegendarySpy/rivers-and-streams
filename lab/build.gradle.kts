plugins { application }

val minecraftClasspath: FileCollection by rootProject.extra

dependencies {
    implementation(project(":core"))
    implementation(project(":terrain-mc"))
    runtimeOnly(minecraftClasspath)
    testImplementation(minecraftClasspath)
}

application {
    mainClass.set("dev.legendaryspy.riversandstreams.lab.Lab")
    applicationDefaultJvmArgs = listOf("-Xmx12g", "-XX:+UseZGC")
}
