import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

// The release workflow passes the tag in as APP_VERSION. A local build can do the same,
// use -PappVersion=1.2.3, or take the 0.0.1 default. Android wants a monotonic integer,
// so versionCode is derived from the semantic version instead of being hand-edited.
val appVersion: String = System.getenv("APP_VERSION")?.trim()?.takeIf { it.isNotEmpty() }
    ?: (findProperty("appVersion") as String?)?.trim()?.takeIf { it.isNotEmpty() }
    ?: "0.0.1"
val versionParts = appVersion.substringBefore('-').substringBefore('+').split('.')
require(versionParts.size == 3 && versionParts.all { it.toIntOrNull() != null }) {
    "appVersion must look like 1.2.3 or 1.2.3-rc.1, got '$appVersion'"
}
val versionMajor = versionParts[0].toInt()
val versionMinor = versionParts[1].toInt()
val versionPatch = versionParts[2].toInt()
require(versionMinor in 0..99 && versionPatch in 0..99) {
    "appVersion minor and patch must stay below 100 so versionCode stays unique, got '$appVersion'"
}
val appVersionCode = versionMajor * 1_000_000 + versionMinor * 10_000 + versionPatch * 100
val prereleaseNumber: Int? = appVersion.substringAfter('-', "").substringBefore('+')
    .takeIf { it.isNotEmpty() }
    ?.let { Regex("([0-9]+)$").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
    ?.coerceIn(0, 98)
val windowsBuild = versionPatch * 100 + (prereleaseNumber ?: 99)
val windowsPackageVersion = "$versionMajor.$versionMinor.$windowsBuild"

// Release signing is optional. CI decodes a keystore and points ANDROID_KEYSTORE_PATH at it;
// without those variables the release APK is built unsigned instead of failing the build.
val releaseKeystore: File? = System.getenv("ANDROID_KEYSTORE_PATH")
    ?.takeIf { it.isNotBlank() }
    ?.let { path -> File(path).also { check(it.isFile) { "ANDROID_KEYSTORE_PATH does not exist: $path" } } }

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain by getting
        val desktopTest by getting

        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        androidMain {
            kotlin.srcDir("src/jvmShared/kotlin")
            dependencies {
                implementation(libs.androidx.activity.compose)
                implementation(libs.kotlinx.coroutines.android)
                implementation(libs.androidx.glance.appwidget)
                implementation(libs.androidx.work.runtime)
            }
        }
        desktopMain.kotlin.srcDir("src/jvmShared/kotlin")
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
        }
        desktopTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

android {
    namespace = "rbs.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "rbs.app"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion
    }
    signingConfigs {
        releaseKeystore?.let { file ->
            create("release") {
                storeFile = file
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/9/previous-compilation-data.bin"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val packagingJdk: String? = (
    listOfNotNull(System.getenv("JDK_PACKAGING_HOME"), System.getenv("JAVA_HOME")) +
        listOf("C:/Program Files/Microsoft", "C:/Program Files/Eclipse Adoptium", "C:/Program Files/Java")
            .flatMap { root -> File(root).listFiles()?.filter { it.name.contains("21") }?.map { it.path }.orEmpty() }
    ).firstOrNull { File(it, "bin/jpackage.exe").exists() || File(it, "bin/jpackage").exists() }

compose.resources {
    packageOfResClass = "rbs.res"
    publicResClass = false
}

compose.desktop {
    application {
        mainClass = "rbs.MainKt"
        if (packagingJdk != null) javaHome = packagingJdk
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            modules("java.instrument", "java.prefs", "jdk.unsupported")
            packageName = "RouterBandSwitcher"
            packageVersion = windowsPackageVersion
            windows {
                menuGroup = "RouterBandSwitcher"
                shortcut = true
                dirChooser = true
            }
        }
    }
}
