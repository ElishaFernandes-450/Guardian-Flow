plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.guardianflow.parent"
    compileSdk = 34

    // See the matching comment in child/build.gradle.kts - same reasoning, same env vars, kept in step so
    // the parent and kids app version numbers stay comparable build-for-build.
    val gfVersionCode = (System.getenv("GF_VERSION_CODE")?.toIntOrNull()) ?: 1

    defaultConfig {
        applicationId = "com.guardianflow.parent"
        minSdk = 26
        targetSdk = 34
        versionCode = gfVersionCode
        versionName = "0.11.$gfVersionCode"
        // Public values (the anon key is protected by the database's row-level security). Never a secret key.
        fun cfg(name: String): String =
            ((project.findProperty(name) as String?) ?: System.getenv(name) ?: "").replace("\"", "").replace("\\", "").trim()
        buildConfigField("String", "SUPABASE_URL", "\"${cfg("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${cfg("SUPABASE_ANON_KEY")}\"")
    }
    signingConfigs {
        // Same fixed-signing-key fix as the kids app - see that file's comment for why this matters.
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
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
}
