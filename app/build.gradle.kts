import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("com.openui")
}

// Library OpenUI yang diekspor ke spec (lihat ui/openui/Library.kt). PRD §26.6, §26.8.
openui { library = "AppLibrary" }

// T4 (ADR-025): model UI dianggap stabil (data class tidak berubah) → recomposition dilewati bila argumen sama.
composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose-stability.conf"))
}

android {
    namespace = "id.smartwimbox"
    compileSdk = 37

    defaultConfig {
        applicationId = "id.smartwimbox"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Hackathon: rilis ditandatangani dengan kunci debug agar APK bisa langsung dipasang.
            // Ganti dengan signingConfig sendiri sebelum distribusi publik.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests { isIncludeAndroidResources = true; isReturnDefaultValues = true } }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/previous-compilation-data.bin") } }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("tik.foundation:wimb0x")

    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-service:2.11.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.2.1")
    implementation("androidx.work:work-runtime-ktx:2.11.2")
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation(kotlin("test-junit"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:5.5.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.room:room-testing:2.8.5")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// ---- System prompt saat build (PRD §26.8) ----
// openuiExportSpec -> tools/gen-prompt.mjs -> src/main/assets/openui-system-prompt.txt.
// Lewati dengan -Psw.skipPrompt=true (mis. mesin tanpa Node); file yang sudah ada tetap dipakai.
val promptFile = layout.projectDirectory.file("src/main/assets/openui-system-prompt.txt")
val skipPrompt = providers.gradleProperty("sw.skipPrompt").map { it.toBoolean() }.orElse(false)

val generateOpenUIPrompt by tasks.registering(Exec::class) {
    group = "openui"
    description = "Membuat assets/openui-system-prompt.txt dari spec OpenUI + prompts/"
    dependsOn("openuiExportSpec")
    val root = rootProject.layout.projectDirectory
    workingDir = root.dir("tools").asFile
    commandLine(
        "node", "gen-prompt.mjs",
        layout.buildDirectory.file("openui/openui-spec.json").get().asFile.absolutePath,
        root.dir("prompts").asFile.absolutePath,
        promptFile.asFile.absolutePath,
    )
    inputs.dir(root.dir("prompts"))
    inputs.file(root.file("tools/gen-prompt.mjs"))
    inputs.file(layout.buildDirectory.file("openui/openui-spec.json"))
    outputs.file(promptFile)
}

val checkOpenUIPrompt by tasks.registering {
    mustRunAfter(generateOpenUIPrompt)
    val f = promptFile.asFile
    doLast {
        if (!f.exists() || f.length() == 0L) {
            throw GradleException("assets/openui-system-prompt.txt tidak ada. Jalankan ./gradlew :app:generateOpenUIPrompt (PRD §26.8).")
        }
    }
}

tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("Assets") && !name.contains("Test")) dependsOn(checkOpenUIPrompt)
    if (name == "mergeReleaseAssets" && !skipPrompt.get()) dependsOn(generateOpenUIPrompt)
    // Task lain yang membaca src/main/assets (lint) harus jalan setelah prompt dibuat ulang.
    if (name.contains("Lint", ignoreCase = true) || name.startsWith("lintVital")) mustRunAfter(generateOpenUIPrompt)
}
