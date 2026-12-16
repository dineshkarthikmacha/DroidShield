import java.util.Properties

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

val supabaseLocalProperties = Properties().apply {
    listOf("../local.properties", "local.properties")
        .map(rootProject::file)
        .forEach { localPropertiesFile ->
            if (localPropertiesFile.isFile) localPropertiesFile.inputStream().use(::load)
        }
}

fun localSecret(name: String): String =
    supabaseLocalProperties.getProperty(name)
        ?: (findProperty(name) as String?)
        ?: System.getenv(name)
        ?: ""

val supabasePublishableKey = localSecret("SUPABASE_PUBLISHABLE_KEY")
require(!supabasePublishableKey.startsWith("sb_secret_", ignoreCase = true)) {
    "SUPABASE_PUBLISHABLE_KEY must not contain a Supabase secret key."
}

android {
    namespace = "com.droidshield.data"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
        buildConfigField("String", "SUPABASE_URL", "\"${localSecret("SUPABASE_URL").replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${supabasePublishableKey.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)

    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.realtime)
    implementation(libs.supabase.storage)
    implementation(libs.supabase.functions)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}
