import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ocrAssets = layout.buildDirectory.dir("generated/ocr")
val ocrFiles = mapOf(
    "ukr" to "d59e53e2bded32f4445f124b4b00240fcac7e8044c003ab822ccb94f0b3db59b",
    "rus" to "e16e5e036cce1d9ec2b00063cf8b54472625b9e14d893a169e2b0dedeb4df225"
)
val prepareOcr by tasks.registering {
    inputs.property("modelHashes", ocrFiles)
    outputs.dir(ocrAssets)
    doLast {
        val dir = ocrAssets.get().asFile.resolve("tessdata").apply { mkdirs() }
        fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
        for ((lang, hash) in ocrFiles) {
            val file = dir.resolve("$lang.traineddata")
            if (file.exists() && digest(file.readBytes()) == hash) continue
            val url = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/" + file.name
            val bytes = URI(url).toURL().openConnection().apply {
                connectTimeout = 25000
                readTimeout = 60000
            }.getInputStream().use { it.readBytes() }
            check(digest(bytes) == hash) { "Unexpected checksum for $lang" }
            file.writeBytes(bytes)
        }
    }
}
tasks.named("preBuild").configure { dependsOn(prepareOcr) }

android {
    namespace = "ua.svitlo.study"
    compileSdk = 35
    defaultConfig {
        applicationId = "ua.svitlo.study.online"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
        ndk {
            abiFilters += if (project.hasProperty("emulator")) "x86_64" else "arm64-v8a"
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets.getByName("main").assets.srcDir(ocrAssets)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        release { isMinifyEnabled = false }
    }
    lint { checkReleaseBuilds = true }
}
dependencies {
    implementation("androidx.core:core:1.15.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}
