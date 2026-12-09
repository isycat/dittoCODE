// The structure view (docs/structure.md) as an editor module of its own: a panel beside the files that shows the
// outline of the document in front, from its language's StructureProvider. Any host on the editor-module API takes it
// by having it on its class path; it reads documents only through ditto.ide.structure.StructuredText.
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":ditto-ide"))
    api(libs.editor.module.api.ui)
    implementation(libs.compose.foundation)
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
