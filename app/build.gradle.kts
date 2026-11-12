import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing: CI writes keystore.properties from repository secrets (see README).
val keystorePropertiesFile = rootProject.file("keystore.properties")

// Version comes from the release tag in CI: -PversionName=1.2.3 -PversionCode=42
val appVersionName = (findProperty("versionName") as String?) ?: "dev"
val appVersionCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.snagapp.downloader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.snagapp.downloader"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
    }

    if (keystorePropertiesFile.exists()) {
        val props = Properties().apply { load(FileInputStream(keystorePropertiesFile)) }
        signingConfigs {
            create("release") {
                storeFile = file(props["storeFile"]!!)
                storePassword = props["storePassword"].toString()
                keyAlias = props["keyAlias"].toString()
                keyPassword = props["keyPassword"].toString()
            }
        }
    }

    buildTypes {
        release {
            // Kept off: yt-dlp, Python and ffmpeg make up nearly all of the APK, so shrinking
            // saves little and risks stripping code the library loads by reflection.
            isMinifyEnabled = false
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "Snag Debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint { checkReleaseBuilds = false }

    // youtubedl-android ships Python and ffmpeg as native libraries that must be extracted.
    packaging {
        jniLibs.useLegacyPackaging = true
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            // Give each split its own version code so the arm64 APK can update the universal one.
            val abi =
                output.filters
                    .find { it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI }
                    ?.identifier
            if (abi == "arm64-v8a") output.versionCode.set(appVersionCode * 10 + 2)
            else output.versionCode.set(appVersionCode * 10)
        }
    }
}

dependencies {
    // 0.18.1+ bundles QuickJS and passes it to yt-dlp (--js-runtimes); YouTube now needs a
    // JavaScript runtime, and older versions fail with "Please sign in".
    val youtubedl = "0.18.1"
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedl")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$youtubedl")

    implementation(platform("androidx.compose:compose-bom-alpha:2025.03.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.activity:activity-compose:1.10.1")
    // Lifecycle pieces the overlay downloads panel uses to host Compose outside an activity.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.5.0")
}
