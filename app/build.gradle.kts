import java.net.HttpURLConnection
import java.net.URI
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

// uBlock Origin is downloaded from addons.mozilla.org at build time and bundled as a built-in extension.
val ublockDir = layout.buildDirectory.dir("generated/ublock").get().asFile
val fetchUBlock = tasks.register("fetchUBlock") {
    outputs.dir(ublockDir)
    doLast {
        val dir = ublockDir.resolve("extensions/ublock")
        if (dir.resolve("manifest.json").exists()) return@doLast
        dir.mkdirs()
        val xpi = File(temporaryDir, "ublock.xpi")
        val conn = URI("https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi")
            .toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.inputStream.use { input -> xpi.outputStream().use { input.copyTo(it) } }
        project.copy { from(project.zipTree(xpi)); into(dir) }
        check(dir.resolve("manifest.json").exists()) { "uBlock Origin download failed" }
    }
}

// SponsorBlock (skips sponsor segments on YouTube) is bundled the same way. The build fails if the
// add-on's ID ever changes, so the app never ships with a SponsorBlock it can't load.
val sponsorBlockDir = layout.buildDirectory.dir("generated/sponsorblock").get().asFile
val fetchSponsorBlock = tasks.register("fetchSponsorBlock") {
    outputs.dir(sponsorBlockDir)
    doLast {
        val dir = sponsorBlockDir.resolve("extensions/sponsorblock")
        if (dir.resolve("manifest.json").exists()) return@doLast
        dir.mkdirs()
        val xpi = File(temporaryDir, "sponsorblock.xpi")
        val conn = URI("https://addons.mozilla.org/firefox/downloads/latest/sponsorblock/latest.xpi")
            .toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.inputStream.use { input -> xpi.outputStream().use { input.copyTo(it) } }
        project.copy { from(project.zipTree(xpi)); into(dir) }
        val manifest = dir.resolve("manifest.json")
        check(manifest.exists()) { "SponsorBlock download failed" }
        check(manifest.readText().contains("\"sponsorBlocker@ajay.app\"")) {
            "SponsorBlock's add-on ID changed; update SPONSORBLOCK_ID in App.kt and this check"
        }
    }
}

// CI sets GITHUB_RUN_NUMBER, so every CI build is "newer" for the in-app updater. Local builds are build 1.
val buildNumber = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull() ?: 1

// The release key comes from the environment (in CI: GitHub secrets, see README → "Signing").
// Without it, release builds are signed with the debug key: fine for trying a build, but it can't
// update a Palisade installed from the releases.
val keystorePath = providers.environmentVariable("PALISADE_KEYSTORE").orNull

android {
    namespace = "com.ivinova.palisade"
    // GeckoView sets the floor: it requires compiling against at least Android 37.2.
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.ivinova.palisade"
        minSdk = 29
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        if (keystorePath != null) create("release") {
            storeFile = file(keystorePath)
            storePassword = providers.environmentVariable("PALISADE_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("PALISADE_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("PALISADE_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // Strip unused code and resources (AndroidX, Material, Kotlin). See proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    // One APK per CPU type (no universal APK: it held all three and was over 300 MB). The in-app updater
    // picks the one for the phone it runs on.
    splits.abi {
        isEnable = true
        reset()
        include("arm64-v8a", "armeabi-v7a", "x86_64")
        isUniversalApk = false
    }
    // Compress the native libraries in the APK. By default they're stored uncompressed (GeckoView's engine
    // alone is ~140 MB), which more than doubles every download from the releases and the in-app updater.
    // The trade-off: Android unpacks them once at install, so installing takes a few seconds longer.
    packaging { jniLibs { useLegacyPackaging = true } }
    sourceSets["main"].assets.directories += listOf(ublockDir.path, sponsorBlockDir.path)
    lint {
        // AGP always writes a plain-text report (build/reports/lint-results-*.txt), which the lint workflow prints.
        // lifecycle's NullSafeMutableLiveData check crashes lint under Kotlin 2.0 (IncompatibleClassChangeError).
        // Palisade uses no LiveData, so the check has nothing to do.
        disable += "NullSafeMutableLiveData"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

tasks.named("preBuild") { dependsOn(fetchUBlock, fetchSponsorBlock) }

// `./gradlew collectReleaseApks`: copies the release APKs to dist/ as palisade-<cpu>-release.apk, plus the
// version.json the in-app updater reads. CI publishes everything in dist/ to the GitHub release.
val dist = rootProject.layout.projectDirectory.dir("dist")
tasks.register<Copy>("collectReleaseApks") {
    group = "distribution"
    dependsOn("assembleRelease")
    from(layout.buildDirectory.dir("outputs/apk/release")) { include("*.apk") }
    into(dist)
    rename("^app-", "palisade-")
    doLast {
        val env = System.getenv()
        dist.file("version.json").asFile.writeText(
            """{"versionCode": $buildNumber, "sha": "${env["GITHUB_SHA"] ?: ""}", "branch": "${env["GITHUB_REF_NAME"] ?: ""}"}""" + "\n"
        )
    }
}

dependencies {
    implementation(libs.geckoview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview) // tab switcher grid
    implementation(libs.androidx.swiperefreshlayout) // pull down to refresh
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.browser) // Custom Tabs: other apps open links in a Palisade tab of their own
    implementation(libs.androidx.lifecycle.process)
}
