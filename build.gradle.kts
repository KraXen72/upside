import com.android.build.gradle.LibraryExtension
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// JitPack may pass -Pgroup and -Pversion; otherwise the group below and the version in
// gradle.properties apply.
val upsideGroup = providers.gradleProperty("group").getOrElse("com.github.KraXen72.upside")
val upsideVersion = providers.gradleProperty("version").get()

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
                    pom {
                        name.set(project.name)
                        description.set("Updates privately distributed Android apps from GitHub releases")
                        url.set("https://github.com/KraXen72/upside")
                        licenses {
                            license {
                                name.set("Apache-2.0")
                                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                            }
                        }
                    }
                }
            }
        }
    }
}
