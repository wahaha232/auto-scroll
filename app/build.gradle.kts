import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
val sharedKeystore = localProps.getProperty("autoscroll.signing.storeFile")?.let { file(it) }?.takeIf { it.isFile }

android {
    namespace = "com.eddie.autoscroll"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.eddie.autoscroll"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1"
    }
    signingConfigs {
        if (sharedKeystore != null) create("shared") {
            storeFile = sharedKeystore
            storePassword = localProps.getProperty("autoscroll.signing.storePassword")
            keyAlias = localProps.getProperty("autoscroll.signing.keyAlias")
            keyPassword = localProps.getProperty("autoscroll.signing.keyPassword")
        }
    }
    buildTypes {
        debug { if (sharedKeystore != null) signingConfig = signingConfigs.getByName("shared") }
        release {
            isMinifyEnabled = false
            // 正式版與 debug 同一把共用金鑰，手機可直接覆蓋更新
            if (sharedKeystore != null) signingConfig = signingConfigs.getByName("shared")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
    buildFeatures { compose = true }
    testOptions { unitTests { isReturnDefaultValues = true } }
    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName = "auto-scroll-${name}.apk"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
