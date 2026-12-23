plugins { id("com.android.application") }
android {
    namespace = "com.thegaultfamily.openbotglasses"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.thegaultfamily.openbotglasses.listener"
        minSdk = 31
        targetSdk = 36
        versionCode = 10
        versionName = "0.3.0-preview"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies {
    implementation("com.macedonga.visor:kit:0.1.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
