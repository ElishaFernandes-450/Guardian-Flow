plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.guardianflow.child"
    compileSdk = 34

    // Every build must have a higher versionCode than the one already on the phone, or Android refuses to
    // treat it as an update (it would ask for an uninstall first, same as a stale-signature mismatch does).
    // GF_VERSION_CODE is set by CI to GitHub's own always-increasing build number; a local build with no CI
    // environment just falls back to 1, which is fine since that build is never distributed as an update.
    val gfVersionCode = (System.getenv("GF_VERSION_CODE")?.toIntOrNull()) ?: 1

    defaultConfig {
        applicationId = "com.guardianflow.child"
        minSdk = 26
        targetSdk = 34
        versionCode = gfVersionCode
        versionName = "0.11.$gfVersionCode"
        fun cfg(n: String): String = ((project.findProperty(n) as String?) ?: System.getenv(n) ?: "").replace("\\", "").replace("\"", "")
        buildConfigField("String", "SUPABASE_URL", "\"${cfg("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${cfg("SUPABASE_ANON_KEY")}\"")
    }
    signingConfigs {
        // Replaces the debug build type's signing key with a fixed one of our own, ONLY when CI has provided
        // it. Without this, every CI run gets its own throwaway debug key (Gradle's default behaviour), so a
        // "new" APK looks like a different, untrusted app to Android and it refuses to install over the old
        // one - this is the actual reason updates have needed a full uninstall first. With a fixed key, future
        // builds are recognised as updates to the same app, same as an app updating itself from the Play Store.
        val ksPath = System.getenv("GF_KEYSTORE_PATH")
        if (!ksPath.isNullOrBlank()) {
            getByName("debug") {
                storeFile = file(ksPath)
                storePassword = System.getenv("GF_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("GF_KEY_ALIAS")
                keyPassword = System.getenv("GF_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
        textReport = true
        htmlReport = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
