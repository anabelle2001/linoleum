plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.anabelle2001.linoleum.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.anabelle2001.linoleum"
        // Android 12+: the BLUETOOTH_SCAN/CONNECT permission model, and every
        // Java API core/ uses (ADR-0003).
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    lint {
        // The manifest must never gain INTERNET (ADR-0005); lint stays strict otherwise.
        abortOnError = true
        warningsAsErrors = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
}

// Guard ADR-0005: fail the build if any merged manifest asks for network access.
tasks.register("checkNoInternetPermission") {
    val manifests = fileTree(layout.buildDirectory.dir("intermediates/merged_manifests")) { include("**/AndroidManifest.xml") }
    doLast {
        manifests.files.forEach { f ->
            if (f.readText().contains("android.permission.INTERNET")) {
                throw GradleException("$f requests INTERNET permission; the Android app must stay offline (ADR-0005)")
            }
        }
    }
}
tasks.matching { it.name == "assembleDebug" || it.name == "assembleRelease" }.configureEach {
    finalizedBy("checkNoInternetPermission")
}
