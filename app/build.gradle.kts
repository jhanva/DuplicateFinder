plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.duplicatefinder"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.duplicatefinder"
        minSdk = 26
        targetSdk = 34
        versionCode = 7
        versionName = "1.4.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        // Stable, repo-committed signing key so every APK (any build, any
        // machine) shares one signature. This lets sideloaded updates install
        // over a previous version without uninstalling first. Debug-grade key:
        // not a secret, mirrors Android's public default debug keystore.
        create("shared") {
            storeFile = file("shared.keystore")
            storePassword = "android"
            keyAlias = "duplicatefinder"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("shared")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // PNG capture is opt-in: -Proborazzi.test.record=true
                val record = providers.gradleProperty("roborazzi.test.record").orNull ?: "false"
                test.systemProperty("roborazzi.test.record", record)
                test.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                // Opt-in legibility checks: -Pvisual.strict=true
                test.systemProperty("visual.strict", providers.gradleProperty("visual.strict").orNull ?: "false")
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Core
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.navigation:navigation-compose:2.10.2")

    // Hilt
    implementation("com.google.dagger:hilt-android:2.61")
    ksp("com.google.dagger:hilt-compiler:2.61")
    implementation("androidx.hilt:hilt-lifecycle-viewmodel-compose:1.4.0")
    implementation("androidx.hilt:hilt-work:1.4.0")
    ksp("androidx.hilt:hilt-compiler:1.4.0")

    // Room
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    // Coil for images
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Lottie for vector animations (offline, bundled JSON in res/raw)
    implementation("com.airbnb.android:lottie-compose:6.7.1")

    // WorkManager for background tasks
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Persistent collections for review decisions
    implementation("org.jetbrains.kotlinx:kotlinx-collections-immutable:0.5.2")

    // ONNX Runtime Android
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.23.2")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.mockito:mockito-core:5.25.0")
    testImplementation("org.mockito:mockito-inline:5.2.0")
    testImplementation("org.json:json:20261213")
    testDebugImplementation("org.robolectric:robolectric:4.18.1")
    testDebugImplementation("io.github.takahirom.roborazzi:roborazzi:1.85.0")
    testDebugImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.85.0")
    testDebugImplementation("io.coil-kt:coil-test:2.7.0")
    testDebugImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.12.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
