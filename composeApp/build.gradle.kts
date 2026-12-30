import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.DataInputStream
import java.util.jar.JarFile
import groovy.json.JsonSlurper

plugins {
    id("app.cash.sqldelight")
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.compose.compiler)
}

val desktopTarget = JvmTarget.JVM_17
val desktopLauncherName = "IVIDS"
val desktopMainClassName = "com.kenjigames.ivids.DesktopKt"
val synchronizedDesktopVersion = (JsonSlurper().parse(rootProject.file("package.json")) as Map<*, *>)["version"] as? String
    ?: error("Missing synchronized IVIDS package version")
require(Regex("""\d+\.\d+\.\d+""").matches(synchronizedDesktopVersion)) {
    "Invalid synchronized IVIDS package version"
}
val androidDisplayVersion = Regex("versionName\\s*=\\s*\"([^\"]+)\"")
    .find(rootProject.file("app/build.gradle.kts").readText())?.groupValues?.get(1)?.removePrefix("v")
require(androidDisplayVersion == synchronizedDesktopVersion) {
    "Native desktop and Android versions differ"
}

kotlin {
    androidTarget {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
    }
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(desktopTarget)
            freeCompilerArgs.add("-Xjdk-release=${desktopTarget.target}")
        }
    }
    sourceSets {
        commonMain.dependencies {
            implementation("app.cash.sqldelight:runtime:2.0.2")
            implementation(compose.material3)
            implementation(compose.components.resources)
            implementation(compose.materialIconsExtended)
            implementation("io.coil-kt.coil3:coil-compose:3.0.4")
            implementation("io.coil-kt.coil3:coil-network-ktor3:3.0.4")
            implementation("io.ktor:ktor-client-okhttp:3.0.1")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
        }
        androidMain.dependencies {
            implementation("app.cash.sqldelight:android-driver:2.0.2")
            implementation("androidx.fragment:fragment:1.8.3")
            implementation("androidx.media3:media3-exoplayer:1.5.1")
            implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
            implementation("androidx.media3:media3-ui:1.5.1")
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("androidx.profileinstaller:profileinstaller:1.4.1")
            implementation("com.squareup.okhttp3:okhttp:4.12.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        val desktopMain by getting {
            dependencies {
                implementation("app.cash.sqldelight:sqlite-driver:2.0.2")
                implementation("net.java.dev.jna:jna-platform:5.6.0")
                implementation(compose.desktop.currentOs)
                implementation("com.squareup.okhttp3:okhttp:4.12.1")
                for (module in listOf("base", "graphics", "media", "swing", "web")) {
                    implementation("org.openjfx:javafx-$module:17.0.12:win")
                }
            }
        }
        val desktopTest by getting {
            dependencies {
                @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
                implementation(compose.uiTest)
            }
        }
        androidMain { kotlin.srcDir("src/sharedJvmMain/kotlin") }
        desktopMain.kotlin.srcDir("src/sharedJvmMain/kotlin")
    }
}

