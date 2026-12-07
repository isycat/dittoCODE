// The IDE as an editor module (docs/ide-separation.md): what any host on the editor-module API (the standalone IDE,
// dittoCAD, the moonshine editor) puts on its class path to embed the IDE. Engine-free: the IDE and the editor-module
// API alone.
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    api(project(":ditto-ide"))
    api(project(":editor-module-api"))
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(project(":editor-module-host"))
    testImplementation(testFixtures(project(":ditto-ide")))
    testImplementation(kotlin("test"))
    testImplementation(libs.compose.ui.test)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testRuntimeOnly(libs.skiko.windows)
    testRuntimeOnly(libs.skiko.linux)
}

tasks.withType<Test>().configureEach {
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("moonshine.preferences.home", preferences.absolutePath)
    // Builds a test opens are never read from Gradle.
    systemProperty("ditto.ide.gradle.read", "false")
    // Nothing a test opens shows on the screen of whoever uses the machine.
    systemProperty("toolkit.offScreen", "true")
    useJUnitPlatform()
}
