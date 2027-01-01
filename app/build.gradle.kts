import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val signingProperties = Properties().apply {
    val file = rootProject.file("signing/keystore.properties")
    if (file.exists()) file.inputStream().use(::load)
}

android {
    namespace = "app.offlineothello"
    compileSdk = 37
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "app.offlineothello"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "1.2.1"
        // Bumped with the version for each release, so About shows the day it shipped rather than the
        // day it was compiled, and the same source always builds the same app.
        buildConfigField("String", "RELEASE_DATE", "\"2026-12-31\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            if (!signingProperties.isEmpty) {
                storeFile = rootProject.file(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Test builds install beside the real app, so a device test run never replaces its saved games.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        noCompress += "dat"
    }

    sourceSets {
        // The labelled photos and fixtures that the unit tests share with the tests run on a phone.
        getByName("test").kotlin.directories.add("src/sharedTest/java")
        getByName("androidTest") {
            kotlin.directories.add("src/sharedTest/java")
            resources.directories.add("src/test/resources")
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Slow engine tournaments only run when asked, as with -Pofflineothello.ladder=true (see LevelLadderTest).
        unitTests.all { test ->
            project.properties.filterKeys { it.startsWith("offlineothello.") }
                .forEach { (key, value) -> test.systemProperty(key, value.toString()) }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    testImplementation(composeBom)
    debugImplementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    // The in-app camera for reading a board from a photo.
    implementation("androidx.camera:camera-camera2:1.5.3")
    implementation("androidx.camera:camera-lifecycle:1.5.3")
    implementation("androidx.camera:camera-view:1.5.3") {
        // Listed as requirements but used by none of its classes. They only add dead weight, and an
        // androidx.fragment old enough for Google Play to warn about.
        exclude(group = "androidx.appcompat")
        exclude(group = "androidx.fragment")
    }

    // Finding the discs of a board in a photo (pure Java, Apache 2.0).
    implementation("org.boofcv:boofcv-feature:1.6.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("junit:junit:4.13.2")
}
