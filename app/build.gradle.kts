plugins {
    id("com.android.application")
    id("kotlin-android")
    id("kotlin-kapt")
    id("dagger.hilt.android.plugin")
}

import java.util.Properties
import java.io.FileInputStream

// Load keystore properties
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(FileInputStream(keystorePropertiesFile))
}

// Una app por red (D3 de docs/HOJA-MAINNET.md del nodo): `-Pzkapriv.network=mainnet`
// arma «ZKAPriv», la de la mainnet, con su propio id de paquete, así convive con
// «ZKAPriv Testnet» en el mismo teléfono. Los nombres los decidió el usuario el
// 10/12; los ids no cambian (`com.zoka.zkapriv` sigue siendo la de la testnet,
// así que sus actualizaciones siguen llegando). La de la mainnet se firma con su
// propia clave (decisión del usuario del 10/12), nunca con la de la testnet: la
// guarda y la pasa `scripts/clave-apk-mainnet.ps1`. Sin ella, el armado release
// de la mainnet falla en vez de salir con otra firma.
val mainnetBuild = (findProperty("zkapriv.network") as String?)?.trim() == "mainnet"

android {
    namespace = "com.zoka.zkapriv"
    compileSdk = 36

    defaultConfig {
        applicationId = if (mainnetBuild) "com.zoka.zkapriv.mainnet" else "com.zoka.zkapriv"
        minSdk = 26
        targetSdk = 36
        versionCode = 29
        versionName = "4.2.4"
        manifestPlaceholders["appLabel"] = if (mainnetBuild) "ZKAPriv" else "ZKAPriv Testnet"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        
        // Los dos ABI ARM del motor nativo, incluido el teléfono de 32 bits.
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    // The Rust transfer engine (libzoka_mobile.so) and its C++ runtime
    // (libc++_shared.so) live in native/jniLibs, produced by
    // native/build-android.ps1. Without this srcDir the .so files never make
    // it into the APK and the native send path fails with dlopen errors.
    sourceSets {
        getByName("main") {
            jniLibs.srcDirs("../native/jniLibs")
            assets.setSrcDirs(emptyList<String>()) // Los únicos assets eran parámetros Groth16 de v1.
        }
    }

    signingConfigs {
        create("release") {
            if (mainnetBuild) {
                val mainnetPassword = System.getenv("ZKAPRIV_MAINNET_KEYSTORE_PASSWORD")
                storeFile = System.getenv("ZKAPRIV_MAINNET_KEYSTORE")?.let { file(it) }
                storeType = "pkcs12"
                storePassword = mainnetPassword
                keyAlias = "zkapriv-mainnet"
                keyPassword = mainnetPassword
            } else {
                storeFile = rootProject.file(keystoreProperties["storeFile"] as String? ?: "keystore/zkapriv-release-key.jks")
                storePassword = keystoreProperties["storePassword"] as String? ?: ""
                keyAlias = keystoreProperties["keyAlias"] as String? ?: "zkapriv"
                keyPassword = keystoreProperties["keyPassword"] as String? ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false  // Temporalmente deshabilitado por RAM
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".benchmark"
            manifestPlaceholders["appLabel"] = if (mainnetBuild) "ZKAPriv Debug" else "ZKAPriv Testnet Debug"
        }
        create("staging") {
            initWith(getByName("release"))
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging"
            matchingFallbacks += listOf("release")
        }
    }

    // Paquete universal para los dos ABI ARM compilados arriba.
    packaging {
        jniLibs {
            // cargo-ndk puede dejar .so intermedios; solo se carga el motor.
            excludes += "**/libiroh*.so"
            excludes += "**/libif_watch*.so"
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/DEPENDENCIES"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.4.7"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Project modules
    implementation(project(":core"))
    // Note: :data and :domain modules are not present in this workspace. If you add them, re-enable the lines below.
    // implementation(project(":data"))
    // implementation(project(":domain"))
    implementation(project(":ui"))
    implementation(project(":security"))
    implementation(project(":network"))
    implementation(project(":price"))

    // Core Android
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("androidx.activity:activity-compose:1.8.0")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2023.10.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Navigation for Compose (used in MainActivity)
    implementation("androidx.navigation:navigation-compose:2.7.4")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Hilt
    implementation("com.google.dagger:hilt-android:2.47")
    kapt("com.google.dagger:hilt-android-compiler:2.47")
    implementation("androidx.hilt:hilt-navigation-compose:1.0.0")

    // Room
    implementation("androidx.room:room-runtime:2.6.0")
    implementation("androidx.room:room-ktx:2.6.0")
    kapt("androidx.room:room-compiler:2.6.0")

    // Retrofit & OkHttp
    implementation("com.squareup.retrofit2:retrofit:2.9.0")
    implementation("com.squareup.retrofit2:converter-gson:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.11.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.11.0")

    // Security
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.2.0-alpha05")

    // DataStore for preferences
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Material Components (styles referenced in Theme)
    implementation("com.google.android.material:material:1.9.0")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.8.1")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.5.0")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation(platform("androidx.compose:compose-bom:2023.10.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
