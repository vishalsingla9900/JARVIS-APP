plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val vc: Int = (project.findProperty("verCode") as String?)?.toIntOrNull() ?: 1
val signingStorePath = System.getenv("ANDROID_KEYSTORE_PATH")
val signingStorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
val signingKeyAlias = System.getenv("ANDROID_KEY_ALIAS")
val signingKeyPassword = System.getenv("ANDROID_KEY_PASSWORD")
val hasStableSigning = !signingStorePath.isNullOrBlank() &&
    !signingStorePassword.isNullOrBlank() &&
    !signingKeyAlias.isNullOrBlank() &&
    !signingKeyPassword.isNullOrBlank() &&
    file(signingStorePath).exists()

check(hasStableSigning) {
    "JARVIS release signing is required. Configure ANDROID_KEYSTORE_PATH, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, and ANDROID_KEY_PASSWORD; refusing to create an APK with a temporary debug key."
}

android {
    namespace = "com.vishu.jarvis2"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.vishu.jarvis2"
        minSdk = 26
        targetSdk = 34
        versionCode = vc
        versionName = "5.$vc"
    }

    signingConfigs {
        if (hasStableSigning) {
            create("stable") {
                storeFile = file(signingStorePath!!)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("stable")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("io.github.webrtc-sdk:android-prefixed-stripped:150.7871.10")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
