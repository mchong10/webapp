import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    // AGP 9 includes Kotlin support, so there is no separate Kotlin plugin here.
    alias(libs.plugins.android.application)
}

// ---------------------------------------------------------------------------
// Settings that come from gradle.properties (or -Pname=value on the command line)
// ---------------------------------------------------------------------------
fun prop(name: String): String? = providers.gradleProperty(name).orNull

val defaultUrl = prop("defaultUrl") ?: "https://example.com"
val appName = prop("appName") ?: "Web Wrapper"
// Which CPU architectures to bundle, e.g. "arm64-v8a" or "arm64-v8a,x86_64".
val abis = (prop("abis") ?: "arm64-v8a").split(",").map { it.trim() }

// Signing secrets come from environment variables first (CI), then gradle
// properties (~/.gradle/gradle.properties on your machine). They are never
// stored in this repository.
fun secret(name: String): String? =
    providers.environmentVariable(name).orNull ?: prop(name)

val signingStorePath = secret("SIGNING_KEYSTORE_PATH")
val signingStorePassword = secret("SIGNING_KEYSTORE_PASSWORD")
val signingKeyAlias = secret("SIGNING_KEY_ALIAS")
val signingKeyPassword = secret("SIGNING_KEY_PASSWORD")
val hasSigning = listOf(signingStorePath, signingStorePassword, signingKeyAlias, signingKeyPassword)
    .all { !it.isNullOrBlank() }

android {
    namespace = "com.mchong.webwrapper"
    // GeckoView 162 requires compiling against API 37.2 or newer. compileSdk only decides
    // which APIs the code may use; targetSdk (below) decides how the app behaves at runtime.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // The static shortcut in res/xml/shortcuts.xml hard-codes this id.
        // If you change it here, change it there too.
        applicationId = "com.mchong.webwrapper"
        minSdk = 26
        targetSdk = 37
        versionCode = prop("versionCode")?.toInt() ?: 1
        versionName = prop("versionName") ?: "0.1.0"

        // Becomes BuildConfig.DEFAULT_URL in Kotlin. Escape quotes so the value stays valid Java.
        buildConfigField("String", "DEFAULT_URL", "\"${defaultUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        // Becomes @string/app_name (the launcher label).
        resValue("string", "app_name", appName)

        ndk { abiFilters += abis }
    }

    buildFeatures {
        buildConfig = true
        resValues = true // needed for the generated app_name string
    }

    signingConfigs {
        // Only created when all four secrets are present, so debug builds
        // (and local release builds) work without them.
        if (hasSigning) {
            create("release") {
                storeFile = file(signingStorePath!!)
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // GeckoView ships its own optimized code; shrinking gains little and adds risk.
            isMinifyEnabled = false
            // null (= unsigned APK) when no signing secrets are configured.
            signingConfig = signingConfigs.findByName("release")
        }
    }

    packaging {
        jniLibs {
            // Store native libraries compressed inside the APK. GeckoView's libxul.so is
            // ~150 MB, so this makes the APK to download much smaller.
            useLegacyPackaging = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.geckoview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.material)
    implementation(libs.androidx.window)
}
