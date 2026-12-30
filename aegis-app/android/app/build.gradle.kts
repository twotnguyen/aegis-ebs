import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("kotlin-android")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

val keystoreProps = Properties()
val keystorePropsFile = rootProject.file("key.properties")
if (keystorePropsFile.exists()) {
    FileInputStream(keystorePropsFile).use { keystoreProps.load(it) }
}

val releaseStoreFilePath = keystoreProps.getProperty("storeFile")
    ?: System.getenv("AEGIS_ANDROID_KEYSTORE_PATH")
val releaseStorePassword = keystoreProps.getProperty("storePassword")
    ?: System.getenv("AEGIS_ANDROID_KEYSTORE_PASSWORD")
val releaseKeyAlias = keystoreProps.getProperty("keyAlias")
    ?: System.getenv("AEGIS_ANDROID_KEY_ALIAS")
val releaseKeyPassword = keystoreProps.getProperty("keyPassword")
    ?: System.getenv("AEGIS_ANDROID_KEY_PASSWORD")
val hasReleaseSigningConfig = !releaseStoreFilePath.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()
val allowDebugReleaseSigning =
    System.getenv("AEGIS_ALLOW_DEBUG_RELEASE_SIGNING") == "true"

android {
    namespace = "vn.edu.hutech.aegis.aegis_app"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    defaultConfig {
        applicationId = "vn.edu.hutech.aegis.aegis_app"
        minSdk = flutter.minSdkVersion
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = file(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Never silently sign release artifacts with the public debug keystore (mitigates APP-08).
            // Provide android/key.properties or AEGIS_ANDROID_KEYSTORE_* env vars for release builds,
            // or explicitly opt in via AEGIS_ALLOW_DEBUG_RELEASE_SIGNING=true for local smoke tests.
            signingConfig = when {
                hasReleaseSigningConfig -> signingConfigs.getByName("release")
                allowDebugReleaseSigning -> signingConfigs.getByName("debug")
                else -> null
            }
        }
    }
}

gradle.taskGraph.whenReady {
    val isReleaseBuild = allTasks.any { task ->
        val name = task.name.lowercase()
        name.contains("release") && (
            name.startsWith("assemble") ||
            name.startsWith("bundle") ||
            name.startsWith("package")
        )
    }
    if (isReleaseBuild && !hasReleaseSigningConfig && !allowDebugReleaseSigning) {
        throw GradleException(
            "Android release signing is not configured. Provide android/key.properties or " +
                "AEGIS_ANDROID_KEYSTORE_PATH/PASSWORD/KEY_ALIAS/KEY_PASSWORD env vars " +
                "(or set AEGIS_ALLOW_DEBUG_RELEASE_SIGNING=true for local dev smoke tests)."
        )
    }
}

flutter {
    source = "../.."
}
