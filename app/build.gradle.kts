plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.fitzy.torio"
    compileSdk = 35
    ndkVersion = "27.2.12479018"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    defaultConfig {
        applicationId = "com.fitzy.torio"
        minSdk = 26
        targetSdk = 35
        // CI passes the run number so every build is newer than the last (the updater compares this).
        val code = (project.findProperty("torioVersionCode") as String?)?.toInt() ?: 1
        versionCode = code
        versionName = "build-$code"
        // Native neural isolator (DeepFilterNet3 on ONNX Runtime) is built for 64-bit ARM phones only.
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild { cmake { arguments += "-DORT_DIR=${layout.buildDirectory.get().asFile}/ort" } }
    }
    // One fixed key for every build, otherwise Android refuses to install an update over the old app.
    signingConfigs {
        create("torio") {
            storeFile = file("torio-update.keystore")
            storePassword = "torio-update"
            keyAlias = "torio"
            keyPassword = "torio-update"
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("torio") }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    // Media3 marks most of its API @UnstableApi; lint cannot see Kotlin opt-ins, so this check is only noise here.
    lint { disable += "UnsafeOptInUsageError" }
}

// The ONNX Runtime AAR ships headers + libonnxruntime.so; unpack it where CMake expects (see src/main/cpp/CMakeLists.txt).
val ortAar by configurations.creating
val extractOrt = tasks.register<Copy>("extractOrt") {
    from({ ortAar.map { zipTree(it) } })
    into(layout.buildDirectory.dir("ort"))
}
tasks.configureEach { if (name.contains("CMake") || name.startsWith("generateJsonModel")) dependsOn(extractOrt) }

// CI runs assembleDebug only; tie the unit tests to it so a failing test blocks the release.
tasks.configureEach { if (name == "assembleDebug") dependsOn("testDebugUnitTest") }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    val media3 = "1.5.1"
    val room = "2.6.1"
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("net.zetetic:sqlcipher-android:4.10.0@aar")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("com.jakewharton.timber:timber:5.0.1")
    implementation("org.jsoup:jsoup:1.18.1")
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    ortAar("com.microsoft.onnxruntime:onnxruntime-android:1.22.0@aar")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
