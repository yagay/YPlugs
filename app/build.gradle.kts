plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.yagay.ycommon.android") version "1.0.0-rc.40"
}
val sdkVersion = (groovy.json.JsonSlurper().parse(rootProject.file("ycommon.lock.json")) as Map<*, *>)["version"] as String
android {
    namespace = "com.yagay.yplugs"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.yagay.yplugs"
        minSdk = 31
        targetSdk = 37
        versionCode = 35
        versionName = "1.10.5"
        buildConfigField("String", "YCOMMON_SDK_VERSION", "\"$sdkVersion\"")
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}
dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    testImplementation("junit:junit:4.13.2")
}
