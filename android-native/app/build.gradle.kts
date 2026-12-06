plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val configuredSupabaseUrl = System.getenv("CHITCHAT_SUPABASE_URL")?.trim()?.trimEnd('/')
// A localhost URL cannot work on a tester's phone. Only accept HTTPS endpoints.
val supabaseUrl = configuredSupabaseUrl?.takeIf {
    it.startsWith("https://", ignoreCase = true) &&
        !it.contains("localhost", ignoreCase = true) &&
        !it.contains("127.0.0.1") &&
        !it.contains("10.0.2.2")
} ?: "https://kwaysvwqssqjlvcpamhh.supabase.co"
val supabaseKey = System.getenv("CHITCHAT_SUPABASE_PUBLISHABLE_KEY")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "sb_publishable_XU18u2E5oTIsIMXACIPvIQ_Fbwx_6cK"

android {
    namespace = "app.chitchat.mobile"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.chitchat.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "1.0.1"

        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"$supabaseKey\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.webkit:webkit:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    implementation("io.ktor:ktor-client-core:3.0.3")
    implementation("io.ktor:ktor-client-android:3.0.3")
    implementation("io.ktor:ktor-client-websockets:3.0.3")
    implementation("io.ktor:ktor-client-content-negotiation:3.0.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.0.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
