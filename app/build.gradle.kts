buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
}

android {
    namespace = "io.github.dalibuds"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "io.github.dalibuds.reconnect"
        minSdk = 33
        targetSdk = 34
        versionCode = 54
        versionName = "0.54-debug"
    }

    buildFeatures { compose = true }

    packaging.resources.excludes += setOf("/META-INF/AL2.0", "/META-INF/LGPL2.1", "/DebugProbesKt.bin")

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
    implementation(project(":hyperears-runtime"))
    implementation(project(":integration"))
    implementation(files(hookJar).builtBy(compileHook))
    implementation("io.github.libxposed:service:102.0.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    val miuix = "0.9.5-rc06"
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-glass-android:$miuix")
    implementation("top.yukonga.miuix.kmp:miuix-icons-symbol-android:$miuix")
}