android {
    namespace = "com.kenjigames.ivids.shared"
    compileSdk = 35
    defaultConfig.minSdk = 21
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// Align Java sources on the desktop JVM target without changing Android's Java 11 target.
tasks.withType<JavaCompile>().matching { it.name.startsWith("compileDesktop") }.configureEach {
    sourceCompatibility = desktopTarget.target
    targetCompatibility = desktopTarget.target
    options.release.set(desktopTarget.target.toInt())
}

// Package the same declarative list used by the bundled WebView.
tasks.named<ProcessResources>("desktopProcessResources") {
    from(rootProject.file("app/src/main/assets/main/logic/api.js"))
    from(rootProject.file("app/src/main/assets/main/logic/constants.js"))
    from(rootProject.file("app/src/main/assets/main/gui/lang")) {
        include("*.json")
        into("lang")
    }
    from(rootProject.file("app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js"))
    from(rootProject.file("app/src/main/assets/main/logic/livetv/providers/sports-provider.js"))
    from(rootProject.file("app/src/main/assets/main/logic/livetv/broken-channels.json"))
}

sqldelight {
    databases {
        create("LibraryDatabase") {
            packageName.set("com.kenjigames.ivids.db")
        }
    }
}

val librarySql = layout.projectDirectory.file("src/commonMain/sqldelight/com/kenjigames/ivids/db/Library.sq")
val architectureDoc = rootProject.layout.projectDirectory.file("docs/ARCHITECTURE.md")
val eerdTool = rootProject.layout.projectDirectory.file("tools/GenerateArchitecture.java")
val eerdDoc = rootProject.layout.projectDirectory.file("docs/EERD-GENERATED.md")
val javaEerdDoc = rootProject.layout.projectDirectory.file("docs/EERD-JAVA.md")
val jsEerdTool = rootProject.layout.projectDirectory.file("tools/generate-javascript-inventory.cjs")
val jsEerdDoc = rootProject.layout.projectDirectory.file("docs/EERD-JAVASCRIPT.md")
val eerdCompiler by configurations.creating {
    isCanBeConsumed = false
}
dependencies.add(eerdCompiler.name, "org.jetbrains.kotlin:kotlin-compiler-embeddable:${libs.versions.kotlin.get()}")

/** Runs the production Kotlin declaration parser using the project's pinned compiler. */
fun Exec.configureEerd(mode: String) {
    group = if (mode == "write") "documentation" else "verification"
    description = if (mode == "write") "Regenerates the Kotlin source EERD and type inventory."
        else "Verifies that the generated Kotlin source EERD matches production declarations."
    inputs.file(eerdTool)
    inputs.files(fileTree("src") { include("*Main/**/*.kt") })
    inputs.files(rootProject.fileTree("app/src/main/java") { include("**/*.java") })
    inputs.files(eerdCompiler)
    if (mode == "write") outputs.files(eerdDoc, javaEerdDoc)
    else {
        inputs.file(eerdDoc).optional()
        inputs.file(javaEerdDoc).optional()
    }
    doFirst {
        val javaBin = file("${System.getProperty("java.home")}/bin/java")
        val java = if (javaBin.isFile) javaBin else file("${javaBin.path}.exe")
        commandLine(java, "--class-path", eerdCompiler.asPath, eerdTool.asFile,
            rootProject.projectDir.absolutePath, mode)
    }
}

/** Includes the declared JavaScript hosts and browser modules without evaluating application code. */
fun Exec.configureJsInventory(mode: String) {
    inputs.file(jsEerdTool)
    inputs.files(rootProject.fileTree("app/src/main/assets/main") { include("**/*.js", "**/*.mjs", "**/*.cjs") })
    inputs.files(rootProject.fileTree(".") { include("main.js", "preload.js", "desktop-*.js") })
    if (mode == "write") outputs.file(jsEerdDoc) else inputs.file(jsEerdDoc).optional()
    commandLine("node", jsEerdTool.asFile, rootProject.projectDir.absolutePath, mode)
}

val generateJsInventory = tasks.register<Exec>("generateJsInventory") { configureJsInventory("write") }
val verifyJsInventory = tasks.register<Exec>("verifyJsInventory") {
    configureJsInventory("check")
    mustRunAfter(generateJsInventory)
}
val generateSourceEerd = tasks.register<Exec>("generateSourceEerd") {
    configureEerd("write")
    dependsOn(generateJsInventory)
}
val verifySourceEerd = tasks.register<Exec>("verifySourceEerd") {
    configureEerd("check")
    mustRunAfter(generateSourceEerd)
    dependsOn(verifyJsInventory)
}

// Keep the physical schema in the architecture document identical to the SQLDelight source.
val verifyArchitecture by tasks.registering {
    group = "verification"
    inputs.files(librarySql, architectureDoc)
    doLast {
        val schema = librarySql.asFile.readText().replace("\r\n", "\n").substringBefore("\nensureProfile:").trim()
        val document = architectureDoc.asFile.readText().replace("\r\n", "\n")
        val documented = document.substringAfter("<!-- schema:start -->").substringBefore("<!-- schema:end -->")
            .trim().removePrefix("```sql\n").removeSuffix("\n```")
        check(schema == documented) {
            "Update docs/ARCHITECTURE.md and docs/EERD.md for the changed Library.sq schema."
        }
    }
}

tasks.matching { it.name in setOf("check", "desktopTest", "preBuild") }.configureEach {
    dependsOn(verifyArchitecture)
}
tasks.matching { it.name == "check" }.configureEach { dependsOn(verifySourceEerd) }

compose.resources {
    packageOfResClass = "com.kenjigames.ivids.resources"
}

compose.desktop {
    application {
        listOfNotNull(System.getenv("IVIDS_PACKAGING_JDK"), System.getenv("JAVA_HOME"),
            System.getProperty("java.home"))
            .firstOrNull { file("$it/bin/jpackage.exe").isFile }?.let { javaHome = it }
        mainClass = desktopMainClassName
        jvmArgs += "-Dcompose.interop.blending=true"
        nativeDistributions {
            modules("java.desktop", "java.logging", "java.xml", "jdk.unsupported", "jdk.httpserver", "java.sql",
                "jdk.crypto.ec", "java.naming", "java.management", "java.net.http", "jdk.unsupported.desktop")
            targetFormats(TargetFormat.Exe)
            packageName = desktopLauncherName
            packageVersion = synchronizedDesktopVersion
        }
    }
}

/** Verifies the actual app image Electron will bundle, rather than the Gradle process's JDK. */
abstract class VerifyDesktopDistribution : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val imageDirectory: DirectoryProperty

    @get:Input
    abstract val launcherName: Property<String>

    @get:Input
    abstract val entryPoint: Property<String>

    @get:Input
    abstract val minimumJava: Property<Int>

    /** Checks the chosen launcher, packaged runtime and first-party application bytecode. */
    @TaskAction
    fun verify() {
        val image = imageDirectory.get().asFile
        val launcher = launcherName.get()
        check(image.resolve("$launcher.exe").isFile) { "Missing native launcher: $launcher.exe" }

        val version = image.resolve("runtime/release").useLines { lines ->
            lines.firstOrNull { it.startsWith("JAVA_VERSION=") }
        }?.substringAfter('=')?.trim('"') ?: error("Missing JAVA_VERSION in the bundled runtime")
        val major = version.takeWhile(Char::isDigit).toIntOrNull()
            ?: error("Invalid bundled Java version: $version")
        val supportedJava = minimumJava.get()
        check(major >= supportedJava) { "Bundled Java $version is below the desktop minimum of Java $supportedJava" }

        val app = image.resolve("app")
        val configuration = app.resolve("$launcher.cfg").readLines()
        val main = entryPoint.get()
        check("app.mainclass=$main" in configuration) { "Unexpected native entry point in $launcher.cfg" }
        val classpathPrefix = "app.classpath=\$APPDIR\\"
        val jarName = configuration.firstOrNull { it.startsWith(classpathPrefix) }
            ?.removePrefix(classpathPrefix) ?: error("Missing native application classpath in $launcher.cfg")
        check(jarName.endsWith(".jar") && '/' !in jarName && '\\' !in jarName) {
            "Expected a packaged application JAR in the native launcher classpath"
        }
        val count = verifyApplicationJar(app.resolve(jarName), main, supportedJava)
        logger.lifecycle("IVIDS desktop distribution verified: bundled Java $version, $count classes compatible with Java $supportedJava.")
    }

    /** Rejects incompatible or preview classes in the first-party JAR resolved by the launcher. */
    private fun verifyApplicationJar(jar: java.io.File, main: String, javaVersion: Int): Int {
        val mainClass = main.replace('.', '/') + ".class"
        val basePackage = mainClass.substringBeforeLast('/') + '/'
        val maxClassMajor = javaVersion + 44 // Java 1.1 uses major 45.
        return JarFile(jar).use { packagedJar ->
            check(packagedJar.getJarEntry(mainClass) != null) { "Native entry point $main is missing from $jar" }
            var count = 0
            for (entry in packagedJar.entries()) {
                if (!entry.name.startsWith(basePackage) || !entry.name.endsWith(".class")) continue
                DataInputStream(packagedJar.getInputStream(entry)).use { data ->
                    check(Integer.toUnsignedLong(data.readInt()) == 0xCAFEBABEL) {
                        "Invalid class header: ${entry.name}"
                    }
                    val minor = data.readUnsignedShort()
                    val major = data.readUnsignedShort()
                    check(major <= maxClassMajor && minor != 65535) {
                        "${entry.name} is class-file $major.$minor, incompatible with Java $javaVersion (max $maxClassMajor; no preview)."
                    }
                }
                count++
            }
            count
        }
    }
}

tasks.register<VerifyDesktopDistribution>("verifyDesktopDistribution") {
    group = "verification"
    description = "Checks the Java runtime and bytecode in the native IVIDS Windows app image."
    dependsOn("createDistributable")
    imageDirectory.set(layout.buildDirectory.dir("compose/binaries/main/app/$desktopLauncherName"))
    launcherName.set(desktopLauncherName)
    entryPoint.set(desktopMainClassName)
    minimumJava.set(desktopTarget.target.toInt())
}

