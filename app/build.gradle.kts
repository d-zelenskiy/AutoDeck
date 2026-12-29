import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/** Release signing comes from the gitignored keystore.properties. Without it, release builds come out unsigned. */
val releaseKeys = rootProject.file("keystore.properties").takeIf { it.exists() }?.let { file ->
    Properties().apply { file.inputStream().use { load(it) } }
}

/** Short commit this build was made from, written to the diagnostic log. */
fun gitSha(): String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=10", "HEAD") }.standardOutput.asText.get().trim()
}.getOrDefault("unknown")

android {
    namespace = "dev.caraalink"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.dzelenskiy.autodeck"
        minSdk = 29
        targetSdk = 34
        // Single source of truth is gradle.properties (appVersionName/appVersionCode);
        // CI can still override with -PversionCode / -PversionName.
        versionCode = providers.gradleProperty("versionCode").orNull?.toInt()
            ?: providers.gradleProperty("appVersionCode").orNull?.toInt() ?: 6
        versionName = providers.gradleProperty("versionName").orNull
            ?: providers.gradleProperty("appVersionName").orNull ?: "0.2.0"
        buildConfigField("String", "GIT_SHA", "\"${gitSha()}\"")
        ndk {
            // Phones only; leave out the x86/x86_64 emulator libs from the Sherpa AAR.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
        aidl = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    signingConfigs {
        // Committed on purpose (see .gitignore) so every debug build --
        // local, CI, anyone's machine -- signs with the same key. Without
        // this, each environment's auto-generated ~/.android/debug.keystore
        // differs, so swapping a locally-built APK for a CI-built one (or
        // vice versa) fails to install with INSTALL_FAILED_UPDATE_INCOMPATIBLE.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (releaseKeys != null) create("release") {
            storeFile = file(releaseKeys.getProperty("storeFile"))
            storePassword = releaseKeys.getProperty("storePassword")
            keyAlias = releaseKeys.getProperty("keyAlias")
            keyPassword = releaseKeys.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        // Kadb (reached only through the Java KadbBridge) carries newer Kotlin metadata.
        freeCompilerArgs += "-Xskip-metadata-version-check"
    }

    packaging {
        // Bouncy Castle (via Kadb) repeats these between multi-release jars.
        resources.excludes += setOf(
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
            "META-INF/versions/11/OSGI-INF/MANIFEST.MF",
            "META-INF/versions/17/OSGI-INF/MANIFEST.MF",
        )
        resources.merges += setOf("META-INF/LICENSE.md", "META-INF/NOTICE.md")
    }
}

dependencies {
    implementation(project(":protocol"))
    // Direct wireless-debugging (ADB over Wi-Fi) pairing and shell, no Shizuku needed.
    // Kadb 1.3.0 is compiled with Kotlin 2.2; app code reaches it only through the Java
    // KadbBridge, and the transitive stdlib/coroutines/okio are kept at versions this
    // Kotlin 1.9.24 build understands.
    implementation("com.flyfishxu:kadb:1.3.0") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core-jvm")
        exclude(group = "com.squareup.okio", module = "okio")
        exclude(group = "com.squareup.okio", module = "okio-jvm")
    }
    // Offline neural TTS (Piper voices via sherpa-onnx); native libs and JNI classes live in the AAR.
    implementation(files("libs/sherpa-onnx-1.13.8.aar"))
    // Streaming tar.bz2 extraction for downloaded Piper voice archives.
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.10")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okio:okio:3.6.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("com.google.zxing:core:3.5.3")
    // Car App Library host (standalone Car Apps alpha mode).
    // Pinned to Kotlin 1.9: car-app 1.8.0-rc01 is compiled with Kotlin 2.1 and would otherwise
    // pull kotlin-stdlib 2.1.20 (whose SpillingKt collides with our Kadb compatibility shim).
    implementation("androidx.car.app:app:1.8.0-rc01") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
    }
    implementation("androidx.car.app:app-projected:1.8.0-rc01") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
    }
    implementation("androidx.compose.material:material-icons-extended")
    // Media apps (MediaBrowserService / Media3 MediaLibraryService) in the standalone car shell.
    implementation("androidx.media3:media3-session:1.4.1") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
    }
    // Public support MediaBrowserCompat for legacy media search: Android Auto-compatible
    // android.support.v4.media class names for Binder Parcelables (not media3's repackaged legacy classes).
    implementation("androidx.media:media:1.7.0") {
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib-common")
    }
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.json:json:20240303")
}
