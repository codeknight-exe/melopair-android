import java.io.File
import java.io.FileInputStream
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.melopair.app"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.melopair.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 37
    versionName = "4.3.25"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    // Optional keys come from the untracked local.properties, never from source.
    val localProperties = Properties().apply {
      rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
    }
    val lastFmApiKey = (localProperties.getProperty("LASTFM_API_KEY") ?: "").replace("\"", "")
    buildConfigField("String", "LASTFM_API_KEY", "\"$lastFmApiKey\"")
    val spotifyClientId = (localProperties.getProperty("SPOTIFY_CLIENT_ID") ?: "").replace("\"", "")
    buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
    // Opt-in, off unless explicitly enabled for a build.
    val enableInnerTube = (localProperties.getProperty("ENABLE_INNERTUBE_IMPORT") ?: "false").toBoolean()
    buildConfigField("boolean", "ENABLE_INNERTUBE_IMPORT", enableInnerTube.toString())

    ndk {
      abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a", "x86_64"))
    }
  }

  val keystorePropertiesFile = rootProject.file("keystore.properties")
  val keystoreProperties = Properties()
  if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
  }

  signingConfigs {
    create("release") {
      val keyPath = keystoreProperties.getProperty("storeFile")
      if (!keyPath.isNullOrEmpty()) {
        val keyFile: File = rootProject.file(keyPath)
        if (keyFile.exists()) {
          storeFile = keyFile
          storePassword = keystoreProperties.getProperty("storePassword")
          keyAlias = keystoreProperties.getProperty("keyAlias")
          keyPassword = keystoreProperties.getProperty("keyPassword")
          enableV1Signing = true
          enableV2Signing = true
          enableV3Signing = true
        }
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      isMinifyEnabled = false
    }
  }
  compileOptions {
    isCoreLibraryDesugaringEnabled = true
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  testOptions {
    // Audio processors log via android.util.Log; JVM tests only need it to be a no-op.
    unitTests.isReturnDefaultValues = true
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.appcompat)
  implementation(libs.material)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Jetpack Compose & Navigation
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation("androidx.compose.material:material-icons-extended")
  implementation("androidx.navigation:navigation-compose:2.8.8")
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation("io.coil-kt:coil-compose:2.7.0")
  implementation("androidx.palette:palette-ktx:1.0.0")

  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests & Coroutines test
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests (run on a device/emulator)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.rules)
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)

  // Media3 & ExoPlayer for Background Playback, Audio Session & FX
  implementation(libs.androidx.media)
  implementation(libs.media3.exoplayer)
  implementation(libs.media3.exoplayer.dash)
  implementation(libs.media3.exoplayer.hls)
  implementation(libs.media3.datasource.okhttp)
  implementation(libs.media3.session)
  implementation(libs.media3.common)
  implementation(libs.media3.ui)

  // Desugaring & Encrypted Storage
  coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.4")
  implementation("androidx.security:security-crypto:1.1.0-alpha06")

  // Networking, JSON & Utilities
  implementation(libs.okhttp)
  implementation(libs.gson)
  implementation(libs.kotlinx.coroutines.android)

  // NewPipeExtractor for YouTube stream extraction resilience
  implementation("com.github.teamnewpipe:newpipeextractor:0.26.5")

  // ZXing Core for QR Code Generation & Scanning (Windows <-> Android Room Sync)
  implementation("com.google.zxing:core:3.5.3")

  // Android Credential Manager & Google ID for 1-Tap Google Sign-In
  implementation("androidx.credentials:credentials:1.3.0")
  implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
  implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
  implementation("com.google.android.gms:play-services-auth-blockstore:16.4.0")

  // Preferences DataStore for Settings Engine
  implementation("androidx.datastore:datastore-preferences:1.1.2")

  // ONNX Runtime Mobile (MIT) & WorkManager for on-device 4-stem separation
  implementation(libs.onnxruntime.android)
  implementation(libs.androidx.work.runtime.ktx)
}
