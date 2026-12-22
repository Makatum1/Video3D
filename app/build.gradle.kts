import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.time.LocalDate
import java.util.Locale

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(37) { minorApiLevel = 0 } }

  defaultConfig {
    applicationId = "com.aistudio.video3d.kqvrmt"
    minSdk = 29
    targetSdk = 37
    val today = LocalDate.now()
    val yy = today.year % 100
    val mm = today.monthValue
    val dd = today.dayOfMonth
    versionCode = yy * 10000 + mm * 100 + dd
    versionName = String.format(Locale.US, "%02d.%02d.%02d", yy, mm, dd)

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystoreProp =
        providers.gradleProperty("TRAVEL_CASH_STORE_FILE").orNull
          ?: System.getenv("KEYSTORE_PATH")
      val keystorePath = if (keystoreProp != null) {
        val f = file(keystoreProp)
        if (!f.exists() && keystoreProp.contains("Aplicacion/")) {
          keystoreProp.replace("Aplicacion/", "Aplicaciones/")
        } else {
          keystoreProp
        }
      } else {
        "${rootDir}/my-upload-key.jks"
      }
      storeFile = file(keystorePath)
      storePassword =
        providers.gradleProperty("TRAVEL_CASH_STORE_PASSWORD").orNull
          ?: System.getenv("STORE_PASSWORD")
      keyAlias =
        providers.gradleProperty("TRAVEL_CASH_KEY_ALIAS").orNull
          ?: "upload"
      keyPassword =
        providers.gradleProperty("TRAVEL_CASH_KEY_PASSWORD").orNull
          ?: System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

val copyVideo3DReleaseApk =
  tasks.register("copyVideo3DReleaseApk") {
    notCompatibleWithConfigurationCache("Copies release APK to fixed destination path")
    dependsOn("packageRelease")
    doLast {
      val sourceApk = layout.buildDirectory.file("outputs/apk/release/app-release.apk").get().asFile
      val targetApk = layout.buildDirectory.file("outputs/apk/release/Video3D.apk").get().asFile
      if (sourceApk.exists()) {
        targetApk.parentFile?.mkdirs()
        sourceApk.copyTo(targetApk, overwrite = true)

        val defaultCustomDirStr =
          providers.gradleProperty("VIDEO3D_CUSTOM_APK_DIR").orNull
            ?: "C:/Users/perez/Desktop/basura/Aplicaciones/Video3D"
        try {
          val customDir = file(defaultCustomDirStr)
          customDir.mkdirs()
          val customApk = file("${customDir.absolutePath}/Video3D.apk")
          sourceApk.copyTo(customApk, overwrite = true)
          logger.lifecycle("Video3D.apk guardado y sobreescrito con éxito en: ${customApk.absolutePath}")
        } catch (e: Exception) {
          logger.warn("No se pudo copiar el APK al directorio personalizado: ${e.message}")
        }
      }
    }
  }

val bundleVideo3DProjectZip =
  tasks.register<Zip>("bundleVideo3DProjectZip") {
    notCompatibleWithConfigurationCache("Zips project source code for Android Studio")
    archiveFileName.set("Video3D.zip")
    val defaultCustomDirStr =
      providers.gradleProperty("VIDEO3D_CUSTOM_APK_DIR").orNull
        ?: "C:/Users/perez/Desktop/basura/Aplicaciones/Video3D"
    destinationDirectory.set(file(defaultCustomDirStr))

    from(rootDir) {
      exclude("**/build/**")
      exclude("**/.gradle/**")
      exclude("**/.idea/**")
      exclude("**/.git/**")
      exclude("**/.antigravity/**")
      exclude("**/.aistudio/**")
      exclude("**/.vscode/**")
      exclude("**/.kotlin/**")
      exclude("**/.env")
      exclude("**/.env.*")
      exclude("**/local.properties")
      exclude("**/*.jks")
      exclude("**/*.keystore")
      exclude("**/*.p12")
      exclude("**/*.pfx")
      exclude("**/*.apk")
      exclude("**/*.aab")
      exclude("**/*.zip")
    }

    doLast {
      val zipFile = archiveFile.get().asFile
      logger.lifecycle("Video3D.zip guardado y sobreescrito con éxito en: ${zipFile.absolutePath}")
    }
  }

tasks.matching { it.name == "assembleRelease" }.configureEach {
  finalizedBy(copyVideo3DReleaseApk, bundleVideo3DProjectZip)
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.webkit)
  implementation(libs.maplibre.android.sdk)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
