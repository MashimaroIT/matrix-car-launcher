plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.puy.matrixcarlauncher"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.puy.matrixcarlauncher"
        minSdk = 24
        targetSdk = 34
        versionCode = 28
        versionName = "2.10.0"
    }

    val signingKeystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
    val signingStorePass = System.getenv("SIGNING_STORE_PASSWORD")
    val signingAlias = System.getenv("SIGNING_KEY_ALIAS")
    val signingKeyPass = System.getenv("SIGNING_KEY_PASSWORD")
    val hasCustomSigning = !signingKeystorePath.isNullOrBlank() &&
        file(signingKeystorePath).exists() &&
        !signingStorePass.isNullOrBlank() &&
        !signingAlias.isNullOrBlank() &&
        !signingKeyPass.isNullOrBlank()

    signingConfigs {
        if (hasCustomSigning) {
            create("persistent") {
                storeFile = file(signingKeystorePath!!)
                storePassword = signingStorePass
                keyAlias = signingAlias
                keyPassword = signingKeyPass
                storeType = "PKCS12"
            }
        }
    }

    flavorDimensions += "mediaMode"
    productFlavors {
        create("safe") {
            dimension = "mediaMode"
            resValue("string", "app_name", "Matrix Car HUD")
        }
        create("fullMedia") {
            dimension = "mediaMode"
            applicationIdSuffix = ".fullmedia"
            resValue("string", "app_name", "Matrix Car HUD+")
        }
    }

    buildTypes {
        getByName("debug") {
            if (hasCustomSigning) {
                signingConfig = signingConfigs.getByName("persistent")
            }
        }
        release {
            if (hasCustomSigning) {
                signingConfig = signingConfigs.getByName("persistent")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.recyclerview)
}
