import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val signing = Properties().apply {
    rootProject.file("keystore/signing.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "app.latch"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "app.latch"
        minSdk = 29 // call screening for ordinary apps starts with Android 10
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    // Play Protect can refuse apps from outside the Play Store that ask for a lot, so there are builds that ask for less.
    flavorDimensions += "access"
    productFlavors {
        create("lite") { dimension = "access"; versionNameSuffix = "-lite" }
        create("calls") { dimension = "access"; versionNameSuffix = "-calls" }
        create("full") { dimension = "access" }
    }
    signingConfigs {
        if (signing.isNotEmpty()) create("release") {
            storeFile = rootProject.file("keystore/latch.jks")
            storePassword = signing.getProperty("password")
            keyAlias = "latch"
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    buildFeatures { compose = true; buildConfig = false }
    androidResources { localeFilters += "en" }
    packaging {
        resources {
            // Place and carrier names: keep the English tables only.
            excludes += languages.flatMap { l -> listOf("geocoding", "carrier").map { "/com/google/i18n/phonenumbers/$it/data/*_$l" } }
            excludes += listOf("/META-INF/*.version", "/META-INF/**/*.kotlin_module", "DebugProbesKt.bin", "/kotlin/**", "kotlin-tooling-metadata.json")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2"); it.maxHeapSize = "2g"; it.maxParallelForks = 3 }
    }
    lint { checkReleaseBuilds = false }
}

val languages get() = listOf("ar", "be", "bg", "bs", "cs", "de", "el", "es", "fa", "fi", "fr", "hr", "hu", "hy", "id", "it", "iw", "ja", "ko", "nl", "pl", "pt", "ro", "ru", "sq", "sr", "sv", "th", "tr", "uk", "vi", "zh", "zh_Hant")

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":engine"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.test)
    debugImplementation(libs.compose.test.manifest)
}
