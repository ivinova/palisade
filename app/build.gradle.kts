import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
}

// uBlock Origin and SponsorBlock are bundled as built-in extensions. Each is pinned to one release on
// addons.mozilla.org and checked against its SHA-256 (from AMO's API: /api/v5/addons/addon/<slug>/), so
// every build of a given commit ships the same add-ons. To update one, change its URL and hash together.
val UBLOCK_XPI = "https://addons.mozilla.org/firefox/downloads/file/5316374/ublock_origin-1.77.4.xpi"
val UBLOCK_SHA256 = "5ffd52b863d5a02a639423e90252f7a7f8866c5599e360970f4d1f69dfc4b74a"
val SPONSORBLOCK_XPI = "https://addons.mozilla.org/firefox/downloads/file/4897574/sponsorblock-6.1.7.xpi"
val SPONSORBLOCK_SHA256 = "0d50e1632c6f15ee15a543e670e1c572974605a5c02622916e08e026803df83f"

/** Downloads [url], checks its SHA-256, and unpacks it into <generated>/extensions/<name>. */
fun fetchXpi(name: String, url: String, sha256: String, verify: (File) -> Unit = {}) = tasks.registering {
    val out = layout.buildDirectory.dir("generated/$name").get().asFile
    inputs.property("url", url)
    inputs.property("sha256", sha256)
    outputs.dir(out)
    doLast {
        val dir = out.resolve("extensions/$name")
        out.deleteRecursively()
        dir.mkdirs()
        val xpi = File(temporaryDir, "$name.xpi")
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.inputStream.use { input -> xpi.outputStream().use { input.copyTo(it) } }
        val actual = MessageDigest.getInstance("SHA-256").digest(xpi.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(actual == sha256) { "$name download doesn't match its pinned SHA-256 (got $actual)" }
        project.copy { from(project.zipTree(xpi)); into(dir) }
        check(dir.resolve("manifest.json").exists()) { "$name download has no manifest.json" }
        verify(dir)
    }
}

val ublockDir = layout.buildDirectory.dir("generated/ublock").get().asFile
val fetchUBlock by fetchXpi("ublock", UBLOCK_XPI, UBLOCK_SHA256)

// The build fails if SponsorBlock's add-on ID ever changes, so the app never ships one it can't load.
val sponsorBlockDir = layout.buildDirectory.dir("generated/sponsorblock").get().asFile
val fetchSponsorBlock by fetchXpi("sponsorblock", SPONSORBLOCK_XPI, SPONSORBLOCK_SHA256) { dir ->
    check(dir.resolve("manifest.json").readText().contains("\"sponsorBlocker@ajay.app\"")) {
        "SponsorBlock's add-on ID changed; update SPONSORBLOCK_ID in App.kt and this check"
    }
}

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
        // The release version. To release: raise both, then merge to main. CI publishes the build and tags it
        // v<versionName>; pushes that keep the same version are built but not published.
        // versionCode must always go up: Android and the in-app updater only install a higher one.
        versionCode = 105
        versionName = "1.3.0"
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
            """{"versionCode": ${android.defaultConfig.versionCode}, "versionName": "${android.defaultConfig.versionName}", "sha": "${env["GITHUB_SHA"] ?: ""}", "branch": "${env["GITHUB_REF_NAME"] ?: ""}"}""" + "\n"
        )
    }
}

dependencies {
    implementation(libs.geckoview) {
        // Google's FIDO library (proprietary, for passkeys) would be the one Google component in the app,
        // and keeps it out of F-Droid. Without it the passkey API is turned off: see App.enginePrefsFile().
        exclude(group = "com.google.android.gms")
    }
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
