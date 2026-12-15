buildscript {
    repositories { google(); mavenCentral() }
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.20"); classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.3.20") }
}

plugins {
    id("com.android.application") version "9.2.1"
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.dalibuds"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.dalibuds.reconnect"
        minSdk = 31
        targetSdk = 34
        versionCode = 38
        versionName = "0.38-debug"
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets.named("main") {
        res.srcDir(rootProject.file("res"))
        resources.srcDir(rootProject.file("modern"))
    }
}

val hookJar = layout.buildDirectory.file("hook/earbuds-hook.jar")
val compileHook by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    inputs.file(rootProject.file("build-hook.sh"))
    inputs.dir(rootProject.file("src"))
    inputs.dir(rootProject.file("tests"))
    outputs.file(hookJar)
    commandLine("bash", "build-hook.sh", hookJar.get().asFile.absolutePath)
}

dependencies {
    implementation(files(hookJar).builtBy(compileHook))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.0")
}
