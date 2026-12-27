plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mans.downloader"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mans.downloader"
        minSdk = 24
        targetSdk = 34
        versionCode = 21
        versionName = "1.3.4"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // مفتاح التوقيع يُقرأ من GitHub Secrets وقت البناء فقط، ومش موجود في الريبو
    val keystorePath = System.getenv("MANS_KEYSTORE")
    val hasKeystore = keystorePath != null && File(keystorePath).exists()
    signingConfigs {
        if (hasKeystore) {
            create("release") {
                storeFile = File(keystorePath!!)
                storePassword = System.getenv("MANS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MANS_KEY_ALIAS")
                keyPassword = System.getenv("MANS_KEY_PASSWORD")
            }
        }
    }

    // APK منفصل لكل معمارية + نسخة universal احتياطية
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // في البناء على السيرفر (GitHub Actions) لازم مفتاح التوقيع يكون موجود، وإلا البناء يفشل
    // بدل ما ننشر نسخة غير موقعة بالغلط.
    if (System.getenv("CI") != null && !hasKeystore) {
        throw GradleException("مفتاح التوقيع مش موجود في بيئة البناء (MANS_KEYSTORE) — مش هينفع ننشر نسخة غير موقعة.")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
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
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // مشغل الفيديو: ExoPlayer بدل VideoView (بيدعم HLS/DASH وبيرسل الهيدرز)
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")

    // محرك التحميل + FFmpeg من MavenCentral (أسرع وأكثر استقراراً على GitHub Actions)
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
