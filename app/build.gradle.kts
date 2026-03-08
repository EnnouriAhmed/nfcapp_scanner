plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.edn.nfcapp"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.edn.nfcapp"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
}

dependencies {
    implementation(libs.androidX.core.ktx)
    implementation(libs.androidX.appcompat)
    implementation(libs.google.material)
    implementation(libs.androidX.activity.ktx)
    implementation(libs.androidX.constraintlayout)
}
