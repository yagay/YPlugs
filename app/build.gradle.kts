plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.yagay.ycommon.android") version "1.0.0-rc.4"
}
android {
    namespace = "com.yagay.yplugs"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.yagay.yplugs"
        minSdk = 31
        targetSdk = 37
        versionCode = 2
        versionName = "1.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
dependencies {
    testImplementation("junit:junit:4.13.2")
}
