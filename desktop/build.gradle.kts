import java.security.MessageDigest
import java.util.zip.ZipFile
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

group = "com.gus.pyroigniter"
val appVersion = "2.6.5"
version = appVersion

// Bytecode for Java 17+, built with whatever JDK (17 or newer) runs Gradle.
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

dependencies {
    implementation(compose.desktop.currentOs)
    // Pinned: the installed apps have exactly this one, and an update file only fits an app with the same libraries.
    implementation("org.jetbrains.compose.material3:material3:1.9.0-beta03")
    implementation(compose.materialIconsExtended)
    implementation("org.json:json:20240303")                       // same JSON API the Android app uses
    implementation("com.googlecode.soundlibs:mp3spi:1.9.5.4")      // MP3 music tracks (WAV works without it)
    implementation("com.fazecast:jSerialComm:2.11.0")              // USB serial to the PyroLink radio

    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }

/*
 * app.properties: this build's version and a fingerprint of every library it runs with.
 * An update file (.pyroupdate) can only be installed on an app built with the same libraries.
 */
val appProps by tasks.registering {
    val out = layout.buildDirectory.dir("generated/appProps")
    val deps = configurations.runtimeClasspath
    inputs.property("version", appVersion)
    inputs.files(deps)
    outputs.dir(out)
    doLast {
        val names = deps.get().files.map { it.name }.sorted().joinToString("\n")
        val md = MessageDigest.getInstance("SHA-256").digest(names.toByteArray())
        val fp = md.joinToString("") { "%02x".format(it) }.take(16)
        val dir = out.get().asFile.apply { mkdirs() }
        File(dir, "app.properties").writeText("version=$appVersion\ndeps=$fp\n")
    }
}
sourceSets.main { resources.srcDir(appProps) }

/*
 * Small update file for an installed app (no reinstall): Settings → App updates → Install update file…
 * or just put it in Downloads. Built with:  ./gradlew updatePackage   (build/update/)
 */
tasks.register<Jar>("updatePackage") {
    group = "distribution"
    archiveFileName.set("PyroIgniter-update-$appVersion.pyroupdate")
    destinationDirectory.set(layout.buildDirectory.dir("update"))
    from(sourceSets.main.get().output) { exclude("com/gus/pyroigniter/boot/**") }
}

compose.desktop {
    application {
        mainClass = "com.gus.pyroigniter.boot.Boot"          // picks an installed update, else runs the app as installed
        buildTypes.release.proguard { configurationFiles.from(project.file("rules.pro")) }
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Dmg, TargetFormat.Deb)
            packageName = "PyroIgniter"
            packageVersion = appVersion
            description = "Show planner and firing controller for PyroIgniter boxes (PyroLink USB radio)"
            vendor = "Gus"
            windows {
                menuGroup = "PyroIgniter"
                shortcut = true
                upgradeUuid = "6d3c1e0e-6a7b-4a8e-9b49-6a3f3e2b7d10"
            }
            linux {
                packageName = "pyroigniter"
                debMaintainer = "gus@pyroigniter.local"
                menuGroup = "Utility"
                appCategory = "Utility"
                shortcut = true
                if (project.file("icon.png").exists()) iconFile.set(project.file("icon.png"))
            }
            modules("java.desktop", "java.prefs", "java.instrument", "jdk.unsupported", "java.net.http", "jdk.crypto.ec")
        }
    }
}

/*
 * One jar that runs on Windows, macOS (Intel + Apple silicon) and Linux:
 *   java -jar PyroIgniter-all.jar      (Java 17 or newer)
 * Built with:  ./gradlew allPlatformsJar
 */
val allPlatforms: Configuration by configurations.creating
dependencies {
    allPlatforms(compose.desktop.windows_x64)
    allPlatforms(compose.desktop.macos_x64)
    allPlatforms(compose.desktop.macos_arm64)
    allPlatforms(compose.desktop.linux_x64)
    allPlatforms("org.jetbrains.compose.material3:material3:1.9.0-beta03")
    allPlatforms(compose.materialIconsExtended)
    allPlatforms("org.json:json:20240303")
    allPlatforms("com.googlecode.soundlibs:mp3spi:1.9.5.4")
    allPlatforms("com.fazecast:jSerialComm:2.11.0")
}

// Several jars register audio decoders (MP3) under META-INF/services; merge them instead of keeping one.
val mergeServices by tasks.registering {
    val outDir = layout.buildDirectory.dir("mergedServices")
    val jars = allPlatforms + configurations.runtimeClasspath.get()
    inputs.files(jars)
    outputs.dir(outDir)
    doLast {
        val merged = sortedMapOf<String, MutableSet<String>>()
        jars.filter { it.name.endsWith(".jar") }.forEach { f ->
            ZipFile(f).use { z ->
                z.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("META-INF/services/") }.forEach { e ->
                    merged.getOrPut(e.name.removePrefix("META-INF/services/")) { linkedSetOf() } +=
                        z.getInputStream(e).bufferedReader().readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
                }
            }
        }
        val dir = outDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        merged.forEach { (name, lines) -> File(dir, name).writeText(lines.joinToString("\n", postfix = "\n")) }
    }
}

tasks.register<Jar>("allPlatformsJar") {
    group = "distribution"
    description = "Fat jar with the Skia natives for every desktop OS"
    archiveFileName.set("PyroIgniter-all.jar")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest { attributes["Main-Class"] = "com.gus.pyroigniter.boot.Boot" }
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath, allPlatforms, mergeServices)
    from(mergeServices) { into("META-INF/services") }
    from({ (allPlatforms + configurations.runtimeClasspath.get()).filter { it.name.endsWith(".jar") }.map { zipTree(it) } }) {
        exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/*.EC", "META-INF/versions/9/module-info.class",
                "META-INF/services/**")
    }
}

// Offscreen screenshots of every screen + a scripted mouse drag (dev check).
tasks.register<JavaExec>("screenshots") {
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.gus.pyroigniter.desktop.ScreenshotsKt")
    args(layout.buildDirectory.dir("screens").get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
}

// Frames of the start-up splash (dev check).
tasks.register<JavaExec>("splashShots") {
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.gus.pyroigniter.desktop.SplashShotsKt")
    args(layout.buildDirectory.dir("screens").get().asFile.absolutePath)
    systemProperty("java.awt.headless", "true")
}
