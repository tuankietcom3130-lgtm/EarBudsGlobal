plugins {
    alias(libs.plugins.android.library)
}

android {
    sourceSets.named("main") {
        kotlin.directories += rootProject.file("vendor/HyperEars/protocol/src/main/java").absolutePath
        manifest.srcFile(rootProject.file("vendor/HyperEars/protocol/src/main/AndroidManifest.xml"))
    }
    sourceSets.named("test") {
        kotlin.directories += rootProject.file("vendor/HyperEars/protocol/src/test/java").absolutePath
    }
    namespace = "dev.hyperears.protocol"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation(libs.junit)
}
