import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Built-in server config. Set TURBOFEX_BUILTIN_CONF as a project secret
// (the text of phone.conf, or its base64). It is never written to source.
fun builtinConf(): String {
    val raw = System.getenv("TURBOFEX_BUILTIN_CONF")?.trim().orEmpty()
    if (raw.isEmpty()) return ""
    if (raw.contains("PrivateKey", ignoreCase = true)) return raw
    return try {
        String(Base64.getMimeDecoder().decode(raw), Charsets.UTF_8).trim()
    } catch (e: Exception) {
        ""
    }
}

fun kotlinString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "\\n") + "\""

val builtinConfig = builtinConf()

android {
    namespace = "com.turbofex.vpn"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.turbofex.vpn"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"
        buildConfigField("String", "BUILTIN_CONF", kotlinString(builtinConfig))
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/turbofex-release.jks")
            storePassword = "turbofex2026"
            keyAlias = "turbofex"
            keyPassword = "turbofex2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("com.wireguard.android:tunnel:1.0.20260102")
}

tasks.matching { it.name.contains("Release") }.configureEach {
    doFirst {
        if (builtinConfig.isEmpty()) {
            logger.lifecycle("TURBOFEX_BUILTIN_CONF is not set: building without a built-in server.")
        } else {
            logger.lifecycle("TURBOFEX_BUILTIN_CONF is set: building with the built-in server.")
        }
    }
}
