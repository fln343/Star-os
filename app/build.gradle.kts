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
        // Revised 1.0.105 must install over builds with codes 105 and 106.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.coerceAtLeast(106) ?: 106
        versionCode = run + 1
        versionName = if (run == 106) "1.0.105" else "1.0.${run + 1}"
    }

    // Used to build the SteamVR bridge (native/alvr); CI installs this exact version.
    ndkVersion = "26.1.10909125"

    sourceSets {
        getByName("main") {
            assets.srcDir(layout.buildDirectory.dir("generated/handModel"))
            jniLibs.srcDir(layout.buildDirectory.dir("generated/alvrJni"))
        }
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
            // x86_64 so the debug app also runs in the Android emulator.
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the same key as the debug build, so either installs over the other.
            signingConfig = signingConfigs.getByName("debug")
            // Phones are ARM. -Pstar.emulator=true adds x86_64 to test the release app in the emulator.
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                if (providers.gradleProperty("star.emulator").orNull == "true") abiFilters += "x86_64"
            }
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

// Mesh tests read this file directly. A regenerated mesh must invalidate test results.
tasks.withType<Test>().configureEach {
    inputs.file("src/main/assets/handmesh/hand.bin")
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

// SteamVR: our Rust bridge to the ALVR client (MIT), native/alvr, built for each ABI with cargo-ndk
// (Rust + cargo-ndk + the NDK above). Cargo.lock pins every crate; --locked refuses any other.
val alvrDir: File = rootProject.file("native/alvr")
val alvrOut = layout.buildDirectory.dir("generated/alvrJni")
val alvrAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val buildAlvr by tasks.registering(Exec::class) {
    description = "Builds libstar_alvr.so (native/alvr) for every ABI."
    workingDir = alvrDir
    inputs.dir(File(alvrDir, "src"))
    inputs.dir(File(alvrDir, "patches"))
    inputs.files(File(alvrDir, "Cargo.toml"), File(alvrDir, "Cargo.lock"))
    outputs.dir(alvrOut)
    val out = alvrOut.get().asFile
    commandLine(listOf("cargo", "ndk") + alvrAbis.flatMap { listOf("-t", it) } +
        listOf("-P", "26", "-o", out.absolutePath, "build", "--release", "--locked"))
    doFirst {
        out.deleteRecursively()
        environment("ANDROID_NDK_HOME", android.ndkDirectory.absolutePath)
    }
    // cargo-ndk copies every library cargo made; ALVR's own C library is not used (ours links what it needs).
    doLast { out.walk().filter { it.isFile && it.name != "libstar_alvr.so" }.forEach { it.delete() } }
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(buildAlvr) }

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
        // Checker Framework annotations (GPL-2.0 with classpath exception): compile-time only, and
        // not a licence the owner allows. Android ignores annotations whose classes are missing.
        exclude(group = "org.checkerframework")
    }
    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in local unit tests; the real one (public domain) reads the Lichess samples.
    testImplementation("org.json:json:20240303")
}
