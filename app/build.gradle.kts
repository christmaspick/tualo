plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.xvideodownloader"
    compileSdk = 37
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.example.xvideodownloader"
        minSdk = 24
        targetSdk = 37
        versionCode = 21
        versionName = "1.10.0"
    }
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = true
        }
    }
    packaging { jniLibs.useLegacyPackaging = true }
    val signingPath = providers.environmentVariable("TUALO_KEYSTORE").orNull
    if (signingPath != null) {
        signingConfigs.create("localRelease") {
            storeFile = file(signingPath)
            storePassword = providers.environmentVariable("TUALO_STORE_PASSWORD").get()
            keyAlias = "tualo"
            keyPassword = storePassword
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (signingPath != null) signingConfig = signingConfigs.getByName("localRelease")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.drawerlayout:drawerlayout:1.1.1")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
