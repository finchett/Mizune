import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(17)
}

val appVersion = providers.gradleProperty("appVersion").get()

// APP_VERSION, from gradle.properties, so the app knows which release it is
val analyticsId = providers.gradleProperty("analyticsMeasurementId").getOrElse("")
val analyticsSecret = providers.gradleProperty("analyticsApiSecret").getOrElse("")

val writeBuildInfo by tasks.registering {
    val out = layout.buildDirectory.dir("generated/buildinfo")
    inputs.property("version", appVersion)
    inputs.property("analyticsId", analyticsId)
    inputs.property("analyticsSecret", analyticsSecret)
    outputs.dir(out)
    doLast {
        val file = out.get().file("app/mizune/desktop/BuildInfo.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "package app.mizune.desktop\n\n" +
                "const val APP_VERSION = \"$appVersion\"\n" +
                "const val ANALYTICS_MEASUREMENT_ID = \"$analyticsId\"\n" +
                "const val ANALYTICS_API_SECRET = \"$analyticsSecret\"\n",
        )
    }
}

sourceSets.main {
    kotlin.srcDir(writeBuildInfo)
    // Compose code shared with the Android app, compiled here against JetBrains Compose
    kotlin.srcDir("../shared-ui/src")
    // bundled dictionaries (JMdict), read as resources under dictionaries/
    resources.srcDir("../app/src/main/assets")
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("net.java.dev.jna:jna:5.19.1")
    implementation("org.xerial:sqlite-jdbc:3.53.4.0")
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    implementation("org.json:json:20250517")

    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // the UI test drives real libmpv; same lookup path as the dev run
    systemProperty("jna.library.path", "/opt/homebrew/lib:/usr/local/lib:/usr/lib")
    System.getenv("MIZUNE_TEST_VIDEO")?.let { environment("MIZUNE_TEST_VIDEO", it) }
    // a packaged build's native libraries to load instead of the system's (MpvPlaybackTest and
    // TesseractTest in CI)
    System.getenv("MIZUNE_TEST_RESOURCES")?.let { systemProperty("compose.application.resources.dir", it) }
    System.getenv("MIZUNE_TEST_MPV")?.let { environment("MIZUNE_TEST_MPV", it) }
    System.getenv("MIZUNE_TEST_TESSERACT")?.let { environment("MIZUNE_TEST_TESSERACT", it) }
    System.getenv("MIZUNE_TEST_SHOTS")?.let { environment("MIZUNE_TEST_SHOTS", it) }
    System.getenv("MIZUNE_TEST_SERVER_SHOTS")?.let { environment("MIZUNE_TEST_SERVER_SHOTS", it) }
    // 1 to write to and delete from this system's real keychain, under a throwaway name
    System.getenv("MIZUNE_TEST_KEYCHAIN")?.let { environment("MIZUNE_TEST_KEYCHAIN", it) }
    // an AnkiConnect to read note types and decks from (read only); the Anki pane is tested offline without it
    System.getenv("MIZUNE_TEST_ANKI")?.let { environment("MIZUNE_TEST_ANKI", it) }
}

// A dev run can't be started by a browser itself, so the extension starts this script instead,
// which runs the same classes; :desktop:run tells the app where it is (see BrowserRegistration).
val writeBrowserHost by tasks.registering {
    dependsOn("classes")
    val classpath = sourceSets.main.get().runtimeClasspath
    val java = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(17)) }.map { it.executablePath.asFile.path }
    val script = layout.buildDirectory.file("browser-host/mizune-browser-host")
    inputs.files(classpath)
    outputs.file(script)
    doLast {
        script.get().asFile.apply {
            parentFile.mkdirs()
            writeText(
                "#!/bin/sh\n# started by Chrome or Firefox for the extension (dev runs only)\n" +
                    "exec \"${java.get()}\" -Djna.library.path=/opt/homebrew/lib:/usr/local/lib:/usr/lib " +
                    "-cp '${classpath.files.joinToString(":")}' app.mizune.desktop.MainKt \"\$@\"\n",
            )
            setExecutable(true)
        }
    }
}

tasks.matching { it.name == "run" }.configureEach { dependsOn(writeBrowserHost) }

