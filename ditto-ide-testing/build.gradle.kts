// What tests of the code editors share: the off-screen scene a code view is drawn and driven in (CodeScene), used by
// ditto-ide's, ditto-ide-module's and ditto-ide-app's tests, and other programs' tests of their own editors. Published as
// com.isycat:ditto-ide-test-fixtures (the artifact the editors' test fixtures were before ditto-ide became multiplatform).
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":ditto-ide"))
    implementation(project(":ditto-ide-kotlin"))
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(kotlin("test"))
}

publishing.publications.withType<MavenPublication>().configureEach { artifactId = "ditto-ide-test-fixtures" }
