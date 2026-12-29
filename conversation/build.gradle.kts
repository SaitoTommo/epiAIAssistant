plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Built-in microphone ASR is intentionally disabled. Model/native restoration
// requirements and integration points are documented in ASR_RESTORE.md.

android {
    namespace = "com.phoneai.convo"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.phoneai.convo"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.0.0"

        buildConfigField("long", "BUILD_TIME_MILLIS", "${System.currentTimeMillis()}L")
        buildConfigField("boolean", "EMBEDDING_LATENCY_TEST", "false")
        manifestPlaceholders["appLabel"] = "Epi AI Assistant"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildFeatures { compose = true; buildConfig = true }

    // Network-boundary tests use real OkHttp against a local mock HTTP server.
    // Only Android's logging methods need their default JVM implementations.
    testOptions.unitTests.isReturnDefaultValues = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        create("embeddingTest") {
            initWith(getByName("debug"))
            versionNameSuffix = "-embedding-test"
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("boolean", "EMBEDDING_LATENCY_TEST", "true")
            manifestPlaceholders["appLabel"] = "Epi AI Embedding Test"
            matchingFallbacks += listOf("debug")
        }
    }

    androidResources {
        ignoreAssetsPattern = "*.bak"
    }

}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("androidx.compose.runtime:runtime-livedata")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // MCP client and local server dependencies pinned to SDK 0.10.0.
    implementation("io.modelcontextprotocol:kotlin-sdk:0.10.0")
    implementation("io.ktor:ktor-client-cio:3.2.3")
    implementation("io.ktor:ktor-client-core:3.2.3")
    implementation("io.ktor:ktor-server-cio:3.2.3")
    implementation("io.ktor:ktor-server-content-negotiation:3.2.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.2.3")
    // SSE client plugin ships inside ktor-client-core in Ktor 3.x.
    // kotlinx-serialization-json-jvm comes transitively (compile scope) via ktor.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    // Explicit savedstate dep for public SavedStateRegistry() constructor
    implementation("androidx.savedstate:savedstate:1.2.1")

    // On-device text embeddings and the SentencePiece-backed LiteRT embedder
    // used by the local short-term-memory index.
    implementation("com.google.ai.edge.localagents:localagents-rag:0.1.0")
    // localagents-rag 0.1.0 references GeneratedMessageLite but does not
    // declare the Android protobuf runtime in its published metadata.
    implementation("com.google.protobuf:protobuf-javalite:3.25.5")

    // ML Kit for on-device OCR (Chinese + English text recognition)
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")

    // ZXing for QR/barcode decoding
    implementation("com.google.zxing:core:3.5.3")
}
