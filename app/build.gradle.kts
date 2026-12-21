// Copyright (c) 2018-2026 eAbhiSoft — Abhinav Jha (aBITnav)
// Licensed under the eAbhiSoft Public License v1.0 (EASL-1.0)
// SPDX-License-Identifier: LicenseRef-EASL-1.0
// https://eabhisoft.github.io/eAbhiSoft/license.html

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.airgames"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.airgames"
        minSdk = 26
        targetSdk = 34
        versionCode = 9
        versionName = "4.2.0"
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    signingConfigs {
        create("release") {
            // Hobby sideload key, committed so local + CI builds can upgrade each other.
            // Replace with a secret-backed key before any Play Store release.
            storeFile = file("../keystore/airgames.jks")
            storePassword = "airgames"
            keyAlias = "airgames"
            keyPassword = "airgames"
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

    packaging {
        resources {
            excludes += listOf("META-INF/*.version", "META-INF/*.kotlin_module", "kotlin/**", "DebugProbesKt.bin")
        }
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

val testShimOutDir = layout.buildDirectory.dir("test-shims")
val compileTestShims = tasks.register<JavaCompile>("compileTestShims") {
    source(fileTree("src/testShim/java"))
    destinationDirectory.set(testShimOutDir)
    classpath = files(androidComponents.sdkComponents.bootClasspath)
    sourceCompatibility = "17"
    targetCompatibility = "17"
    options.compilerArgs.add("-Xlint:none")
}

tasks.withType<Test>().configureEach {
    dependsOn(compileTestShims)
    inputs.dir(testShimOutDir)
    doFirst {
        classpath = files(testShimOutDir) + classpath
    }
}