compose.desktop {
    application {
        mainClass = "app.mizune.desktop.MainKt"
        // the script the browser extension can start in a dev run (writeBrowserHost); not on Windows
        if (!System.getProperty("os.name").lowercase().contains("win")) {
            jvmArgs += "-Dmizune.browserHost=" + layout.buildDirectory.file("browser-host/mizune-browser-host").get().asFile.path
        }
        // dev: find a system libmpv (Homebrew on macOS). Packaged builds bundle their own.
        jvmArgs += listOf("-Djna.library.path=/opt/homebrew/lib:/usr/local/lib:/usr/lib")
        // so Main can name the window after its launcher, for the dock (setLinuxWindowClass)
        if (System.getProperty("os.name").lowercase().contains("linux")) jvmArgs += "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"
        // ./gradlew :desktop:run -PappArgs="--bench video.mkv 1920" (split on '|' so paths may hold spaces)
        (project.findProperty("mpvOptions") as String?)?.let { jvmArgs += "-Dmpv.options=$it" }
        if (project.hasProperty("stats")) jvmArgs += "-Dmizune.stats=1"
        // -Prenderer=sw: mpv's software renderer instead of OpenGL, to compare the two
        (project.findProperty("renderer") as String?)?.let { jvmArgs += "-Dmizune.renderer=$it" }
        if (project.hasProperty("debugLights")) jvmArgs += "-Dmizune.debugLights=1"
        (project.findProperty("snapTitlebar") as String?)?.let { jvmArgs += "-Dmizune.snapTitlebar=$it" }
        (project.findProperty("dumpFrame") as String?)?.let { jvmArgs += "-Dmizune.dumpFrame=$it" }
        (project.findProperty("appArgs") as String?)?.let { args += it.split('|') }
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Mizune"
            packageVersion = appVersion
            description = "Japanese video player with a built-in dictionary"
            copyright = "MPL-2.0"
            // jdk.charsets: the old code pages subtitle files come in (Arabic, Shift_JIS, Big5, Korean…)
            modules("java.instrument", "java.prefs", "java.sql", "jdk.charsets", "jdk.unsupported")
            // libmpv and its libraries, bundled per OS by bundleLibmpv
            appResourcesRootDir.set(layout.buildDirectory.dir("native"))
            // the Android launcher icon, rebuilt for each platform by scripts/make-icons.sh
            macOS {
                iconFile.set(project.file("icons/icon.icns"))
                // jpackage refuses a 0.x version on macOS; packageMacRelease writes the real one
                packageVersion = "1.0.0"
                bundleID = "app.mizune.desktop"
                appCategory = "public.app-category.education"
                minimumSystemVersion = "15.8.1"
            }
            windows {
                iconFile.set(project.file("icons/icon.ico"))
                // into the user's own folder, so neither installing nor updating asks for an admin
                perUserInstall = true
                // the same for every release, so a new installer replaces the old version
                upgradeUuid = "5cff6d00-174d-47ce-bc07-a91650e3fd5f"
                menuGroup = "Mizune"
                shortcut = true
            }
            linux {
                iconFile.set(project.file("src/main/resources/icon.png"))
                packageName = "mizune"
                appCategory = "Video"
                menuGroup = "AudioVideo;Video;Education"
            }
        }
    }
}

// Copies Homebrew's libmpv and everything it loads into the app, relinked to find each other there.
// Only macOS on Apple Silicon is packaged so far.
val bundleLibmpv by tasks.registering(Exec::class) {
    val out = layout.buildDirectory.dir("native/macos-arm64")
    onlyIf { System.getProperty("os.name").lowercase().contains("mac") }
    inputs.file("scripts/bundle-libmpv-macos.sh")
    // release.sh can rebuild the LGPL bundle at the same path.
    inputs.property("bundle", System.getenv("LIBMPV_BUNDLE") ?: "")
    System.getenv("LIBMPV_BUNDLE")?.takeIf { it.isNotEmpty() }?.let { inputs.dir(it) }
    outputs.dir(out)
    commandLine("scripts/bundle-libmpv-macos.sh", out.get().asFile.path)
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(bundleLibmpv) }
// jpackage's app doesn't notice the bundled libraries changing (Homebrew's for a try, LGPL for a
// release), so it's packaged again whenever they do; without this a release once kept a GPL libmpv
tasks.matching { it.name == "createDistributable" }.configureEach {
    // a tree rather than a dir: the AppImage's build has no build/native, where a tree is just empty
    inputs.files(fileTree(layout.buildDirectory.dir("native"))).withPropertyName("nativeLibraries")
}

// The release .dmg: the app jpackage builds, with the real (0.x) version written into Info.plist,
// signed again after that edit, next to an Applications link. -PmacSigningIdentity (a Developer ID
// Application certificate in the keychain) and -PmacNotaryProfile (a notarytool keychain profile)
// sign it with that certificate and notarise it; without them it's signed ad hoc.
val packageMacRelease by tasks.registering(Exec::class) {
    dependsOn("createDistributable")
    val version = appVersion
    val app = layout.buildDirectory.dir("compose/binaries/main/app/Mizune.app")
    val out = layout.buildDirectory.file("release/Mizune-$version-macos-arm64.dmg")
    val identity = providers.gradleProperty("macSigningIdentity").getOrElse("")
    val notaryProfile = providers.gradleProperty("macNotaryProfile").getOrElse("")
    inputs.dir(app)
    inputs.file("scripts/package-dmg-macos.sh")
    inputs.file("macos/entitlements.plist")
    inputs.property("version", version)
    inputs.property("identity", identity)
    inputs.property("notaryProfile", notaryProfile)
    environment("MAC_SIGN_IDENTITY", identity)
    environment("MAC_NOTARY_PROFILE", notaryProfile)
    outputs.file(out)
    commandLine("scripts/package-dmg-macos.sh", app.get().asFile.path, version, out.get().asFile.path)
}
