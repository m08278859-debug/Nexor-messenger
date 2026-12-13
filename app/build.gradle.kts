plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.nexor.messenger"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexor.messenger"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions { jvmTarget = "17" }

    // JVM networking libraries bundle duplicate metadata files; Android needs only one copy.
    packaging {
        resources {
            pickFirsts += "META-INF/INDEX.LIST"
            pickFirsts += "META-INF/io.netty.versions.properties"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Reviewed cryptographic primitives; HPKE X25519 + HKDF-SHA256 + AES-256-GCM.
    implementation("com.google.crypto.tink:tink-android:1.24.0")

    // On-device generative assistant powered by Gemini Nano through Android AICore.
    implementation("com.google.mlkit:genai-prompt:1.0.0")

    // Pinned Java/libp2p stack candidate: includes Kademlia DHT and Android compatibility.
    // Runtime integration is added separately after the Android build and dependency graph are verified.
    implementation("com.github.peergos:nabu:v0.7.9") {
        // jvm-libp2p brings the newer jdk18on provider; keep only one Bouncy Castle family.
        exclude(group = "org.bouncycastle", module = "bcprov-jdk15on")
        exclude(group = "org.bouncycastle", module = "bcpkix-jdk15on")
    }

    // WebRTC peer-to-peer data channels and WebSocket signaling transport.
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    // Android provides org.json at runtime; JVM unit tests need its regular implementation.
    testImplementation("org.json:json:20240303")
}
