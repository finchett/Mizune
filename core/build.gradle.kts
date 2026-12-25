plugins {
    id("org.jetbrains.kotlin.multiplatform")
}

// Shared by the Android and desktop apps and the browser extension, so nothing here may touch
// android.* or java.awt. What every one of them runs is in commonMain; jvmMain has what only
// the apps need (files, video containers, JDBC) and the JVM's side of the platform pieces, and
// jsMain the browser's.
kotlin {
    jvmToolchain(17)
    val jvm = jvm()
    // The Android runner can use commonTest compiled for the JVM, including its
    // access to internal APIs. Leave JDBC and the other host-only tests behind.
    val androidTests = configurations.consumable("androidCoreTests")
    val sharedTests = tasks.register<Jar>("androidCoreTestsJar") {
        archiveClassifier.set("android-tests")
        val sources = file("src/commonTest/kotlin")
        val classes = sources.walkTopDown().filter { it.extension == "kt" }
            .map { it.relativeTo(sources).invariantSeparatorsPath.removeSuffix(".kt") }
            .toList()
        from(jvm.compilations["test"].output.classesDirs) {
            for (name in classes) {
                include("$name.class", "$name\$*.class", "${name}Kt.class", "${name}Kt\$*.class")
            }
            include("app/mizune/TestResources_jvmKt.class")
        }
        from("src/commonTest/resources")
    }
    artifacts.add(androidTests.name, sharedTests)
    js {
        // the extension's worker; the tests run under Node, which needs no browser installed
        browser { testTask { enabled = false } }
        nodejs()
        binaries.library()
        // the extension's build imports it (extension/build.mjs), types and all
        useEsModules()
        generateTypeScriptDefinitions()
    }

    // Keep native tooling and SDK downloads out of desktop and Android builds.
    val apple = providers.gradleProperty("ios").isPresent
    if (apple) {
        applyDefaultHierarchyTemplate()
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = "MizuneCore"
                isStatic = true
            }
        }
    }

    sourceSets {
        // Exercise the Swift-facing study logic with the desktop SQLite driver as well.
        jvmTest.get().kotlin.srcDir("../ios/Study")
        if (apple) {
            val iosMain by getting {
                kotlin.srcDir("../ios/Study")
                dependencies {
                    implementation("androidx.sqlite:sqlite-bundled:2.6.2")
                    implementation("com.squareup.okio:okio:3.16.4")
                }
            }
        }
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jsMain.dependencies {
            // dictionary zips, read in the extension's worker
            implementation(npm("fflate", "0.8.3"))
        }
        jsTest.dependencies {
            // the extension's SQLite, for the engine's tests (the extension brings its own)
            implementation(npm("@sqlite.org/sqlite-wasm", "3.54.1-build1"))
        }
        jvmMain.dependencies {
            // Android ships org.json in the platform; the desktop app supplies the same API from Maven.
            compileOnly("org.json:json:20250517")
        }
        jvmTest.dependencies {
            implementation("org.json:json:20250517")
            implementation("junit:junit:4.13.2")
            implementation("org.xerial:sqlite-jdbc:3.50.3.0")
        }
    }
}
