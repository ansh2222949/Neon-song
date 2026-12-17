import java.io.File
import java.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.neonsong.app"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    val localProps = Properties().apply {
        val envFile = rootProject.file(".env")
        if (envFile.exists()) {
            envFile.readLines().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isNotEmpty() && !trimmed.startsWith("#") && trimmed.contains("=")) {
                    val parts = trimmed.split("=", limit = 2)
                    setProperty(parts[0].trim(), parts[1].trim())
                }
            }
        }
        val localPropsFile = rootProject.file("local.properties")
        if (localPropsFile.isFile) localPropsFile.inputStream().use { load(it) }
    }

    fun resolveSecret(vararg keys: String): String {
        // Keep Windows path separators and embedded password characters intact.
        fun read(source: (String) -> String?) = keys.firstNotNullOfOrNull { key ->
            source(key)?.trim()?.removeSurrounding("\"")?.takeIf { it.isNotBlank() }
        }
        return read { System.getenv(it) } ?: read { project.findProperty(it) as? String }
            ?: read { localProps.getProperty(it) } ?: ""
    }

    defaultConfig {
        // A distinct ID lets Neon Song install beside the upstream app.
        applicationId = "com.neonsong.app"
        minSdk = (project.findProperty("minSdk") as? String)?.toIntOrNull() ?: 29
        targetSdk = 35
        versionCode = 33
        versionName = "5.0.7"

        val castReceiverId = resolveSecret("NEONSONG_CAST_RECEIVER_ID")
        require(castReceiverId.isEmpty() || castReceiverId.matches(Regex("[0-9a-fA-F]{8}"))) {
            "NEONSONG_CAST_RECEIVER_ID must be an eight-digit hexadecimal Cast application ID"
        }
        buildConfigField("String", "CAST_RECEIVER_ID", "\"$castReceiverId\"")

        externalNativeBuild {
            cmake {
                targets += listOf("neonsong_audio", "soxr")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    // Android 15+ can boot with 16 KB memory pages; all native
                    // libraries must be built/aligned accordingly. Ignored
                    // harmlessly by NDK toolchains that predate the flag.
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DCMAKE_POLICY_VERSION_MINIMUM=3.5",
                )
            }
        }
    }

    signingConfigs {
        create("release_config") {
            val base64Key = resolveSecret("SIGNING_KEY").filterNot { it.isWhitespace() }
            val storeFilePath = resolveSecret("RELEASE_STORE_FILE").ifBlank { "release.keystore" }
            val storePasswordProp = resolveSecret("RELEASE_STORE_PASSWORD", "KEY_STORE_PASSWORD")
            val keyAliasProp = resolveSecret("RELEASE_KEY_ALIAS", "ALIAS").ifBlank { "release_key" }
            val keyPasswordProp = resolveSecret("RELEASE_KEY_PASSWORD", "KEY_PASSWORD").ifBlank { storePasswordProp }

            val keystoreFile: File? = when {
                base64Key.isNotBlank() -> {
                    try {
                        val decodedBytes = Base64.getDecoder().decode(base64Key.trim())
                        val tempKeystore = layout.buildDirectory.file("signing/release.keystore").get().asFile
                        tempKeystore.parentFile.mkdirs()
                        tempKeystore.writeBytes(decodedBytes)
                        tempKeystore
                    } catch (_: Exception) {
                        null
                    }
                }
                storeFilePath.isNotBlank() -> {
                    val rootCandidate = rootProject.file(storeFilePath)
                    val appCandidate = file(storeFilePath)
                    if (rootCandidate.exists()) rootCandidate else appCandidate
                }
                else -> null
            }

            if (keystoreFile != null && keystoreFile.exists() && storePasswordProp.isNotBlank()) {
                storeFile = keystoreFile
                storePassword = storePasswordProp
                keyAlias = keyAliasProp
                keyPassword = keyPasswordProp
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    val releaseKeys = signingConfigs.getByName("release_config")
    val keyFile = releaseKeys.storeFile
    val keyAliasName = releaseKeys.keyAlias
    val keyStorePassword = releaseKeys.storePassword
    val verifyReleaseSigner = tasks.register("verifyReleaseSigner") {
        doLast {
            val file = requireNotNull(keyFile) { "Configure the Neon Song release keystore before packaging a release." }
            val store = KeyStore.getInstance(file, requireNotNull(keyStorePassword).toCharArray())
            check(store.isKeyEntry(keyAliasName)) { "The release alias must contain a signing key." }
            val cert = requireNotNull(store.getCertificate(keyAliasName)) { "Missing release certificate" }
            val fingerprint = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                .joinToString("") { "%02x".format(it) }
            check(fingerprint == "66fd545e602187c733267b38094fced644d8fbb3a5d88e908e6c402255bc32a0") {
                "Unexpected release signing certificate. Check the configured keystore."
            }
        }
    }
    tasks.matching { it.name in setOf("preReleaseBuild", "preRawReleaseBuild", "preTvReleaseBuild") }.configureEach {
        dependsOn(verifyReleaseSigner)
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release_config")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Preserve the legacy local task name without a less protected release artifact.
        create("rawRelease") {
            initWith(getByName("release"))
        }
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
        }
        create("tvDebug") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".tv.debug"
            matchingFallbacks += "debug"
        }
        create("tvRelease") {
            initWith(getByName("release"))
            applicationIdSuffix = ".tv"
            matchingFallbacks += "release"
        }
    }

    sourceSets {
        for (variant in listOf("tvDebug", "tvRelease")) {
            getByName(variant) {
                manifest.srcFile("src/tv/AndroidManifest.xml")
                java.srcDir("src/tv/java")
                res.srcDir("src/tv/res")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Required by org.jellyfin.media3:media3-ffmpeg-decoder AAR metadata.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = true
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
            excludes += "**/libneonsong_vault.so"
        }
    }

    lint {
        checkReleaseBuilds = true
        abortOnError = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

androidComponents.beforeVariants(androidComponents.selector().withBuildType("tvDebug")) { variant ->
    variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]?.enable = true
}

dependencies {
    implementation("com.google.android.gms:play-services-cast-framework:22.3.1")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.splashscreen)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.palette)

    // Home-screen "Now Playing" widget (Glance — Compose-style APIs over
    // RemoteViews), driven by the same MediaController access the local
    // scrobbler (MediaScrobbleListenerService) already holds.
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")

    // Required even in a Compose-only app: Theme.Material3.DayNight.NoActionBar
    // (used as the AndroidManifest/splash theme parent in themes.xml) is an XML
    // style resource shipped by this artifact. androidx.compose.material3 is
    // Compose-only Kotlin and contributes no AAPT-resolvable style/ resources,
    // so without this dependency that parent can never be found by the linker.
    implementation(libs.material)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation("androidx.compose.animation:animation")
    implementation(libs.androidx.ui.graphics)
    implementation(libs.kyant.backdrop)
    implementation(libs.kyant.shapes)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.navigation.compose)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.retrofit.core)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp.core)
    implementation(libs.okhttp.logging)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation(libs.coil.compose)
    // Lyrics sync uses the in-house reference implementation
    // (mirrors Metrolist/SimpMusic start-based active-index + per-frame
    // position, no external karaoke canvas). No gradle lyrics library.
    // Installs the baseline profiles bundled inside Compose (and other
    // androidx) AARs so hot UI paths are AOT-compiled on device instead of
    // running through JIT on first use — a large, zero-code smoothness win
    // for scrolling and animations in release builds.
    implementation(libs.androidx.profileinstaller)

    // Native in-app audio playback, background service, system media
    // controls, Bluetooth/headset controls and a MediaController-backed UI.
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.0")
    // Segmented provider-module path: DASH chunk source + CDM decryption.
    // Pinned to the same 1.9.0 line as exoplayer/hls/ffmpeg to avoid binary mismatch.
    implementation("androidx.media3:media3-exoplayer-dash:1.9.0")
    // MediaBrowserServiceCompat/MediaSessionCompat bridge used by Android
    // Auto to browse the Neon Song library and control the same player.
    implementation("androidx.media:media:1.7.0")

    // GPLv3 Media3-matched FFmpeg software decoder (distribution must comply).
    // The renderer factory prefers FFmpeg for every codec it supports so all
    // devices decode through one deterministic, OEM-bug-free path; platform
    // decoders remain as automatic fallbacks.
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")

    // Core library desugaring required by the FFmpeg decoder AAR metadata.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")

    // Low-latency native output. Version 1.10 remains API-compatible with the
    // requested Oboe 1.8+ baseline and exposes its CMake target through Prefab.
    implementation("com.google.oboe:oboe:1.10.0")

    // Metadata/search remains local InnerTube/NewPipe functionality; playback
    // resolves through InnerTubeX first and retains NewPipe as a fallback.
    implementation(libs.newpipe.extractor)

    // InnerTubeX is invoked through the compatibility adapter because its
    // current release is built with a newer Kotlin metadata version than the
    // app. Runtime-only keeps the app compiler on its existing Kotlin line.
    runtimeOnly(libs.innertubex)
    runtimeOnly("io.ktor:ktor-client-cio:3.5.2")

    // Unit Testing dependencies
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.truth:truth:1.4.2")
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation("io.mockk:mockk:1.13.10")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    // Bit-perfect USB exclusive output: audio_engine UsbAudioDriver.
    implementation(project(":audio:decent-usb-audio-driver"))
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
    }
}

configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") {
            useVersion(libs.versions.kotlin.get())
        }
    }
}

tasks.withType<Test> {
    maxHeapSize = "2048m"
}

// ============================================================================
// Native media parsers. No shared credentials are generated or linked.
// Resolve NDK directory path outside task execution
val resolvedNdkPath: String? = System.getenv("ANDROID_NDK_HOME")
    ?: System.getenv("ANDROID_NDK_ROOT")
    ?: run {
        val sdkDir = androidComponents.sdkComponents.sdkDirectory.get().asFile
        val ndkParent = File(sdkDir, "ndk")
        if (ndkParent.exists() && ndkParent.isDirectory) {
            ndkParent.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name }?.absolutePath
        } else null
    }

val appProjectDir = project.projectDir
val appRootProjectDir = rootProject.projectDir
val jniLibsDirectory = File(appProjectDir, "src/main/jniLibs")
val hasCargoNdk = try {
    ProcessBuilder("cargo", "ndk", "--version").start().waitFor() == 0
} catch (_: Exception) {
    false
}

// 3. Compile Rust native media parsers (media/neonsong-media: fMP4 + AudioTagWriter)
val mediaWorkingDir = File(appRootProjectDir, "media/neonsong-media")
val mediaSrcDir = File(mediaWorkingDir, "src")
val mediaCargoToml = File(mediaWorkingDir, "Cargo.toml")

