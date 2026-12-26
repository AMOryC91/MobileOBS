plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}
android { namespace = "com.mobileobs.media" }
dependencies {
    implementation(project(":domain"))
    implementation(project(":native"))
    implementation("javax.inject:javax.inject:1")
}
