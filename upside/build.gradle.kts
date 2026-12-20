plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.kraxen72.upside"
    resourcePrefix = "upside_"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.browser)
    api(libs.androidx.work.runtime)
    implementation(libs.androidx.lifecycle.process)
    api(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
}