val hasCargo = try {
    ProcessBuilder("cargo", "--version").start().waitFor() == 0
} catch (_: Exception) {
    false
}

val hostMediaLibFile: File = org.gradle.internal.os.OperatingSystem.current().let { os ->
    val libName = when {
        os.isWindows -> "neonsong_media.dll"
        os.isMacOsX -> "libneonsong_media.dylib"
        else -> "libneonsong_media.so"
    }
    File(mediaWorkingDir, "target/release/$libName")
}

val buildRustMedia = tasks.register<Exec>("buildRustMedia") {
    enabled = hasCargoNdk
    workingDir = mediaWorkingDir

    inputs.dir(mediaSrcDir)
    inputs.files(mediaCargoToml, mediaWorkingDir.resolve("Cargo.lock"), mediaWorkingDir.resolve(".cargo/config.toml"))
    outputs.dir(jniLibsDirectory)

    if (resolvedNdkPath != null) {
        environment("ANDROID_NDK_HOME", resolvedNdkPath)
    }

    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-t", "armeabi-v7a",
        "-t", "x86_64",
        "-o", jniLibsDirectory.absolutePath,
        "build", "--release", "--frozen"
    )
    isIgnoreExitValue = false
}

val buildRustMediaHost = tasks.register<Exec>("buildRustMediaHost") {
    enabled = hasCargo
    workingDir = mediaWorkingDir

    inputs.dir(mediaSrcDir)
    inputs.files(mediaCargoToml, mediaWorkingDir.resolve("Cargo.lock"), mediaWorkingDir.resolve(".cargo/config.toml"))
    outputs.file(hostMediaLibFile)

    commandLine("cargo", "build", "--release", "--frozen")
    isIgnoreExitValue = false
}

tasks.withType<Test>().configureEach {
    if (hasCargo) {
        dependsOn(buildRustMediaHost)
        systemProperty("neonsong.media.native.lib", hostMediaLibFile.absolutePath)
    }
}

// Ensure Rust crates are built before AGP gathers/merges JNI folders and native libraries
tasks.matching {
    it.name.contains("JniLibFolders", ignoreCase = true) ||
    it.name.contains("NativeLibs", ignoreCase = true)
}.configureEach {
    dependsOn(buildRustMedia)
}
