plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

layout.buildDirectory.set(file("${System.getProperty("java.io.tmpdir")}/ruta-gradle-build"))

android {
    namespace = "dev.codesurgen.ruta"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.codesurgen.ruta"
        minSdk = 30
        targetSdk = 36
        versionCode = 125
        versionName = "1.1.0"
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile("AndroidManifest.xml")
            res.srcDirs("res")
            kotlin.srcDirs(".")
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
    }

    signingConfigs {
        create("release") {
            val ks = System.getenv("RUTA_KEYSTORE")?.takeIf { it.isNotBlank() }
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("RUTA_KEYSTORE_PASS")
                keyAlias = System.getenv("RUTA_KEY_ALIAS")
                keyPassword = System.getenv("RUTA_KEY_PASS") ?: System.getenv("RUTA_KEYSTORE_PASS")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val ks = System.getenv("RUTA_KEYSTORE")?.takeIf { it.isNotBlank() }
            if (ks != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    packaging {
        resources {
            excludes += listOf(
                "META-INF/*.kotlin_module",
                "META-INF/*.version",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "DebugProbesKt.bin",
                "kotlin/**"
            )
        }
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    exclude("tests/**", "build/**", "tools/**", "dist/**", ".gradle/**", "gradle/**")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.animation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
}
