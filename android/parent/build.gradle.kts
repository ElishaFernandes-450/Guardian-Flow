plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.guardianflow.parent"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.guardianflow.parent"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.11.0"
        // Public values (the anon key is protected by the database's row-level security). Never a secret key.
        fun cfg(name: String): String =
            ((project.findProperty(name) as String?) ?: System.getenv(name) ?: "").replace("\"", "").replace("\\", "").trim()
        buildConfigField("String", "SUPABASE_URL", "\"${cfg("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${cfg("SUPABASE_ANON_KEY")}\"")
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
