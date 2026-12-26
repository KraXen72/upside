import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// `-Psample.versionCode=2` builds the "newer" APK that the fake GitHub server offers as an update
val sampleVersionCode = providers.gradleProperty("sample.versionCode").getOrElse("1").toInt()
// the emulator reaches the development machine's localhost at 10.0.2.2
val fakeGitHubUrl = providers.gradleProperty("sample.githubUrl").getOrElse("http://10.0.2.2:8765")
// `-Psample.public=true` updates without sign-in, for `tools/fake_github.py --public`
val samplePublic = providers.gradleProperty("sample.public").getOrElse("false").toBoolean()

android {
    namespace = "io.github.kraxen72.upside.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.kraxen72.upside.sample"
        minSdk = 28
        targetSdk = 36
        versionCode = sampleVersionCode
        versionName = "1.0.$sampleVersionCode"
        buildConfigField("String", "FAKE_GITHUB_URL", "\"$fakeGitHubUrl\"")
        buildConfigField("boolean", "PUBLIC_REPO", "$samplePublic")
    }

    // one APK per processor type next to the universal one; Compose brings native libraries for all four
    splits {
        abi {
            isEnable = true
            isUniversalApk = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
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
}

kotlin {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

dependencies {
    implementation(project(":upside-compose"))
    implementation(project(":upside-xml"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
}
