plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.pocket.assistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.pocket.assistant"
        minSdk = 26
        targetSdk = 34
        // GitHub passes its build number, so the app can tell when a newer build exists
        versionCode = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 8
        versionName = "4.0.1"
    }

    // One permanent signing key (from GitHub secrets) so every update installs over the last one.
    val keyPath = System.getenv("POCKET_KEYSTORE")
    signingConfigs {
        if (keyPath != null) {
            create("pocket") {
                storeFile = file(keyPath)
                storePassword = System.getenv("POCKET_KEY_PASS")
                keyAlias = System.getenv("POCKET_KEY_ALIAS") ?: "pocket"
                keyPassword = System.getenv("POCKET_KEY_PASS")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (keyPath != null) signingConfig = signingConfigs.getByName("pocket")
        }
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"   // matches Kotlin 1.9.24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.fragment:fragment-ktx:1.8.3")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1")
}
