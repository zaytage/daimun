plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Version and build number come from the release (mac/Info.plist), passed in by the GitHub build.
val daimunVersion = (project.findProperty("daimunVersion") as String?) ?: "0.0.0"
val daimunBuild = ((project.findProperty("daimunBuild") as String?) ?: "1").toInt()

android {
    namespace = "app.daimun.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.daimun.android"
        minSdk = 24
        targetSdk = 34
        versionCode = daimunBuild
        versionName = daimunVersion
        buildConfigField("int", "DAIMUN_BUILD", daimunBuild.toString())
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("DAIMUN_KEYSTORE")
            if (ks != null) {
                storeFile = file(ks)
                storeType = "pkcs12"
                storePassword = System.getenv("DAIMUN_KEYSTORE_PASSWORD")
                keyAlias = "daimun"
                keyPassword = System.getenv("DAIMUN_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (System.getenv("DAIMUN_KEYSTORE") != null) "release" else "debug")
        }
    }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    androidResources { noCompress += listOf("mp4", "wav") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.webkit:webkit:1.12.1")
}
