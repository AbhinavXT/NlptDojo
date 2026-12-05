plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.abhinavxt.nlptdojo"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.abhinavxt.nlptdojo"
        minSdk = 30
        targetSdk = 37
        // CI passes these from the release tag (v1.2.0 → 1.2.0) and the run number
        versionCode = providers.gradleProperty("versionCode").getOrElse("1").toInt()
        versionName = providers.gradleProperty("versionName").getOrElse("1.0")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing comes from the environment (GitHub Actions secrets, see .github/workflows/release.yml).
    // Without SIGNING_KEYSTORE_PATH the release APK is built unsigned.
    val keystore = providers.environmentVariable("SIGNING_KEYSTORE_PATH").orNull
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = providers.environmentVariable("SIGNING_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("SIGNING_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        release {
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
// The page and the Watch dictionary are built in the jlpt-dojo repo:
//   python3 n5-dojo/build.py      → n5-dojo.html
//   python3 n5-dojo/dict_build.py → dist/dict/ (kuromoji + JMdict)
// Every build copies the latest into src/main/assets/ (generated, gitignored). Override the path with -PdojoDir=…
val syncDojo by tasks.registering(Sync::class) {
    val dojo = rootProject.file(providers.gradleProperty("dojoDir").getOrElse("../../jlpt-dojo"))
    val html = dojo.resolve("n5-dojo.html")
    val dict = dojo.resolve("dist/dict")
    from(html)
    from(dict)
    rename("(.*)\\.dat\\.gz", "$1.dat.kgz") // AGP gunzips *.gz assets and drops the extension; kuromoji wants the .gz bytes
    into("src/main/assets")
    doFirst {
        check(html.exists()) { "$html not found: run python3 n5-dojo/build.py in jlpt-dojo, or pass -PdojoDir=…" }
        if (!dict.resolve("jmdict.json").exists()) logger.warn("Watch dictionary missing: run python3 n5-dojo/dict_build.py in jlpt-dojo (Watch falls back to the JLPT word list)")
    }
}
tasks.named("preBuild") { dependsOn(syncDojo) }
