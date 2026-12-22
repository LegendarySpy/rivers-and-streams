import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

// Vanilla server bundler for 26.4.1 (official Mojang download). Extracted once into .mc/<version>/.
val mcVersion = providers.gradleProperty("minecraft_version").get()
val mcServerSha1 = "20079a472e74225dc17f924ae69eb7710b372f58"
val mcServerUrl = "https://piston-data.mojang.com/v1/objects/$mcServerSha1/server.jar"
val mcDir = rootProject.file(".mc/$mcVersion")

fun sha1(f: File): String = MessageDigest.getInstance("SHA-1").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

fun ensureMinecraft(): File {
    val versioned = File(mcDir, "META-INF/versions/$mcVersion/server-$mcVersion.jar")
    if (versioned.isFile) return mcDir
    mcDir.mkdirs()
    val bundler = File(mcDir, "server-bundler.jar")
    if (!bundler.isFile || sha1(bundler) != mcServerSha1) {
        val local = providers.gradleProperty("mcServerJar").orNull?.let(::File)
        if (local != null && local.isFile) local.copyTo(bundler, overwrite = true)
        else URI(mcServerUrl).toURL().openStream().use { input -> bundler.outputStream().use { input.copyTo(it) } }
        check(sha1(bundler) == mcServerSha1) { "server jar sha1 mismatch" }
    }
    ZipFile(bundler).use { zip ->
        zip.entries().asSequence().filter { it.name.startsWith("META-INF/") && !it.isDirectory }.forEach { e ->
            val out = File(mcDir, e.name)
            out.parentFile.mkdirs()
            zip.getInputStream(e).use { input -> out.outputStream().use { input.copyTo(it) } }
        }
    }
    return mcDir
}

/** The versioned server jar plus every bundled library: the complete vanilla classpath. */
val minecraftClasspath: FileCollection by extra(
    files(provider {
        val dir = ensureMinecraft()
        listOf(File(dir, "META-INF/versions/$mcVersion/server-$mcVersion.jar")) +
            fileTree(File(dir, "META-INF/libraries")) { include("**/*.jar") }.files.sorted()
    })
)

subprojects {
    version = providers.gradleProperty("mod_version").get()
    plugins.withType<JavaPlugin> {
        extensions.configure<JavaPluginExtension> {
            toolchain.languageVersion.set(JavaLanguageVersion.of(25))
        }
        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            options.release.set(25)
            options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-Xdiags:verbose"))
        }
        repositories { mavenCentral() }
        dependencies {
            "testImplementation"(platform("org.junit:junit-bom:5.13.4"))
            "testImplementation"("org.junit.jupiter:junit-jupiter")
            "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            maxHeapSize = "6g"
            testLogging { events("failed"); showStandardStreams = false; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
        }
    }
}
