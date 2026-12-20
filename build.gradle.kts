import com.android.build.gradle.LibraryExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// JitPack passes -Pgroup and -Pversion; these defaults apply to local publishToMavenLocal runs.
val upsideGroup = providers.gradleProperty("group").getOrElse("com.github.KraXen72.upside")
val upsideVersion = providers.gradleProperty("version").getOrElse("0.1.0")

subprojects {
    group = upsideGroup
    version = upsideVersion

    // shared Android library setup for every module
    plugins.withId("com.android.library") {
        apply(plugin = "org.jetbrains.kotlin.android")
        apply(plugin = "maven-publish")

        extensions.configure<LibraryExtension> {
            compileSdk = 36
            defaultConfig {
                minSdk = 28
                consumerProguardFiles("consumer-rules.pro")
            }
            compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
            testOptions {
                unitTests.isIncludeAndroidResources = true
            }
            publishing {
                singleVariant("release") { withSourcesJar() }
            }
        }

        extensions.configure<KotlinAndroidProjectExtension> {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
            explicitApi()
        }

        afterEvaluate {
            extensions.configure<PublishingExtension> {
                publications.create<MavenPublication>("release") {
                    from(components["release"])
                    artifactId = project.name
                }
            }
        }
    }
}
