import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing lives outside the repo: ~/.latch-signing/signing.properties (or the file named by
// LATCH_SIGNING / ARK_SIGNING) points at the keystore and password (new.store / new.alias / new.pass).
// Without it, release builds come out unsigned and debug builds use the normal Android debug key.
//
// Releases are signed with the new key ONLY, with no rotation lineage. 1.6.0 shipped a v3 rotation
// (old key -> new key), but then Android reports the original, leaked key as the app's identity
// (signingCertificateHistory[0], which androidx CallingAppInfo checks against privileged-browser allow
// lists) while Bitwarden & co. record the current key when you trust a browser. The two never match, so
// every passkey request failed with "browser signature does not match". Phones on 1.6.0 accept a
// new-key-only update and drop the old key from their history; phones still on 1.5.x or older must
// install 1.6.0 first (or reinstall).
val signing = Properties().apply {
    val home = System.getProperty("user.home")
    val candidates = listOfNotNull(
        System.getenv("LATCH_SIGNING"),
        System.getenv("ARK_SIGNING"),
        "$home/.latch-signing/signing.properties",
        "$home/.ark-signing/signing.properties",
    )
    val f = candidates.map { file(it) }.firstOrNull { it.exists() }
    if (f != null) f.inputStream().use { load(it) }
}
val hasSigning = signing.getProperty("new.store") != null

// Use Mozilla's existing public Firefox for Android OAuth client. The service name shown by FxA
// belongs to that shared client; local.properties can override these public values for development.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localString(name: String): String =
    (localProps.getProperty(name) ?: project.findProperty(name) ?: "").toString()

android {
    namespace = "dev.latch.browser"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.latch.browser"
        minSdk = 26
        targetSdk = 36
        versionCode = 52
        versionName = "2.8.0"
        buildConfigField("String", "UPDATE_REPO", "\"Ali120B/latch-browser\"")
        // SHA-256 of the release signing certificate (CN=Latch Fork). The updater refuses any APK signed
        // by a different key, even if the download URL came from the right repository.
        buildConfigField("String", "UPDATE_CERT_SHA256", "\"123a475c0440d7718ee871e61c7341f361e5f3e633764d31a140de83e3d6cc02\"")
        buildConfigField("String", "FXA_CLIENT_ID", "\"${localString("fxa.clientId")}\"")
        buildConfigField("String", "FXA_REDIRECT_URI", "\"${localString("fxa.redirectUri")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // -PlatchIdSuffix=.base installs a second copy next to the normal one (side-by-side benchmarking).
        (providers.gradleProperty("latchIdSuffix").orNull ?: providers.gradleProperty("arkIdSuffix").orNull)?.let { applicationIdSuffix = it }
    }

    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters += "arm64-v8a" }
        }
        // 32-bit ARM: Android Go phones can run a 32-bit-only system even on a 64-bit CPU.
        create("arm32") {
            dimension = "abi"
            ndk { abiFilters += "armeabi-v7a" }
        }
        create("x64") {
            dimension = "abi"
            ndk { abiFilters += "x86_64" }
        }
    }

    signingConfigs {
        if (hasSigning) create("latch") {
            storeFile = file(signing.getProperty("new.store"))
            storePassword = signing.getProperty("new.pass")
            keyAlias = signing.getProperty("new.alias")
            keyPassword = signing.getProperty("new.pass")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (hasSigning) signingConfigs.getByName("latch") else null
        }
        debug {
            if (hasSigning) signingConfig = signingConfigs.getByName("latch")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/*.version", "/META-INF/*.kotlin_module") }
    }

    // Latch's own strings are English-only. AndroidX and Application Services ship dozens of translations
    // that are never shown; dropping them takes a few megabytes out of the APK without touching the UI.
    androidResources {
        localeFilters += listOf("en")
    }
}

dependencies {
    val gecko = "162.0.20261204170453"
    "arm64Implementation"("org.mozilla.geckoview:geckoview-arm64-v8a:$gecko")
    "arm32Implementation"("org.mozilla.geckoview:geckoview-armeabi-v7a:$gecko")
    "x64Implementation"("org.mozilla.geckoview:geckoview-x86_64:$gecko")

    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3:1.5.0-rc01")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // GeckoView already ships Glean's native code inside libxul.so; the standalone glean-native AAR
    // ships a second libxul.so and the APK cannot contain both.
    configurations.all { exclude(group = "org.mozilla.telemetry", module = "glean-native") }

    // Firefox Sync: Mozilla Application Services (MPL-2.0), the same engines Firefox and Zen use.
    implementation("org.mozilla.appservices:fxaclient:162.0")
    implementation("org.mozilla.appservices:syncmanager:162.0")
    implementation("org.mozilla.appservices:places:162.0")
    implementation("org.mozilla.appservices:tabs:162.0")
    implementation("org.mozilla.appservices:logins:162.0")
    implementation("org.mozilla.appservices:db-crypto:162.0")
    implementation("org.mozilla.appservices:viaduct:162.0")
    // Android Components' HTTP client: Application Services has no network backend on Android until
    // RustHttpConfig.setClient() gets one.
    implementation("org.mozilla.components:concept-fetch:161.0.1")
    implementation("org.mozilla.components:lib-fetch-httpurlconnection:161.0.1")

    // On-device tests: ./gradlew connectedX64DebugAndroidTest (emulator) or connectedArm64DebugAndroidTest (phone)
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test:core:1.5.0")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
}
