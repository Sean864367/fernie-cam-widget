plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ca.seansarrasin.ferniecam"
    compileSdk = 35

    defaultConfig {
        applicationId = "ca.seansarrasin.ferniecam"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "1.8.1"
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("FERNIE_KEYSTORE_PATH")
            if (ksPath != null) {
                storeFile = file(ksPath)
                storePassword = System.getenv("FERNIE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("FERNIE_KEY_ALIAS")
                keyPassword = System.getenv("FERNIE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (System.getenv("FERNIE_KEYSTORE_PATH") != null) {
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
}

dependencies {
    // vc5 back-navigation rule: OnBackPressedDispatcher via ComponentActivity.
    implementation("androidx.activity:activity:1.9.3")
    // vc3 in-app live player: Media3 ExoPlayer with HLS support + PlayerView.
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    testImplementation("junit:junit:4.13.2")
    // vc8: Streams.parseIndex uses the real org.json parser (built into
    // Android); unit tests need the genuine jar, not the android.jar stub.
    testImplementation("org.json:json:20240303")
}
