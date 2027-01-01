import javax.inject.Inject
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.aitranscriber.app"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.aitranscriber.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
        // only where the speech engine is built (see CargoBuild): 32-bit phones cannot install the app
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // The models are memory-mapped straight out of the APK, which needs them stored uncompressed.
    androidResources { noCompress += listOf("tzf", "onnx", "tpar") }
}

/** Compiles the Rust speech engine (`native/`) for each Android ABI with the NDK's linker. */
abstract class CargoBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Input abstract val abis: MapProperty<String, String>
    @get:Input abstract val minSdk: Property<Int>
    @get:Input abstract val ndkVersion: Property<String>
    @get:Internal abstract val sdkDir: DirectoryProperty
    @get:Internal abstract val crateDir: DirectoryProperty
    @get:Internal abstract val targetDir: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val windows = System.getProperty("os.name").startsWith("Windows")
        val ndkBin = sdkDir.get().dir("ndk/${ndkVersion.get()}/toolchains/llvm/prebuilt").asFile
            .listFiles()?.firstOrNull { it.isDirectory }?.resolve("bin")
            ?: throw GradleException("NDK ${ndkVersion.get()} is not installed (Android Studio > SDK Manager > SDK Tools)")
        val installed = File(System.getProperty("user.home"), ".cargo/bin/cargo" + if (windows) ".exe" else "")
        val cargo = if (installed.exists()) installed.path else "cargo"
        abis.get().forEach { (abi, triple) ->
            val env = triple.uppercase().replace('-', '_')
            exec.exec {
                workingDir = crateDir.get().asFile
                environment("CARGO_TARGET_DIR", targetDir.get().asFile.path)
                environment("CARGO_TARGET_${env}_LINKER", ndkBin.resolve("$triple${minSdk.get()}-clang" + if (windows) ".cmd" else "").path)
                commandLine(cargo, "build", "--release", "--lib", "--locked", "--target", triple)
            }
            targetDir.get().file("$triple/release/libaitranscriber.so").asFile
                .copyTo(outputDir.get().file("$abi/libaitranscriber.so").asFile, overwrite = true)
        }
    }
}

androidComponents {
    onVariants { variant ->
        val task = tasks.register<CargoBuild>("cargoBuild${variant.name.replaceFirstChar(Char::uppercase)}") {
            sources.from(
                fileTree(rootDir.resolve("native")) { include("src/**", "Cargo.*") },
                fileTree(rootDir.resolve("third_party/tinyasr")) { include("src/**", "Cargo.toml") },
            )
            abis.set(mapOf("arm64-v8a" to "aarch64-linux-android", "x86_64" to "x86_64-linux-android"))
            minSdk.set(android.defaultConfig.minSdk)
            ndkVersion.set(android.ndkVersion)
            sdkDir.set(androidComponents.sdkComponents.sdkDirectory)
            crateDir.set(rootDir.resolve("native"))
            targetDir.set(layout.buildDirectory.dir("rust"))
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(task, CargoBuild::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.rules)
}
