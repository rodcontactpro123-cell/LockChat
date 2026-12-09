plugins { alias(libs.plugins.android.library); alias(libs.plugins.kotlin.android) }
android {
    namespace = "app.lockchat.crypto"; compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
}
dependencies {
    api(libs.libsignal.android)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.libsignal.client.jvm)   // desktop natives so libsignal runs in plain JVM unit tests
}
android { testOptions { unitTests.isReturnDefaultValues = true } }
