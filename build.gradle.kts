// Top-level build file. Plugins are declared here with "apply false" so every
// module uses the same versions; the app module applies the ones it needs.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
}
