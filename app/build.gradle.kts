import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
    jacoco
}

// Test levels (docs/COVERAGE.md). Each level is a directory of the test source set:
// src/test/unit, src/test/component and src/test/integration, with shared helpers in
// src/test/support. -Pcouchloom.testLevel=<level> compiles and runs that level only (CI runs each
// level in its own job); without it every level runs.
val testLevels = listOf("unit", "component", "integration")
val testLevel: String? = providers.gradleProperty("couchloom.testLevel").orNull
require(testLevel == null || testLevel in testLevels) { "couchloom.testLevel must be one of $testLevels, got $testLevel" }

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
            // Attaches the JaCoCo agent to the JVM tests; coverageReport (below) writes the report.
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
            val signing = mapOf(
                "storePassword" to setting("storePassword", "SIGNING_STORE_PASSWORD"),
                "keyAlias" to setting("keyAlias", "SIGNING_KEY_ALIAS"),
                "keyPassword" to setting("keyPassword", "SIGNING_KEY_PASSWORD"),
            )
            if (ks != null) {
                // A keystore without its passwords and alias would fall back to no signature at all.
                val missing = signing.filterValues { it == null }.keys
                require(missing.isEmpty()) { "Release signing: the keystore is set but not ${missing.joinToString()}" }
                signingConfig = signingConfigs.create("ownerRelease") {
                    storeFile = file(ks)
                    storePassword = signing.getValue("storePassword")
                    keyAlias = signing.getValue("keyAlias")
                    keyPassword = signing.getValue("keyPassword")
                    // v2 for every supported Android version, v3 so the key can be rotated later; no v1 (minSdk 26).
                    enableV1Signing = false
                    enableV2Signing = true
                    enableV3Signing = true
                }
            } else require(signing.values.all { it == null }) { "Release signing: the signing settings are set but not the keystore (storeFile)" }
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
        getByName("test") {
            // Tests read the contract fixtures copied from couchloom-cast (contract/, see README.md).
            resources.directories.add("../contract/fixtures")
            // Fixtures of the next receiver, until contract/ is refreshed from its release (next/, never in contract/).
            resources.directories.add("src/test/fixtures")
            kotlin.directories.add("src/test/support")
            (testLevel?.let(::listOf) ?: testLevels).forEach { kotlin.directories.add("src/test/$it") }
        }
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

    // Errors fail the build (and CI's lint job); warnings are reported only.
    lint {
        abortOnError = true
        warningsAsErrors = false
        checkReleaseBuilds = true
    }
}

kotlin {
    jvmToolchain(17)
}

/**
 * Mirrored audio is what the phone plays, never the microphone, but libwebrtc's Java audio input
 * (`WebRtcAudioRecord`, stream-webrtc-android) can only open a microphone record: it has no setting
 * for another one. This points the two calls that would create it at `PlaybackAudioSource.open`,
 * which has the same signature and returns the playback-capture record. The rest of the class (its
 * thread, buffers and hand-over to the native side) stays as released. The build fails if a library
 * update changes those calls, and `WebRtcAudioRecordTest` runs the rewritten class.
 */
abstract class PlaybackRecordTransform : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData) = classData.className == "org.webrtc.audio.WebRtcAudioRecord"

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        object : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {
            private var replaced = 0

            override fun visitMethod(access: Int, name: String, descriptor: String, signature: String?, exceptions: Array<out String>?): MethodVisitor =
                object : MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
                    override fun visitMethodInsn(opcode: Int, owner: String, name: String, descriptor: String, isInterface: Boolean) {
                        if (opcode == Opcodes.INVOKESTATIC && name.startsWith("createAudioRecordOn") && descriptor == "(IIIII)Landroid/media/AudioRecord;") {
                            replaced++
                            super.visitMethodInsn(opcode, "io/github/plasmabigscreensuite/couchloomcast/mirror/audio/PlaybackAudioSource", "open", descriptor, false)
                        } else super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
                    }
                }

            override fun visitEnd() {
                check(replaced == 2) { "WebRtcAudioRecord no longer creates its AudioRecord the way PlaybackRecordTransform expects ($replaced of 2 calls)" }
                super.visitEnd()
            }
        }
}

androidComponents {
    onVariants { variant ->
        // The app and its unit tests, which run the same rewritten class.
        variant.components.forEach { it.instrumentation.transformClassesWith(PlaybackRecordTransform::class.java, InstrumentationScope.ALL) {} }
    }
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
    implementation(libs.work.runtime)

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
    testImplementation(libs.work.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Line coverage of the selected level's tests, JaCoCo XML for CI (build/reports/jacoco/coverageReport/
// coverageReport.xml). Every exclusion has its reason here and is listed in docs/COVERAGE.md.
val coverageExcludes = listOf(
    // Generated by the build, not written here.
    "**/R.class", "**/R\$*.class", "**/BuildConfig.class",
    // libwebrtc's native peer connection, capturer and encoder run only on an Android device.
    "**/mirror/WebRtcMirrorTransport*",
    // MediaProjection's virtual display and libwebrtc's texture helper exist only on a device.
    "**/mirror/ProjectionCapturer*",
    // CameraX needs a real camera and its HAL; the scan screen gets the frames through QrCamera.
    "**/qr/CameraXQrCamera*",
)

tasks.register<JacocoReport>("coverageReport") {
    description = "Writes the JaCoCo XML and HTML line coverage of the unit test run."
    dependsOn("testDebugUnitTest")
    executionData.from(layout.buildDirectory.file("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"))
    classDirectories.from(
        fileTree(layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes")) { exclude(coverageExcludes) },
    )
    sourceDirectories.from("src/main/java")
    reports {
        xml.required = true
        html.required = true
        csv.required = false
    }
}
