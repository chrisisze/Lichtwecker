plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// GitHub Actions zählt die Versionen hoch; lokal bleibt es 5
val code = providers.gradleProperty("versionCode").orNull?.toInt() ?: 5
val name = providers.gradleProperty("versionName").orNull ?: "1.4"

// Signierschlüssel nur aus der Umgebung (GitHub-Geheimnisse), nie aus dem Repo
val keystorePath: String? = System.getenv("LICHTWECKER_KEYSTORE")

android {
    namespace = "de.stufenwecker.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.stufenwecker.app"
        minSdk = 26
        targetSdk = 36
        versionCode = code
        versionName = name
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("LICHTWECKER_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("LICHTWECKER_KEY_ALIAS")
                keyPassword = System.getenv("LICHTWECKER_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // ohne eigenen Schlüssel (Geheimnisse fehlen) mit dem Debug-Schlüssel des Build-Rechners
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
