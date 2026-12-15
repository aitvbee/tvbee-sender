import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

val analyticsProps = Properties().apply {
    val f = rootProject.file("analytics.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.tvbee"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.tvbee.send"
        minSdk = 19
        targetSdk = 34
        versionCode = 10
        versionName = "1.0.0"
        val server = (project.findProperty("tvbee.server") as String?) ?: "https://send.tvbee.im"
        val backupServers = (project.findProperty("tvbee.backupServers") as String?) ?: "https://send-api.tvbee.net,https://send.tvbee.net"
        val umengKey = (project.findProperty("tvbee.umengKey") as String?)
            ?: System.getenv("TVBEE_UMENG_APP_KEY")
            ?: analyticsProps.getProperty("umengAppKey")
            ?: ""
        val umengChannel = (project.findProperty("tvbee.channel") as String?)
            ?: System.getenv("TVBEE_UMENG_CHANNEL")
            ?: analyticsProps.getProperty("umengChannel")
            ?: "official"
        buildConfigField("String", "DEFAULT_SERVER", "\"$server\"")
        buildConfigField("String", "BACKUP_SERVERS", "\"$backupServers\"")
        buildConfigField("String", "UMENG_APP_KEY", "\"$umengKey\"")
        buildConfigField("String", "UMENG_CHANNEL", "\"$umengChannel\"")
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("TVBEE_KEYSTORE_PATH") ?: keystoreProps.getProperty("storeFile")
            val ksPass = System.getenv("TVBEE_STORE_PASSWORD") ?: keystoreProps.getProperty("storePassword")
            val alias = System.getenv("TVBEE_KEY_ALIAS") ?: keystoreProps.getProperty("keyAlias")
            val kPass = System.getenv("TVBEE_KEY_PASSWORD") ?: keystoreProps.getProperty("keyPassword")
            if (!ksPath.isNullOrBlank()) {
                storeFile = rootProject.file(ksPath)
                storePassword = ksPass
                keyAlias = alias
                keyPassword = kPass
            }
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.umeng.umsdk:common:10.0.2")
    implementation("com.umeng.umsdk:asms:1.8.7.2")
    implementation("com.umeng.umsdk:apm:2.1.0")
}
