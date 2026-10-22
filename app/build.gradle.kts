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
        versionCode = 1
        versionName = "1.0"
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
val copyModels = tasks.register<Copy>("copyBuiltinModels") {
    from(root) {
        include("google_20250206.lua", "google_20240820.lua")
    }
    into(layout.buildDirectory.dir("generated/modelAssets"))
}
tasks.named("preBuild") {
    dependsOn(copyModels)
}

fun loadKeystoreProps(f: File): List<String> {
    val p = Properties()
    f.inputStream().use { p.load(it) }
    return listOf(p.getProperty("storeFile"), p.getProperty("storePassword"),
        p.getProperty("keyAlias"), p.getProperty("keyPassword"))
}
