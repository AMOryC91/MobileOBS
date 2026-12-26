plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.mobileobs.core"
    buildFeatures { compose = true }
}
dependencies {
    api(platform("androidx.compose:compose-bom:2025.06.01"))
    api("androidx.compose.material3:material3")
    api("androidx.compose.ui:ui")
}
