// Code shared by the Hermes app and the Budget app: WebUI auth cookies, the SSE chat stream,
// secret sealing and the chat/session models. No UI, no app-specific features.
plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.example.hermes.core"
    compileSdk = 36
    defaultConfig {
        minSdk = 24
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  api(libs.okhttp)
  api(libs.okhttp.sse)
  api(libs.kotlinx.serialization.json)
  api(libs.kotlinx.coroutines.core)
  implementation(libs.androidx.core.ktx)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
