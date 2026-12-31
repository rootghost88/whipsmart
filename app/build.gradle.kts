plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "net.derekmacdonald.whipsmart"
    compileSdk = 37
    compileSdkMinor = 2
    defaultConfig {
        applicationId = "net.derekmacdonald.whipsmart"
        minSdk = 33
        targetSdk = 36
        versionCode = 10
        versionName = "1.0"
    }
    buildFeatures { compose = true }
    // The key every Whipsmart build has been signed with (copied from the SDK's debug key, so updates keep
    // installing over the top). Keep signing/whipsmart.keystore backed up: without it, updates need an uninstall.
    signingConfigs {
        create("whip") {
            storeFile = rootProject.file("signing/whipsmart.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release { isMinifyEnabled = true; isShrinkResources = true; signingConfig = signingConfigs.getByName("whip") }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.palette:palette-ktx:1.1.0")
    implementation("androidx.window:window:1.5.1")
}
