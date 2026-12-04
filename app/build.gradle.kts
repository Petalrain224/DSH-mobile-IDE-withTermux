plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "dev.dsh.pocket"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.dsh.pocket"
        manifestPlaceholders["pocketLabel"] = "DSH Pocket"
        buildConfigField("int", "BRIDGE_PORT", "8765")
        buildConfigField("String", "STATE_DIRECTORY", "\"dsh-pocket\"")
        minSdk = 26
        targetSdk = 35
        versionCode = 27
        versionName = "0.7.0-dev"
        testInstrumentationRunner = "dev.dsh.pocket.ProviderSmokeInstrumentation"
    }
    buildFeatures { compose = true; buildConfig = true; aidl = true }
    signingConfigs.getByName("debug") { storeFile = rootProject.file(".cache/debug.keystore") }
    val releaseStoreFile = System.getenv("DSH_KEYSTORE_FILE")
    val releaseStorePassword = System.getenv("DSH_KEYSTORE_PASSWORD")
    val releaseKeyAlias = System.getenv("DSH_KEY_ALIAS")
    val releaseKeyPassword = System.getenv("DSH_KEY_PASSWORD")
    val hasReleaseSigning = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
        .all { !it.isNullOrBlank() }
    if (hasReleaseSigning) {
        signingConfigs.create("release") {
            storeFile = rootProject.file(releaseStoreFile!!)
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        release {
            // CI supplies the project release key through environment variables. Fall
            // back to the local debug key for developer builds where those are absent.
            signingConfig = if (hasReleaseSigning) signingConfigs.getByName("release")
                else signingConfigs.getByName("debug")
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("generated/pocketAssets"))
}
val bridgeAssets by tasks.registering(Copy::class) {
    from(rootProject.file("bridge")) { into("bridge") }
    from(rootProject.file("termux")) { into("termux") }
    into(layout.buildDirectory.dir("generated/pocketAssets"))
}
tasks.named("preBuild") { dependsOn(bridgeAssets) }
dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // The android.jar used for unit tests stubs org.json, so decodeText would
    // throw "not mocked" instead of the behaviour under test.
    testImplementation("org.json:json:20240303")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Optional: when the user runs Shizuku, screenshots come from screencap as the shell
    // user, which is not subject to the multi-window limits of AccessibilityService.
    implementation("dev.rikka.shizuku:api:13.1.5")
    // Supplies rikka.shizuku.ShizukuProvider, which is how the binder arrives.
    implementation("dev.rikka.shizuku:provider:13.1.5")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
