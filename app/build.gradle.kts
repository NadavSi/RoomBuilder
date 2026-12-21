plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.roombuilder.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.roombuilder.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 23
        versionName = "1.11-alpha"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so a release build installs straight away on your own phone.
            signingConfig = signingConfigs.getByName("debug")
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
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric fetches a ~200 MB Android jar; Google's mirror of Maven Central doesn't rate-limit it
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
            it.systemProperty("roborazzi.test.record", "true")
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.google.ar:core:1.45.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.work:work-testing:2.9.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.38.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.38.0")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Every APK build is also copied to ../apks/RoomBuilder/ as roombuilder-<versionName>.apk
val apkArchiveDir = rootProject.layout.projectDirectory.dir("../apks/RoomBuilder")
afterEvaluate {
    val versionName = android.defaultConfig.versionName
    listOf("debug", "release").forEach { type ->
        val cap = type.replaceFirstChar { it.uppercase() }
        val archive = tasks.register<Copy>("archive${cap}Apk") {
            from(layout.buildDirectory.dir("outputs/apk/$type")) { include("*.apk") }
            into(apkArchiveDir)
            rename { "roombuilder-$versionName.apk" }
        }
        tasks.named("assemble$cap") { finalizedBy(archive) }
    }
}
