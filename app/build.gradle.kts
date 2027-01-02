plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val build = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
// The permanent key: the workflow puts the file's path here for main builds. Without it the build is signed with a throwaway key.
val keyFile: String? = System.getenv("PAALAM_KEYSTORE")?.takeIf { it.isNotEmpty() }

android {
    namespace = "com.bspblueprint.paalam"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bspblueprint.paalam"
        minSdk = 26
        targetSdk = 35
        versionCode = build
        versionName = "1.0.$build"
        buildConfigField("String", "REPO", "\"${System.getenv("GITHUB_REPOSITORY") ?: "bspblueprint/paalam"}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keyFile != null) create("fixed") {
            storeFile = file(keyFile)
            storeType = "PKCS12"
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "paalam"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (keyFile != null) "fixed" else "debug")
        }
    }

    sourceSets.getByName("main").java.srcDir("../ui/src/main/kotlin")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.10" }
    packaging { resources.excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES", "/META-INF/INDEX.LIST", "/META-INF/versions/**", "/META-INF/LICENSE*", "/META-INF/NOTICE*") }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2023.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.slf4j:slf4j-nop:1.7.36")
    // The video player, and the converter that makes videos smaller with the phone's own video chip.
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-transformer:1.5.1")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
}
