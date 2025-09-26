// This part MUST be at the very top of the file
import java.util.Properties

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(localPropertiesFile.inputStream())
}


plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose") // <-- THIS IS THE NEW LINE YOU NEED
    id("org.jetbrains.kotlin.plugin.serialization") version "1.9.0" // Add serialization plugin
}

android {
    namespace = "com.example.orionai3" // Make sure this is your correct package name
    compileSdk = 34 // Or whatever version you are using

    defaultConfig {
        applicationId = "com.example.orionai3" // Make sure this is your correct package name
        minSdk = 24 // Or whatever version you are using
        targetSdk = 34 // Or whatever version you are using
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }

        // This is the line that securely adds your API key from local.properties
        buildConfigField("String", "GEMINI_API_KEY", "\"${localProperties.getProperty("GEMINI_API_KEY")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    buildFeatures {
        compose = true
        buildConfig = true // This line must be here
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.1" // Or whatever version you are using
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Keep all your existing dependencies here
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.activity:activity-compose:1.8.0")
    implementation(platform("androidx.compose:compose-bom:2023.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.5.4") // This fixes the missing icons

    // Dependencies for Networking and ViewModel
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.6.2")

    // Kotlinx Serialization for RAG system
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Coil for image loading in file previews
    implementation(libs.coil.compose)

    // Gson for file metadata serialization
    implementation("com.google.code.gson:gson:2.10.1")

    // ML Kit on-device Image Labeling (fallback when network is unavailable)
    implementation("com.google.mlkit:image-labeling:17.0.8")

    // ML Kit text recognition for OCR functionality
    implementation("com.google.mlkit:text-recognition:16.0.0")

    // ML Kit vision common components (required for proper functioning)
    implementation("com.google.mlkit:vision-common:17.3.0")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2023.08.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}