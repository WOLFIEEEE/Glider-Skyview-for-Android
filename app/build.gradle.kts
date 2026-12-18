import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

/*
 * Release signing. The key never lives in this project:
 * - on your computer, keystore.properties in ~/.glider-signing (or the file GLIDER_SIGNING_PROPERTIES names);
 * - in CI, the environment variables GLIDER_KEYSTORE_FILE, GLIDER_KEYSTORE_PASSWORD, GLIDER_KEY_ALIAS
 *   and GLIDER_KEY_PASSWORD, which win over the file.
 */
val signingProps = Properties().apply {
    val path = System.getenv("GLIDER_SIGNING_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.glider-signing/keystore.properties"
    val f = File(path)
    if (f.isFile) f.inputStream().use { load(it) }
}

fun signing(key: String, env: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: signingProps.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStore = signing("storeFile", "GLIDER_KEYSTORE_FILE")

android {
    namespace = "app.glider.agent"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.glider.agent"
        // Android 11: AccessibilityService.takeScreenshot and ACTION_IME_ENTER.
        minSdk = 30
        targetSdk = 36
        // CI passes these from the release tag; every release needs a higher versionCode.
        versionCode = (project.findProperty("versionCode") as String?)?.toInt() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "0.1.0"
    }

    signingConfigs {
        create("release") {
            if (releaseStore != null) {
                storeFile = File(releaseStore)
                storePassword = signing("storePassword", "GLIDER_KEYSTORE_PASSWORD")
                keyAlias = signing("keyAlias", "GLIDER_KEY_ALIAS")
                keyPassword = signing("keyPassword", "GLIDER_KEY_PASSWORD")
                // v3 lets a future release rotate to a new key without breaking updates.
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    // LiteRT-LM (the on-phone model) ships 64-bit native code only, so Glider needs a 64-bit
    // device. Releases carry the phone code (arm64); debug builds also carry x86_64 for emulators.
    buildTypes {
        debug {
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            ndk { abiFilters += listOf("arm64-v8a") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseStore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.kotlin_module")
        // Compress the native libraries: the APK people download is much smaller.
        jniLibs.useLegacyPackaging = true
    }
}

// An unsigned release APK cannot be installed: fail early with the fix instead.
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        if (releaseStore == null || !File(releaseStore).isFile) {
            throw GradleException(
                "No release signing key. Put keystore.properties in ~/.glider-signing " +
                    "(see README, \"Signing\"), or set GLIDER_KEYSTORE_FILE and the other GLIDER_ variables.",
            )
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // On-phone model runtime (Gemma 4); the model itself is downloaded on request, never bundled.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0")
    // "Hey Glider": Vosk listens for the name on the phone (Apache 2.0). Its models are downloaded on
    // request, never bundled. As AARs, so JNA is named here (Vosk 0.3.75 pins JNA 5.18.1).
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
}
