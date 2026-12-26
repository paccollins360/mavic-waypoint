import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}
val djiSdkAppKey = (
    localProperties.getProperty("DJI_SDK_APP_KEY")
        ?: System.getenv("DJI_SDK_APP_KEY")
        ?: ""
).trim()

val escapedDjiSdkAppKey = djiSdkAppKey
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

val releaseKeystorePath = System.getenv("MAVIC_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val releaseStorePassword = System.getenv("MAVIC_KEYSTORE_PASSWORD").orEmpty()
val releaseKeyAlias = System.getenv("MAVIC_KEY_ALIAS").orEmpty()
val releaseKeyPassword = System.getenv("MAVIC_KEY_PASSWORD").orEmpty()
val hasReleaseSigning = releaseKeystorePath != null &&
    releaseStorePassword.isNotBlank() &&
    releaseKeyAlias.isNotBlank() &&
    releaseKeyPassword.isNotBlank()

android {
    namespace = "com.mavicwaypoint"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.myname.mavicwaypoint"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        multiDexEnabled = true
        manifestPlaceholders["DJI_SDK_APP_KEY"] = djiSdkAppKey
        buildConfigField("String", "DJI_SDK_APP_KEY", "\"$escapedDjiSdkAppKey\"")

        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(requireNotNull(releaseKeystorePath))
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/INDEX.LIST")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.multidex:multidex:2.0.1")

    // Free interactive map (NO Google Maps API key or credit card needed)
    implementation("org.osmdroid:osmdroid-android:6.1.18")

    // DJI Mobile SDK v4 (supports original Mavic Pro)
    implementation("com.dji:dji-sdk:4.18")
    compileOnly("com.dji:dji-sdk-provided:4.18")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")

    testImplementation("junit:junit:4.13.2")
}
