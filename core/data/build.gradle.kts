plugins { alias(libs.plugins.android.library); alias(libs.plugins.kotlin.android); alias(libs.plugins.kotlin.serialization) }
android {
    namespace = "app.lockchat.data"; compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
}
dependencies {
    api(project(":core:crypto"))
    api(platform(libs.supabase.bom))
    api(libs.supabase.auth); api(libs.supabase.postgrest); api(libs.supabase.realtime)
    api(libs.supabase.storage); api(libs.supabase.functions)
    implementation(libs.ktor.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.libsignal.client.jvm)
    testImplementation(libs.coroutines.test)
}
android { testOptions { unitTests.isReturnDefaultValues = true } }
