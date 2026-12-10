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
        versionCode = 7
        versionName = "2.0.1"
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
        release {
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
