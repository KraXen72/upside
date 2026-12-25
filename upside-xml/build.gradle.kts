plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.kraxen72.upside.xml"
    resourcePrefix = "upside_"
}

dependencies {
    api(project(":upside"))
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    api(libs.androidx.preference)
    implementation(libs.androidx.lifecycle.runtime)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
}
