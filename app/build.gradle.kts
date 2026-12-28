plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.ksp)
}

// Signing values come from the environment only. See docs/signing.md.
val keystorePath: String? = System.getenv("TRANSIT_KEYSTORE_FILE")

android {
    namespace = "app.transitil"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "app.transitil"
        minSdk = 26
        targetSdk = 36
        versionCode = (System.getenv("TRANSIT_VERSION_CODE") ?: "1").toInt()
        versionName = "1.2.0"
        // Only the CI build that tests updating asks a local server. Every other build uses the public releases over HTTPS.
        val testUpdates = providers.gradleProperty("testUpdates").orNull
        buildConfigField("String", "UPDATES_URL", "\"${testUpdates ?: "https://github.com/elinadavbeck2012-cpu/Transit/releases/latest/download"}\"")
        manifestPlaceholders["testServer"] = testUpdates != null
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystorePath != null) create("release") {
            storeFile = file(keystorePath)
            storePassword = System.getenv("TRANSIT_KEYSTORE_PASSWORD")
            keyAlias = "transit"
            keyPassword = System.getenv("TRANSIT_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without a key the release APK stays unsigned, so it can never be mistaken for a real one.
            signingConfig = signingConfigs.findByName("release")
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                // Emulators are x86_64. Used only to test the release build in CI.
                if (providers.gradleProperty("emulator").isPresent) abiFilters += "x86_64"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { noCompress += "z" }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    lint { abortOnError = true; checkDependencies = false }
}

// Every version of the favourites database is kept, so that updates can be tested against the old ones.
ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.core.ktx)
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.maplibre)

    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.compose.ui.test)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.test.ext)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.test.ext)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.rules)
    androidTestImplementation(libs.uiautomator)
}
