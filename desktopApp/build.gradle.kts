import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.util.zip.ZipInputStream

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.kotlin.test)
}

val appVersion = "0.5.0"

// ---------------------------------------------------------------------------
// Moteur natif pour le PC : compilé avec CMake (gcc pour Linux, MinGW pour la
// DLL Windows). Le dossier « appResources » suit la convention de Compose :
// common/ (kits fournis), linux-x64/, windows-x64/ (bibliothèque native).
// ---------------------------------------------------------------------------
val engineDir = rootProject.layout.projectDirectory.dir("engine")
val cmakeLinuxDir = layout.buildDirectory.dir("cmake/linux-x64")
val cmakeWindowsDir = layout.buildDirectory.dir("cmake/windows-x64")
val appResourcesDir = layout.buildDirectory.dir("appResources")

val buildEngineLinux = tasks.register<Exec>("buildEngineLinux") {
    group = "native"
    description = "Compile libh2engine.so pour Linux x86_64"
    inputs.dir(engineDir.dir("src"))
    inputs.file(engineDir.file("CMakeLists.txt"))
    outputs.file(cmakeLinuxDir.map { it.file("libh2engine.so") })
    val out = cmakeLinuxDir.get().asFile.absolutePath
    commandLine(
        "sh", "-c",
        "cmake -S '${engineDir.asFile.absolutePath}' -B '$out' -G Ninja -DCMAKE_BUILD_TYPE=Release > '$out.log' 2>&1 " +
            "&& cmake --build '$out' >> '$out.log' 2>&1 || (cat '$out.log'; exit 1)",
    )
}

val buildEngineWindows = tasks.register<Exec>("buildEngineWindows") {
    group = "native"
    description = "Compile h2engine.dll pour Windows x86_64 (MinGW-w64)"
    inputs.dir(engineDir.dir("src"))
    inputs.file(engineDir.file("CMakeLists.txt"))
    outputs.file(cmakeWindowsDir.map { it.file("h2engine.dll") })
    val out = cmakeWindowsDir.get().asFile.absolutePath
    val toolchain = engineDir.file("cmake/mingw-w64-x86_64.cmake").asFile.absolutePath
    commandLine(
        "sh", "-c",
        "cmake -S '${engineDir.asFile.absolutePath}' -B '$out' -G Ninja -DCMAKE_BUILD_TYPE=Release " +
            "-DCMAKE_TOOLCHAIN_FILE='$toolchain' > '$out.log' 2>&1 && cmake --build '$out' >> '$out.log' 2>&1 " +
            "|| (cat '$out.log'; exit 1)",
    )
}

val withWindows = providers.gradleProperty("h2.windows").map { it == "true" }.orElse(false)

val assembleAppResources = tasks.register<Sync>("assembleAppResources") {
    group = "native"
    into(appResourcesDir)
    from(rootProject.layout.projectDirectory.dir("resources/drumkits")) {
        into("common/drumkits")
    }
    from(rootProject.layout.projectDirectory.dir("resources/demos")) {
        into("common/demos")
    }
    from(buildEngineLinux) { into("linux-x64") }
    if (withWindows.get()) {
        from(buildEngineWindows) { into("windows-x64") }
    }
}

tasks.named("compileKotlin") { dependsOn(assembleAppResources) }

tasks.test {
    dependsOn(assembleAppResources)
    useJUnit()
    systemProperty("h2.resources", appResourcesDir.get().asFile.absolutePath)
    systemProperty("h2.repo", rootProject.layout.projectDirectory.asFile.absolutePath)
    systemProperty("h2.screenshots", providers.gradleProperty("h2.screenshots").getOrElse(""))
    systemProperty("h2.demo", providers.gradleProperty("h2.demo").getOrElse(""))
    outputs.upToDateWhen { !providers.gradleProperty("h2.screenshots").isPresent && !providers.gradleProperty("h2.demo").isPresent }
}

compose.desktop {
    application {
        mainClass = "org.hydrogenoid.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dsun.java2d.uiScale.enabled=true")
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.Msi, TargetFormat.AppImage)
            packageName = "Hydrogenoid"
            packageVersion = appVersion
            description = "Boîte à rythmes compatible Hydrogen"
            vendor = "Hydrogenoid"
            licenseFile.set(rootProject.file("LICENSE"))
            appResourcesRootDir.set(appResourcesDir)
            modules("java.desktop", "java.prefs", "java.instrument", "java.logging", "jdk.unsupported")
            linux {
                packageName = "hydrogenoid"
                menuGroup = "AudioVideo;Audio;Midi"
                appCategory = "Audio"
            }
            windows {
                menuGroup = "Hydrogenoid"
                upgradeUuid = "6f1b0d7e-3c55-4d7a-9a1e-6b6c1d2f9a01"
            }
        }
    }
}

