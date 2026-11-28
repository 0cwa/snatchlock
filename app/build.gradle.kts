import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "net.yanmaani.snatchlock"
    compileSdk = 35

    defaultConfig {
        applicationId = "net.yanmaani.snatchlock"
        minSdk = 26
        targetSdk = 35
        // The release workflow overrides these; see RELEASING.md.
        versionCode = providers.gradleProperty("releaseVersionCode").orNull?.toInt() ?: 1
        versionName = "1.0" + providers.gradleProperty("releaseVersionSuffix").getOrElse("")
    }

    sourceSets.getByName("main") {
        assets.srcDir(layout.buildDirectory.dir("generated/modelAssets"))
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val kp = rootProject.file("keystore.properties")
            if (kp.exists()) {
                val pf = loadKeystoreProps(kp)
                signingConfig = signingConfigs.create("release") {
                    storeFile = file(pf[0])
                    storePassword = pf[1]
                    keyAlias = pf[2]
                    keyPassword = pf[3]
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.preference:preference-ktx:1.2.1")
}

// Built-in Lua models live at the repo root; copy them into assets at build
// time so the app loads them through the same pipeline as imported models.
val root = rootProject.projectDir
val copyModels = tasks.register<Sync>("copyBuiltinModels") {
    from(root) {
        include("snatchlock_baseline.lua", "google_20240820.lua", "google_20250206.lua")
    }
    into(layout.buildDirectory.dir("generated/modelAssets"))
}
tasks.named("preBuild") {
    dependsOn(copyModels)
}

fun loadKeystoreProps(f: File): List<String> {
    val p = Properties()
    f.inputStream().use { p.load(it) }
    return listOf("storeFile", "storePassword", "keyAlias", "keyPassword").map { key ->
        p.getProperty(key)?.takeIf { it.isNotBlank() }
            ?: error("Missing $key in keystore.properties")
    }
}

// Publication is explicit: assembleRelease remains available for local unsigned builds.
val verifyReleaseForPublication = tasks.register("verifyReleaseForPublication") {
    dependsOn("assembleRelease")
    doLast {
        val expected = providers.gradleProperty("releaseCertificateSha256").orNull
            ?.replace(":", "")?.uppercase()
        require(expected != null && expected.matches(Regex("[0-9A-F]{64}"))) {
            "Set -PreleaseCertificateSha256 to the trusted signing certificate SHA-256"
        }
        require(rootProject.file("keystore.properties").isFile) { "Publication requires keystore.properties" }
        val apk = layout.buildDirectory.file("outputs/apk/release/app-release.apk").get().asFile
        require(apk.isFile) { "Signed release APK missing: $apk" }
        val output = ByteArrayOutputStream()
        exec {
            commandLine(android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/apksigner"),
                "verify", "--verbose", "--print-certs", apk)
            standardOutput = output
        }
        val fingerprints = Regex("(?im)^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$")
            .findAll(output.toString()).map { it.groupValues[1].uppercase() }.toList()
        require(fingerprints.size == 1 && fingerprints.single() == expected) {
            "Release signer does not match the expected certificate"
        }
    }
}
