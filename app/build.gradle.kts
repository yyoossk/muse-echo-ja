import java.net.URI
import java.security.MessageDigest

// Over-the-air updates need a rising versionCode: use the commit count.
val gitCommitCount: Int = providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }
    .standardOutput.asText.get().trim().toIntOrNull() ?: 1

// The release tag this build belongs to (e.g. "20261129-1100"), used by the
// GitHub auto-update check. Pass -PbuildTag=<tag> or set BUILD_TAG when
// building a release; plain dev builds get "dev" and are offered any release.
val buildTag: String = (project.findProperty("buildTag") as String?)
    ?: System.getenv("BUILD_TAG") ?: "dev"

// The newest changes, shown once on the Echo after an update.
val whatsNew: String = providers.exec { commandLine("git", "log", "-6", "--format=%s") }
    .standardOutput.asText.get().trim().lines().filter { it.isNotBlank() }
    .joinToString("\n") { "• " + it.trim() }

val sherpaVersion = "1.13.8"
val sherpaSha256 = "633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// JA fork build note: this build environment cannot accept the Gradle Worker
// Daemon's localhost connection (child-process TCP is intercepted; verified
// 2026-11-29: a Java client cannot connect to a Java server on 127.0.0.1 in
// the same shell). AGP 9 always runs JavaCompile in a worker daemon and
// ignores options.isFork, so the javac tasks are disabled instead. This is
// safe here: the project contains no .java sources at all (main and test
// source sets are 100% Kotlin), so these tasks would produce empty output.
tasks.configureEach {
    if (name.contains("JavaWithJavac")) enabled = false
}

// Verification-only task for this build environment: the Gradle Test worker
// also talks back over a localhost socket, which this environment intercepts
// (its result processor never connects, so testDebugUnitTest fails inside
// Gradle's own test infrastructure, not in the tests). This task runs the
// same compiled unit tests with the stock JUnit console runner in a plain
// JavaExec process (stdio only, no socket), reusing the test task's exact
// runtime classpath. Test failures still fail the build.
tasks.register<JavaExec>("runUnitTestsDirect") {
    description = "Runs the debug unit tests with JUnitCore directly (no Gradle test worker)."
    group = "verification"
    dependsOn("compileDebugUnitTestKotlin", "processDebugUnitTestJavaRes", "bundleDebugClassesToRuntimeJar")
    val testTask = tasks.named<Test>("testDebugUnitTest")
    mainClass.set("org.junit.runner.JUnitCore")
    doFirst {
        classpath = testTask.get().classpath
        val classesDir = layout.buildDirectory.dir("intermediates/built_in_kotlinc/debugUnitTest/compileDebugUnitTestKotlin/classes").get().asFile
        val names = classesDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith("Test.class") && !it.name.contains("$") }
            .map { it.relativeTo(classesDir).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .sorted().toList()
        check(names.isNotEmpty()) { "no test classes found in $classesDir" }
        args = names
        logger.lifecycle("runUnitTestsDirect: ${names.size} test classes")
    }
}

// Round-11 lightweighting: tell the Compose compiler which of the
// app's own types are provably stable (see app/compose-stability.conf),
// so composables taking them can skip when their inputs are unchanged.
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

android {
    namespace = "com.rusty.museecho"

    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.rusty.museecho"
        // The Echo Show 5 runs LineageOS 18 (Android 11 / API 30).
        minSdk = 26
        targetSdk = 34
        versionCode = gitCommitCount
        versionName = "0.3.$gitCommitCount"
        buildConfigField("String", "BUILD_TAG", "\"" + buildTag.replace("\\", "\\\\").replace("\"", "\\\"") + "\"")
        buildConfigField("String", "WHATS_NEW", "\"" + whatsNew.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"")
        // Locale resources (round-6 lightweighting): the app itself
        // ships Japanese and English strings only, but the AndroidX
        // libraries bundle dozens of locales' worth of resources
        // into the APK. Keep just the two the app ships; every other
        // locale falls back to them, which is what it did anyway —
        // the app has no other translations to show.
        // The Echo Show 5 is 32-bit ARM; keeps Vosk's native libs for other ABIs out of the APK.
        ndk {
            // Echo Show 5 is 32-bit (armeabi-v7a); arm64-v8a is added so the
            // same APK also installs on modern 64-bit-only phones for testing.
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    buildTypes {
        release {
            // The Echo Show's CPU is slow: shrink and optimize with R8 (debug
            // builds are several times slower for Compose).
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Same key as the debug builds so it installs over them in place and
            // keeps the pairing.
            signingConfig = signingConfigs.getByName("debug")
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
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    // See the locale note in defaultConfig (round-6 lightweighting):
    // keep only the ja/en resources in the APK.
    androidResources {
        localeFilters += listOf("ja", "en")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    // WebSocket to the Muse VM, the device API, and image downloads.
    implementation(libs.okhttp)
    // QR codes (the guest Wi-Fi code, and the pairing-info transfer:
    // ZXing encodes the receiving code and decodes the scanned one).
    implementation(libs.zxing.core)
    // Camera for the pairing QR scanner (sender side).
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    // X25519 for the Noise handshake: Android 11's provider has no XDH, so the
    // whole protocol uses BouncyCastle's lightweight API (no JCA provider
    // registration, so it never shadows Android's own "BC").
    implementation(libs.bouncycastle)
    // Offline wake-word spotting (Vosk, Apache-2.0); JNA is its native bridge.
    implementation(libs.vosk.android) {
        exclude(group = "net.java.dev.jna")
    }
    implementation("${libs.jna.get()}@aar")
    // SenseVoice on-device transcription (sherpa-onnx, Apache-2.0). The
    // AAR isn't on Maven; fetchSherpaOnnx downloads the pinned release
    // into libs/.
    implementation(files("libs/sherpa-onnx-$sherpaVersion.aar"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

// The sherpa-onnx AAR (47 MB) lives outside git: fetch the pinned release once
// and check its checksum, so a fresh clone builds without manual steps.
val fetchSherpaOnnx by tasks.registering {
    val target = layout.projectDirectory.file("libs/sherpa-onnx-$sherpaVersion.aar").asFile
    outputs.file(target)
    doLast {
        if (target.isFile) return@doLast
        target.parentFile.mkdirs()
        val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar"
        val tmp = File(target.path + ".part")
        URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
        val digest = MessageDigest.getInstance("SHA-256").digest(tmp.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(digest == sherpaSha256) { "sherpa-onnx AAR checksum mismatch: $digest" }
        tmp.renameTo(target)
    }
}
tasks.named("preBuild") { dependsOn(fetchSherpaOnnx) }

