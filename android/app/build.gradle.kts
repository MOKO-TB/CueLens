plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.cuelens.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cuelens.app"
        minSdk = 26
        targetSdk = 35
        // R 系列集成候选（R11–R15 + R17 + R18 + R19 widget 优化，基于 9b71b657 = v0.22.1 / 31）统一升版为 32 / 0.23.0；
        // 与 P08-r2 候选（0.22.1 / 31）、比赛冻结版 S06 r2（0.21.1 / 29）及 S08 材料分离，Room 仍 v19、工程包仍 FORMAT_VERSION = 1。
        versionCode = 32
        versionName = "0.23.0"
        ndk {
            val singleArm64 = (project.findProperty("singleArm64") as? String)?.toBoolean() == true
            abiFilters += if (singleArm64) listOf("arm64-v8a") else listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        noCompress += listOf("onnx", "txt")
    }
}

// Room 导出 schema JSON（android/app/schemas/），作为 v19 兼容基线与后续迁移测试依据；不新增任何依赖。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(files("libs/sherpa-onnx-2.0.4.aar"))

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Room 本地持久化
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // CameraX 实时预览 + 录像 + 帧分析
    val cameraxVersion = "1.4.0"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-video:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // Media3 本地无损剪辑合成与预览
    val media3Version = "1.4.1"
    implementation("androidx.media3:media3-transformer:$media3Version")
    // 显式声明与 Transformer 同版本的 muxer 模块（离线缓存已有），用于通过 InAppMuxer 写入 MP4 回执元数据
    implementation("androidx.media3:media3-muxer:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // 仅 JVM 单测使用（本地离线缓存已有，不进入 APK、不引入联网运行时依赖）：用于验证事务失败时的真实 SQLite 回滚。
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
}
