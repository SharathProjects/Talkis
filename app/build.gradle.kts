plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sharathcm17.talkies"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.sharathcm17.talkies"
        minSdk = 30
        targetSdk = 36
        // GitHub numbers its builds, so each release installs as an update to the last.
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionCode = build
        versionName = "1.0.$build"
    }
    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a", "x86_64")
        isUniversalApk = false
    }
    // Updates only install over an app signed with the same key, so keep talkies.keystore safe.
    val key = rootProject.file("talkies.keystore")
    if (key.exists()) signingConfigs.getByName("debug").storeFile = key
    buildTypes.getByName("release") {
        isMinifyEnabled = true
        isShrinkResources = true
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        signingConfig = signingConfigs.getByName("debug")
    }
    packaging.jniLibs.useLegacyPackaging = true // compresses the engine inside the APK
    buildFeatures.compose = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin.compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("org.videolan.android:libvlc-all:3.7.1")
    constraints { implementation("androidx.fragment:fragment:1.8.9") { because("libVLC asks for one too old for the permission prompts") } }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
