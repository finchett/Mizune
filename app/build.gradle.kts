import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing. Point `mizuneKeystore` (in ~/.gradle/gradle.properties or -P) at a
// properties file holding storeFile/storePassword/keyAlias/keyPassword. Without it, release
// builds fall back to the debug key so the project still builds for everyone else.
fun loadKeystoreProps(): Properties? {
    val path = project.findProperty("mizuneKeystore") as String? ?: return null
    val propsFile = file(path)
    if (!propsFile.isFile) return null
    val loaded = Properties()
    propsFile.inputStream().use { stream -> loaded.load(stream) }
    return loaded
}

val keystoreProps: Properties? = loadKeystoreProps()

// from gradle.properties, shared with the desktop app; 0.5.0 is versionCode 500
val appVersion = providers.gradleProperty("appVersion").get()
val appVersionCode = appVersion.split('.').map(String::toInt).let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }

android {
    namespace = "app.mizune"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.mizune"
        minSdk = 30
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
        // the anonymous usage counts (core's UsageStats); empty sends nothing
        buildConfigField("String", "ANALYTICS_MEASUREMENT_ID", "\"${providers.gradleProperty("analyticsMeasurementId").getOrElse("")}\"")
        buildConfigField("String", "ANALYTICS_API_SECRET", "\"${providers.gradleProperty("analyticsApiSecret").getOrElse("")}\"")
        // on-device tests; run by hand (see androidTest), since connectedAndroidTest uninstalls the app after
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (keystoreProps != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    // -PtestBuildType=release builds the on-device tests against the release app, signed with
    // its key, so they run beside an installed release build
    testBuildType = providers.gradleProperty("testBuildType").getOrElse("debug")

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // Compose code shared with the desktop app, compiled here against androidx Compose
    sourceSets.getByName("main").kotlin.srcDir("../shared-ui/src")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    packaging {
        jniLibs.useLegacyPackaging = true
        resources.merges += "META-INF/*.md"
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation(project(":core"))
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // OCR for picture (PGS) subtitles: ML Kit's text recognition, its Japanese model bundled
    // (which reads Latin script too); closed source, under Google's ML Kit terms
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")

    val composeBom = platform("androidx.compose:compose-bom:2026.04.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.12.0-alpha03")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.12.0-alpha03")

    // Anki cards: a second, headless libmpv for animated pictures (the player's JNI holds the first)
    implementation("net.java.dev.jna:jna:5.19.1@aar")

    androidTestImplementation(project(mapOf("path" to ":core", "configuration" to "androidCoreTests")))
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")

    // shoulder triggers: shell-level access to the trigger sensors via Shizuku
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

}
