// What tests of the code editors share: the off-screen scene a code view is drawn and driven in (CodeScene), used by
// ditto-ide's, ditto-ide-module's and ditto-ide-app's tests. Never published.
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":ditto-ide"))
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(kotlin("test"))
}
