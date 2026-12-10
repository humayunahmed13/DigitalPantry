plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.digitalpantry"
    compileSdk = 34
    defaultConfig { applicationId = "com.digitalpantry"; minSdk = 26; targetSdk = 34; versionCode = 3; versionName = "3.0" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    signingConfigs {
        // A fixed key so new versions install over old ones (no "App not installed").
        create("pantry") {
            storeFile = file("pantry.keystore")
            storePassword = "pantry123"
            keyAlias = "pantry"
            keyPassword = "pantry123"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("pantry") }
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
}
