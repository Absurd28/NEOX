import com.android.build.api.variant.FilterConfiguration
import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.inject.Inject

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// NEOX's version and the pinned Shields (uBlock Origin) come from desktop/VERSIONS, shared by all
// platforms.
val repoDir: File = rootDir.parentFile
val pins: Map<String, String> = repoDir.resolve("desktop/VERSIONS").readLines()
    .filter { "=" in it && !it.trimStart().startsWith("#") }
    .associate { it.substringBefore("=").trim() to it.substringAfter("=").trim() }
val neoxVersion = pins.getValue("NEOX_VERSION")
val neoxVersionCode = neoxVersion.split(".").let { (a, b, c) -> a.toInt() * 10000 + b.toInt() * 100 + c.toInt() }

android {
    namespace = "org.neox.browser"
    // GeckoView 161 and tor-android need the Android 17 QPR2 APIs (platform 37.2) to compile against
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "org.neox.browser"
        minSdk = 26
        targetSdk = 36
        versionCode = neoxVersionCode
        versionName = neoxVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing comes only from the environment (set by CI from the repository's secrets).
    // Without all four variables the release APKs stay unsigned. Never commit a key.
    val releaseKeystore = providers.environmentVariable("NEOX_KEYSTORE").orNull
    val releaseStorePassword = providers.environmentVariable("NEOX_KEYSTORE_PASSWORD").orNull
    val releaseKeyAlias = providers.environmentVariable("NEOX_KEY_ALIAS").orNull
    val releaseKeyPassword = providers.environmentVariable("NEOX_KEY_PASSWORD").orNull
    val canSignRelease = listOf(releaseKeystore, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
        .all { !it.isNullOrBlank() }

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = file(releaseKeystore!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
        }
    }

    // GeckoView carries Gecko for every ABI; one APK per ABI keeps each download near 100 MB
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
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
    // Android skips asset folders starting with "_" by default, which would drop the add-ons'
    // _locales folders (GeckoView then refuses uBlock Origin); keep everything but VCS junk
    androidResources {
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:!CVS:!thumbs.db:!picasa.ini:!*~"
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        // compressed native libraries (Android unpacks them at install): Gecko's libxul.so is about
        // 155 MB uncompressed, so this keeps each download near 100 MB instead of over 200 MB
        jniLibs.useLegacyPackaging = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    lint {
        // GeckoView pins newer AndroidX than some lint checks expect; real problems still fail the build
        abortOnError = true
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

// Kotlin compiles for Java 17 like the Java code (compileOptions above), with whatever JDK 17 or
// newer runs Gradle
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// ABI-specific version codes, so a phone gets the APK for its own processor:
// arm64-v8a 3, x86_64 2, armeabi-v7a 1 (higher wins when a device supports several)
val abiCodes = mapOf("armeabi-v7a" to 1, "x86_64" to 2, "arm64-v8a" to 3)

// NEOX's built-in add-on and Shields, made at build time from shared/ and the pinned uBlock Origin
abstract class PrepareNeoxAssets @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory abstract val sharedDir: DirectoryProperty
    @get:InputDirectory abstract val overlayDir: DirectoryProperty
    @get:Input abstract val uboVersion: Property<String>
    @get:Input abstract val uboSha256: Property<String>
    @get:Internal abstract val downloads: DirectoryProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val ext = out.resolve("extensions").apply { mkdirs() }

        // the NEOX add-on: shared/addon plus android/addon (manifest.overlay.json)
        val python = if (System.getProperty("os.name").lowercase().contains("win")) "python" else "python3"
        val log = ByteArrayOutputStream()
        exec.exec {
            commandLine(python, sharedDir.get().asFile.resolve("tools/build_addon.py").path,
                overlayDir.get().asFile.path, ext.resolve("neox").path)
            standardOutput = log
        }
        logger.lifecycle(log.toString().trim())

        // Shields: uBlock Origin's Mozilla-signed release, checked against its SHA-256, unpacked
        // (GeckoView installs built-in add-ons from a folder in the APK's assets)
        val v = uboVersion.get()
        val xpi = downloads.get().asFile.apply { mkdirs() }.resolve("uBlock0_$v.firefox.signed.xpi")
        if (!xpi.exists()) {
            val url = "https://github.com/gorhill/uBlock/releases/download/$v/uBlock0_$v.firefox.signed.xpi"
            URI(url).toURL().openStream().use { input -> xpi.outputStream().use { input.copyTo(it) } }
        }
        val sha = MessageDigest.getInstance("SHA-256").digest(xpi.readBytes()).joinToString("") { "%02x".format(it) }
        if (sha != uboSha256.get()) {
            xpi.delete()
            throw GradleException("uBlock Origin $v: SHA-256 $sha, expected ${uboSha256.get()}")
        }
        val ubo = ext.resolve("ublock").apply { mkdirs() }
        ZipInputStream(xpi.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.forEach { e ->
                val f = ubo.resolve(e.name).canonicalFile
                require(f.path.startsWith(ubo.canonicalPath)) { "bad path in the uBlock Origin package: ${e.name}" }
                if (e.isDirectory) f.mkdirs() else { f.parentFile.mkdirs(); f.outputStream().use { zip.copyTo(it) } }
            }
        }
        logger.lifecycle("Shields (uBlock Origin $v) -> ${ubo.path}")
    }
}

val prepareNeoxAssets = tasks.register<PrepareNeoxAssets>("prepareNeoxAssets") {
    sharedDir.set(repoDir.resolve("shared"))
    overlayDir.set(projectDir.parentFile.resolve("addon"))
    uboVersion.set(pins.getValue("UBO_VERSION"))
    uboSha256.set(pins.getValue("UBO_SHA256"))
    downloads.set(rootProject.layout.buildDirectory.dir("neox-downloads"))
    outputDir.set(layout.buildDirectory.dir("generated/neoxAssets"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(prepareNeoxAssets, PrepareNeoxAssets::outputDir)
        variant.outputs.forEach { output ->
            val abi = output.filters.find { it.filterType == FilterConfiguration.FilterType.ABI }?.identifier
            if (abi != null) output.versionCode.set(neoxVersionCode * 10 + abiCodes.getValue(abi))
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    // Gecko (Mozilla, MPL-2.0)
    implementation("org.mozilla.geckoview:geckoview:161.0.20261130185826")
    // Tor (The Tor Project / Guardian Project, BSD-3-Clause)
    implementation("info.guardianproject:tor-android:0.4.9.17")
    // WireGuard (Apache-2.0)
    implementation("com.wireguard.android:tunnel:1.0.20260102")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
