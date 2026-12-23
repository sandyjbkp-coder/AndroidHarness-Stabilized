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
        // Single stable signing identity for local and CI builds.
        // Resolution order:
        //   1. KEYSTORE_FILE / ANDROID_KEYSTORE_FILE env (CI decodes the
        //      keystore from the KEYSTORE_BASE64 secret to this path)
        //   2. signing-keys/debug.keystore in the project root (local dev;
        //      gitignored, never committed)
        // Credentials come from KEYSTORE_PASSWORD / KEY_PASSWORD / KEY_ALIAS
        // (or ANDROID_* equivalents) in CI, and default to the well-known
        // Android debug identity when the local keystore file is present.
        // Missing file or credentials fail the build immediately instead of
        // silently falling back to a machine-specific debug keystore.
        val signingEnvProps = providers.gradleProperty("signing").orNull?.let { raw ->
            raw.split(",").mapNotNull { part ->
                val kv = part.split("=", limit = 2)
                if (kv.size == 2) kv[0].trim() to kv[1].trim() else null
            }.toMap()
        } ?: emptyMap()
        fun signingCredential(vararg names: String): String? {
            for (name in names) {
                val fromProp = signingEnvProps[name]
                if (!fromProp.isNullOrBlank()) return fromProp
                val fromEnv = providers.environmentVariable(name).orNull
                if (!fromEnv.isNullOrBlank()) return fromEnv
            }
            return null
        }

        getByName("debug") {
            val envStoreFile = signingCredential("KEYSTORE_FILE", "ANDROID_KEYSTORE_FILE")
            val localStoreFile = rootProject.file("signing-keys/debug.keystore")
            val resolvedStoreFile = if (!envStoreFile.isNullOrBlank()) {
                file(envStoreFile)
            } else if (localStoreFile.exists()) {
                localStoreFile
            } else {
                rootProject.file("signing-keys/debug.keystore")
            }
            val resolvedStorePassword = signingCredential("KEYSTORE_PASSWORD", "ANDROID_KEYSTORE_PASSWORD")
                ?: if (resolvedStoreFile.exists()) "android" else null
            val resolvedKeyAlias = signingCredential("KEY_ALIAS", "ANDROID_KEY_ALIAS")
                ?: "androiddebugkey"
            val resolvedKeyPassword = signingCredential("KEY_PASSWORD", "ANDROID_KEY_PASSWORD")
                ?: resolvedStorePassword

            if (!resolvedStoreFile.exists()) {
                throw GradleException(
                    "Stable signing keystore not found at ${resolvedStoreFile.absolutePath}. " +
                        "Place signing-keys/debug.keystore locally or set KEYSTORE_FILE " +
                        "(CI decodes it from the KEYSTORE_BASE64 secret). " +
                        "Refusing to fall back to the machine-specific debug keystore."
                )
            }
            if (resolvedStorePassword.isNullOrBlank() || resolvedKeyPassword.isNullOrBlank() || resolvedKeyAlias.isBlank()) {
                throw GradleException(
                    "Missing signing credentials. Set KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD " +
                        "in the environment (CI: GitHub Actions secrets)."
                )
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
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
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

// AGP's own tooling drags in old copies of libraries we never ship. The Unified
// Test Platform pulls gRPC's netty 4.1.93/4.1.110, and the lint tool carries
// AGP's crypto, HTTP and XML jars. All of these configurations exist to run the
// build or tests, never to build the APK, so lifting them here touches nothing
// the app ships. Each group moves together on purpose: mixing 4.1.x netty
// modules across a version boundary breaks at runtime.
configurations.configureEach {
    if (name.startsWith("unified-test-platform") || name == "androidLintTool") {
        resolutionStrategy.eachDependency {
            when {
                requested.group == "io.netty" -> useVersion("4.1.137.Final")
                requested.group == "org.bouncycastle" -> useVersion("1.85")
                requested.name == "httpclient" -> useVersion("4.5.14")
                requested.name == "commons-lang3" -> useVersion("3.18.0")
            }
        }
    }
}

configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-core:1.9.0")
        force("org.jetbrains.kotlinx:kotlinx-serialization-core-jvm:1.9.0")
    }
}

dependencies {
    ksp(libs.room.compiler)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.navigation.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime.ktx)
    implementation(libs.documentfile)
    // Custom Tabs for the MCP OAuth authorize screen.
    implementation(libs.browser)
    // WebViewAssetLoader: serves workspace files to the agent browser over a
    // stable https origin without any sockets.
    implementation(libs.webkit)
    implementation(libs.security.crypto)
    implementation(libs.biometric)
    implementation(libs.fragment.ktx)

    implementation("com.github.mwiede:jsch:2.28.7")
    // Ed25519 SSH keys on Android versions without a matching platform provider.
    implementation("org.bouncycastle:bcprov-jdk18on:1.85")
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coroutines.android)
    implementation(libs.commons.compress)
    implementation(libs.xz)
    // In-app code editor (gutter, undo/redo, search engine) for the file manager.
    implementation(libs.sora.editor)

    testImplementation(libs.junit)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.runner)
    testImplementation(libs.androidx.test.ext.junit)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
