plugins {
    alias(libs.plugins.android.library)
}

android {
    sourceSets.named("main") {
        java.setSrcDirs(listOf(rootProject.file("vendor/HyperEars/protocol/src/main/java")))
    }
    sourceSets.named("test") {
        java.setSrcDirs(listOf(rootProject.file("vendor/HyperEars/protocol/src/test/java")))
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
