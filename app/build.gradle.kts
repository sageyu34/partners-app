plugins {
    id("com.android.application")
}

android {
    namespace = "online.partners.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "online.partners.app"
        minSdk = 26
        targetSdk = 35
        // Every release needs a higher versionCode than the one before (CI passes it in; see README).
        versionCode = (System.getenv("VERSION_CODE") ?: "2").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "1.1"

        // The one link the app wraps. Use the site's direct address here if the short link ever shows an interstitial.
        buildConfigField("String", "START_URL", "\"https://partnersonline.sageyuria.workers.dev\"")
        // The real host the short link redirects to (e.g. "partners-xyz.netlify.app"). Setting it lets room invite
        // links to the site open inside this app. Leave as is to skip that.
        manifestPlaceholders["siteHost"] = "partnersonline.sageyuria.workers.dev"
    }

    buildFeatures {
        buildConfig = true
    }

    // Updates only install over the app if every release is signed with the SAME key. CI supplies it from secrets;
    // without one the debug key is used (fine for a first try, but then each build must be uninstalled first).
    signingConfigs {
        create("release") {
            val keystore = System.getenv("KEYSTORE_PATH")
            if (keystore != null) {
                storeFile = file(keystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (System.getenv("KEYSTORE_PATH") != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Google sign-in is done natively (Google refuses to show its page inside a WebView); the ID token goes to the page.
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
}
