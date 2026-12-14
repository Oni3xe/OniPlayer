import java.util.Properties

// Release signing: keystore.properties (untracked) or ONI_KEYSTORE_* env vars. Without either,
// the release build is simply left unsigned, so CI and contributors still build.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun signingValue(prop: String, env: String): String? = keystoreProps.getProperty(prop) ?: System.getenv(env)

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.room")
}

android {
    namespace = "com.oni3xe.oniplayer"
    compileSdk = 37

    defaultConfig {
        // The launcher is still signed with the box debug key and ChromeKit has no release pin yet, so release
        // builds must trust that key or theme/wallpaper sync fails closed. Set false once the launcher has a pinned release key.
        buildConfigField("boolean", "TRUST_BOX_SIGNED_LAUNCHER", "true")
        applicationId = "com.oni3xe.oniplayer"
        // Debug and profile builds log slow UI frames and playback stalls (adb logcat -s OniUI OniPlay); release does not.
        buildConfigField("boolean", "FRAME_LOG", "false")
        minSdk = 26
        targetSdk = 37
        versionCode = 4
        versionName = "1.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("oniplayer.shots", System.getProperty("oniplayer.shots") ?: "") }
    }

    signingConfigs {
        val storePath = signingValue("storeFile", "ONI_KEYSTORE_FILE")
        if (storePath != null) {
            create("release") {
                storeFile = rootProject.file(storePath)
                storePassword = signingValue("storePassword", "ONI_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "ONI_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "ONI_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // The phone has the signed release build. A debug build with the same id cannot install over it (different
        // key), so it gets its own id and label and both can live side by side (own data, own permissions).
        debug {
            applicationIdSuffix = ".debug"
            buildConfigField("boolean", "FRAME_LOG", "true")
        }
        release {
            signingConfigs.findByName("release")?.let { signingConfig = it }
            isMinifyEnabled = false
        }
        // Release speed without the release key, for judging performance: the release build's code (R8 shrunk and
        // optimized, not debuggable) signed with the DEBUG key, installed next to the other two builds (own id,
        // label and data). The real release key is never used here: the signing config is set explicitly below, so
        // nothing is inherited from release. Frame logging stays on (adb logcat -s OniUI OniPlay).
        create("profile") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = false
            applicationIdSuffix = ".profile"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "FRAME_LOG", "true")
        }
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(project(":chromekit"))
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")

    // Tag editor: jaudiotagger (LGPL-2.1-or-later), used unmodified as a library. See README.
    implementation("net.jthink:jaudiotagger:3.0.1")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.79.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.79.0")
}
