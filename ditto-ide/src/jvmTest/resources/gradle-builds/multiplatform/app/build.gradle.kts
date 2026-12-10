plugins { kotlin("jvm"); `java-test-fixtures` }
dependencies {
    implementation(project(":shared"))
    implementation(project(":lib"))
    testImplementation(kotlin("test"))
    testFixturesImplementation(project(":lib"))
}
// Classes a task of the build makes, on main's classpath as its output (as generated classes are): absent until it runs.
val madeLibraries: Configuration by configurations.creating
dependencies { madeLibraries("org.jspecify:jspecify:1.0.0") }
val madeClasses by tasks.registering(Sync::class) {
    from(madeLibraries.elements.map { jars -> jars.map { zipTree(it) } })
    into(layout.buildDirectory.dir("made-classes"))
}
kotlin.target.compilations.getByName("main").compileDependencyFiles += files(madeClasses)
