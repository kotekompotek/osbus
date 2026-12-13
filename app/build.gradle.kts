import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val versionPropsFile = file("version.properties")
val versionProps = Properties()
if (versionPropsFile.exists()) {
    versionProps.load(FileInputStream(versionPropsFile))
}
val versionCodeV = System.getenv("OSBUS_VERSION_CODE")?.toIntOrNull()
    ?: (versionProps.getProperty("versionCode") ?: "1").toIntOrNull() ?: 1
val versionNameV = System.getenv("OSBUS_VERSION_NAME")
    ?: versionProps.getProperty("versionName") ?: "1.0"

val signingProps = Properties()
val signingPropsFile = File(System.getProperty("user.home"), ".osbus/signing.properties")
if (signingPropsFile.exists()) signingProps.load(FileInputStream(signingPropsFile))
val signStorePath = System.getenv("SIGNING_KEYSTORE") ?: signingProps.getProperty("storeFile")
val signStorePassword = System.getenv("SIGNING_STORE_PASSWORD") ?: signingProps.getProperty("storePassword")
val signKeyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: signingProps.getProperty("keyAlias")
val signKeyPassword = System.getenv("SIGNING_KEY_PASSWORD") ?: signingProps.getProperty("keyPassword")
val hasReleaseSigning = !signStorePath.isNullOrBlank() && !signStorePassword.isNullOrBlank() &&
    !signKeyAlias.isNullOrBlank() && !signKeyPassword.isNullOrBlank()

android {
    namespace = "com.kotekompotek.osbus"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.kotekompotek.osbus"
        minSdk = 24
        targetSdk = 34
        versionCode = versionCodeV
        versionName = versionNameV
        buildConfigField("int", "VERSION_CODE", versionCodeV.toString())
        buildConfigField("String", "VERSION_NAME", "\"$versionNameV\"")
        buildConfigField("String", "UPDATE_REPOSITORY", "\"kotekompotek/osbus\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("osbus") {
                storeFile = file(signStorePath!!)
                storePassword = signStorePassword!!
                keyAlias = signKeyAlias!!
                keyPassword = signKeyPassword!!
            }
        }
    }

    buildTypes {
        debug {
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("osbus")
        }
        release {
            isMinifyEnabled = false
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("osbus")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.11.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    implementation("androidx.core:core-ktx:1.13.1")

    // Splash screen
    implementation("androidx.core:core-splashscreen:1.0.1")

    // osmdroid
    implementation("org.osmdroid:osmdroid-android:6.1.20")


    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Kotlin coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

val telegramBotToken = System.getenv("OSBUS_TELEGRAM_BOT_TOKEN").orEmpty()
val telegramChatId = System.getenv("OSBUS_TELEGRAM_CHAT_ID").orEmpty()
if (telegramBotToken.isNotBlank() && telegramChatId.isNotBlank()) {
    tasks.register<Exec>("sendApk") {
        description = "Clean build debug APK then send to Telegram"
        group = "publishing"
        dependsOn("clean")
        dependsOn("assembleDebug")
        commandLine(
            "cmd", "/c", "curl", "-s", "-X", "POST",
            "https://api.telegram.org/bot$telegramBotToken/sendDocument",
            "-F", "chat_id=$telegramChatId",
            "-F", "document=@${project.layout.buildDirectory.get().asFile.absolutePath}/outputs/apk/debug/app-debug.apk",
            "-F", "caption=OSBus debug build",
        )
    }
}
