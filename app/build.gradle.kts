import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.nikeboss.ai.nova"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nikeboss.ai.nova"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // --- НАСТРОЙКА ПОДПИСИ ---
    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("KEYSTORE_PATH") ?: "release.keystore"
            storeFile = file(keystorePath)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    
    // --- Vosk ---
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

android.defaultConfig {
    buildConfigField(
        "String",
        "NOVA_API_TOKEN",
        "\"${System.getenv("NOVA_API_TOKEN") ?: ""}\""
    )
    
    ndk {
        abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a"))
    }
}

// --- Скачивание модели Vosk ---
val downloadVoskModel = tasks.register("downloadVoskModel") {
    val name = "vosk-model-small-ru-0.22"
    val target = file("src/main/assets/model-ru")
    val zip = layout.buildDirectory.file("vosk.zip").get().asFile

    doLast {
        if (!File(target, "uuid").exists()) {
            zip.parentFile.mkdirs()
            URI("https://alphacephei.com/vosk/models/$name.zip").toURL()
                .openStream().use { input ->
                    zip.outputStream().use { input.copyTo(it) }
                }
            project.copy {
                from(project.zipTree(zip))
                into(target)
                includeEmptyDirs = false
                eachFile {
                    relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray())
                }
            }
            File(target, "uuid").writeText(name)
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadVoskModel)
}

// --- Nova: модель голоса хозяина ---
val downloadSpeakerModel = tasks.register("downloadSpeakerModel") {
    val name = "vosk-model-spk-0.4"
    val target = file("src/main/assets/model-spk")
    val zip = layout.buildDirectory.file("vosk-spk.zip").get().asFile

    doLast {
        if (!File(target, "uuid").exists()) {
            zip.parentFile.mkdirs()
            uri("https://alphacephei.com/vosk/models/$name.zip").toURL()
                .openStream().use { input ->
                    zip.outputStream().use { input.copyTo(it) }
                }
            project.copy {
                from(project.zipTree(zip))
                into(target)
                includeEmptyDirs = false
                eachFile {
                    relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray())
                }
            }
            File(target, "uuid").writeText(name)
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadSpeakerModel)
}
