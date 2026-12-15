plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    sourceSets.named("main") {
        manifest.srcFile(rootProject.file("vendor/HyperEars/integration/src/main/AndroidManifest.xml"))
    }
    namespace = "dev.hyperears.integration"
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
    api(project(":protocol"))
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

val upstreamSources = rootProject.file("vendor/HyperEars/integration/src/main/java")
val preparationScript = rootProject.file("tools/prepare-hyperears.py")
val generatedSources = layout.buildDirectory.dir("hyperears-sources")
val prepareHyperEarsSources by tasks.registering(Exec::class) {
    inputs.dir(upstreamSources)
    inputs.file(preparationScript)
    outputs.dir(generatedSources)
    commandLine("python3", preparationScript, upstreamSources,
        generatedSources.get().asFile, "integration")
}
android.sourceSets.named("main") {
    kotlin.directories += generatedSources.get().asFile.absolutePath
}
tasks.matching { it.name == "preBuild" || it.name.startsWith("compile") }.configureEach {
    dependsOn(prepareHyperEarsSources)
}
