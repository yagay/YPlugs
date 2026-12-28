plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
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
val common = (groovy.json.JsonSlurper().parse(rootProject.file("ycommon.lock.json")) as Map<*, *>)["version"] as String
dependencies {
    implementation(platform("com.yagay.ycommon:common-bom:$common"))
    implementation("com.yagay.ycommon:common-core")
    implementation("com.yagay.ycommon:common-compose")
    implementation("com.yagay.ycommon:common-hook-modern")
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
}
