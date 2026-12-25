// Gaston: the app of the two parents, on the relay's /api/gaston (spec: app-gaston-hermes/SPEC-gaston-hermes.md).
// Separate APK; it replaces the older Gaston Famille app, hence the application id.
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

/**
 * The French speech model of the cooking mode (Vosk, Apache 2.0), which works without a network. Too big for Git: it is
 * downloaded once, checked against its SHA-256, and put in the APK. Unit tests do not need it.
 */
abstract class SpeechModel : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Internal abstract val zip: RegularFileProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty

    private fun File.digest(): String = MessageDigest.getInstance("SHA-256").let { digest ->
        inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            generateSequence { input.read(buffer).takeIf { it >= 0 } }.forEach { digest.update(buffer, 0, it) }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    @TaskAction
    fun unpack() {
        val archive = zip.get().asFile
        if (!archive.exists() || archive.digest() != sha256.get()) {
            archive.parentFile.mkdirs()
            URI(url.get()).toURL().openStream().use { input -> archive.outputStream().use { input.copyTo(it) } }
        }
        check(archive.digest() == sha256.get()) { "Speech model checksum mismatch: refusing to bundle it." }
        val target = assets.get().asFile.resolve("model-fr")
        target.deleteRecursively()
        target.mkdirs()
        ZipInputStream(archive.inputStream()).use { zin ->
            generateSequence { zin.nextEntry }.forEach { entry ->
                // Without the archive's top folder; a path that would leave the target is refused.
                val relative = entry.name.substringAfter('/', "")
                if (relative.isEmpty()) return@forEach
                val out = target.resolve(relative).canonicalFile
                check(out.path.startsWith(target.canonicalPath + File.separator)) { "Unsafe path in the model: ${entry.name}" }
                if (entry.isDirectory) out.mkdirs() else { out.parentFile.mkdirs(); out.outputStream().use { zin.copyTo(it) } }
            }
        }
        // Vosk copies the model again on the phone when this changes.
        target.resolve("uuid").writeText(UUID.nameUUIDFromBytes(sha256.get().toByteArray()).toString())
    }
}

androidComponents.onVariants { variant ->
    val model = tasks.register<SpeechModel>("${variant.name}SpeechModel") {
        url.set("https://alphacephei.com/vosk/models/vosk-model-small-fr-0.22.zip")
        sha256.set("cabf6180e177eb9b3a9a9d43a437bd5e549f3a7d09525e5d69a3fed787be12ad")
        zip.set(layout.buildDirectory.file("vosk/vosk-model-small-fr-0.22.zip"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(model, SpeechModel::assets)
}

// A test relay instead of the family's: ./gradlew :gaston:assembleDebug -PgastonRelayUrl=http://127.0.0.1:18643
val relayUrl = providers.gradleProperty("gastonRelayUrl").orElse("https://mobile-relay-hermes.john-world.men")

android {
    namespace = "store.johnworld.famille"
    compileSdk = 36
    defaultConfig {
        applicationId = "store.johnworld.famille"
        minSdk = 26
        targetSdk = 36
        versionCode = 10 // above the older app's, so that it installs over it
        versionName = "1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // phones only: the speech engine is heavy
        buildConfigField("String", "RELAY_URL", "\"https://mobile-relay-hermes.john-world.men\"")
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".essai" // sits beside the app in use until the switch-over
            buildConfigField("String", "RELAY_URL", "\"${relayUrl.get()}\"")
        }
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  implementation(project(":hermes-core"))

  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.play.services.code.scanner)
  implementation(libs.vosk.android)
  debugImplementation(libs.androidx.compose.ui.tooling)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
