pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "linoleum"

include(":core", ":gtk")

// The Android module needs the Android SDK. Include it only when one is
// configured, so desktop-only contributors can build without it.
val androidSdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    ?: file("local.properties").takeIf { it.exists() }?.readLines()
        ?.firstOrNull { it.startsWith("sdk.dir=") }?.substringAfter("=")
if (androidSdk != null && file(androidSdk).isDirectory && file("android/build.gradle.kts").exists()) {
    include(":android")
} else {
    logger.lifecycle("Android SDK not found (ANDROID_HOME / local.properties): skipping :android")
}
