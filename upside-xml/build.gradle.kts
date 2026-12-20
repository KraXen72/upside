plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.kraxen72.upside.xml"
}

dependencies {
    api(project(":upside"))
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    api(libs.androidx.preference)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
