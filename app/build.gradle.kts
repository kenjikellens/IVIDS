import java.util.Properties
import java.security.KeyStore
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties()
if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { keystoreProps.load(it) }
}
val releaseStorePassword = System.getenv("IVIDS_KEYSTORE_PASSWORD")
    ?: keystoreProps.getProperty("storePassword")
val releaseKeyAlias = System.getenv("IVIDS_KEY_ALIAS")
    ?: keystoreProps.getProperty("keyAlias")
val releaseKeyPassword = System.getenv("IVIDS_KEY_PASSWORD")
    ?: keystoreProps.getProperty("keyPassword")
val releaseStoreFile = rootProject.file("keystore.jks")
require(releaseStoreFile.isFile && !releaseStorePassword.isNullOrBlank()
    && !releaseKeyAlias.isNullOrBlank() && !releaseKeyPassword.isNullOrBlank()) {
    "IVIDS signing requires the original keystore.jks and credentials in keystore.properties or the IVIDS signing environment variables."
}
val signingKeyStore = KeyStore.getInstance(releaseStoreFile, releaseStorePassword.toCharArray())
val signingCertificate = requireNotNull(signingKeyStore.getCertificate(releaseKeyAlias)) {
    "The IVIDS signing alias is missing from keystore.jks."
}
val signingFingerprint = MessageDigest.getInstance("SHA-256")
    .digest(signingCertificate.encoded).joinToString("") { "%02x".format(it) }
require(signingFingerprint == "07c57859266118197ee5cdf1725b0b82da1ff93cd4bab6ae958bc3020dbd5994") {
    "The signing certificate does not match the published IVIDS APK. Updates would be rejected by Android."
}

android {
    namespace = "com.kenjigames.ivids"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.kenjigames.ivids"
        minSdk = 21
        targetSdk = 35
        versionCode = 142
        versionName = "v0.6.18"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    androidResources {
        // Strip unused AndroidX/AppCompat locales (in-app i18n is served from assets/main/gui/lang/*.json).
        localeFilters += listOf("en")
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/*.kotlin_module",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin/**"
            )
        }
    }

    signingConfigs {
        create("release") {
            storeFile = releaseStoreFile
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
}

dependencies {
    implementation(project(":composeApp"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation("com.squareup.okhttp3:okhttp:4.12.1")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
