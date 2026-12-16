import java.time.Duration
import java.net.URL
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val envKs: String? = System.getenv("KEYSTORE_FILE")
val useEnvKs: Boolean = !envKs.isNullOrBlank() && File(envKs).exists() &&
    !System.getenv("KEYSTORE_PASSWORD").isNullOrBlank() &&
    !System.getenv("KEY_ALIAS").isNullOrBlank() &&
    !System.getenv("KEY_PASSWORD").isNullOrBlank()

val modelsUrl: String = (project.findProperty("MODELS_URL") as String?)
    ?.takeIf { it.isNotBlank() }
    ?: "https://raw.githubusercontent.com/OWNER/REPO/main/app/src/main/assets/models.json"

val isReleaseTask: Boolean = gradle.startParameter.taskNames.any { it.contains("release", ignoreCase = true) }
if (isReleaseTask && modelsUrl.contains("OWNER/REPO")) {
    if (System.getenv("REQUIRE_RELEASE_SIGNING") == "1") throw GradleException("MODELS_URL still contains the OWNER/REPO placeholder")
    logger.warn("MODELS_URL still contains the OWNER/REPO placeholder")
}

val appVersionCode: Int = (project.findProperty("VERSION_CODE") as String?)?.toIntOrNull() ?: 1

val sherpaVersion: String = (project.findProperty("SHERPA_VERSION") as String?)?.takeIf { it.isNotBlank() } ?: "2.0.4"
val sherpaLocalDir: String? = (project.findProperty("SHERPA_DIR") as String?)?.takeIf { it.isNotBlank() }
val sherpaOut = layout.buildDirectory.dir("generated/sherpa")

val fetchSherpa by tasks.registering {
    val outDir = sherpaOut
    val version = sherpaVersion
    val localDir = sherpaLocalDir
    inputs.property("version", version)
    inputs.property("localDir", localDir ?: "")
    outputs.dir(outDir)
    doLast {
        val root = outDir.get().asFile
        val jni = File(root, "jniLibs/arm64-v8a")
        val kt = File(root, "kotlin")
        jni.mkdirs()
        kt.mkdirs()
        if (localDir != null) {
            val src = File(localDir)
            File(src, "jniLibs/arm64-v8a").listFiles()?.filter { it.extension == "so" }?.forEach { it.copyTo(File(jni, it.name), overwrite = true) }
            File(src, "Tts.kt").copyTo(File(kt, "Tts.kt"), overwrite = true)
        } else {
            fun download(url: String, dest: File) {
                URL(url).openStream().use { input -> dest.outputStream().use { out -> input.copyTo(out) } }
            }
            val tar = File(temporaryDir, "sherpa-android.tar.bz2")
            download("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-v$version-android.tar.bz2", tar)
            project.copy {
                from(project.tarTree(project.resources.bzip2(tar)))
                include("**/arm64-v8a/*.so")
                into(jni)
                eachFile { relativePath = org.gradle.api.file.RelativePath(true, name) }
                includeEmptyDirs = false
            }
            download("https://raw.githubusercontent.com/k2-fsa/sherpa-onnx/v$version/sherpa-onnx/kotlin-api/Tts.kt", File(kt, "Tts.kt"))
        }
        check(File(jni, "libsherpa-onnx-jni.so").isFile) { "libsherpa-onnx-jni.so missing after sherpa fetch" }
        check(File(kt, "Tts.kt").isFile) { "Tts.kt missing after sherpa fetch" }
    }
}

val healthSeedDir = layout.buildDirectory.dir("generated/healthSeed")
val copyHealthSeed by tasks.registering(Copy::class) {
    from(rootProject.file("tools/health.json"))
    into(healthSeedDir)
}

android {
    namespace = "com.freellm.chat"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.freellm.chat"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = "1.4.0"
        buildConfigField("String", "MODELS_URL", "\"$modelsUrl\"")
        resourceConfigurations += listOf("ar", "en")
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                val local = (project.findProperty("WHISPER_CPP_DIR") as String?)?.takeIf { it.isNotBlank() }
                if (local != null) arguments += "-DWHISPER_CPP_DIR=$local"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets["main"].assets.srcDir(healthSeedDir)
    sourceSets["main"].java.srcDir(sherpaOut.map { it.dir("kotlin") })
    sourceSets["main"].jniLibs.srcDir(sherpaOut.map { it.dir("jniLibs") })

    if (System.getenv("REQUIRE_RELEASE_SIGNING") == "1" && !useEnvKs) {
        throw GradleException("Release signing is required but keystore secrets are missing")
    }

    signingConfigs {
        if (useEnvKs) {
            create("release") {
                storeFile = File(envKs!!)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (useEnvKs) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
            signingConfig = if (useEnvKs) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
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

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/DEPENDENCIES"
            )
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment)
    implementation(libs.reorderable)
    implementation(libs.highlights)
    implementation(libs.mxparser)
    implementation(libs.litertlm)
    implementation(libs.commons.compress)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    debugImplementation(libs.leakcanary)

    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.pdfbox.android)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.kotlinx.serialization.json)
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets")) dependsOn(copyHealthSeed)
}

tasks.named("preBuild") { dependsOn(fetchSherpa) }

tasks.withType<Test>().configureEach {
    timeout.set(Duration.ofMinutes(8))
    testLogging {
        events("started", "passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
