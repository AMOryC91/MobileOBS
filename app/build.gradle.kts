plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}
android {
    namespace = "com.mobileobs.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.mobileobs.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 31
        versionName = "0.14.0"
    }
    // Постоянный ключ: обновления ставятся поверх. Не удалять и не заменять.
    signingConfigs {
        getByName("debug") {
            storeFile = file("mobileobs.keystore")
            storePassword = "mobileobs"
            keyAlias = "mobileobs"
            keyPassword = "mobileobs"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
}
dependencies {
    implementation(project(":core"))
    implementation(project(":domain"))
    implementation(project(":data"))
    implementation(project(":media"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.navigation:navigation-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")
    implementation("com.google.dagger:hilt-android:2.57")
    ksp("com.google.dagger:hilt-compiler:2.57")
}
