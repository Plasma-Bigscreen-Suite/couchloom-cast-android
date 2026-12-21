plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "io.github.plasmabigscreensuite.couchloomcast"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "io.github.plasmabigscreensuite.couchloomcast"
        minSdk = 26
        targetSdk = 37
        // CI's release build passes the released version (VERSION_NAME, and VERSION_CODE =
        // major * 1000000 + minor * 1000 + patch); local builds are 0.0.0-dev with code 1.
        versionCode = System.getenv("VERSION_CODE")?.toInt() ?: 1
        versionName = System.getenv("VERSION_NAME") ?: "0.0.0-dev"
        // GrapheneOS devices are arm64; x86_64 keeps emulators working. Saves ~25 MB of WebRTC native code.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    buildTypes {
        debug {
            // CI: createDebugUnitTestCoverageReport writes the JVM tests' line coverage (JaCoCo XML).
            enableUnitTestCoverage = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Release signing is supplied by the owner at build time; see README.md. No key is committed.
            // The couchloom.release.* Gradle properties (local builds) or the SIGNING_* environment
            // variables (CI's release build) name the keystore; without either the APK is unsigned.
            fun setting(property: String, env: String): String? =
                providers.gradleProperty("couchloom.release.$property").orNull ?: System.getenv(env)?.ifEmpty { null }
            val ks = setting("storeFile", "SIGNING_STORE_FILE")
            if (ks != null) {
                signingConfig = signingConfigs.create("ownerRelease") {
                    storeFile = file(ks)
                    storePassword = setting("storePassword", "SIGNING_STORE_PASSWORD")
                    keyAlias = setting("keyAlias", "SIGNING_KEY_ALIAS")
                    keyPassword = setting("keyPassword", "SIGNING_KEY_PASSWORD")
                }
            }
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
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }

    sourceSets {
        // Tests read the contract fixtures copied from couchloom-cast (contract/, see README.md).
        getByName("test").resources.directories.add("../contract/fixtures")
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("couchloom.designDir", rootDir.resolve("design").absolutePath)
                it.systemProperty("couchloom.contractDir", rootDir.resolve("contract").absolutePath)
                // Recorded screens go to docs/screens; CI renders them into the build directory instead
                // (-Pcouchloom.screensDir=…), so a test run never changes the committed pictures.
                val screens = (project.findProperty("couchloom.screensDir") as String?)?.let { dir -> rootDir.resolve(dir) }
                it.systemProperty("couchloom.screensDir", (screens ?: rootDir.resolve("docs/screens")).absolutePath)
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                it.maxHeapSize = "3g"
                // Robolectric loads the app's classes through its own class loader; without this the
                // coverage report counts none of the code the screenshot and Robolectric tests run.
                it.extensions.configure<org.gradle.testing.jacoco.plugins.JacocoTaskExtension> {
                    isIncludeNoLocationClasses = true
                    excludes = listOf("jdk.internal.*")
                }
                // Optional: point at a folder that already holds the android-all-instrumented jar to run offline.
                (project.findProperty("couchloom.robolectricDir") as String?)?.let { dir ->
                    it.systemProperty("robolectric.offline", "true")
                    it.systemProperty("robolectric.dependency.dir", dir)
                }
            }
        }
    }

    lint {
        abortOnError = false
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.compose.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.service)
    implementation(libs.navigation.compose)
    implementation(libs.core.ktx)
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.zxing.core)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.webrtc)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    debugImplementation(libs.compose.ui.test.manifest)
}
