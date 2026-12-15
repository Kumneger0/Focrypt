plugins {
    id("com.android.application")
}

android {
    namespace = "com.focrypt.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    val appVersionName = (project.findProperty("versionName") as String?)
        ?.takeIf { it.isNotBlank() }
        ?: "0.1.0"
    val appVersionCode = (project.findProperty("versionCode") as String?)
        ?.toIntOrNull()
        ?: 1

    defaultConfig {
        applicationId = "com.focrypt.app"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    val releaseKeystorePath = System.getenv("KEYSTORE_PATH").orEmpty()
    val releaseKeystorePassword = System.getenv("KEYSTORE_PASSWORD").orEmpty()
    val releaseKeyAlias = System.getenv("KEY_ALIAS").orEmpty()
    val releaseKeyPassword = System.getenv("KEY_PASSWORD").orEmpty()
    val hasReleaseSigning = releaseKeystorePath.isNotBlank() &&
        file(releaseKeystorePath).exists() &&
        releaseKeystorePassword.isNotBlank() &&
        releaseKeyAlias.isNotBlank() &&
        releaseKeyPassword.isNotBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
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
            // Signed with debug key when no release keystore env vars are set so local ADB / CI
            // builds work out of the box. Configure repository signing secrets for public releases.
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
