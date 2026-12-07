plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.arteuro.euroclutch"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.arteuro.euroclutch"
        minSdk = 26
        targetSdk = 34
        // Monte à chaque build GitHub : l'APK suivant peut toujours remplacer le précédent.
        versionCode = 100 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "0.3.1"
    }

    // Clé de signature fixe : sans elle, chaque build GitHub est signé avec une clé
    // différente et Android refuse la mise à jour (conflit avec l'ancienne version).
    signingConfigs {
        create("euro") {
            storeFile = file("euro-clutch.keystore")
            storePassword = "euroclutch"
            keyAlias = "euro"
            keyPassword = "euroclutch"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("euro")
        }
        getByName("release") {
            signingConfig = signingConfigs.getByName("euro")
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
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")
    implementation("androidx.media3:media3-transformer:1.4.1")
}
