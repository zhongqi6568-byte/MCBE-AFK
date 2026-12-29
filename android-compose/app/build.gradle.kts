plugins {
    id("com.android.application") version "9.3.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20"
}

android {
    namespace = "com.example.couitpl"
    compileSdk = 37
    }

    defaultConfig {
        applicationId = "com.be.afk"
        minSdk = 29
        targetSdk = 37
        versionCode = 87
        versionName = "0.9.75"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            // Minify disabled for now: MinecraftAuth/lenni pull in optional desktop/
            // JFX/reactor classes that trip R8 missing-class errors. R8 only trims
            // the package size, not runtime memory; re-enable once sign-in is verified.
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core:1.17.0")
    implementation("io.github.suqi8.coui.kmp:coui-ui-android:2.3.0")
    implementation("io.github.suqi8.coui.kmp:coui-preference-android:2.3.0")
    implementation("io.github.suqi8.coui.kmp:coui-blur-android:2.3.0")
    implementation("io.github.kyant0:backdrop:2.0.1")
    implementation("io.github.kyant0:shapes:1.2.1")

    // Microsoft / Xbox / Bedrock sign-in (MinecraftAuth, LGPL-3.0).
    // OAuth authorization-code flow approach referenced from LeviLauncher (Apache-2.0).
    // MinecraftAuth pulls lenni0451 commons httpclient/gson 1.9.2 and gson transitively.
    implementation("com.github.RaphiMC:MinecraftAuth:5.0.2")
    implementation("net.lenni0451.commons:httpclient:1.9.2")
    implementation("net.lenni0451.commons:gson:1.9.2")
}
