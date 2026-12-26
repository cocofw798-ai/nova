// The little apps of Nova's big exam, which she has never seen: each one is an app of its own. Never part of Nova.
plugins { id("com.android.application") }

android {
    namespace = "nova.practice"
    compileSdk = 35
    defaultConfig { minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "1" }
    signingConfigs { getByName("debug") { storeFile = file("../app/debug.keystore"); storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    flavorDimensions += "app"
    productFlavors {
        for (n in listOf("Kiosko", "Fjord", "Zuma", "Pendel", "Notely", "Penny", "Flock")) create(n.lowercase()) {
            dimension = "app"; applicationId = "app.${n.lowercase()}"; manifestPlaceholders["screen"] = "nova.practice.Apps\$$n"; manifestPlaceholders["label"] = n
        }
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
