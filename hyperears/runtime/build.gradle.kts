plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.hyperears"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 33
        buildConfigField("String", "VERSION_NAME", "\"0.52-debug\"")
        buildConfigField("int", "VERSION_CODE", "52")
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    sourceSets.named("main") {
        res.setSrcDirs(listOf(rootProject.file("vendor/HyperEars/system-module/src/main/res")))
        assets.setSrcDirs(listOf(rootProject.file("vendor/HyperEars/system-module/src/main/assets")))
    }
}

dependencies {
    implementation(project(":integration"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass)
    implementation(libs.miuix.material)
    implementation(libs.kotlinx.coroutines.android)
    compileOnly(libs.libxposed.api)
    implementation(libs.libxposed.service)
    implementation(libs.dexkit)

    testImplementation(libs.junit)
}

val upstreamSources = rootProject.file("vendor/HyperEars/system-module/src/main/java")
val preparationScript = rootProject.file("tools/prepare-hyperears.py")
val generatedSources = layout.buildDirectory.dir("hyperears-sources")
val prepareHyperEarsSources by tasks.registering(Exec::class) {
    inputs.dir(upstreamSources)
    inputs.file(preparationScript)
    outputs.dir(generatedSources)
    commandLine("python3", preparationScript, upstreamSources,
        generatedSources.get().asFile, "runtime")
}
android.sourceSets.named("main") {
    kotlin.directories += generatedSources.get().asFile.absolutePath
}
tasks.matching { it.name == "preBuild" || it.name.startsWith("compile") }.configureEach {
    dependsOn(prepareHyperEarsSources)
}
