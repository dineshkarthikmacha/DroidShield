import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val supabaseLocalProperties = Properties().apply {
    listOf("../local.properties", "local.properties")
        .map(rootProject::file)
        .forEach { localPropertiesFile ->
            if (localPropertiesFile.isFile) localPropertiesFile.inputStream().use(::load)
        }
}

fun localSecret(name: String): String =
    sequenceOf(
        supabaseLocalProperties.getProperty(name),
        providers.gradleProperty(name).orNull,
        System.getenv(name),
    )
        .map { it.orEmpty().trim().trim('"', '\'').trim() }
        .firstOrNull { it.isNotBlank() }
        .orEmpty()

fun String.asBuildConfigString(): String =
    "\"${replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")}\""

val supabaseUrl = localSecret("SUPABASE_URL")
val supabasePublishableKey = localSecret("SUPABASE_PUBLISHABLE_KEY")
require(
    supabasePublishableKey.isEmpty() ||
        (!supabasePublishableKey.startsWith("sb_secret_", ignoreCase = true) &&
            !supabasePublishableKey.startsWith("eyJ")),
) {
    "SECURITY ERROR: SUPABASE_PUBLISHABLE_KEY must be a publishable key, not a Supabase secret or service_role key."
}

android {
    namespace = "com.droidshield.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.droidshield.app"
        minSdk = 33 // project requirement: Android 13 and newer
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SUPABASE_URL", supabaseUrl.asBuildConfigString())
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", supabasePublishableKey.asBuildConfigString())
    }

    // Release signing is configured only when the owner supplies a keystore through Gradle
    // properties or environment variables. No credentials are stored in the repository.
    val releaseKeystorePath = (findProperty("DROIDSHIELD_KEYSTORE_PATH") as String?)
        ?: System.getenv("DROIDSHIELD_KEYSTORE_PATH")
    val hasReleaseSigning = releaseKeystorePath != null && file(releaseKeystorePath).exists()
    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = (findProperty("DROIDSHIELD_KEYSTORE_PASSWORD") as String?)
                    ?: System.getenv("DROIDSHIELD_KEYSTORE_PASSWORD")
                keyAlias = (findProperty("DROIDSHIELD_KEY_ALIAS") as String?)
                    ?: System.getenv("DROIDSHIELD_KEY_ALIAS")
                keyPassword = (findProperty("DROIDSHIELD_KEY_PASSWORD") as String?)
                    ?: System.getenv("DROIDSHIELD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(project(":security"))
    implementation(project(":location"))
    implementation(project(":notifications"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.osmdroid.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.espresso.core)
}
