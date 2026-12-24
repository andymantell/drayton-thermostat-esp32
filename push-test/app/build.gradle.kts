plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "io.github.andymantell.thermostat.pushtest"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "io.github.andymantell.thermostat.pushtest"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1"
        // The public half of the signing key. The private half must never be in the app or the repo.
        buildConfigField(
            "String",
            "VAPID_PUBLIC_KEY",
            "\"BII8h-m0ellf-aSHAUtMvKljB2Cw38L8wDF1ck_6JoIqr-5pWy3tGLeX2UP3Bq4877VcVZKFstTvcl3Rlk2Fiww\"",
        )
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.systemProperty("screenshots", providers.gradleProperty("screenshots").getOrElse(""))
            }
        }
    }
}

dependencies {
    implementation(libs.unifiedpush.connector)
    implementation(libs.unifiedpush.embedded.fcm)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
