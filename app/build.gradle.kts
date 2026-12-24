plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.androidharness.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.androidharness.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 16
        versionName = "1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    flavorDimensions += "distribution"

    productFlavors {
        create("ci") {
            dimension = "distribution"
            applicationId = "com.androidharness.app.ci"
            manifestPlaceholders["deepLinkScheme"] = "androidharness-ci"
            manifestPlaceholders["deepLinkHost"] = "mcp"
        }
    }

    signingConfigs {
        val envStoreFile = providers.environmentVariable("KEYSTORE_FILE").orNull
        val localStoreFile = rootProject.file("signing-keys/debug.keystore")
        val resolvedStoreFile = if (envStoreFile != null) {
            file(envStoreFile)        } else if (localStoreFile.exists()) {            localStoreFile        } else {
            rootProject.file("signing-keys/debug.keystore")
        }
        val resolvedStorePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
            ?: "if (resolvedStoreFile.exists())
                            "android" else null
        val resolvedKeyAlias = providers.environmentVariable("KEY_ALIAS").orNull
            ?: "androiddebugkey"
        val resolvedKeyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
            ?: resolvedStorePassword
        getByName("debug") {
            if (!resolvedStoreFile.exists()) {
                // Fall back to AGP's default debug signing when keystore is missing
                storeFile = null
                storePassword = null
                keyAlias = null
                keyPassword = null
                return@getByName
            }
            storeFile = resolvedStoreFile
            storePassword = resolvedStorePassword
            keyAlias = resolvedKeyAlias
            keyPassword = resolvedKeyPassword
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JV]_LO7
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/LICENSE.txt", "META-INF/NOTICE", "META-INF/NOTICE.txt")
        }
    }
}