// Les tâches de Compose qui copient les ressources passent après les nôtres.
tasks.matching { it.name.startsWith("prepareAppResources") || it.name.startsWith("run") }.configureEach {
    dependsOn(assembleAppResources)
}

// ---------------------------------------------------------------------------
// Paquets portables : Linux (image Compose/jpackage avec son JRE) et Windows
// (JAR + JRE Temurin pour Windows + DLL compilée par MinGW), assemblés sur Linux.
// ---------------------------------------------------------------------------
val distDir = rootProject.layout.buildDirectory.dir("dist")

tasks.register<Tar>("packageLinuxPortable") {
    group = "distribution"
    description = "Archive portable Linux x86_64 (tar.gz)"
    dependsOn("createDistributable")
    archiveFileName.set("Hydrogenoid-$appVersion-linux-x64.tar.gz")
    destinationDirectory.set(distDir)
    compression = Compression.GZIP
    from(layout.buildDirectory.dir("compose/binaries/main/app")) {
        into("")
        // Les droits d'exécution ne sont pas conservés par défaut dans l'archive.
        filesMatching(listOf("*/bin/*", "*/lib/runtime/bin/*", "*/lib/runtime/lib/jspawnhelper", "*/lib/runtime/lib/jexec", "**/*.so")) {
            permissions { unix("rwxr-xr-x") }
        }
    }
    from(rootProject.file("packaging/linux")) {
        into("Hydrogenoid")
        filePermissions { unix("rwxr-xr-x") }
    }
}

val windowsJreDir = rootProject.layout.buildDirectory.dir("cache/jre-windows-x64")

val downloadWindowsJre = tasks.register("downloadWindowsJre") {
    group = "distribution"
    description = "Télécharge le JRE Temurin 21 pour Windows x64 (une seule fois)"
    val jreDir = windowsJreDir.get().asFile
    outputs.dir(jreDir)
    onlyIf { !jreDir.resolve("bin/javaw.exe").isFile }
    doLast {
        val parent = jreDir.parentFile.apply { mkdirs() }
        val zip = File(parent, "jre-windows-x64.zip")
        URI("https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jre/hotspot/normal/eclipse").toURL()
            .openStream().use { input -> zip.outputStream().use { input.copyTo(it) } }
        val tmp = File(parent, "jre-unzip").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val out = File(tmp, e.name)
                if (!out.canonicalPath.startsWith(tmp.canonicalPath)) error("Entrée de zip invalide : ${e.name}")
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile.mkdirs()
                    out.outputStream().use { z.copyTo(it) }
                }
                e = z.nextEntry
            }
        }
        val root = tmp.listFiles()!!.single { it.isDirectory }
        jreDir.deleteRecursively()
        if (!root.renameTo(jreDir)) root.copyRecursively(jreDir, overwrite = true)
        tmp.deleteRecursively()
        zip.delete()
    }
}

val windowsPortableDir = layout.buildDirectory.dir("windows-portable/Hydrogenoid")

val assembleWindowsPortable = tasks.register<Sync>("assembleWindowsPortable") {
    group = "distribution"
    dependsOn(buildEngineWindows, downloadWindowsJre, tasks.named("jar"))
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    into(windowsPortableDir)
    from(tasks.named("jar")) { into("app") }
    from(configurations.named("runtimeClasspath")) { into("app") }
    from(windowsJreDir) { into("runtime") }
    from(rootProject.layout.projectDirectory.dir("resources/drumkits")) { into("resources/drumkits") }
    from(rootProject.layout.projectDirectory.dir("resources/demos")) { into("resources/demos") }
    from(buildEngineWindows) { into("resources") }
    from(rootProject.file("packaging/windows"))
    from(rootProject.file("LICENSE"))
}

tasks.register<Zip>("packageWindowsPortable") {
    group = "distribution"
    description = "Archive portable Windows x64 (zip)"
    dependsOn(assembleWindowsPortable)
    archiveFileName.set("Hydrogenoid-$appVersion-windows-x64.zip")
    destinationDirectory.set(distDir)
    from(windowsPortableDir) { into("Hydrogenoid") }
}
