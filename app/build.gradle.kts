import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Release signing lives OUTSIDE the repo (the keystore must never be committed).
// Point at it from the gitignored local.properties:
//   signing.properties=D:/dumix/.sustech-mobile/signing/keystore.properties
// Missing file ⇒ the release build stays unsigned, so a fresh clone still builds.
val signingProps: Properties? =
    run {
        val pointer =
            rootProject.file("local.properties")
                .takeIf { it.exists() }
                ?.let { file ->
                    Properties().apply { file.inputStream().use { load(it) } }
                        .getProperty("signing.properties")
                }
        pointer?.let { path -> File(path).takeIf { it.exists() } }
            ?.let { file -> Properties().apply { file.inputStream().use { load(it) } } }
    }

// The server the app defaults to. Override for off-campus testing:
//   ./gradlew assembleDebug -PserverUrl=http://10.0.2.2:8080
val defaultServerUrl: String =
    (
        project.findProperty("serverUrl")?.toString()
            ?: project.findProperty("pmsBaseUrl")?.toString()
            ?: "https://pms.sustech.edu.cn"
        ).trim()

android {
    namespace = "edu.sustech.mobile"
    compileSdk = 34

    defaultConfig {
        applicationId = "edu.sustech.mobile"
        minSdk = 26
        targetSdk = 34
        versionCode = 61
        versionName = "0.3.33-dev.3"
        testInstrumentationRunner = "edu.sustech.mobile.ShareFlowCheck"
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"$defaultServerUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    testBuildType = "release"

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the out-of-repo keystore when it is configured; stays
            // unsigned (as before) on a machine that has no signing.properties.
            signingProps?.let { props ->
                signingConfigs.create("release") {
                    storeFile = File(props.getProperty("storeFile"))
                    storePassword = props.getProperty("storePassword")
                    keyAlias = props.getProperty("keyAlias")
                    keyPassword = props.getProperty("keyPassword")
                }
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }
}

dependencies {
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.24.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")

    // 原生生成二维码（校园卡）
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
