plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ca.seansarrasin.ferniecam"
    compileSdk = 36

    defaultConfig {
        applicationId = "ca.seansarrasin.ferniecam"
        minSdk = 26
        targetSdk = 36
        versionCode = 16
        versionName = "1.14"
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
    // vc11: ALL Media3 modules move together to 1.9.0 — the Google
    // media3-cast skill requires >= 1.9.0 for CastPlayer and the same
    // version across every Media3 dependency.
    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.0")
    implementation("androidx.media3:media3-ui:1.9.0")
    // vc11 Chromecast: CastPlayer + MediaSession service + controller.
    implementation("androidx.media3:media3-session:1.9.0")
    implementation("androidx.media3:media3-cast:1.9.0")
    // vc11: PlayerActivity extends FragmentActivity (the MediaRouteButton
    // dialog requires one) and its theme descends from Theme.AppCompat.
    implementation("androidx.fragment:fragment:1.8.6")
    implementation("androidx.appcompat:appcompat:1.7.0")
    // vc11: ListenableFuture plumbing for the MediaController (also
    // pulled in transitively by media3-session; declared so the
    // player's imports never depend on transitive exposure).
    implementation("com.google.guava:guava:33.3.1-android")
    testImplementation("junit:junit:4.13.2")
    // vc8: Streams.parseIndex uses the real org.json parser (built into
    // Android); unit tests need the genuine jar, not the android.jar stub.
    testImplementation("org.json:json:20240303")
}
