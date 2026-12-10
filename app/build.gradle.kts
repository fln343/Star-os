import java.io.File
import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.staros.vr"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.staros.vr"
        minSdk = 26
        targetSdk = 35
        // CI run number becomes the version so every build installs over the last one.
        val run = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionCode = run
        versionName = "1.0.$run"
        // Phones are ARM; x86_64 only so the app also runs in the Android emulator.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    sourceSets {
        getByName("main") { assets.srcDir(layout.buildDirectory.dir("generated/handModel")) }
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    androidResources {
        noCompress += listOf("task", "tflite")
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }
}

// The hand model is fetched when building (never by the app) and checked against a known checksum.
val handModelUrl = "https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task"
val handModelSha256 = "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1"
val fetchHandModel by tasks.registering {
    val out = layout.buildDirectory.file("generated/handModel/hands/hand_landmarker.task")
    outputs.file(out)
    doLast {
        val f = out.get().asFile
        fun sha(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { ins -> val b = ByteArray(1 shl 16); while (true) { val n = ins.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        if (f.exists() && sha(f) == handModelSha256) return@doLast
        f.parentFile.mkdirs()
        val tmp = File(f.path + ".part")
        URI(handModelUrl).toURL().openStream().use { ins -> tmp.outputStream().use { ins.copyTo(it) } }
        val got = sha(tmp)
        if (got != handModelSha256) { tmp.delete(); throw GradleException("hand model checksum mismatch: $got") }
        tmp.renameTo(f)
    }
}
tasks.named("preBuild") { dependsOn(fetchHandModel) }

dependencies {
    // ARCore (optional at run time): walking in VR. Reviewed: talks only to Google Play Services for AR,
    // which the person installs. Terms: ARCore Additional Terms of Service (disclosed in About).
    implementation("com.google.ar:core:1.58.0")
    // Hand tracking (Apache-2.0). Its usage reporting to Google is cut out: the transport modules are
    // excluded and replaced by our own do-nothing classes (com.google.android.datatransport.*), and the
    // network security config blocks Google's logging hosts for this app. The LLM runtime is not used.
    // 1.2.3, not 1.3.0: 1.3.0 needs Android 9 and Star OS must run on Android 8.
    implementation("com.google.mediapipe:tasks-vision:1.2.3") {
        exclude(group = "com.google.android.datatransport")
        exclude(group = "com.google.ai.edge.litertlm")
    }
    testImplementation("junit:junit:4.13.2")
}
