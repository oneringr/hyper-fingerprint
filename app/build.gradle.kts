import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

abstract class BuildTime : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)
        .withZone(ZoneId.of("Asia/Shanghai"))
        .format(Instant.now())
}

val buildTime = providers.of(BuildTime::class.java) {}
val localSigningDir = providers.fileContents(rootProject.layout.projectDirectory.file("signing-dir.local"))
    .asText.map(String::trim).filter(String::isNotEmpty)
val signingDir = providers.environmentVariable("HYPER_FINGERPRINT_SIGNING_DIR")
    .orElse(localSigningDir).orElse("signing").map { rootProject.file(it) }
val signingProperties = Properties().apply {
    val config = signingDir.get().resolve("config.txt")
    if (config.isFile) config.inputStream().use(::load)
}

android {
    namespace = "top.onering.hyperfingerprint"
    ndkVersion = "27.3.13750724"
    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
    }
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "top.onering.hyperfingerprint"
        minSdk = 34
        targetSdk = 37
        versionCode = 25
        versionName = "2.1.4"
        buildConfigField("String", "BUILD_TIME", "\"${buildTime.get()}\"")
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    signingConfigs {
        create("release") {
            storeFile = signingDir.get().resolve("sign-key.jks")
            storePassword = signingProperties.getProperty("storePassword")
            keyAlias = signingProperties.getProperty("keyAlias")
            keyPassword = signingProperties.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
}

dependencies {
    compileOnly("io.github.libxposed:api:102.0.0")
    implementation("io.github.libxposed:service:102.0.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-rc04")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:0.9.5-rc04")
    implementation("top.yukonga.miuix.kmp:miuix-preference-android:0.9.5-rc04")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-android:0.9.5-rc04")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
