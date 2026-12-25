import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.jazztong.cocam"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "io.github.jazztong.cocam"
        minSdk = 29
        targetSdk = 36
        val build = providers.gradleProperty("buildNumber").getOrElse("1").toInt()
        versionCode = build
        versionName = "0.1.$build"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Shared on purpose, so every build installs over the previous one. Not for Play Store releases.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    // The same app twice: "control" can also set the phone's camera, through an accessibility service.
    flavorDimensions += "camera"
    productFlavors {
        create("plain") { dimension = "camera" }
        create("control") { dimension = "camera" }
    }

    buildFeatures { compose = true }

    packaging {
        jniLibs {
            // Codex is a program, and Android can only start it from a file of its own.
            useLegacyPackaging = true
            keepDebugSymbols += "**/libcodex.so"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** OpenAI's own build of Codex, unchanged, as published on npm. */
abstract class DownloadCodex : DefaultTask() {
    @get:Input abstract val address: Property<String>
    @get:Input abstract val sha512: Property<String>
    @get:OutputFile abstract val archive: RegularFileProperty

    @TaskAction
    fun download() {
        val file = archive.get().asFile
        val digest = MessageDigest.getInstance("SHA-512")
        DigestInputStream(URI(address.get()).toURL().openStream(), digest).use { input ->
            file.outputStream().use(input::copyTo)
        }
        val found = Base64.getEncoder().encodeToString(digest.digest())
        if (found != sha512.get()) {
            file.delete()
            throw GradleException("${address.get()} is not the expected file")
        }
    }
}

/** Names the program like a library, because those are the only files that Android installs as programs. */
abstract class PackCodex @Inject constructor(
    private val archives: ArchiveOperations, private val files: FileSystemOperations,
) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val archive: RegularFileProperty
    @get:Input abstract val abi: Property<String>
    @get:OutputDirectory abstract val libraries: DirectoryProperty

    @TaskAction
    fun pack() {
        files.sync {
            from(archives.tarTree(archives.gzip(archive))) {
                include("package/vendor/*/bin/codex")
                eachFile { path = "${abi.get()}/libcodex.so" }
                includeEmptyDirs = false
            }
            into(libraries)
        }
    }
}

val codexVersion = "0.180.0"

fun codex(abi: String, platform: String, hash: String) = abi to tasks.register<DownloadCodex>("downloadCodex-$platform") {
    address = "https://registry.npmjs.org/@openai/codex/-/codex-$codexVersion-$platform.tgz"
    sha512 = hash
    archive = layout.buildDirectory.file("codex/$codexVersion-$platform.tgz")
}

val phoneCodex = codex(
    "arm64-v8a", "linux-arm64", "8biBqj5XLrjfB1PKB5/WlZjKUGhQ8koRBVi5CIRwg97ZXlcd039vizJ3gOfr/3z/0sUaI+9Rx8GVEtS+fsQ5sA==",
)

/**
 * For the emulator that runs the device tests. Only the tests can start it, because Android stops it in an app:
 * the build for PCs asks the system for things in an old way that apps may not use. The one for phones does not.
 */
val emulatorCodex = codex(
    "x86_64", "linux-x64", "J4NDVus5omTCK+onN+a8KFUcXmP2ddc3FB/FPikrGQfIU5eJyMZ/5gu5bvp49+9pbbvx2YwO6VDMqmT+arcyQg==",
)

androidComponents {
    onVariants { variant ->
        val (platform, download) = if (variant.buildType == "release") phoneCodex else emulatorCodex
        val pack = tasks.register<PackCodex>("pack${variant.name.replaceFirstChar(Char::uppercase)}Codex") {
            archive = download.flatMap { it.archive }
            abi = platform
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(pack, PackCodex::libraries)
    }
}

dependencies {
    implementation(project(":coach"))
    implementation(project(":cloud"))

    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")

    val camera = "1.7.0"
    implementation("androidx.camera:camera-camera2:$camera")
    implementation("androidx.camera:camera-lifecycle:$camera")
    implementation("androidx.camera:camera-view:$camera")

    // The models ship inside the APK, so coaching works without a connection.
    implementation("com.google.mlkit:pose-detection:18.0.0-beta5")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:image-labeling:17.0.9")

    implementation("com.google.ai.edge.litert:litert:2.5.0")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
