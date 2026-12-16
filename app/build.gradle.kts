plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.felipe.resonix"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.felipe.resonix"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.0.2"
        // Teléfonos (arm) y el teléfono virtual de las pruebas (x86_64)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    // La llave de firma NO está en el proyecto: GitHub la recrea en cada compilación
    // a partir de los "Secrets" del repositorio (KEYSTORE_B64 y KEYSTORE_PASSWORD).
    val llave = file("resonix.jks")
    val claveLlave = System.getenv("KEYSTORE_PASSWORD")
    signingConfigs {
        create("propia") {
            storeFile = llave
            storePassword = claveLlave
            keyAlias = "resonix"
            keyPassword = claveLlave
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (llave.exists() && claveLlave != null) {
                signingConfig = signingConfigs.getByName("propia")
            } else if (System.getenv("CI") != null) {
                throw GradleException("Falta la llave de firma: revisa los Secrets KEYSTORE_B64 y KEYSTORE_PASSWORD")
            }
        }
    }

    // El modelo se lee directo del APK, sin descomprimir
    androidResources { noCompress += "tflite" }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    testOptions { unitTests.isReturnDefaultValues = true }
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.ai.edge.litert:litert:1.0.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
}
