// dittoCODE: the code editors (ditto-ide) as an application of their own (runIde), run as `./gradlew :ditto-ide-app:run`.
// A distribution with languages of its own calls runIde with its product and packages it (moonshine's is moonshine-ide-dist).
plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    application
}

application {
    mainClass.set("ditto.ide.app.DittoCodeKt")
    applicationName = "ditto-ide"
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":ditto-ide"))
    // The IDE as an editor module (its code documents, file tree, Find in Files), on the editor-module host, which is
    // the standalone IDE's window, tabs, menu, Preferences and keys.
    implementation(project(":ditto-ide-module"))
    implementation(libs.editor.module.frame)
    // The tabs, the save prompt and the window's title, as every program on the host has them.
    implementation(libs.toolkit.app.shell)
    implementation(libs.compose.foundation)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(kotlin("test"))
    testImplementation(testFixtures(project(":ditto-ide")))
    runtimeOnly(libs.skiko.windows)
    runtimeOnly(libs.skiko.linux)
    runtimeOnly(libs.skiko.macos.x64)
    runtimeOnly(libs.skiko.macos.arm64)
}

tasks.withType<Test>().configureEach {
    // Preferences in a directory of the tests' own, made fresh each run: a test neither reads the person's choices (their
    // format on save, their code theme) nor changes them.
    val preferences = temporaryDir.resolve("preferences")
    doFirst { preferences.deleteRecursively() }
    systemProperty("dittocode.preferences.home", preferences.absolutePath)
    // Builds a test opens are never read from Gradle: a test that reads one says so (GradleBuilds.reads).
    systemProperty("ditto.ide.gradle.read", "false")
    systemProperty("sun.java2d.d3d", "false")
    providers.gradleProperty("ditto.ide.captures").orNull?.let { systemProperty("ditto.ide.captures", it) }
}

tasks.named<Test>("integrationTest") {
    // Its windows off every screen, taking no one's keyboard (IdeWindowKeysTest).
    systemProperty("toolkit.offScreen", "true")
}
