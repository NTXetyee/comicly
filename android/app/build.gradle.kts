plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val coreHostLibDir: String = rootProject.file("../core/target/release").absolutePath
val liveTests = providers.gradleProperty("comicly.live").orNull == "true"
val testForks = providers.gradleProperty("comicly.forks").orNull?.toInt() ?: 2
val ciRunNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull()

// Release signing (owner decision #4): android/release.p12 (PKCS12, alias "comicly", key password =
// store password) plus the ANDROID_KEYSTORE_PASSWORD secret. Until both exist, release builds are
// debug-signed so CI keeps producing installable APKs.
val releaseKeystore = rootProject.file("release.p12")
val keystorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val hasReleaseKey = releaseKeystore.exists() && !keystorePassword.isNullOrEmpty()

android {
    namespace = "app.comicly"
    // AndroidX (Compose 1.13, Navigation 2.10) needs Android 17 QPR2 APIs: compile against 37.2.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.comicly"
        minSdk = 26
        targetSdk = 37
        // CI builds count up so a newer artifact installs over an older one.
        versionCode = ciRunNumber ?: 1
        versionName = "1.9.1"
        testInstrumentationRunner = "app.comicly.ComiclyTestRunner"
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseKeystore
                storeType = "pkcs12"
                storePassword = keystorePassword
                keyAlias = "comicly"
                keyPassword = keystorePassword
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "DEV_TOOLS", "true")
        }
        release {
            // Demo sources and other developer switches (Settings › Advanced): never in releases.
            buildConfigField("boolean", "DEV_TOOLS", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        // Same R8 setup as release, debug-signed, so CI runs the instrumented tests against shrunk
        // code: an R8 break (JNA/UniFFI reflection) fails CI instead of a phone.
        create("minified") {
            initWith(getByName("release"))
            buildConfigField("boolean", "DEV_TOOLS", "true")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            proguardFile("proguard-minified-rules.pro")
            testProguardFiles("proguard-test-rules.pro")
            // Beside the real app on someone's phone: -Pcomicly.suffix=.test
            applicationIdSuffix = providers.gradleProperty("comicly.suffix").orNull
        }
    }
    testBuildType = "minified"

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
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
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Host build of the core from core/scripts/build-android.sh (target/release).
            it.systemProperty("jna.library.path", coreHostLibDir)
            // More on a machine with the memory for it: -Pcomicly.forks=5
            it.maxParallelForks = testForks
            // Live network test only on request (-Pcomicly.live=true).
            if (!liveTests) {
                it.exclude("**/LiveSourceTest*")
                // The core gets no network in the other tests: downloads fail the same way on every
                // machine, instead of depending on whether the demo's image host answers.
                it.environment("HTTPS_PROXY", "http://127.0.0.1:9")
                it.environment("https_proxy", "http://127.0.0.1:9")
                it.environment("NO_PROXY", "localhost,127.0.0.1")
                it.environment("no_proxy", "localhost,127.0.0.1")
            }
        }
    }
    lint {
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = false
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
    }
    androidResources {
        // LiteRT maps the models straight from the APK (and float16 weights don't compress).
        noCompress += "tflite"
    }
    packaging {
        // Store native libraries compressed: the core .so shrinks from ~10 MB to ~4 MB in the APK.
        // They are extracted at install time (a little more disk, much smaller download).
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/AL2.0", "META-INF/LGPL2.1")
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    // Downloads and library refresh in the background; tracker sign-in in the user's browser.
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.browser)
    implementation(libs.kotlinx.coroutines.android)
    // Google's own sign-in window, for sync through Google Drive. Nothing else of Play services is used.
    implementation(libs.play.services.auth)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    // Reader pages: the same client Coil uses, with files instead of an image cache.
    implementation(libs.okhttp)
    // Upscaling: animevideov3 on the GPU (or the CPU).
    implementation(libs.litert)
    implementation(libs.litert.gpu)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    // The minified build type is the test build type: its Compose UI tests need the test activity.
    "minifiedImplementation"(libs.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.work.testing)
    // Unit tests run the real core (host build) through desktop JNA.
    testImplementation(libs.jna)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
}

kotlin {
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
            "androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi",
            "androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}
