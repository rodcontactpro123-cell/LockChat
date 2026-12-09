import java.util.Properties

plugins {
    alias(libs.plugins.android.application); alias(libs.plugins.kotlin.android); alias(libs.plugins.kotlin.compose)
}
// Config comes from local.properties or environment (CI secrets). The anon key is public by design; NEVER put the service-role key here.
val local = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load) }
fun cfg(k: String) = (System.getenv(k) ?: local.getProperty(k) ?: "").replace("\"", "")

android {
    namespace = "app.lockchat"; compileSdk = 35
    defaultConfig {
        applicationId = "app.lockchat"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "0.1.0-phase1"
        buildConfigField("String", "SUPABASE_URL", "\"${cfg("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"${cfg("SUPABASE_ANON_KEY")}\"")
        buildConfigField("String", "CREATOR_CONTACT_URL", "\"${cfg("CREATOR_CONTACT_URL")}\"")   // e.g. mailto:you@example.com or https://t.me/you
        buildConfigField("String", "EMAIL_DOMAIN", "\"${cfg("SYNTHETIC_EMAIL_DOMAIN").ifEmpty { "lockchat.invalid" }}\"")
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    packaging { resources { excludes += setOf("libsignal_jni*.dylib", "signal_jni*.dll", "META-INF/{AL2.0,LGPL2.1}") } }
}
dependencies {
    implementation(project(":core:data"))
    implementation(platform(libs.compose.bom)); implementation(libs.compose.ui); implementation(libs.compose.material3)
    implementation(libs.activity.compose); implementation(libs.core.ktx)
    implementation(libs.compose.icons.extended)
}
